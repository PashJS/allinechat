//
//  VoiceMessages.swift
//  AllineChat
//
//  Real voice messages, interoperable with Android / web / Windows:
//
//    wire format   [VOICE]<url>|<durationMs>
//    audio format  16 kHz mono 16-bit WAV (what every other client sends),
//                  recorded with AVAudioRecorder straight into a .wav file
//    upload        POST /upload/file?ext=wav  →  hosted URL
//
//  Three pieces: VoiceRecorder (capture), VoicePlayer (one-at-a-time
//  playback of remote clips), VoiceMessageBubble (the in-chat player UI).
//

import SwiftUI
import AVFoundation

// MARK: - Recorder

/// Wraps AVAudioRecorder for the composer's mic button. One recording at a
/// time; produces a WAV file in the temp directory.
@MainActor
@Observable
final class VoiceRecorder {
    private(set) var isRecording = false
    private(set) var startedAt = Date()
    private var recorder: AVAudioRecorder?
    private var fileURL: URL?
    /// Hard cap, matching the other clients.
    static let maxSeconds: TimeInterval = 120

    /// Ask for mic permission (no-op if already granted) and start recording.
    /// Calls `onDenied` if the user has refused microphone access.
    func start(onDenied: @escaping () -> Void) {
        guard !isRecording else { return }
        AVAudioApplication.requestRecordPermission { granted in
            Task { @MainActor in
                guard granted else { onDenied(); return }
                self.begin()
            }
        }
    }

    private func begin() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker])
        try? session.setActive(true)

        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("voice-\(UUID().uuidString).wav")
        // 16 kHz mono 16-bit LPCM in a WAV container — the cross-platform
        // format the web client transcodes to and Windows records natively.
        let settings: [String: Any] = [
            AVFormatIDKey: Int(kAudioFormatLinearPCM),
            AVSampleRateKey: 16_000,
            AVNumberOfChannelsKey: 1,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
        ]
        guard let rec = try? AVAudioRecorder(url: url, settings: settings) else { return }
        rec.record(forDuration: Self.maxSeconds)
        recorder = rec
        fileURL = url
        startedAt = Date()
        isRecording = true
        Haptics.light()
    }

    /// Stop and return the finished clip (nil if it was too short to send).
    func finish() -> (url: URL, durationMs: Int)? {
        guard isRecording, let rec = recorder, let url = fileURL else { return nil }
        let duration = rec.currentTime
        rec.stop()
        cleanupSession()
        isRecording = false
        recorder = nil
        fileURL = nil
        let ms = Int(duration * 1000)
        guard ms >= 500 else {   // accidental tap — discard sub-half-second clips
            try? FileManager.default.removeItem(at: url)
            return nil
        }
        return (url, ms)
    }

    func cancel() {
        guard isRecording else { return }
        recorder?.stop()
        if let url = fileURL { try? FileManager.default.removeItem(at: url) }
        cleanupSession()
        recorder = nil
        fileURL = nil
        isRecording = false
    }

    private func cleanupSession() {
        try? AVAudioSession.sharedInstance().setActive(false, options: [.notifyOthersOnDeactivation])
    }
}

// MARK: - Player

/// One shared player so starting a clip stops whichever was playing.
@MainActor
@Observable
final class VoicePlayer {
    static let shared = VoicePlayer()

    private(set) var currentURL: URL?
    private(set) var isPlaying = false
    /// Seconds into the current clip (drives the progress bar).
    private(set) var elapsed: TimeInterval = 0

    private var player: AVPlayer?
    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?

    func toggle(url: URL) {
        if currentURL == url, let player {
            if isPlaying { player.pause(); isPlaying = false }
            else { activateSession(); player.play(); isPlaying = true }
            return
        }
        stop()
        activateSession()
        let p = AVPlayer(url: url)
        player = p
        currentURL = url
        elapsed = 0
        timeObserver = p.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 0.1, preferredTimescale: 600), queue: .main
        ) { [weak self] time in
            Task { @MainActor in self?.elapsed = time.seconds }
        }
        endObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification,
            object: p.currentItem, queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.stop() }
        }
        p.play()
        isPlaying = true
    }

    func stop() {
        if let timeObserver, let player { player.removeTimeObserver(timeObserver) }
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        timeObserver = nil
        endObserver = nil
        player?.pause()
        player = nil
        currentURL = nil
        isPlaying = false
        elapsed = 0
    }

    private func activateSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .spokenAudio)
        try? session.setActive(true)
    }
}

