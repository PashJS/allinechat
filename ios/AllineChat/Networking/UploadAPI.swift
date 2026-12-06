//
//  UploadAPI.swift
//  AllineChat
//
//  Image-upload endpoint, mirroring the Android NetworkModule
//  `uploadImage` (NetworkModule.kt:835). Raw POST of the image bytes
//  with a matching `Content-Type`; server replies with JSON
//  `{"url": "<path>"}`. We resolve relative paths against the base URL
//  so the caller gets back an absolute URL ready to use in a Message.
//

import Foundation
import UIKit

/// Per-task delegate that turns `didSendBodyData` into a 0…1 fraction.
final class UploadProgressDelegate: NSObject, URLSessionTaskDelegate, Sendable {
    private let onProgress: @Sendable (Double) -> Void

    init(onProgress: @escaping @Sendable (Double) -> Void) {
        self.onProgress = onProgress
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didSendBodyData bytesSent: Int64,
        totalBytesSent: Int64,
        totalBytesExpectedToSend: Int64
    ) {
        guard totalBytesExpectedToSend > 0 else { return }
        onProgress(min(1, Double(totalBytesSent) / Double(totalBytesExpectedToSend)))
    }
}

/// Uploads get their own session: the shared one caps a whole resource at 30 s,
/// which a large photo or any video on a slow link blows straight through — the
/// transfer was being cancelled mid-flight, not failing on the server.
private enum UploadSessionHolder {
    static let shared: URLSession = {
        let config = URLSessionConfiguration.default
        config.waitsForConnectivity = true
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 600
        return URLSession(configuration: config)
    }()
}

extension NetworkAPI {

    var uploadSession: URLSession { UploadSessionHolder.shared }

    /// 100 MB cap — same limit the Android client enforces (and that
    /// the server actually accepts).
    var maxUploadBytes: Int { 100 * 1024 * 1024 }

    /// Uploads a JPEG-encoded image. Returns the absolute URL on
    /// success, `nil` on any failure (size cap, network error, server
    /// rejection, missing `url` field).
    func uploadImage(_ image: UIImage, token: String, jpegQuality: CGFloat = 0.85) async -> String? {
        guard let data = image.jpegData(compressionQuality: jpegQuality), !data.isEmpty else {
            return nil
        }
        return await uploadImageData(data, mimeType: "image/jpeg", token: token)
    }

    /// Lower-level entry point — caller already has the bytes (e.g.
    /// PNG with transparency, or a downscaled JPEG).
    /// `onProgress` reports 0…1 of the body written to the socket, which drives
    /// the loading box on the outgoing bubble. `upload(for:from:)` rather than
    /// `httpBody`: it streams instead of holding a second copy, and it's the
    /// only form that can report progress at all.
    func uploadImageData(
        _ data: Data,
        mimeType: String,
        token: String,
        onProgress: (@Sendable (Double) -> Void)? = nil
    ) async -> String? {
        guard !data.isEmpty, data.count <= maxUploadBytes else { return nil }

        var req = URLRequest(url: baseURL.appendingPathComponent("upload/image"))
        req.httpMethod = "POST"
        req.setValue(mimeType.isEmpty ? "image/jpeg" : mimeType, forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")

        do {
            let delegate = onProgress.map(UploadProgressDelegate.init(onProgress:))
            let (responseData, response) = try await uploadSession.upload(
                for: req, from: data, delegate: delegate
            )
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                return nil
            }
            onProgress?(1)
            return extractUploadedURL(from: responseData)
        } catch {
            return nil
        }
    }

    /// Uploads raw video bytes to `/upload/video` (served back with a real
    /// video/* MIME so AVPlayer can stream it). Returns the absolute URL.
    func uploadVideoData(_ data: Data, token: String, mimeType: String = "video/mp4") async -> String? {
        guard !data.isEmpty, data.count <= maxUploadBytes else { return nil }

        var req = URLRequest(url: baseURL.appendingPathComponent("upload/video"))
        req.httpMethod = "POST"
        req.setValue(mimeType.isEmpty ? "video/mp4" : mimeType, forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = data

        do {
            let (responseData, response) = try await session.data(for: req)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                return nil
            }
            return extractUploadedURL(from: responseData)
        } catch {
            return nil
        }
    }

    private func extractUploadedURL(from data: Data) -> String? {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let raw = json["url"] as? String, !raw.isEmpty
        else { return nil }
        if raw.hasPrefix("http://") || raw.hasPrefix("https://") {
            return raw
        }
        // Server returned a relative path like "/uploads/abc.jpg".
        let resolved = baseURL
            .appendingPathComponent(raw.hasPrefix("/") ? String(raw.dropFirst()) : raw)
            .absoluteString
        return resolved
    }
}
