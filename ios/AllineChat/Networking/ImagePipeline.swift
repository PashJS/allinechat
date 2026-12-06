//
//  ImagePipeline.swift
//  AllineChat
//
//  Decode / cache / fetch layer for every remote image in the app.
//
//  Replaces the two things SwiftUI's `AsyncImage` does badly for a chat:
//
//    1. It has NO cache. Scroll a chat up and back down and every bubble
//       re-downloads and re-decodes from scratch. Same for the avatar in
//       every inbox row, on every refresh tick.
//    2. It decodes at full resolution no matter how small the view is, so
//       a 4000 px photo becomes a 64 MB bitmap to fill a 240 pt bubble.
//
//  Here, bytes are cached on disk by URLCache, decoded bitmaps are cached in
//  memory by NSCache, decoding is ImageIO downsampling straight to the size
//  actually needed, and concurrent requests for the same URL share one fetch.
//

import UIKit
import ImageIO
import SwiftUI
import UniformTypeIdentifiers

// MARK: - Downsampling

enum ImageDownsampler {

    /// Decode `data` directly to a bitmap no larger than `maxPixel` on its
    /// longest edge.
    ///
    /// ImageIO downsamples *during* decode, so a 12 MP HEIC never materialises
    /// as a ~48 MB full-size bitmap the way `UIImage(data:)` does before you
    /// shrink it. Orientation is baked in, and the result is always scale 1 —
    /// so `size` is in real pixels and can't be silently multiplied later.
    static func decode(data: Data, maxPixel: CGFloat) -> UIImage? {
        guard maxPixel > 0,
              let src = CGImageSourceCreateWithData(
                data as CFData,
                [kCGImageSourceShouldCache: false] as CFDictionary
              )
        else { return nil }

        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            // Applies the EXIF orientation so we don't ship sideways photos.
            kCGImageSourceCreateThumbnailWithTransform: true,
            // Decode now, on whatever thread we're on — not lazily on first
            // draw, which would put the cost back on the main thread.
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel,
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(src, 0, options as CFDictionary) else {
            return nil
        }
        return UIImage(cgImage: cg, scale: 1, orientation: .up)
    }

    /// JPEG bytes for upload, downsampled from the ORIGINAL file data.
    /// Returns the encoded bytes plus the true pixel size to advertise in the
    /// `[IMAGE]…|WxH|…` payload.
    static func jpegForUpload(data: Data, maxPixel: CGFloat, quality: CGFloat) -> ImageUploadPayload? {
        guard let image = decode(data: data, maxPixel: maxPixel),
              let jpeg = image.jpegData(compressionQuality: quality)
        else { return nil }
        // scale == 1, so points == pixels.
        return ImageUploadPayload(data: jpeg, pixelSize: image.size)
    }
}

/// Encoded, ready-to-POST image bytes plus the size to advertise on the wire.
struct ImageUploadPayload: Sendable {
    let data: Data
    let pixelSize: CGSize
}

extension UIImage {
    /// True pixel dimensions, independent of `scale`. `nonisolated` so the
    /// encode step can run on a detached task.
    nonisolated var pixelSize: CGSize {
        CGSize(width: size.width * scale, height: size.height * scale)
    }
}

// MARK: - Caches

/// Decoded bitmaps, keyed by URL + the size they were decoded for.
final class ImageMemoryCache: @unchecked Sendable {
    static let shared = ImageMemoryCache()

    private let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.totalCostLimit = 96 * 1024 * 1024   // ~96 MB of pixels
        return c
    }()

    static func key(_ url: URL, maxPixel: CGFloat) -> String {
        "\(url.absoluteString)|\(Int(maxPixel))"
    }

    func image(forKey key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func insert(_ image: UIImage, forKey key: String) {
        let cost = Int(image.size.width * image.size.height * 4)
        cache.setObject(image, forKey: key as NSString, cost: cost)
    }

    func removeAll() { cache.removeAllObjects() }
}

