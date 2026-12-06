//
//  MediaSaver.swift
//  AllineChat
//
//  Saves received media to the Photos library when Chat Settings →
//  "Save to gallery" is on. Dedupes by message id, and no-ops safely (never
//  crashes) if the NSPhotoLibraryAddUsageDescription Info key isn't configured.
//

import Foundation
import Photos
import UIKit

enum MediaSaver {
    private static let savedKey = "gallery_saved_ids"

    /// Called for a freshly-decrypted INCOMING media message. Parses the media
    /// URL, dedupes, and saves to the library off the main thread.
    static func saveIfNeeded(messageId: String, plaintext: String) {
        guard !wasSaved(messageId) else { return }

        let target: (url: URL, isVideo: Bool)
        switch MessageAttachment.parse(plaintext) {
        case .image(let url, _, _): target = (url, false)
        case .video(let videoURL, _, _, _): target = (videoURL, true)
        default: return
        }

        // Requesting Photos access without the usage-description key is a hard
        // crash — skip silently (and tell the dev) when it isn't configured.
        guard Bundle.main.object(forInfoDictionaryKey: "NSPhotoLibraryAddUsageDescription") != nil else {
            print("📷 save-to-gallery skipped: add NSPhotoLibraryAddUsageDescription to enable")
            return
        }

        markSaved(messageId)   // mark up front so a re-decrypt can't double-save
        Task.detached(priority: .utility) { await save(url: target.url, isVideo: target.isVideo) }
    }

    private static func save(url: URL, isVideo: Bool) async {
        let status: PHAuthorizationStatus = await withCheckedContinuation { cont in
            PHPhotoLibrary.requestAuthorization(for: .addOnly) { cont.resume(returning: $0) }
        }
        guard status == .authorized || status == .limited else { return }
        do {
            let (data, _) = try await URLSession.shared.data(from: url)
            if isVideo {
                let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mp4")
                try data.write(to: tmp)
                try await PHPhotoLibrary.shared().performChanges {
                    PHAssetCreationRequest.creationRequestForAssetFromVideo(atFileURL: tmp)
                }
                try? FileManager.default.removeItem(at: tmp)
            } else if let image = UIImage(data: data) {
                try await PHPhotoLibrary.shared().performChanges {
                    PHAssetCreationRequest.creationRequestForAsset(from: image)
                }
            }
        } catch {
            print("📷 save-to-gallery failed: \(error)")
        }
    }

    private static func wasSaved(_ id: String) -> Bool {
        (UserDefaults.standard.stringArray(forKey: savedKey) ?? []).contains(id)
    }
    private static func markSaved(_ id: String) {
        var ids = UserDefaults.standard.stringArray(forKey: savedKey) ?? []
        guard !ids.contains(id) else { return }
        ids.append(id)
        if ids.count > 3000 { ids = Array(ids.suffix(3000)) }   // bounded
        UserDefaults.standard.set(ids, forKey: savedKey)
    }
}
