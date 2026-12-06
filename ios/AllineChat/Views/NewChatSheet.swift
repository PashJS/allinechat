//
//  NewChatSheet.swift
//  AllineChat
//
//  Search the Alline user directory and pick someone to start a
//  conversation with. Presented as a sheet from the Chats tab.
//
//  Uses the same `/search?username=` endpoint as the Android app.
//  Falls back to `/users` (the full directory) when the search box is
//  empty so the user always sees something.
//

import SwiftUI

struct NewChatSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    let onPicked: (User) -> Void

    @State private var query: String = ""
    @State private var results: [User] = []
    @State private var directory: [User] = []
    @State private var isSearching = false
    @State private var errorMessage: String?
    @State private var searchTask: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            List {
                if let errorMessage {
                    Section { Text(errorMessage).foregroundStyle(.secondary) }
                }

                if isSearching {
                    HStack {
                        ProgressView()
                        Text("Searching…").foregroundStyle(.secondary)
                    }
                }

                Section(headerText) {
                    ForEach(visibleUsers) { user in
                        Button {
                            onPicked(user)
                            dismiss()
                        } label: {
                            HStack(spacing: 12) {
                                AvatarView(name: user.username, size: 44)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("@\(user.username)")
                                        .font(.system(.body, design: .rounded, weight: .semibold))
                                    if let email = user.email, !email.isEmpty {
                                        Text(email)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption)
                                    .foregroundStyle(.tertiary)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("New Chat")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "Search by @username")
            .onChange(of: query) { runSearch() }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Cancel") { dismiss() }
                }
            }
            .task { await loadDirectory() }
        }
    }

    // MARK: - Data

    private var visibleUsers: [User] {
        if query.trimmingCharacters(in: .whitespaces).isEmpty {
            return directory
        }
        return results
    }

    private var headerText: String {
        query.trimmingCharacters(in: .whitespaces).isEmpty ? "Suggestions" : "Results"
    }

    private func loadDirectory() async {
        guard let token = appState.authToken else { return }
        let me = appState.currentUser?.id ?? ""
        let users = await NetworkAPI.shared.getUsers(token: token)
        directory = users.filter { $0.id != me }
    }

    private func runSearch() {
        let trimmed = query.trimmingCharacters(in: .whitespaces)
        searchTask?.cancel()

        guard !trimmed.isEmpty else {
            results = []
            errorMessage = nil
            isSearching = false
            return
        }

        searchTask = Task {
            try? await Task.sleep(for: .milliseconds(250)) // debounce
            if Task.isCancelled { return }
            guard let token = appState.authToken else { return }
            await MainActor.run {
                isSearching = true
                errorMessage = nil
            }
            let response = await NetworkAPI.shared.searchUser(username: trimmed, token: token)
            await MainActor.run {
                isSearching = false
                if let user = response.user {
                    results = [user]
                } else {
                    results = []
                    errorMessage = response.error
                }
            }
        }
    }
}
