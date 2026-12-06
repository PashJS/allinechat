//
//  ProfileMusic.swift
//  AllineChat
//
//  Profile playlists — port of Android's ProfileMusic.kt / ProfileMusicService.kt.
//
//  Model, verbatim from Android:
//    • tracks are imported from the device and COPIED into the app's own music
//      directory, so a track survives the source file being moved or deleted
//    • cover art is extracted once at import and cached beside the audio
//    • the playlist plus the currently-selected song are PUBLISHED to
//      /me/profile, so visitors see and can play the same thing you do
//    • playback is local-file first, falling back to the published URL
//

import Foundation
import AVFoundation
import SwiftUI
import Observation

// MARK: - Track

struct ProfileTrack: Codable, Hashable, Identifiable {
    let id: String
    var title: String
    var artist: String
    /// File name inside the app's music directory (not an absolute path — the
    /// container path changes between installs).
    var file: String
    /// File name of the extracted cover art, or nil when the file had none.
    var artFile: String?
    /// Hosted URL once published, so peers can stream it.
    var publishedURL: String?

    var localURL: URL { ProfileMusic.musicDirectory.appendingPathComponent(file) }
    var artURL: URL? { artFile.map { ProfileMusic.musicDirectory.appendingPathComponent($0) } }

    var sizeBytes: Int64 {
        (try? FileManager.default.attributesOfItem(atPath: localURL.path)[.size] as? Int64) as? Int64 ?? 0
    }

    var dto: ProfileMusicDTO {
        ProfileMusicDTO(title: title, artist: artist, url: publishedURL ?? "", artUrl: nil)
    }
}

// MARK: - Library

@MainActor
@Observable
final class ProfileMusic {
    static let shared = ProfileMusic()

    private(set) var playlist: [ProfileTrack] = []
    /// The song shown on the profile. Android calls this `selected`.
    private(set) var selected: ProfileTrack?
    var importing = false

    private static let playlistKey = "alline_profile_playlist"
    private static let selectedKey = "alline_profile_selected"

