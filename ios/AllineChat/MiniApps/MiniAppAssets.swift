//
//  MiniAppAssets.swift
//  AllineChat
//
//  The two files that make every Mini App run: the shared runtime and SDK
//  bundles, built once by `npm run build` in `miniapps/` and copied into
//  this app's bundle verbatim (`ios/AllineChat/MiniApps/Resources/`, a blue
//  folder reference in the Xcode project so it copies as one unit). These
//  are the EXACT SAME `alline-runtime.js` / `alline-sdk.js` Android ships —
//  not a reimplementation, so the sandbox and the guest-facing API surface
//  cannot drift between platforms.
//

import Foundation

enum MiniAppAssets {
    // NOT named "Resources": a top-level folder with that exact name inside
    // an iOS app bundle triggers legacy Mac bundle-layout detection (which
    // expects Info.plist INSIDE Resources/), and codesign silently falls
    // back to a hash-based identifier instead of reading the real one from
    // Info.plist — every simulator install then fails with "missing bundle
    // ID". Confirmed by removing this exact folder from an already-signed
    // build and re-signing: the identifier came back correct immediately.
    private static var resourcesRoot: URL? {
        // A folder reference copies under its OWN basename, which is
        // `Assets` (the leaf of `ios/AllineChat/MiniApps/Assets`) — not
        // whatever the Xcode project's comment/display name says.
        Bundle.main.resourceURL?.appendingPathComponent("Assets", isDirectory: true)
    }

    static var runtimeJS: String? {
        resourcesRoot
            .map { $0.appendingPathComponent("alline-runtime.js") }
            .flatMap { try? String(contentsOf: $0, encoding: .utf8) }
    }

    static var sdkJS: String? {
        resourcesRoot
            .map { $0.appendingPathComponent("alline-sdk.js") }
            .flatMap { try? String(contentsOf: $0, encoding: .utf8) }
    }

    /// A bundled example's manifest + bundle, shipped in-app so the store
    /// never has to reach the network to show "Hello" / "Calculator".
    static func bundledExample(id: String) -> MiniAppPackage? {
        guard let root = resourcesRoot?.appendingPathComponent("examples/\(id)", isDirectory: true),
              let manifestData = try? Data(contentsOf: root.appendingPathComponent("manifest.json")),
              let bundle = try? String(contentsOf: root.appendingPathComponent("bundle.js"), encoding: .utf8)
        else { return nil }
        // `JSONDecoder` ignores keys `MiniAppManifest` doesn't declare, so the
        // raw `alline.json` (which also carries `entry`/`publish`) decodes
        // as-is — no hand-trimmed copy needed per example.
        guard let manifest = try? JSONDecoder().decode(MiniAppManifest.self, from: manifestData) else { return nil }
        return MiniAppPackage(manifest: manifest, bundle: bundle)
    }

    /// Every bundled example's id, discovered from the folder structure
    /// rather than hardcoded — dropping in a new `<id>/manifest.json` +
    /// `<id>/bundle.js` pair is all it takes.
    static var bundledExampleIDs: [String] {
        guard let root = resourcesRoot?.appendingPathComponent("examples", isDirectory: true),
              let entries = try? FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)
        else { return [] }
        return entries.filter { $0.hasDirectoryPath }.map { $0.lastPathComponent }.sorted()
    }
}
