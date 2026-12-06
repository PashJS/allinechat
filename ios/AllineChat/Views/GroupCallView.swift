//
//  GroupCallView.swift
//  AllineChat
//
//  In-app surface for multi-party (group) calls — a grid of participant tiles
//  (self + each remote), bottom call controls, and the incoming-invite prompt.
//  Driven entirely by GroupCallManager. (1:1 calls use CallView + CallKit.)
//

import SwiftUI
import WebRTC

struct GroupCallView: View {
    @ObservedObject private var call = GroupCallManager.shared

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if call.isRinging {
                incomingPrompt
            } else {
                inCall
            }
        }
        .statusBarHidden(true)
    }

    // MARK: - In call

    private var inCall: some View {
        VStack(spacing: 10) {
            header
            ScrollView {
                LazyVGrid(columns: columns, spacing: 8) {
                    selfTile
                    ForEach(call.participants) { p in participantTile(p) }
                }
                .padding(.horizontal, 10)
                .padding(.top, 4)
            }
            controls
        }
        .padding(.top, 14)
        .padding(.bottom, 26)
    }

    private var columns: [GridItem] {
        let n = call.participants.count + 1
        let cols = n <= 1 ? 1 : (n <= 4 ? 2 : 3)
        return Array(repeating: GridItem(.flexible(), spacing: 8), count: cols)
    }

    private var header: some View {
        VStack(spacing: 2) {
            Text(call.groupName.isEmpty ? "Group call" : call.groupName)
                .font(.system(size: 17, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
            Text("\(call.participants.count + 1) in call")
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.white.opacity(0.6))
        }
    }

    private var selfTile: some View {
        tile {
            if call.isVideo, call.cameraEnabled, let local = call.localPreviewTrack {
                RTCVideoViewUI(
                    track: local,
                    // Calls & Video → Mirror front camera. Was mirrored
                    // unconditionally, ignoring the setting.
                    mirror: call.usingFrontCamera && CallPrefs.mirrorFrontCamera
                )
            } else {
                avatarFill(name: call.currentUsername ?? "You")
            }
        } label: {
            label("You", muted: !call.micEnabled, ringing: false)
        }
    }

    private func participantTile(_ p: GroupCallManager.Participant) -> some View {
        tile {
            if call.isVideo, p.cameraOn, let track = call.remoteTracks[p.id] {
                RTCVideoViewUI(track: track)
            } else {
                avatarFill(name: p.name)
            }
        } label: {
            label(p.name, muted: false, ringing: p.ringing)
        }
    }

    // MARK: - Tile chrome

    private func tile<Content: View, Label: View>(@ViewBuilder _ content: () -> Content,
                                                   @ViewBuilder label: () -> Label) -> some View {
        ZStack(alignment: .bottomLeading) {
            content()
            label()
        }
        .frame(height: 180)
        .frame(maxWidth: .infinity)
        .background(Color(white: 0.12))
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(.white.opacity(0.08)))
    }

    private func avatarFill(name: String) -> some View {
        ZStack {
            LinearGradient(colors: [Color(white: 0.2), Color(white: 0.08)], startPoint: .top, endPoint: .bottom)
            AvatarView(name: name, size: 64)
        }
    }

    private func label(_ text: String, muted: Bool, ringing: Bool) -> some View {
        HStack(spacing: 5) {
            if muted { Image(systemName: "mic.slash.fill").font(.system(size: 10, weight: .bold)) }
            Text(ringing ? "\(text) · Ringing…" : text)
                .font(.system(size: 12, weight: .semibold))
                .lineLimit(1)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 8).padding(.vertical, 4)
        .background(.black.opacity(0.45), in: Capsule())
        .padding(8)
        .opacity(ringing ? 0.85 : 1)
    }

    // MARK: - Controls

    private var controls: some View {
        HStack(spacing: 18) {
            ctrl(call.micEnabled ? "mic.fill" : "mic.slash.fill", on: call.micEnabled) { call.toggleMic() }
            if call.isVideo {
                ctrl(call.cameraEnabled ? "video.fill" : "video.slash.fill", on: call.cameraEnabled) { call.toggleCamera() }
                ctrl("arrow.triangle.2.circlepath.camera.fill", on: true) { call.switchCamera() }
            }
            ctrl(call.speakerOn ? "speaker.wave.2.fill" : "speaker.fill", on: call.speakerOn) { call.toggleSpeaker() }
            Button { call.hangUp() } label: {
                Image(systemName: "phone.down.fill")
                    .font(.system(size: 24, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 62, height: 62)
                    .background(Circle().fill(.red))
            }
            .buttonStyle(.plain)
        }
    }

    private func ctrl(_ system: String, on: Bool, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: system)
                .font(.system(size: 21, weight: .semibold))
                .foregroundStyle(on ? .white : .black)
                .frame(width: 54, height: 54)
                .background(Circle().fill(on ? Color.white.opacity(0.18) : Color.white))
        }
        .buttonStyle(.plain)
    }

    // MARK: - Incoming prompt

    private var incomingPrompt: some View {
        VStack(spacing: 22) {
            Spacer()
            Image(systemName: "person.3.fill")
                .font(.system(size: 44))
                .foregroundStyle(.white)
            VStack(spacing: 6) {
                Text("Group call")
                    .font(.system(size: 24, weight: .bold, design: .rounded))
                    .foregroundStyle(.white)
                Text("Incoming \(call.isVideo ? "video" : "voice") call")
                    .font(.system(size: 15))
                    .foregroundStyle(.white.opacity(0.7))
            }
            Spacer()
            HStack(spacing: 60) {
                VStack(spacing: 8) {
                    Button { call.declineIncoming() } label: {
                        Image(systemName: "phone.down.fill")
                            .font(.system(size: 26, weight: .bold)).foregroundStyle(.white)
                            .frame(width: 70, height: 70).background(Circle().fill(.red))
                    }.buttonStyle(.plain)
                    Text("Decline").font(.caption).foregroundStyle(.white.opacity(0.8))
                }
                VStack(spacing: 8) {
                    Button { call.acceptIncoming() } label: {
                        Image(systemName: call.isVideo ? "video.fill" : "phone.fill")
                            .font(.system(size: 26, weight: .bold)).foregroundStyle(.white)
                            .frame(width: 70, height: 70).background(Circle().fill(.green))
                    }.buttonStyle(.plain)
                    Text("Accept").font(.caption).foregroundStyle(.white.opacity(0.8))
                }
            }
            .padding(.bottom, 50)
        }
    }
}