    static var musicDirectory: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let dir = base.appendingPathComponent("AllineMusic", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    private init() { load() }

    private func load() {
        if let data = UserDefaults.standard.data(forKey: Self.playlistKey),
           let decoded = try? JSONDecoder().decode([ProfileTrack].self, from: data) {
            playlist = decoded
        }
        if let id = UserDefaults.standard.string(forKey: Self.selectedKey) {
            selected = playlist.first { $0.id == id }
        }
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(playlist) {
            UserDefaults.standard.set(data, forKey: Self.playlistKey)
        }
        UserDefaults.standard.set(selected?.id, forKey: Self.selectedKey)
    }

    // MARK: mutation

    func select(_ track: ProfileTrack?) {
        selected = track
        persist()
    }

    func remove(_ track: ProfileTrack) {
        playlist.removeAll { $0.id == track.id }
        if selected?.id == track.id { selected = playlist.first }
        try? FileManager.default.removeItem(at: track.localURL)
        if let art = track.artURL { try? FileManager.default.removeItem(at: art) }
        persist()
    }

    func move(from: IndexSet, to: Int) {
        playlist.move(fromOffsets: from, toOffset: to)
        persist()
    }

    /// Copy an imported file into our own directory, read its tags and cover
    /// art, and add it to the playlist.
    func importTrack(from source: URL) async -> ProfileTrack? {
        importing = true
        defer { importing = false }

        let needsScope = source.startAccessingSecurityScopedResource()
        defer { if needsScope { source.stopAccessingSecurityScopedResource() } }

        let id = UUID().uuidString
        let ext = source.pathExtension.isEmpty ? "m4a" : source.pathExtension
        let destination = Self.musicDirectory.appendingPathComponent("\(id).\(ext)")
        do {
            try FileManager.default.copyItem(at: source, to: destination)
        } catch {
            return nil
        }

        let asset = AVURLAsset(url: destination)
        var title = source.deletingPathExtension().lastPathComponent
        var artist = "Unknown artist"
        var artName: String?

        if let metadata = try? await asset.load(.commonMetadata) {
            for item in metadata {
                guard let key = item.commonKey else { continue }
                switch key {
                case .commonKeyTitle:
                    if let v = try? await item.load(.stringValue), !v.isEmpty { title = v }
                case .commonKeyArtist:
                    if let v = try? await item.load(.stringValue), !v.isEmpty { artist = v }
                case .commonKeyArtwork:
                    if let data = try? await item.load(.dataValue), !data.isEmpty {
                        let name = "\(id)-art.jpg"
                        try? data.write(to: Self.musicDirectory.appendingPathComponent(name))
                        artName = name
                    }
                default: break
                }
            }
        }

        let track = ProfileTrack(id: id, title: title, artist: artist,
                                 file: destination.lastPathComponent, artFile: artName)
        playlist.append(track)
        if selected == nil { selected = track }
        persist()
        return track
    }

    // MARK: publishing

    /// Upload anything not yet hosted, then publish the playlist + selection so
    /// visitors see and can play the same thing.
    func publish(appState: AppState) async {
        guard let token = appState.authToken, !playlist.isEmpty else { return }
        for index in playlist.indices where playlist[index].publishedURL == nil {
            guard let data = try? Data(contentsOf: playlist[index].localURL) else { continue }
            guard let hosted = await NetworkAPI.shared.uploadFile(
                data: data, ext: playlist[index].localURL.pathExtension, token: token
            ) else { continue }
            playlist[index].publishedURL = hosted
        }
        if let selectedID = selected?.id {
            selected = playlist.first { $0.id == selectedID }
        }
        persist()
        _ = await NetworkAPI.shared.updateProfile(
            music: selected?.dto,
            playlist: playlist.map(\.dto),
            token: token
        )
    }

    func unpublish(appState: AppState) async {
        guard let token = appState.authToken else { return }
        _ = await NetworkAPI.shared.updateProfile(clearMusic: true, playlist: [], token: token)
    }
}

// MARK: - Player

@MainActor
@Observable
final class ProfileMusicPlayer {
    static let shared = ProfileMusicPlayer()

    private(set) var current: ProfileTrack?
    private(set) var playing = false
    private(set) var progress: Double = 0
    private(set) var duration: Double = 0

    private var player: AVPlayer?
    private var observer: Any?

    private init() {}

    func toggle(_ track: ProfileTrack) {
        if current?.id == track.id {
            playing ? pause() : resume()
        } else {
            play(track)
        }
    }

    func play(_ track: ProfileTrack) {
        stop()
        // Local file first; the published URL is the fallback for a track whose
        // audio isn't on this device.
        let url = FileManager.default.fileExists(atPath: track.localURL.path)
            ? track.localURL
            : AvatarView.resolve(track.publishedURL)
        guard let url else { return }

        try? AVAudioSession.sharedInstance().setCategory(.playback)
        try? AVAudioSession.sharedInstance().setActive(true)

        let item = AVPlayerItem(url: url)
        let p = AVPlayer(playerItem: item)
        player = p
        current = track
        playing = true
        p.play()

        observer = p.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 0.25, preferredTimescale: 600), queue: .main
        ) { [weak self] time in
            guard let self else { return }
            MainActor.assumeIsolated {
                self.progress = time.seconds
                self.duration = item.duration.seconds.isFinite ? item.duration.seconds : 0
            }
        }
    }

    func pause() { player?.pause(); playing = false }
    func resume() { player?.play(); playing = true }

    func seek(to seconds: Double) {
        player?.seek(to: CMTime(seconds: seconds, preferredTimescale: 600))
        progress = seconds
    }

    func stop() {
        if let observer { player?.removeTimeObserver(observer) }
        observer = nil
        player?.pause()
        player = nil
        playing = false
        progress = 0
        duration = 0
        current = nil
    }
}
