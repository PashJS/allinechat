//
//  SecretChat.swift
//  AllineChat
//
//  Port of Android's SecretChat.kt. A secret chat is its OWN conversation
//  alongside the ordinary one, not a mode switch — it has to be requested and
//  granted (server/src/index.ts /chats/secret/*), and it enforces a 24h
//  message TTL server-side.
//
//  The peer set here is a cache synced from /chats' `secret` field, the same
//  design Android uses: several call sites need the answer synchronously (the
//  encryption choke point, screenshot block), so it can't wait on a socket
//  round-trip every time.
//

import SwiftUI

@MainActor
@Observable
final class SecretChatStore {
    static let shared = SecretChatStore()

    /// Lowercased peer usernames with an active secret chat.
    private(set) var peers: Set<String> = []

    private static let key = "alline_secret_peers"

    private init() {
        if let saved = UserDefaults.standard.array(forKey: Self.key) as? [String] {
            peers = Set(saved)
        }
    }

    func isSecret(_ peer: String?) -> Bool {
        guard let peer, !peer.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
        return peers.contains(peer.trimmingCharacters(in: .whitespaces).lowercased())
    }

    /// Reconciles the cache with a freshly-fetched chat list's `secret` flags.
    func sync(_ secretPeers: [String]) {
        let next = Set(secretPeers.map { $0.trimmingCharacters(in: .whitespaces).lowercased() })
        guard next != peers else { return }
        peers = next
        UserDefaults.standard.set(Array(next), forKey: Self.key)
    }

    private func set(_ peer: String, secret: Bool) {
        let p = peer.trimmingCharacters(in: .whitespaces).lowercased()
        var next = peers
        if secret { next.insert(p) } else { next.remove(p) }
        guard next != peers else { return }
        peers = next
        UserDefaults.standard.set(Array(next), forKey: Self.key)
    }

    // MARK: actions

    func request(peer: String, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        return await NetworkAPI.shared.requestSecretChat(peer: peer, token: token)
    }

    func approve(peer: String, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        let ok = await NetworkAPI.shared.approveSecretChat(peer: peer, token: token)
        if ok { set(peer, secret: true) }
        return ok
    }

    func decline(peer: String, appState: AppState) async {
        guard let token = appState.authToken else { return }
        _ = await NetworkAPI.shared.declineSecretChat(peer: peer, token: token)
    }

    func end(peer: String, appState: AppState) async -> Bool {
        guard let token = appState.authToken else { return false }
        let ok = await NetworkAPI.shared.endSecretChat(peer: peer, token: token)
        if ok { set(peer, secret: false) }
        return ok
    }

    func clear() { peers = [] }
}

// MARK: - "Start a secret chat?" confirmation

struct SecretChatRequestDialog: View {
    let contactName: String
    let onRequest: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        ZStack {
            Color.black.opacity(0.45).ignoresSafeArea().onTapGesture { onDismiss() }
            VStack(spacing: 0) {
                Circle()
                    .fill(Color.accentColor.opacity(0.13))
                    .frame(width: 56, height: 56)
                    .overlay {
                        Image(systemName: "lock.fill")
                            .font(.system(size: 22, weight: .semibold))
                            .foregroundStyle(Color.accentColor)
                    }
                Spacer().frame(height: 14)
                Text("Start a secret chat?")
                    .font(.system(size: 20, weight: .bold, design: .rounded))
                Spacer().frame(height: 10)
                Text("You and \(contactName) will start a secret chat after they approve your request.")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Spacer().frame(height: 20)
                Button(action: onRequest) {
                    Text("Request")
                        .font(.system(size: 17, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 50)
                        .background(Capsule().fill(Color.accentColor))
                }
                .buttonStyle(.plain)
                Spacer().frame(height: 10)
                Button(action: onDismiss) {
                    Text("Cancel")
                        .font(.system(size: 17, weight: .bold, design: .rounded))
                        .foregroundStyle(Color.accentColor)
                        .frame(maxWidth: .infinity)
                        .frame(height: 50)
                        .background(Capsule().fill(Color(uiColor: .secondarySystemGroupedBackground)))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 24)
            .background(RoundedRectangle(cornerRadius: 34, style: .continuous).fill(Color(uiColor: .systemGroupedBackground)))
            .padding(.horizontal, 24)
        }
    }
}

// MARK: - Incoming/outgoing request pill

/// Pinned under the chat header. `waiting` flips it to the sender's side of
/// the same request — same capsule, no buttons.
struct SecretRequestPill: View {
    let contactName: String
    let waiting: Bool
    let onApprove: () -> Void
    let onDecline: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "lock.fill")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Color.accentColor)
            Text(waiting
                 ? "Secret chat requested. Waiting for \(contactName)."
                 : "\(contactName) sent you a secret chat request.")
                .font(.system(size: 13, weight: .semibold, design: .rounded))
                .lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
            if !waiting {
                Button(action: onApprove) {
                    Text("Approve")
                        .font(.system(size: 12.5, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 13).padding(.vertical, 8)
                        .background(Capsule().fill(Color.accentColor))
                }
                .buttonStyle(.plain)
                Button(action: onDecline) {
                    Text("Decline")
                        .font(.system(size: 12.5, weight: .bold, design: .rounded))
                        .padding(.horizontal, 13).padding(.vertical, 8)
                        .background(Capsule().fill(Color.primary.opacity(0.10)))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, 8)
        .padding(.vertical, 8)
        .glassEffect(.regular, in: Capsule())
        .padding(.horizontal, 12)
        .transition(.opacity.combined(with: .scale(scale: 0.94)))
    }
}
