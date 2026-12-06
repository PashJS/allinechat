//
//  VideoSupport.swift
//  AllineChat
//
//  Everything for sending + viewing video messages:
//   • `Movie` — a Transferable so PhotosPicker can hand us a file URL.
//   • `VideoThumbnailer` — first-frame thumbnail + pixel dimensions.
//   • `VideoBubble` — the in-thread bubble (poster frame + play badge).
//   • `VideoPlayerScreen` — fullscreen AVPlayer with a glass chevron.
//   • `StagedVideo` / `VideoPlayerItem` — small identifiable wrappers.
//
//  The wire format matches Android: [VIDEO]<videoUrl>|<thumbUrl>|WxH|caption.
//
//  Every playback decision here (start muted, speed, looping, autoplay,
//  background audio, PiP, lock-screen controls, captions) is read from
//  `MediaPrefs` — Settings › Media is the source of truth, not a default
//  baked into this file.
//

import SwiftUI
import AVKit
import AVFoundation
import CoreTransferable
import UniformTypeIdentifiers
import MediaPlayer
import UIKit

// MARK: - PhotosPicker transferable

/// Lets `PhotosPicker` deliver a picked video as a local file URL (it copies
/// the item into our temp dir so the URL stays valid after the picker closes).
struct Movie: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(contentType: .movie) { movie in
            SentTransferredFile(movie.url)
        } importing: { received in
            let dst = FileManager.default.temporaryDirectory
                .appendingPathComponent(UUID().uuidString + ".mov")
            try? FileManager.default.removeItem(at: dst)
            try FileManager.default.copyItem(at: received.file, to: dst)
            return Movie(url: dst)
        }
    }
}

// MARK: - Staging / presentation models

struct StagedVideo: Identifiable {
    let id = UUID()
    let url: URL
    let thumbnail: UIImage
    let size: CGSize
}

struct VideoPlayerItem: Identifiable {
    let url: URL
    var id: String { url.absoluteString }
}

// MARK: - Thumbnail + dimensions

enum VideoThumbnailer {
    /// Decode the first frame + real (transform-corrected) pixel size.
    static func make(url: URL) async -> (thumbnail: UIImage, size: CGSize)? {
        let asset = AVURLAsset(url: url)

        var size = CGSize.zero
        if let track = try? await asset.loadTracks(withMediaType: .video).first {
            let natural = (try? await track.load(.naturalSize)) ?? .zero
            let transform = (try? await track.load(.preferredTransform)) ?? .identity
            let r = natural.applying(transform)
            size = CGSize(width: abs(r.width), height: abs(r.height))
        }

        let gen = AVAssetImageGenerator(asset: asset)
        gen.appliesPreferredTrackTransform = true
        gen.maximumSize = CGSize(width: 1080, height: 1080)
        let time = CMTime(seconds: 0.0, preferredTimescale: 600)
        guard let cg = try? await gen.image(at: time).image else { return nil }
        let img = UIImage(cgImage: cg)
        if size == .zero { size = CGSize(width: cg.width, height: cg.height) }
        return (img, size)
    }
}

// MARK: - In-thread bubble

struct VideoBubble: View {
    let thumbURL: URL
    let intrinsicSize: CGSize?
    let caption: String
    let isMine: Bool
    let showTail: Bool
    var onTap: () -> Void = {}

    private let maxWidth: CGFloat = 240
    private let maxHeight: CGFloat = 320

    var body: some View {
        ZStack {
            AsyncImage(url: thumbURL, transaction: Transaction(animation: .smooth(duration: 0.25))) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().scaledToFill()
                case .failure:
                    ZStack { Color.black; Image(systemName: "film").foregroundStyle(.white.opacity(0.6)) }
                default:
                    ZStack { Color(uiColor: .tertiarySystemBackground); ProgressView() }
                }
            }
            .frame(width: sizing.width, height: sizing.height)
            .clipped()