/// Bytes, cached on disk so images survive relaunches.
/// Auth for image requests.
///
/// `/images/<file>` on the server is GATED: it serves bytes only to a request
/// carrying a signed `?exp=&sig=` pair, a session cookie, or a Bearer token —
/// anything else gets a flat 403. We were sending a bare `URLRequest(url:)`
/// with none of the three, so every unsigned avatar and photo 403'd and fell
/// through to the letter-tile placeholder. The server's own comment assumes
/// "native clients already send this"; now we do.
///
/// Held in a locked box rather than on an actor because the fetch path is a
/// non-isolated `URLRequest` build and shouldn't have to await for a header.
final class MediaAuth: @unchecked Sendable {
    static let shared = MediaAuth()
    private let lock = NSLock()
    private var token: String?

    private init() {}

    var current: String? {
        lock.lock(); defer { lock.unlock() }
        return token
    }

    func set(_ token: String?) {
        lock.lock(); defer { lock.unlock() }
        self.token = token
    }

    /// Adds the Bearer header when the URL points at our own API host. Never
    /// attaches it to third-party hosts (link previews, external artwork).
    func authorized(_ url: URL) -> URLRequest {
        var request = URLRequest(url: url)
        if let token = current,
           url.host?.caseInsensitiveCompare(NetworkAPI.shared.baseURL.host ?? "") == .orderedSame {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        return request
    }
}

enum ImageHTTP {
    static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.urlCache = URLCache(
            memoryCapacity: 32 * 1024 * 1024,
            diskCapacity: 512 * 1024 * 1024,
            diskPath: "alline-images"
        )
        config.requestCachePolicy = .returnCacheDataElseLoad
        config.timeoutIntervalForRequest = 20
        config.timeoutIntervalForResource = 120
        // Chat images are small and numerous; let plenty run at once.
        config.httpMaximumConnectionsPerHost = 8
        return URLSession(configuration: config)
    }()
}

// MARK: - Fetching

/// Fetches + decodes remote images, collapsing duplicate in-flight requests
/// for the same (url, size) so a list of 30 rows sharing one avatar performs
/// exactly one download.
actor ImageFetcher {
    static let shared = ImageFetcher()

    private var inFlight: [String: Task<UIImage?, Never>] = [:]

    /// `kind` decides which of the user's mobile-data rules applies. Photos
    /// and avatars are the common case; a GIF is judged separately because
    /// Data Saver and "Pause GIF autoplay" treat it as the expensive thing
    /// it is.
    func image(for url: URL, maxPixel: CGFloat, kind: DataPrefs.Kind = .photo) async -> UIImage? {
        let key = ImageMemoryCache.key(url, maxPixel: maxPixel)
        if let hit = ImageMemoryCache.shared.image(forKey: key) { return hit }
        if let running = inFlight[key] { return await running.value }

        let task = Task<UIImage?, Never> {
            // Mobile-data rules gate the NETWORK only, never the caches: a
            // photo already on this device costs nothing to show, and
            // refusing to display it would be punishing the user for a
            // setting about bandwidth.
            let mayFetch = DataPrefs.allowsDownload(kind)

            // Network first, then our own disk copy. The disk copy is written
            // by us rather than by URLCache, so it doesn't depend on the
            // server sending cache headers — that's what makes an avatar or a
            // photo still appear with the network off.
            var bytes: Data?
            if mayFetch,
               let (data, response) = try? await ImageHTTP.session.data(for: MediaAuth.shared.authorized(url)),
               (response as? HTTPURLResponse).map({ (200...299).contains($0.statusCode) }) ?? true,
               !data.isEmpty {
                bytes = data
                await MainActor.run { DataUsage.shared.record(data.count) }
                // Storage → Photos/Videos/… decides whether a received item
                // is kept on disk at all.
                if StoragePrefs.caches(kind) { ImageDiskCache.store(data, for: url) }
            } else {
                bytes = ImageDiskCache.data(for: url)
            }
            guard let bytes else { return nil }
            // Decoding is CPU-bound; keep it off the actor and off the main thread.
            return await Task.detached(priority: .userInitiated) {
                ImageDownsampler.decode(data: bytes, maxPixel: maxPixel)
            }.value
        }
        inFlight[key] = task
        let image = await task.value
        inFlight[key] = nil
        if let image { ImageMemoryCache.shared.insert(image, forKey: key) }
        return image
    }

    /// Synchronous memory-cache peek so a view can paint on its very first
    /// frame instead of flashing a placeholder for an image it already has.
    nonisolated func cached(_ url: URL, maxPixel: CGFloat) -> UIImage? {
        ImageMemoryCache.shared.image(forKey: ImageMemoryCache.key(url, maxPixel: maxPixel))
    }
}

