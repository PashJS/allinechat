//
//  AccountSwitcherView.swift
//  AllineChat
//
//  Port of Android's AccountSwitcher.kt. Up to MultiAccountStore.maxAccounts
//  signed-in identities; tapping one swaps the active session without a
//  re-login, "Add account" drops to the login screen while KEEPING the
//  current roster (AuthStorage.clearActiveOnly), and each row can be forgotten
//  independently of whether it's the active one.
//

import SwiftUI

struct AccountSwitcherView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var accounts: [SavedAccount] = []
    @State private var confirmForget: SavedAccount?

    private var activeUsername: String? { appState.currentUser?.username }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(accounts) { account in
                        row(account)
                    }
                } footer: {
                    Text("Up to \(MultiAccountStore.maxAccounts) accounts can stay signed in on this device. Switching doesn't sign anyone out.")
                }

                if accounts.count < MultiAccountStore.maxAccounts {
                    Section {
                        Button {
                            addAccount()
                        } label: {
                            Label("Add Account", systemImage: "plus.circle.fill")
                        }
                    }
                }
            }
            .navigationTitle("Switch Account")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
            }
            .onAppear { accounts = MultiAccountStore.accounts() }
            .confirmationDialog(
                "Remove this account from the device?",
                isPresented: Binding(get: { confirmForget != nil }, set: { if !$0 { confirmForget = nil } }),
                titleVisibility: .visible
            ) {
                if let account = confirmForget {
                    Button("Remove @\(account.user.username)", role: .destructive) {
                        forget(account)
                    }
                }
                Button("Cancel", role: .cancel) {}
            }
        }
    }

    private func row(_ account: SavedAccount) -> some View {
        let isActive = account.user.username.caseInsensitiveCompare(activeUsername ?? "") == .orderedSame
        return HStack(spacing: 12) {
            AvatarView(name: account.user.username, avatarURL: account.user.avatar, size: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text("@\(account.user.username)")
                    .font(.system(.body, design: .rounded, weight: .semibold))
                if isActive {
                    Text("Active")
                        .font(.caption)
                        .foregroundStyle(Color.accentColor)
                }
            }
            Spacer()
            if isActive {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(Color.accentColor)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture { if !isActive { switchTo(account) } }
        .swipeActions(edge: .trailing) {
            Button(role: .destructive) { confirmForget = account } label: {
                Label("Remove", systemImage: "trash")
            }
        }
    }

    private func switchTo(_ account: SavedAccount) {
        Haptics.light()
        // Drop the previous account's socket before the token changes, or it
        // keeps delivering the old identity's events into the new session.
        SocketClient.shared.disconnect()
        AuthStorage.switchTo(account)
        appState.session = .signedIn(account.user, token: account.token)
        dismiss()
    }

    private func addAccount() {
        // Signs out of the ACTIVE session only — the roster (including this
        // one) stays, so the login screen is adding a NEW identity, not
        // replacing this account.
        SocketClient.shared.disconnect()
        AuthStorage.clearActiveOnly()
        appState.session = .signedOut
    }

    private func forget(_ account: SavedAccount) {
        MultiAccountStore.forget(username: account.user.username)
        accounts = MultiAccountStore.accounts()
        if account.user.username.caseInsensitiveCompare(activeUsername ?? "") == .orderedSame {
            AuthStorage.clear()
            appState.session = .signedOut
            dismiss()
        }
    }
}