            // Play badge.
            Image(systemName: "play.fill")
                .font(.system(size: 22, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: 54, height: 54)
                .background(.ultraThinMaterial, in: Circle())
                .overlay(Circle().stroke(.white.opacity(0.5), lineWidth: 1))

            if !caption.isEmpty {
                VStack {
                    Spacer()
                    Text(caption)
                        .font(.system(.subheadline, design: .rounded))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 10).padding(.vertical, 6)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(
                            LinearGradient(colors: [.clear, .black.opacity(0.5)],
                                           startPoint: .top, endPoint: .bottom)
                        )
                }
            }
        }
        .frame(width: sizing.width, height: sizing.height)
        .background(
            ChatBubbleBackground(
                isMine: isMine, showTail: showTail,
                fill: isMine ? AnyShapeStyle(Color.blue) : AnyShapeStyle(Color(uiColor: .secondarySystemBackground))
            )
        )
        .clipShape(RoundedRectangle(cornerRadius: 20))
        .contentShape(RoundedRectangle(cornerRadius: 20))
        .onTapGesture { Haptics.light(); onTap() }
    }

    private var sizing: CGSize {
        if let s = intrinsicSize, s.width > 0, s.height > 0 {
            let ratio = s.height / s.width
            let w = min(maxWidth, s.width)
            let h = min(maxHeight, w * ratio)
            return CGSize(width: w, height: h)
        }
        return CGSize(width: maxWidth, height: maxWidth * 0.6)
    }
}

// MARK: - Fullscreen player

struct VideoPlayerScreen: View {
    let item: VideoPlayerItem
    @Environment(\.dismiss) private var dismiss

    // We own the player + controls so nothing fights AVKit's native overlay
    // (which previously ate the chevron's taps and overlapped the volume UI).
    @State private var player = AVPlayer()
    @State private var isPlaying = true
    @State private var isMuted = false
    @State private var controlsVisible = true
    @State private var current: Double = 0
    @State private var duration: Double = 0.1
    @State private var scrubbing = false
    @State private var holding2x = false
    @State private var timeObserver: Any?
    /// End-of-clip hook — what "Loop short videos" hangs on.
    @State private var endObserver: NSObjectProtocol?
    /// PiP lives and dies with its controller, so we hold it for the screen's
    /// lifetime; nil means the setting said no and PiP simply can't happen.
    @State private var pip: AVPictureInPictureController?
    /// The layer behind `PlayerLayerView`, needed on backgrounding: an
    /// attached layer is what stops audio when the app suspends.
    @State private var playerLayer: AVPlayerLayer?
    @State private var layerAttached = true
    /// Remote-command handlers we registered, so teardown can hand the lock
    /// screen back to whatever owned it before us.
    @State private var remoteTargets: [(MPRemoteCommand, Any)] = []
    /// Did we actually put something on the lock screen? Profile music may own
    /// it instead, and clearing someone else's now-playing info is a bug.
    @State private var publishedNowPlaying = false

    /// The user's chosen speed, clamped to the range the slider offers.
    private var preferredRate: Float {
        Float(min(max(MediaPrefs.playbackSpeed, 0.5), 2.0))
    }

    /// Whether opening a video starts it. Three switches can independently
    /// say no, and each means "don't spend something unasked": the user's
    /// attention, their battery, their mobile data. The play button overrides
    /// all three — declining to autoplay is not the same as refusing to play.
    private var shouldAutoplay: Bool {
        guard MediaPrefs.autoplayVideos else { return false }
        if BatteryPrefs.shouldPauseMedia { return false }
        if !DataPrefs.allowsDownload(.video) { return false }
        return true
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            PlayerLayerView(player: player, attached: layerAttached) { layer in
                playerLayer = layer
                configurePiP(for: layer)
            }
            .ignoresSafeArea()

            // ONE full-screen layer owns the show/hide toggle, and the control
            // buttons live INSIDE it as children. SwiftUI always gives a child
            // Button tap priority over an ancestor's .onTapGesture, so pressing
            // a control fires the button and does NOT trigger this toggle.
            // (Sibling layers don't have that guarantee — that's why every
            // earlier version leaked the tap and hid the UI.)
            ZStack {
                if controlsVisible { controls }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentShape(Rectangle())
            .onTapGesture {
                withAnimation(.easeInOut(duration: 0.2)) { controlsVisible.toggle() }
            }
            // Press-and-hold anywhere → 2× playback (release to resume 1×).
            .onLongPressGesture(minimumDuration: 0.3, maximumDistance: 40, perform: {
                holding2x = true
                player.rate = 2.0
                Haptics.light()
            }, onPressingChanged: { pressing in
                if !pressing && holding2x {
                    holding2x = false
                    // Back to the *setting's* speed, not a hardcoded 1×.
                    player.rate = isPlaying ? preferredRate : 0.0
                }
            })

            // "2×" speed badge while holding (shows even with controls hidden).
            if holding2x {
                VStack {
                    Text("2× speed")
                        .font(.system(size: 13, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(.ultraThinMaterial, in: Capsule())
                        .padding(.top, 16)
                    Spacer()
                }
                .allowsHitTesting(false)
                .transition(.opacity)
            }
        }
        .statusBarHidden()
        .onAppear { setup() }
        .onDisappear { teardown() }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)) { _ in
            enterBackground()
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            // Only meaningful if we let go of the layer on the way out.
            guard !layerAttached else { return }
            layerAttached = true
            playerLayer?.player = player
        }
    }