// MARK: - Bubble

/// The in-chat voice player: play/pause circle, progress track, time label.
struct VoiceMessageBubble: View {
    let url: URL
    let durationMs: Int
    let isMine: Bool

    @State private var player = VoicePlayer.shared

    private var resolved: URL { Self.resolveMediaURL(url) }
    private var isCurrent: Bool { player.currentURL == resolved }
    private var playing: Bool { isCurrent && player.isPlaying }
    private var duration: TimeInterval { max(0.001, Double(durationMs) / 1000) }
    private var progress: Double {
        guard isCurrent else { return 0 }
        return min(1, player.elapsed / duration)
    }

    private var fg: Color { isMine ? .white : .primary }
    private var accent: Color { isMine ? .white : .blue }

    var body: some View {
        HStack(spacing: 10) {
            Button {
                Haptics.light()
                player.toggle(url: resolved)
            } label: {
                Image(systemName: playing ? "pause.fill" : "play.fill")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(isMine ? Color.blue : Color.white)
                    .frame(width: 34, height: 34)
                    .background(Circle().fill(accent))
            }
            .buttonStyle(.plain)

            VStack(alignment: .leading, spacing: 5) {
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(fg.opacity(0.25)).frame(height: 4)
                        Capsule().fill(accent)
                            .frame(width: max(4, geo.size.width * progress), height: 4)
                    }
                    .frame(maxHeight: .infinity, alignment: .center)
                }
                .frame(width: 120, height: 12)

                Text(timeLabel)
                    .font(.system(size: 11, weight: .medium).monospacedDigit())
                    .foregroundStyle(fg.opacity(0.75))
            }
        }
        .padding(.vertical, 2)
    }

    private var timeLabel: String {
        let shown = isCurrent && player.elapsed > 0 ? player.elapsed : duration
        let t = Int(shown.rounded())
        return String(format: "%d:%02d", t / 60, t % 60)
    }

    /// The wire may carry a relative path ("/files/x.wav") — resolve it
    /// against the API host, matching Android's absoluteUrl.
    static func resolveMediaURL(_ url: URL) -> URL {
        if url.scheme == "http" || url.scheme == "https" { return url }
        return URL(string: "https://allinechat.com" + (url.absoluteString.hasPrefix("/") ? url.absoluteString : "/" + url.absoluteString)) ?? url
    }
}

// MARK: - Composer recording strip

/// Replaces the text-field row while a voice message is being recorded:
/// pulsing red dot + live timer + cancel, with the send arrow kept outside.
struct RecordingStrip: View {
    let startedAt: Date
    let onCancel: () -> Void

    @State private var pulse = false

    var body: some View {
        HStack(spacing: 10) {
            Circle()
                .fill(Color.red)
                .frame(width: 10, height: 10)
                .opacity(pulse ? 0.35 : 1)
                .animation(.easeInOut(duration: 0.6).repeatForever(autoreverses: true), value: pulse)
                .onAppear { pulse = true }

            TimelineView(.periodic(from: .now, by: 0.5)) { context in
                let t = Int(context.date.timeIntervalSince(startedAt))
                Text(String(format: "%d:%02d", max(0, t) / 60, max(0, t) % 60))
                    .font(.system(size: 15, weight: .semibold).monospacedDigit())
            }

            Text("Recording…")
                .font(.system(size: 13))
                .foregroundStyle(.secondary)

            Spacer()

            Button {
                onCancel()
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.system(size: 20))
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 11)
        .padding(.leading, 16)
        .padding(.trailing, 8)
    }
}

// MARK: - Attachment encoder

extension MessageAttachmentEncoder {
    /// `[VOICE]url|durationMs` — same payload every other client sends.
    static func voice(url: String, durationMs: Int) -> String {
        "[VOICE]\(url)|\(durationMs)"
    }
}