// MARK: - Locally-held images (optimistic sends)

/// Images that exist only on this device — the photo backing an outgoing
/// bubble while its upload is still in flight. The bubble addresses them with
/// a `local://<id>` URL so it can render instantly, before there is any
/// server URL to point at.
@MainActor
enum LocalImageStore {
    private static var images: [String: UIImage] = [:]

    static let scheme = "local"

    static func put(_ image: UIImage) -> String {
        let id = UUID().uuidString
        images[id] = image
        return id
    }

    static func image(forID id: String) -> UIImage? { images[id] }

    static func drop(_ id: String) { images.removeValue(forKey: id) }

    /// `local://<id>` → the held image, or nil for any normal URL.
    static func image(for url: URL) -> UIImage? {
        guard url.scheme == scheme else { return nil }
        // "local://abc" parses the id as the host.
        guard let id = url.host ?? (url.pathComponents.last.flatMap { $0 == "/" ? nil : $0 }) else { return nil }
        return image(forID: id)
    }

    static func isLocal(_ url: URL) -> Bool { url.scheme == scheme }
}

// MARK: - SwiftUI view

enum CachedImagePhase {
    case loading
    case success(Image)
    case failure
}

/// Drop-in replacement for `AsyncImage`'s phase form, backed by the cache
/// above. `maxPixel` should be roughly the pixel size the view will occupy —
/// decoding a 4000 px photo for a 240 pt bubble is pure waste.
///
/// IMPORTANT — `content` must return a real view for EVERY phase, including
/// `.loading` and `.failure`. Loading is kicked off by `.task` attached to
/// whatever `content(phase)` produces, and SwiftUI never runs `.task` on an
/// `EmptyView`: a closure shaped `if case .success(let i) = phase { i }` with
/// no `else` is therefore not "no placeholder", it's **no download, ever**.
/// That is exactly what `AvatarView` did, so every 1:1 profile picture in the
/// app silently stayed a letter tile. Return `Color.clear` if you genuinely
/// want nothing drawn.
struct CachedAsyncImage<Content: View>: View {
    let url: URL?
    var maxPixel: CGFloat = 1200
    @ViewBuilder let content: (CachedImagePhase) -> Content

    @State private var phase: CachedImagePhase = .loading
    @State private var loadedKey: String?

    var body: some View {
        content(phase)
            .task(id: taskKey) { await load() }
    }

    private var taskKey: String {
        guard let url else { return "nil" }
        return ImageMemoryCache.key(url, maxPixel: maxPixel)
    }

    private func load() async {
        guard let url else {
            phase = .failure
            return
        }
        // A local (still-uploading) image is already in memory.
        if let local = LocalImageStore.image(for: url) {
            phase = .success(Image(uiImage: local))
            return
        }
        if LocalImageStore.isLocal(url) {
            phase = .failure
            return
        }
        // Cache hit → paint on this frame, no placeholder flash.
        if let hit = ImageFetcher.shared.cached(url, maxPixel: maxPixel) {
            phase = .success(Image(uiImage: hit))
            return
        }
        if loadedKey != taskKey { phase = .loading }
        if let image = await ImageFetcher.shared.image(for: url, maxPixel: maxPixel) {
            loadedKey = taskKey
            phase = .success(Image(uiImage: image))
        } else {
            phase = .failure
        }
    }
}