    // MARK: - Controls

    private var controls: some View {
        VStack {
            // Top row: chevron on the LEFT (exits), 3-dot menu on the right.
            HStack {
                glassButton("chevron.left") { dismiss() }
                Spacer()
                Menu {
                    Button {
                        isMuted.toggle()
                        player.isMuted = isMuted
                    } label: {
                        Label(isMuted ? "Unmute" : "Mute",
                              systemImage: isMuted ? "speaker.slash.fill" : "speaker.wave.2.fill")
                    }
                    Button {
                        VideoSaver.save(from: item.url)
                    } label: { Label("Save Video", systemImage: "square.and.arrow.down") }
                    ShareLink(item: item.url) { Label("Share", systemImage: "square.and.arrow.up") }
                    Button {
                        UIPasteboard.general.url = item.url
                        Haptics.selection()
                    } label: { Label("Copy Link", systemImage: "link") }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 44)
                        .glassEffect(.regular.interactive(), in: Circle())
                        .contentShape(Circle())
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)

            Spacer()

            // Center play / pause.
            Button {
                isPlaying ? pause() : play()
            } label: {
                Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 30, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 72, height: 72)
                    .glassEffect(.regular.interactive(), in: Circle())
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)

            Spacer()

            // Bottom scrubber — custom white bar (reliably white + draggable).
            HStack(spacing: 10) {
                Text(timeString(current))
                    .font(.system(size: 12, weight: .medium, design: .monospaced))
                    .foregroundStyle(.white)
                scrubber
                Text(timeString(duration))
                    .font(.system(size: 12, weight: .medium, design: .monospaced))
                    .foregroundStyle(.white)
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 28)
        }
        .background(
            // Subtle top + bottom scrims so controls stay legible over video.
            VStack {
                LinearGradient(colors: [.black.opacity(0.45), .clear], startPoint: .top, endPoint: .bottom)
                    .frame(height: 120)
                Spacer()
                LinearGradient(colors: [.clear, .black.opacity(0.45)], startPoint: .top, endPoint: .bottom)
                    .frame(height: 140)
            }
            .ignoresSafeArea()
            .allowsHitTesting(false)
        )
        .transition(.opacity)
    }

    private var scrubber: some View {
        GeometryReader { geo in
            let frac = duration > 0 ? min(max(current / duration, 0), 1) : 0
            let w = geo.size.width
            ZStack(alignment: .leading) {
                Capsule().fill(.white.opacity(0.3)).frame(height: 4)
                Capsule().fill(.white).frame(width: w * frac, height: 4)
                Circle().fill(.white).frame(width: 13, height: 13)
                    .offset(x: max(0, w * frac - 6.5))
            }
            .frame(maxHeight: .infinity, alignment: .center)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { v in
                        scrubbing = true
                        current = Double(min(max(v.location.x / w, 0), 1)) * duration
                    }
                    .onEnded { v in
                        let f = Double(min(max(v.location.x / w, 0), 1))
                        player.seek(to: CMTime(seconds: f * duration, preferredTimescale: 600))
                        scrubbing = false
                        // The lock screen extrapolates elapsed time from the
                        // last value we gave it, so a seek has to say so.
                        publishNowPlaying()
                    }
            )
        }
        .frame(height: 22)
    }

    private func glassButton(_ system: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: system)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 44, height: 44)
                .glassEffect(.regular.interactive(), in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
    }

    // MARK: - Player lifecycle

    private func setup() {
        configureAudioSession()

        let playerItem = AVPlayerItem(url: item.url)
        player.replaceCurrentItem(with: playerItem)

        // Opening muted is a setting, not an AVPlayer default.
        isMuted = MediaPrefs.startMuted
        player.isMuted = isMuted
        // `defaultRate` is the rate every `play()` resumes at — ours, the
        // lock screen's, and the one after a loop — so the chosen speed
        // survives without re-applying it at each of those sites.
        player.defaultRate = preferredRate

        timeObserver = player.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 0.25, preferredTimescale: 600), queue: .main
        ) { time in
            if !scrubbing { current = time.seconds.isFinite ? time.seconds : 0 }
            if let d = player.currentItem?.duration.seconds, d.isFinite, d > 0, d != duration {
                duration = d
                // The real length only arrives once the item loads; the
                // lock-screen scrubber is stuck on the placeholder until we
                // republish with it.
                publishNowPlaying()
            }
        }

        observeEnd()
        applyCaptionPreference(to: playerItem)
        configureRemoteCommands()

        if shouldAutoplay {
            play()
        } else {
            // Opened but held at the first frame; the play button starts it.
            isPlaying = false
            publishNowPlaying()
        }
    }

    private func teardown() {
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        timeObserver = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        for (command, token) in remoteTargets { command.removeTarget(token) }
        remoteTargets = []
        if publishedNowPlaying {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            publishedNowPlaying = false
        }
        pip = nil
        playerLayer = nil
        player.pause()
    }

    private func play() {
        isPlaying = true
        player.play()
        publishNowPlaying()
    }

    private func pause() {
        isPlaying = false
        player.pause()
        publishNowPlaying()
    }

    // MARK: - Settings › Media

    private func configureAudioSession() {
        // `.playback` is the only category that both survives the ringer
        // switch and works with the `audio` background mode in Info.plist —
        // it's what makes "Background audio" possible at all. When that
        // setting is off we still use it, because the pause-on-background
        // below is what enforces the preference; downgrading the category
        // would only mean the video also goes silent under a locked screen.
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .moviePlayback)
        try? session.setActive(true)
    }

    /// Lock screen / Control Center / Dynamic Island. With the setting off we
    /// publish nothing, which is what gives the switch meaning: the system UI
    /// never learns this video exists.
    private func publishNowPlaying() {
        guard MediaPrefs.lockScreenControls else {
            // Turned off mid-playback: take down our own entry and only ours.
            if publishedNowPlaying {
                MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
                publishedNowPlaying = false
            }
            return
        }
        let name = item.url.deletingPathExtension().lastPathComponent
        let elapsed = player.currentTime().seconds
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: name.isEmpty ? "Video" : name,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? Double(preferredRate) : 0.0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: elapsed.isFinite ? elapsed : 0,
            MPNowPlayingInfoPropertyIsLiveStream: false,
        ]
        if duration.isFinite, duration > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = duration
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        publishedNowPlaying = true
    }

    /// Play/pause/scrub from outside the app. Registered per presentation and
    /// removed in `teardown`, because `MPRemoteCommandCenter` is process-wide
    /// and profile music has permanent handlers on the very same commands.
    private func configureRemoteCommands() {
        guard MediaPrefs.lockScreenControls else { return }
        // Long-documented as the difference between "now-playing info is
        // correct" and the controls actually appearing, on some OS versions.
        UIApplication.shared.beginReceivingRemoteControlEvents()

        let center = MPRemoteCommandCenter.shared()
        remoteTargets.append((center.playCommand, center.playCommand.addTarget { _ in
            play()
            return .success
        }))
        remoteTargets.append((center.pauseCommand, center.pauseCommand.addTarget { _ in
            pause()
            return .success
        }))
        remoteTargets.append((center.togglePlayPauseCommand, center.togglePlayPauseCommand.addTarget { _ in
            isPlaying ? pause() : play()
            return .success
        }))
        remoteTargets.append((center.changePlaybackPositionCommand, center.changePlaybackPositionCommand.addTarget { event in
            guard let seek = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            player.seek(to: CMTime(seconds: seek.positionTime, preferredTimescale: 600))
            current = seek.positionTime
            publishNowPlaying()
            return .success
        }))
    }

    /// PiP for an `AVPlayerLayer` only exists if we build the controller for
    /// it — AVKit does that for you only inside `AVPlayerViewController`,
    /// which this screen deliberately doesn't use. So "no controller" is
    /// exactly what the setting being off should mean.
    private func configurePiP(for layer: AVPlayerLayer) {
        guard MediaPrefs.pictureInPicture, AVPictureInPictureController.isPictureInPictureSupported() else {
            pip = nil
            return
        }
        let controller = AVPictureInPictureController(
            contentSource: AVPictureInPictureController.ContentSource(playerLayer: layer)
        )
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        pip = controller
    }

    /// Subtitles when the user asked for them always, rather than only when
    /// the system accessibility setting is on — which is the automatic path's
    /// rule, and precisely the rule this switch overrides.
    private func applyCaptionPreference(to playerItem: AVPlayerItem) {
        guard MediaPrefs.alwaysShowCaptions else { return }
        player.appliesMediaSelectionCriteriaAutomatically = false
        Task {
            guard let group = try? await playerItem.asset.loadMediaSelectionGroup(for: .legible) else { return }
            let playable = AVMediaSelectionGroup.playableMediaSelectionOptions(from: group.options)
            let preferred = AVMediaSelectionGroup.mediaSelectionOptions(from: playable, with: Locale.current)
            // Best match for the user's language, else whatever the file has —
            // a subtitle in the wrong language still beats none when the
            // setting says "always".
            if let option = preferred.first ?? playable.first {
                playerItem.select(option, in: group)
            }
        }
    }

    private func observeEnd() {
        endObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification,
            object: player.currentItem, queue: .main
        ) { _ in
            Task { @MainActor in handlePlaybackEnd() }
        }
    }

    private func handlePlaybackEnd() {
        let length = player.currentItem?.duration.seconds ?? 0
        // "Loop short videos" is about clips, not films: a 40-minute recording
        // silently restarting itself would read as a bug, not a feature.
        if MediaPrefs.loopShortVideos, length.isFinite, length > 0,
           length <= MediaPrefs.shortVideoSeconds {
            player.seek(to: .zero)
            play()
        } else {
            isPlaying = false
            publishNowPlaying()
        }
    }

    private func enterBackground() {
        // Automatic PiP flips `isPictureInPictureActive` a beat *after* the app
        // backgrounds, so deciding in this runloop would either pause a video
        // that is about to reappear in the PiP window, or yank the layer's
        // player out from under it. One deferred look settles both cases.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
            // PiP means the video is still on screen — neither rule applies.
            guard pip?.isPictureInPictureActive != true else { return }
            if MediaPrefs.backgroundAudio {
                // An attached `AVPlayerLayer` stalls the whole item the moment
                // the app suspends, audio included; letting go of the player is
                // the documented way to keep the sound running.
                // `willEnterForeground` hands it back.
                layerAttached = false
                playerLayer?.player = nil
            } else if isPlaying {
                pause()
            }
        }
    }

    private func timeString(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "0:00" }
        let s = Int(seconds)
        return String(format: "%d:%02d", s / 60, s % 60)
    }
}

