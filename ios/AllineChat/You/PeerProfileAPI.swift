//
//  PeerProfileAPI.swift
//  AllineChat
//
//  Someone else's profile — the read-only counterpart to ProfileAPI.
//
//  The server already hands all of it over in one call. `GET /search?username=`
//  returns `{ success, user: { id, username, name, avatar, bio, profileMusic,
//  profilePlaylist, plus } }`, each field filtered by that user's own Privacy
//  audience settings server-side. `searchUser` decoded it into `User`, which
//  keeps only id/username/avatar/name and dropped the rest on the floor.
//
//  Playback needs its own path too: published songs live behind the same gated
//  media route as images, so they are fetched with the session token and cached
//  to a file, then played locally. AVPlayer cannot attach an Authorization
//  header to a remote URL through public API, and a bare request is a 403.
//

import Foundation
import AVFoundation
import MediaPlayer
import Observation

// MARK: - Model

struct PeerProfile: Codable, Hashable {
    var username: String = ""
    var name: String = ""
    var avatar: String? = nil
    var bio: String = ""
    var plus: Bool = false
    var music: ProfileMusicDTO? = nil
    var playlist: [ProfileMusicDTO] = []

    /// Their own display name, or the handle when they haven't set one.
    var displayName: String { name.isEmpty ? username : name }

    /// Profiles published before the playlist field existed carry only the
    /// single song, so fall back to it rather than showing an empty sheet
    /// next to a pill that names a track (same rule as Android).
    var tracks: [ProfileMusicDTO] {
        playlist.isEmpty ? [music].compactMap { $0 } : playlist
    }

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        username = (try? c.decode(String.self, forKey: .username)) ?? ""
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        avatar = (try? c.decodeIfPresent(String.self, forKey: .avatar)) ?? nil
        bio = (try? c.decode(String.self, forKey: .bio)) ?? ""
        plus = (try? c.decode(Bool.self, forKey: .plus)) ?? false
        music = (try? c.decodeIfPresent(ProfileMusicDTO.self, forKey: .music)) ?? nil
        playlist = (try? c.decode([ProfileMusicDTO].self, forKey: .playlist)) ?? []
    }

    enum CodingKeys: String, CodingKey {
        case username, name, avatar, bio, plus
        case music = "profileMusic"
        case playlist = "profilePlaylist"
    }
}

private struct PeerProfileResponse: Codable {
    var user: PeerProfile? = nil
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        user = (try? c.decodeIfPresent(PeerProfile.self, forKey: .user)) ?? nil
    }
}

extension NetworkAPI {
    /// Full public profile for one user. Nil when the handle doesn't exist.
    func getPeerProfile(username: String, token: String) async -> PeerProfile? {
        let response: PeerProfileResponse? = await getOptionalJSON(
            path: "/search", query: [("username", username)], token: token
        )
        guard let profile = response?.user, !profile.username.isEmpty else { return nil }
        return profile
    }
}

// MARK: - Peer music playback

/// Plays a peer's published songs. Android's `PeerMusicPlayer`.
///
/// Deliberately separate from `ProfileMusicPlayer`, which owns YOUR library:
/// that one plays local files you imported, this one streams what someone else
/// published. Sharing one player would have each stomping the other's state.
@MainActor
@Observable
final class PeerMusicPlayer {
    static let shared = PeerMusicPlayer()

    /// The track currently loaded, identified by its published URL.
    private(set) var currentURL: String?
    private(set) var playing = false
    private(set) var loading = false

    private var player: AVPlayer?
    private var endObserver: NSObjectProtocol?
    private var timeObserver: Any?
    /// What's on screen right now, published to `MPNowPlayingInfoCenter`.
    /// Rebuilt on every play, and refreshed for the artwork once it downloads
    /// — it doesn't block the song from starting.
    private var nowPlayingTitle = ""
    private var nowPlayingArtist = ""
    private var nowPlayingArtwork: MPMediaItemArtwork?

    private init() {
        configureRemoteCommands()
    }

    func isCurrent(_ track: ProfileMusicDTO) -> Bool { currentURL == track.url }
    func isPlaying(_ track: ProfileMusicDTO) -> Bool { isCurrent(track) && playing }

    /// `artworkURL` is the song's own cover if the profile published one,
    /// else the caller passes the profile owner's photo — "the song picture"
    /// the Dynamic Island shows is never left blank.
    func toggle(_ track: ProfileMusicDTO, artworkURL: String? = nil, token: String?) {
        if isCurrent(track) {
            playing ? pause() : resume()
        } else {
            Task { await play(track, artworkURL: artworkURL, token: token) }
        }
    }

