//
//  MiniAppCatalog.swift
//  AllineChat
//
//  What Mini Apps exist, and which ones the user has added. Port of
//  Android's `MiniAppCatalog.kt`: bundled examples ship in the app itself;
//  everything else comes from the server's review-approved registry at
//  `GET /miniapps/index.json`, merged in at read time so approving an app
//  reaches Discover immediately with no app update involved.
//

import Foundation
import Observation

struct MiniAppEntry: Identifiable, Hashable {
    let id: String
    let name: String
    let version: String
    let description: String
    let tagline: String
    let permissions: Set<String>
    /// Resolved, absolute icon URL, if the developer shipped one.
    let icon: String?
    let screenshots: [String]
    let rating: Double?
    let ratingCount: Int
    let category: String
    /// Store slug — the bundled id, or the server's slug for a remote app.
    let slug: String
    let remote: Bool

    static func == (l: MiniAppEntry, r: MiniAppEntry) -> Bool { l.id == r.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

private struct CatalogResponse: Codable {
    struct App: Codable {
        var id: String
        var slug: String?
        var name: String
        var tagline: String?
        var description: String?
        var category: String?
        var version: String?
        var icon: String?
        var rating: Double?
        var ratingCount: Int?
    }
    var apps: [App]
}

@MainActor
@Observable
final class MiniAppCatalog {
    static let shared = MiniAppCatalog()

    private(set) var remote: [MiniAppEntry] = []
    private(set) var installed: Set<String> = []

    private static let installedKey = "alline_miniapps_installed"

    private init() {
        installed = Set(UserDefaults.standard.stringArray(forKey: Self.installedKey) ?? [])
    }

    /// Bundled examples + the server's approved apps. A reviewed server
    /// build replaces the bundled copy of the same app, same as Android.
    var available: [MiniAppEntry] {
        let bundled = MiniAppAssets.bundledExampleIDs.compactMap { bundledEntry(id: $0) }
        let remoteIDs = Set(remote.map(\.id))
        return (bundled.filter { !remoteIDs.contains($0.id) } + remote)
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    func entry(id: String) -> MiniAppEntry? {
        available.first { $0.id == id }
    }

    func isInstalled(_ id: String) -> Bool { installed.contains(id) }

    func install(_ id: String) {
        installed.insert(id)
        UserDefaults.standard.set(Array(installed), forKey: Self.installedKey)
    }

    func uninstall(_ id: String) {
        installed.remove(id)
        UserDefaults.standard.set(Array(installed), forKey: Self.installedKey)
    }

    func refresh() async {
        guard let url = URL(string: "\(NetworkAPI.shared.baseURL.absoluteString)/miniapps/index.json") else { return }
        guard let (data, response) = try? await URLSession.shared.data(from: url),
              (response as? HTTPURLResponse).map({ (200...299).contains($0.statusCode) }) ?? false,
              let decoded = try? JSONDecoder().decode(CatalogResponse.self, from: data)
        else { return }

        remote = decoded.apps.map { a in
            MiniAppEntry(
                id: a.id,
                name: a.name,
                version: a.version ?? "1.0.0",
                description: a.description ?? "",
                tagline: a.tagline?.isEmpty == false ? a.tagline! : String((a.description ?? "").prefix(60)),
                permissions: [],   // declared in the manifest, read at launch
                icon: a.icon.flatMap { AvatarView.resolve($0) }?.absoluteString,
                screenshots: [],
                rating: a.rating,
                ratingCount: a.ratingCount ?? 0,
                category: a.category ?? "Utilities",
                slug: a.slug ?? a.id,
                remote: true
            )
        }
    }

    /// Manifest + bundle for a store entry — bundled first, then the server.
    func loadPackage(for entry: MiniAppEntry) async -> MiniAppPackage? {
        if let bundled = MiniAppAssets.bundledExample(id: entry.slug) { return bundled }
        return await loadRemotePackage(slug: entry.slug)
    }

    private func loadRemotePackage(slug: String) async -> MiniAppPackage? {
        let base = NetworkAPI.shared.baseURL
        guard let manifestURL = URL(string: "\(base.absoluteString)/miniapps/apps/\(slug).json"),
              let bundleURL = URL(string: "\(base.absoluteString)/miniapps/apps/\(slug).js")
        else { return nil }

        async let manifestFetch = try? URLSession.shared.data(from: manifestURL)
        async let bundleFetch = try? URLSession.shared.data(from: bundleURL)
        guard let (manifestData, _) = await manifestFetch,
              let (bundleData, _) = await bundleFetch,
              let manifest = try? JSONDecoder().decode(MiniAppManifest.self, from: manifestData),
              let bundle = String(data: bundleData, encoding: .utf8), !bundle.isEmpty
        else { return nil }
        return MiniAppPackage(manifest: manifest, bundle: bundle)
    }

    private func bundledEntry(id: String) -> MiniAppEntry? {
        guard let pkg = MiniAppAssets.bundledExample(id: id) else { return nil }
        let m = pkg.manifest
        return MiniAppEntry(
            id: m.id, name: m.name, version: m.version,
            description: m.description,
            tagline: m.tagline.isEmpty ? String(m.description.prefix(60)) : m.tagline,
            permissions: Set(m.permissions),
            icon: nil, screenshots: m.screenshots,
            rating: nil, ratingCount: 0,
            category: m.category, slug: id, remote: false
        )
    }
}
