//
//  CallView.swift
//  AllineChat
//
//  In-call UI shown once a call goes active (and while ringing out).
//  Remote video fills the screen, the local camera is a draggable-free
//  PiP tile, and the bottom holds the controls — mute, camera on/off,
//  flip, speaker, end. Audio calls show the peer's avatar instead of
//  video. The native CallKit UI handles the incoming/outgoing ring; this
//  is the app-side in-call surface (CallKit doesn't render WebRTC video).
//

import SwiftUI
import WebRTC

struct CallView: View {
    @ObservedObject private var call = CallManager.shared

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            if call.isVideo {
                videoStage
            } else {
                audioStage
            }

            VStack {
                topBar
                Spacer()
                controls
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
            .padding(.bottom, 36)
        }
        .statusBarHidden(call.isVideo)
    }

    // MARK: - Video

    private var videoStage: some View {
        ZStack(alignment: .topTrailing) {
            // Remote — full screen. Falls back to the avatar when the peer
            // has no video track yet or turned their camera off.
            Group {
                if let track = call.remoteVideoTrack, call.remoteCameraOn {
                    RTCVideoViewUI(track: track)
                } else {
                    remoteAvatarBackdrop
                }
            }
            .ignoresSafeArea()

            // Local PiP — mirror it for the front camera so it reads like a
            // selfie view (matches Android's local mirror=true), unless the
            // user turned that off. Only the preview is flipped; what we send
            // to the peer stays un-mirrored either way.
            if call.cameraEnabled, let local = call.localVideoTrack {
                RTCVideoViewUI(track: local, mirror: call.mirrorLocalPreview)
                    .frame(width: 104, height: 152)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(.white.opacity(0.25)))
                    .shadow(radius: 8, y: 4)
                    .padding(.top, 60)
                    .padding(.trailing, 16)
            }
        }
    }

    private var remoteAvatarBackdrop: some View {
        ZStack {
            LinearGradient(colors: [Color(white: 0.18), Color(white: 0.08)],
                           startPoint: .top, endPoint: .bottom)
            AvatarView(name: call.peer, size: 120)
        }
    }

    // MARK: - Audio

    private var audioStage: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.10, green: 0.12, blue: 0.20), .black],
                           startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()
            VStack(spacing: 18) {
                AvatarView(name: call.peer, size: 132)
                    .shadow(color: .blue.opacity(0.3), radius: 20, y: 8)
                Text(call.peer)
                    .font(.system(.title, design: .rounded, weight: .bold))
                    .foregroundStyle(.white)
                Text(statusText)
                    .font(.system(.subheadline, design: .rounded))
                    .foregroundStyle(.white.opacity(0.7))
            }
            .padding(.bottom, 80)
        }
    }

    // MARK: - Chrome

    private var topBar: some View {
        VStack(spacing: 2) {
            if call.isVideo {
                Text(call.peer)
                    .font(.system(.headline, design: .rounded, weight: .semibold))
                    .foregroundStyle(.white)
                    .shadow(radius: 3)
                Text(statusText)
                    .font(.system(.caption, design: .rounded))
                    .foregroundStyle(.white.opacity(0.8))
                    .shadow(radius: 3)
            }
        }
    }

    private var statusText: String {
        switch call.phase {
        case .outgoing: return "Calling…"
        case .active: return call.connected ? "Connected" : "Connecting…"
        default: return ""
        }
    }

    private var controls: some View {
        HStack(spacing: 22) {
            CallControlButton(system: call.micEnabled ? "mic.fill" : "mic.slash.fill",
                              active: !call.micEnabled) { call.toggleMic() }

            if call.isVideo {
                CallControlButton(system: call.cameraEnabled ? "video.fill" : "video.slash.fill",
                                  active: !call.cameraEnabled) { call.toggleCamera() }
                CallControlButton(system: "arrow.triangle.2.circlepath.camera.fill",
                                  active: false) { call.switchCamera() }
            }

            CallControlButton(system: call.speakerOn ? "speaker.wave.2.fill" : "speaker.fill",
                              active: call.speakerOn) { call.toggleSpeaker() }

            Button { call.hangUp() } label: {
                Image(systemName: "phone.down.fill")
                    .font(.system(size: 26, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 64, height: 64)
                    .background(Circle().fill(.red))
            }
            .buttonStyle(.plain)
        }
    }
}

private struct CallControlButton: View {
    let system: String
    let active: Bool   // "active" = the toggled/engaged state (filled white)
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: system)
                .font(.system(size: 22, weight: .semibold))
                .foregroundStyle(active ? .black : .white)
                .frame(width: 56, height: 56)
                .background(
                    Circle().fill(active ? Color.white : Color.white.opacity(0.18))
                )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - WebRTC video renderer bridge

/// Wraps an `RTCMTLVideoView` (Metal-backed renderer) and (re)attaches the
/// given track whenever it changes.
struct RTCVideoViewUI: UIViewRepresentable {
    let track: RTCVideoTrack?
    /// Horizontally flip the rendered frames (selfie/front-camera preview).
    var mirror: Bool = false

    func makeUIView(context: Context) -> RTCMTLVideoView {
        let view = RTCMTLVideoView()
        view.videoContentMode = .scaleAspectFill
        return view
    }

    func updateUIView(_ uiView: RTCMTLVideoView, context: Context) {
        if context.coordinator.attached !== track {
            context.coordinator.attached?.remove(uiView)
            track?.add(uiView)
            context.coordinator.attached = track
        }
        // Mirror by flipping the view's transform — RTCMTLVideoView has no
        // native mirror flag, so we flip the layer like Android flips scaleX.
        let wanted: CGAffineTransform = mirror ? CGAffineTransform(scaleX: -1, y: 1) : .identity
        if uiView.transform != wanted { uiView.transform = wanted }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator {
        var attached: RTCVideoTrack?
    }
}
