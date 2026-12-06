//
//  GroupChatUI.swift
//  AllineChat
//
//  Group creation, in two native steps (one NavigationStack, pushed):
//   1. NewGroupSheet — pick ≥2 people from the Alline directory; the
//      checkmark in the top-right advances.
//   2. GroupDetailsView — set a name + optional photo, then Create.
//
//  On success the created GroupInfo is handed back so the Chats tab can
//  open the group thread. E2EE is handled in ChatView (wrap to the union
//  of all members' device keys) — nothing group-specific here.
//

import SwiftUI
import PhotosUI

// MARK: - Group avatar

struct GroupAvatarView: View {
    let name: String
    var avatarURL: String? = nil
    var size: CGFloat = 44

    var body: some View {
        ZStack {
            if let url = AvatarView.resolve(avatarURL) {
                CachedAsyncImage(url: url, maxPixel: size * 3) { phase in
                    if case .success(let img) = phase {
                        img.resizable().scaledToFill()
                    } else {
                        fallback
                    }
                }
            } else {
                fallback
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
    }

    private var fallback: some View {
        ZStack {
            LinearGradient(colors: [.blue, .indigo], startPoint: .topLeading, endPoint: .bottomTrailing)
            Image(systemName: "person.2.fill")
                .font(.system(size: size * 0.42, weight: .semibold))
                .foregroundStyle(.white)
        }
    }
}

// MARK: - Step 1: pick members

struct NewGroupSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    let onCreated: (GroupInfo) -> Void

    @State private var query = ""
    @State private var directory: [User] = []
    @State private var results: [User] = []
    @State private var selected: [String: User] = [:]   // username.lowercased → User
    @State private var isSearching = false
    @State private var goToDetails = false
    @State private var searchTask: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            List {
                if !selected.isEmpty {
                    Section { selectedRow }
                }
                Section(query.trimmed.isEmpty ? "Suggestions" : "Results") {
                    if isSearching {
                        HStack { ProgressView(); Text("Searching…").foregroundStyle(.secondary) }
                    }
                    ForEach(visibleUsers) { user in
                        Button { toggle(user) } label: { memberRow(user) }
                            .buttonStyle(.plain)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle("New Group")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "Search by @username")
            .onChange(of: query) { runSearch() }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { goToDetails = true } label: {
                        Image(systemName: "checkmark")
                            .fontWeight(.semibold)
                    }
                    .disabled(selected.count < 2)
                }
            }
            .navigationDestination(isPresented: $goToDetails) {
                GroupDetailsView(members: Array(selected.values), onCreated: onCreated)
            }
            .task { await loadDirectory() }
        }
    }

    private var selectedRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 14) {
                ForEach(Array(selected.values)) { u in
                    VStack(spacing: 4) {
                        ZStack(alignment: .topTrailing) {
                            AvatarView(name: u.username, size: 52)
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.white, .gray)
                                .background(Circle().fill(.white).padding(2))
                        }
                        Text("@\(u.username)").font(.caption2).lineLimit(1).frame(width: 56)
                    }
                    .onTapGesture { toggle(u) }
                }
            }
            .padding(.vertical, 4)
        }
    }

    private func memberRow(_ user: User) -> some View {
        let isSel = selected[user.username.lowercased()] != nil
        return HStack(spacing: 12) {
            AvatarView(name: user.username, size: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text("@\(user.username)").font(.system(.body, design: .rounded, weight: .semibold))
                if let email = user.email, !email.isEmpty {
                    Text(email).font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            Image(systemName: isSel ? "checkmark.circle.fill" : "circle")
                .font(.system(size: 22))
                .foregroundStyle(isSel ? Color.blue : Color.secondary.opacity(0.5))
        }
    }

    private var visibleUsers: [User] {
        query.trimmed.isEmpty ? directory : results
    }

    private func toggle(_ user: User) {
        let key = user.username.lowercased()
        if selected[key] != nil { selected[key] = nil } else { selected[key] = user }
        Haptics.selection()
    }

    private func loadDirectory() async {
        guard let token = appState.authToken else { return }
        let me = appState.currentUser?.id ?? ""
        directory = (await NetworkAPI.shared.getUsers(token: token)).filter { $0.id != me }
    }

    private func runSearch() {
        let trimmed = query.trimmed
        searchTask?.cancel()
        guard !trimmed.isEmpty else { results = []; isSearching = false; return }
        searchTask = Task {
            try? await Task.sleep(for: .milliseconds(250))
            if Task.isCancelled { return }
            guard let token = appState.authToken else { return }
            await MainActor.run { isSearching = true }
            let response = await NetworkAPI.shared.searchUser(username: trimmed, token: token)
            await MainActor.run {
                isSearching = false
                results = response.user.map { [$0] } ?? []
            }
        }
    }
}

// MARK: - Step 2: name + photo

struct GroupDetailsView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    let members: [User]
    let onCreated: (GroupInfo) -> Void

    @State private var name = ""
    @State private var pickerItem: PhotosPickerItem?
    @State private var avatarImage: UIImage?
    @State private var creating = false
    @State private var errorMessage: String?

    var body: some View {
        Form {
            Section {
                HStack {
                    Spacer()
                    PhotosPicker(selection: $pickerItem, matching: .images) {
                        ZStack(alignment: .bottomTrailing) {
                            Group {
                                if let avatarImage {
                                    Image(uiImage: avatarImage).resizable().scaledToFill()
                                } else {
                                    ZStack {
                                        LinearGradient(colors: [.blue, .indigo],
                                                       startPoint: .topLeading, endPoint: .bottomTrailing)
                                        Image(systemName: "person.2.fill")
                                            .font(.system(size: 40, weight: .semibold))
                                            .foregroundStyle(.white)
                                    }
                                }
                            }
                            .frame(width: 96, height: 96)
                            .clipShape(Circle())

                            Image(systemName: "camera.fill")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 30, height: 30)
                                .background(Circle().fill(Color.blue))
                                .overlay(Circle().stroke(.white, lineWidth: 2))
                        }
                    }
                    Spacer()
                }
                .padding(.vertical, 8)
                .listRowBackground(Color.clear)
            }

            Section("Group name") {
                TextField("e.g. Weekend Trip", text: $name)
                    .textInputAutocapitalization(.words)
            }

            Section("Members (\(members.count + 1))") {
                ForEach(members) { u in
                    HStack(spacing: 10) {
                        AvatarView(name: u.username, size: 32)
                        Text("@\(u.username)").font(.system(.subheadline, design: .rounded))
                    }
                }
            }

            if let errorMessage {
                Section { Text(errorMessage).foregroundStyle(.red).font(.footnote) }
            }
        }
        .navigationTitle("Group Details")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if creating {
                    ProgressView()
                } else {
                    Button("Create") { create() }
                        .fontWeight(.semibold)
                        .disabled(name.trimmed.isEmpty)
                }
            }
        }
        .onChange(of: pickerItem) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self),
                   let img = UIImage(data: data) {
                    await MainActor.run { avatarImage = img }
                }
            }
        }
    }

    private func create() {
        guard let token = appState.authToken else { return }
        creating = true
        errorMessage = nil
        Task {
            var avatarURL: String?
            if let img = avatarImage {
                avatarURL = await NetworkAPI.shared.uploadImage(img, token: token)
            }
            let usernames = members.map { $0.username }
            let created = await NetworkAPI.shared.createGroup(
                name: name.trimmed, members: usernames, avatar: avatarURL, token: token
            )
            await MainActor.run {
                guard let created else {
                    creating = false
                    errorMessage = "Couldn't create the group. Make sure everyone is on Alline."
                    return
                }
                let me = appState.currentUser?.username ?? ""
                let allMembers = created.participants.isEmpty ? (usernames + [me]) : created.participants
                onCreated(GroupInfo(
                    id: created.id, name: created.name,
                    members: allMembers, avatar: created.avatar
                ))
            }
        }
    }
}

private extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
