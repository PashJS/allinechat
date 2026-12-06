//
//  BannedView.swift
//  AllineChat
//
//  Full-screen block shown when an admin mutes/bans/deletes the account.
//  Presented by RootView on the `.allineBanned` notification posted by
//  SocketClient (server "banned" socket event) — mirrors the Android/Web
//  banned screens.
//

import SwiftUI

/// Moderation info pushed by the server.
struct BanInfo: Identifiable, Equatable {
    let id = UUID()
    let type: String        // ban | strict | delete
    let reason: String
    let until: String?      // ISO timestamp, or nil for permanent
    let appealable: Bool
}

extension Notification.Name {
    static let allineBanned = Notification.Name("allineBanned")
    static let allineMuted = Notification.Name("allineMuted")
}

struct BannedView: View {
    let ban: BanInfo
    var onSignOut: () -> Void

    private var title: String {
        switch ban.type {
        case "strict": return "Permanently banned"
        case "delete": return "Account scheduled for deletion"
        default: return "You've been banned"
        }
    }

    private func prettyUntil(_ s: String) -> String {
        String(s.replacingOccurrences(of: "T", with: " ").prefix(16))
    }

    private var untilText: String {
        switch ban.type {
        case "strict": return "This ban is permanent."
        case "delete": return ban.until.map { "Your account will be deleted on \(prettyUntil($0))." } ?? ""
        default: return ban.until.map { "In effect until \(prettyUntil($0))." } ?? "This ban is permanent."
        }
    }

    var body: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()
            VStack(spacing: 14) {
                ZStack {
                    Circle().fill(Color.red.opacity(0.14)).frame(width: 72, height: 72)
                    Text("⛔").font(.system(size: 34))
                }
                Text(title)
                    .font(.system(size: 22, weight: .heavy))
                    .foregroundColor(.red)
                Text(ban.reason.isEmpty
                     ? "Your access to Alline Chat has been restricted by an administrator."
                     : "Reason: \(ban.reason)")
                    .font(.subheadline)
                    .foregroundColor(.secondary)
                    .multilineTextAlignment(.center)
                if !untilText.isEmpty {
                    Text(untilText)
                        .font(.footnote)
                        .foregroundColor(.red.opacity(0.85))
                        .multilineTextAlignment(.center)
                }
                Text(ban.appealable
                     ? "You can appeal this decision by contacting support."
                     : "This decision cannot be appealed.")
                    .font(.footnote)
                    .foregroundColor(.secondary.opacity(0.8))
                    .multilineTextAlignment(.center)
                Button(action: onSignOut) {
                    Text("Sign out")
                        .font(.system(size: 15, weight: .heavy))
                        .foregroundColor(.white)
                        .padding(.horizontal, 28)
                        .padding(.vertical, 12)
                        .background(Capsule().fill(Color.red))
                }
                .padding(.top, 8)
            }
            .padding(.horizontal, 28)
        }
        .interactiveDismissDisabled(true)
    }
}