/// AVPlayer rendered via AVPlayerLayer — no native controls, so our SwiftUI
/// chrome owns every tap (the chevron actually dismisses).
struct PlayerLayerView: UIViewRepresentable {
    let player: AVPlayer
    /// False while the app is backgrounded and audio should keep running — an
    /// attached layer stalls the item on suspend. Without this the next redraw
    /// (the periodic time observer causes one every 0.25 s) would silently
    /// re-attach and kill the sound.
    var attached: Bool = true
    /// Hands the caller the actual layer once it exists — Picture-in-Picture
    /// needs to talk to it directly, and there is no other way to reach a
    /// layer SwiftUI owns.
    var onLayerReady: ((AVPlayerLayer) -> Void)? = nil

    func makeUIView(context: Context) -> PlayerUIView {
        let v = PlayerUIView()
        v.playerLayer.player = player
        if let onLayerReady {
            // Deferred: `makeUIView` runs inside a view update and the caller
            // stores the layer in @State.
            DispatchQueue.main.async { onLayerReady(v.playerLayer) }
        }
        return v
    }

    func updateUIView(_ uiView: PlayerUIView, context: Context) {
        uiView.playerLayer.player = attached ? player : nil
    }

    final class PlayerUIView: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
        override init(frame: CGRect) {
            super.init(frame: frame)
            playerLayer.videoGravity = .resizeAspect
        }
        required init?(coder: NSCoder) { fatalError("init(coder:) not used") }
    }
}

