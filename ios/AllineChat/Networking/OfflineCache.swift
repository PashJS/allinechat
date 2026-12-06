//
//  OfflineCache.swift
//  AllineChat
//
//  On-disk copies of the things the app must still be able to show with no
//  network: the inbox, each thread's history, and every avatar / photo that
//  has been seen at least once.
//
//  Two stores, because they have different durability needs:
//
//    • OfflineStore   — small JSON in Application Support. The OS purges
//                       Caches under disk pressure, and "always shows offline"
//                       means it can't vanish the first time storage is tight.
//    • ImageDiskCache — image bytes in Caches, trimmed to a ceiling. These are
//                       re-fetchable, so losing them is only a slow reload.
//
//  Message bodies are written EXACTLY as the server sent them, which for an
//  E2E chat means ciphertext. Decryption still happens in memory against the
//  device key on every read, so an offline copy of the history never puts
//  plaintext on disk.
//

import Foundation
import CryptoKit

// MARK: - Structured offline data

enum OfflineStore {

    private static let directory: URL? = {
        guard let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
        else { return nil }
        let dir = base.appendingPathComponent("AllineOffline", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }()

    // Keys ---------------------------------------------------------------

    static let chatListKey = "chats.json"

    /// One file per thread. Chat ids can contain characters that aren't
    /// filename-safe, so they're hashed rather than interpolated.
    static func messagesKey(for chatID: String) -> String {
        "messages-\(Hashing.hex(chatID)).json"
    }

    // Read / write --------------------------------------------------------

    static func save<T: Encodable>(_ value: T, as name: String) {
        guard let directory, let data = try? JSONEncoder().encode(value) else { return }
        try? data.write(to: directory.appendingPathComponent(name), options: .atomic)
    }

    static func load<T: Decodable>(_ type: T.Type, named name: String) -> T? {
        guard let directory,
              let data = try? Data(contentsOf: directory.appendingPathComponent(name))
        else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }

    /// Sign-out: the next account on this phone must not inherit an inbox.
    static func clear() {
        guard let directory else { return }
        try? FileManager.default.removeItem(at: directory)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }
}

// MARK: - Image bytes

enum ImageDiskCache {

    /// Ceiling for the on-disk image store. Trimmed oldest-first past this.
    private static let byteLimit = 256 * 1024 * 1024

    private static let directory: URL? = {
        guard let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
        else { return nil }
        var dir = base.appendingPathComponent("AllineImages", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        // Storage → "Include videos in backup". Caches are normally excluded
        // from iCloud backup by the system anyway; setting this explicitly is
        // what makes the switch mean something either way.
        var values = URLResourceValues()
        values.isExcludedFromBackup = !StoragePrefs.backupIncludesVideos
        try? dir.setResourceValues(values)
        return dir
    }()

    private static func file(for url: URL) -> URL? {
        directory?.appendingPathComponent(Hashing.hex(url.absoluteString))
    }

    static func data(for url: URL) -> Data? {
        guard let file = file(for: url) else { return nil }
        return try? Data(contentsOf: file)
    }

    static func store(_ data: Data, for url: URL) {
        guard let file = file(for: url), !data.isEmpty else { return }
        try? data.write(to: file, options: .atomic)
    }

    /// Drop the least-recently-modified files until the store is back under
    /// the ceiling. Cheap enough to run once per launch.
    static func trim() {
        guard let directory else { return }
        let keys: [URLResourceKey] = [.fileSizeKey, .contentModificationDateKey]
        guard let files = try? FileManager.default.contentsOfDirectory(
            at: directory, includingPropertiesForKeys: keys
        ) else { return }

        var total = 0
        var entries: [(url: URL, size: Int, date: Date)] = []
        for file in files {
            guard let values = try? file.resourceValues(forKeys: Set(keys)),
                  let size = values.fileSize else { continue }
            total += size
            entries.append((file, size, values.contentModificationDate ?? .distantPast))
        }
        guard total > byteLimit else { return }

        for entry in entries.sorted(by: { $0.date < $1.date }) {
            try? FileManager.default.removeItem(at: entry.url)
            total -= entry.size
            if total <= byteLimit { break }
        }
    }

    static func clear() {
        guard let directory else { return }
        try? FileManager.default.removeItem(at: directory)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }
}

// MARK: - Filename hashing

enum Hashing {
    /// Stable, filename-safe key for an arbitrary string.
    static func hex(_ string: String) -> String {
        let digest = SHA256.hash(data: Data(string.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}
