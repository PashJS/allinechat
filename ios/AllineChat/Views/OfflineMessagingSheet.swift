//
//  OfflineMessagingSheet.swift
//  AllineChat
//
//  The offline conversation, opened from the chat composer's + menu.
//
//  Kept deliberately separate from the online thread: these messages never
//  touch the server, are not end-to-end encrypted with the recipient's
//  Alline keys, and are not stored anywhere after the app closes. Mixing
//  them silently into the normal transcript would imply guarantees they
//  don't have, so they live in their own room with that stated plainly.
//

import SwiftUI

struct OfflineMessagingSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var mesh = OfflineMesh.shared
    @State private var draft = ""

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                statusBar
                Divider()
                transcript
                composer
            }
            .navigationTitle("Offline Messages")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { toolbarContent }
        }
        .presentationDetents([.large])
        .presentationCornerRadius(28)
        .task { mesh.start(as: appState.currentUser?.username) }
        .alert("Not sent", isPresented: .init(
            get: { mesh.lastError != nil },
            set: { if !$0 { mesh.lastError = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(mesh.lastError ?? "")
        }
    }

    @ToolbarContentBuilder
    private var toolbarContent: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("Close", systemImage: "xmark") { dismiss() }
        }
        ToolbarItem(placement: .topBarTrailing) {
            Button("Clear", systemImage: "trash") { mesh.clear() }
                .disabled(mesh.messages.isEmpty)
        }
    }

    // MARK: - Status

    private var statusBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Image(systemName: mesh.connectedCount > 0 ? "antenna.radiowaves.left.and.right" : "antenna.radiowaves.left.and.right.slash")
                    .foregroundStyle(mesh.connectedCount > 0 ? Color.green : .secondary)
                Text(mesh.connectedCount > 0
                     ? "^[\(mesh.connectedCount) device](inflect: true) connected"
                     : "Looking for nearby devices…")
                    .font(.subheadline.weight(.semibold))
                Spacer()
                if mesh.connectedCount == 0 { ProgressView().controlSize(.small) }
            }

            if mesh.peers.isEmpty {
                Text("Open Alline on the other phone and keep it close. No internet or mobile data is used.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(mesh.peers) { peer in
                    HStack(spacing: 8) {
                        Circle()
                            .fill(peer.connected ? Color.green : Color.secondary.opacity(0.4))
                            .frame(width: 7, height: 7)
                        Text(peer.name).font(.footnote)
                        Text(peer.routeLabel)
                            .font(.caption2.weight(.semibold))
                            .padding(.horizontal, 6).padding(.vertical, 2)
                            .background(Capsule().fill(Color.secondary.opacity(0.15)))
                        // The Bluetooth route is the one an Android phone can
                        // also speak, so it's worth calling out.
                        if peer.crossPlatform {
                            Text("works with Android")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                    }
                }
            }

            Label(
                "Not end-to-end encrypted with this contact's Alline keys, and not saved after you close the app.",
                systemImage: "exclamationmark.triangle.fill"
            )
            .font(.caption2)
            .foregroundStyle(.orange)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    // MARK: - Transcript

    private var transcript: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 6) {
                    if mesh.messages.isEmpty {
                        ContentUnavailableView(
                            "No offline messages yet",
                            systemImage: "wifi.slash",
                            description: Text("Anything sent here travels straight between the phones.")
                        )
                        .padding(.top, 40)
                    }
                    ForEach(mesh.messages) { msg in
                        offlineRow(msg)
                            .id(msg.id)
                    }
                    Color.clear.frame(height: 4).id("offline-bottom")
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
            }
            .onChange(of: mesh.messages.count) {
                withAnimation(.smooth(duration: 0.25)) {
                    proxy.scrollTo("offline-bottom", anchor: .bottom)
                }
            }
        }
    }

    private func offlineRow(_ msg: OfflineMessage) -> some View {
        let mine = msg.sender == (appState.currentUser?.username ?? "")
            || msg.sender == UIDevice.current.name
        return HStack {
            if mine { Spacer(minLength: 48) }
            VStack(alignment: .leading, spacing: 2) {
                if !mine {
                    Text(msg.sender)
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(.secondary)
                }
                Text(msg.text)
                    .font(.system(size: 16, design: .rounded))
            }
            .padding(.vertical, 9)
            .padding(.horizontal, 13)
            .background(
                ChatBubbleBackground(
                    isMine: mine,
                    showTail: true,
                    fill: mine ? AnyShapeStyle(Color.blue) : AnyShapeStyle(Color(uiColor: .secondarySystemBackground))
                )
            )
            .foregroundStyle(mine ? .white : .primary)
            if !mine { Spacer(minLength: 48) }
        }
    }

    // MARK: - Composer

    private var composer: some View {
        HStack(alignment: .bottom, spacing: 10) {
            TextField("Message nearby", text: $draft, axis: .vertical)
                .lineLimit(1...5)
                .textFieldStyle(.plain)
                .padding(.vertical, 10)
                .padding(.horizontal, 14)
                .background(Capsule().fill(Color(uiColor: .secondarySystemBackground)))

            Button {
                if mesh.send(draft) { draft = "" }
            } label: {
                Image(systemName: "arrow.up")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 34, height: 34)
                    .background(Circle().fill(draft.trimmingCharacters(in: .whitespaces).isEmpty
                                              ? Color.gray : Color.blue))
            }
            .buttonStyle(.plain)
            .disabled(draft.trimmingCharacters(in: .whitespaces).isEmpty)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(.bar)
    }
}