// MARK: - Save to Photos

/// Downloads a remote video to a temp file and writes it to the user's photo
/// library. Requires `NSPhotoLibraryAddUsageDescription` in Info.plist.
enum VideoSaver {
    static func save(from url: URL) {
        Task.detached {
            guard let (data, _) = try? await URLSession.shared.data(from: url) else {
                await MainActor.run { Haptics.error() }
                return
            }
            let tmp = FileManager.default.temporaryDirectory
                .appendingPathComponent(UUID().uuidString + ".mp4")
            do { try data.write(to: tmp) } catch {
                await MainActor.run { Haptics.error() }
                return
            }
            await MainActor.run {
                if UIVideoAtPathIsCompatibleWithSavedPhotosAlbum(tmp.path) {
                    UISaveVideoAtPathToSavedPhotosAlbum(tmp.path, nil, nil, nil)
                    Haptics.success()
                } else {
                    Haptics.error()
                }
            }
        }
    }
}

// MARK: - Staged preview before sending

struct VideoPreviewSheet: View {
    let staged: StagedVideo
    @Binding var caption: String
    let onSend: () -> Void
    let onCancel: () -> Void

    var body: some View {
        NavigationStack {
            VStack {
                ZStack {
                    Image(uiImage: staged.thumbnail)
                        .resizable()
                        .scaledToFit()
                        .frame(maxHeight: .infinity)
                        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .padding()
                    Image(systemName: "play.fill")
                        .font(.system(size: 26, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 64, height: 64)
                        .background(.ultraThinMaterial, in: Circle())
                }

                HStack(alignment: .bottom, spacing: 8) {
                    TextField("Add a caption", text: $caption, axis: .vertical)
                        .lineLimit(1...4)
                        .padding(.vertical, 10).padding(.horizontal, 14)
                        .background(
                            RoundedRectangle(cornerRadius: 22, style: .continuous)
                                .fill(Color(uiColor: .secondarySystemBackground))
                        )

                    Button { onSend() } label: {
                        Image(systemName: "arrow.up")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .background(Circle().fill(Color.blue))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Send video")
                }
                .padding(.horizontal, 12).padding(.bottom, 16).padding(.top, 8)
                .background(.bar)
            }
            .navigationTitle("Send Video")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Cancel", action: onCancel)
                }
            }
        }
    }
}

// MARK: - Upload compression

/// Re-encodes a picked video to a smaller preset before upload.
///
/// Used by Mobile data → "Compress videos": the camera's original file is
/// often tens of megabytes, which is exactly what that switch exists to
/// avoid pushing over cellular. Returns nil when the export fails, and the
/// caller then sends the original rather than nothing.
enum VideoCompressor {
    static func compress(_ url: URL) async -> URL? {
        let asset = AVURLAsset(url: url)
        guard let session = AVAssetExportSession(
            asset: asset, presetName: AVAssetExportPreset960x540
        ) else { return nil }
        let out = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathExtension("mp4")
        session.outputURL = out
        session.outputFileType = .mp4
        session.shouldOptimizeForNetworkUse = true
        await session.export()
        guard session.status == .completed else { return nil }
        return out
    }
}