    func play(_ track: ProfileMusicDTO, artworkURL: String? = nil, token: String?) async {
        guard !track.url.isEmpty, let remote = AvatarView.resolve(track.url) else { return }
        stop()
        loading = true
        defer { loading = false }

        // Gated media: fetch with the session token, then play the local copy.
        guard let local = await MediaFileCache.localFile(for: remote, token: token) else { return }

        let item = AVPlayerItem(url: local)
        let p = AVPlayer(playerItem: item)
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.playing = false
                self?.publishNowPlaying()
            }
        }
        player = p
        currentURL = track.url
        nowPlayingTitle = track.title.isEmpty ? "Untitled" : track.title
        nowPlayingArtist = track.artist.isEmpty ? "Unknown artist" : track.artist
        nowPlayingArtwork = nil

        // `.playback` (not `.ambient`/`.soloAmbient`) plus the `audio`
        // background mode already in Info.plist is what lets this keep
        // playing — and keep showing in the Dynamic Island / lock screen —
        // once the profile page itself is dismissed or the app backgrounds.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
        try? AVAudioSession.sharedInstance().setActive(true)
        // Legacy call, technically superseded by MPRemoteCommandCenter — but
        // long-documented as the difference between "Now Playing info is set
        // correctly but nothing appears in Control Center/Lock Screen/the
        // Dynamic Island" and it actually showing, on some OS/Simulator
        // versions. Costs nothing to also call.
        UIApplication.shared.beginReceivingRemoteControlEvents()

        publishNowPlaying()
        observeTime()

        p.play()
        playing = true
        publishNowPlaying()

        if let artworkURL, let artURL = AvatarView.resolve(artworkURL),
           let file = await MediaFileCache.localFile(for: artURL, token: token),
           let data = try? Data(contentsOf: file),
           let image = UIImage(data: data) {
            nowPlayingArtwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
            // Only worth republishing if this is still the track it was for —
            // a fast toggle to a different song shouldn't have a slow artwork
            // fetch stomp its now-playing info a beat later.
            if currentURL == track.url { publishNowPlaying() }
        }
    }

    func pause() {
        player?.pause()
        playing = false
        publishNowPlaying()
    }

    func resume() {
        player?.play()
        playing = true
        publishNowPlaying()
    }

    func stop() {
        player?.pause()
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        if let timeObserver, let player { player.removeTimeObserver(timeObserver) }
        timeObserver = nil
        player = nil
        playing = false
        currentURL = nil
        nowPlayingTitle = ""
        nowPlayingArtist = ""
        nowPlayingArtwork = nil
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        UIApplication.shared.endReceivingRemoteControlEvents()
    }

    // MARK: - Now Playing / Dynamic Island

    private func observeTime() {
        guard let player else { return }
        // Once a second is plenty — this only feeds the elapsed-time number
        // the system UI displays, not the in-app UI (which has no scrubber).
        timeObserver = player.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 1, preferredTimescale: 1), queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.publishNowPlaying() }
        }
    }

    private func publishNowPlaying() {
        guard let player, currentURL != nil else { return }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: nowPlayingTitle,
            MPMediaItemPropertyArtist: nowPlayingArtist,
            MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: player.currentTime().seconds,
        ]
        let duration = player.currentItem?.duration.seconds ?? 0
        if duration.isFinite && duration > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = duration
        }
        if let nowPlayingArtwork {
            info[MPMediaItemPropertyArtwork] = nowPlayingArtwork
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    /// Registered once for the process lifetime (this is a singleton) so
    /// Control Center, the lock screen, and the Dynamic Island's play/pause
    /// glyph all route back into the same play/pause this page's own button
    /// uses — one source of truth for playback state either way.
    private func configureRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            guard let self, self.player != nil else { return .noActionableNowPlayingItem }
            self.resume()
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            guard let self, self.player != nil else { return .noActionableNowPlayingItem }
            self.pause()
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            guard let self, self.player != nil else { return .noActionableNowPlayingItem }
            self.playing ? self.pause() : self.resume()
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let self, let player = self.player,
                  let seekEvent = event as? MPChangePlaybackPositionCommandEvent
            else { return .commandFailed }
            player.seek(to: CMTime(seconds: seekEvent.positionTime, preferredTimescale: 1))
            self.publishNowPlaying()
            return .success
        }
    }
}

// MARK: - Authenticated media file cache

/// Downloads a gated media file once (with the session token) and keeps it in
/// the caches directory so replays are instant and work offline.
enum MediaFileCache {
    private static var directory: URL {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("alline-media", isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        return base
    }

    static func localFile(for remote: URL, token: String?) async -> URL? {
        let name = String(remote.absoluteString.hashValue.magnitude) + "." + (remote.pathExtension.isEmpty ? "m4a" : remote.pathExtension)
        let destination = directory.appendingPathComponent(name)
        if FileManager.default.fileExists(atPath: destination.path) { return destination }

        var request = URLRequest(url: remote)
        if let token, remote.host?.caseInsensitiveCompare(NetworkAPI.shared.baseURL.host ?? "") == .orderedSame {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              (response as? HTTPURLResponse).map({ (200...299).contains($0.statusCode) }) ?? false,
              !data.isEmpty,
              (try? data.write(to: destination)) != nil
        else { return nil }
        return destination
    }
}
