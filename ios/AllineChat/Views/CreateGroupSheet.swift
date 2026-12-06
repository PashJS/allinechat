//
//  CreateGroupSheet.swift
//  AllineChat
//
//  Invite-based group creation (no manual member picking). A tall rounded
//  sheet: photo → name → description → Public/Private → "members join by link".
//  On Create the server returns an inviteCode; the sheet flips to a success
//  state showing the shareable invite link, then "Open Group".
//
//  Public groups are NOT end-to-end encrypted (server-stored) — surfaced in the
//  Privacy footer so the choice is explicit.
//

import SwiftUI
import PhotosUI

struct CreateGroupSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    let onCreated: (GroupInfo) -> Void

    // Form
    @State private var name = ""
    @State private var groupDescription = ""
    @State private var isPublic = false
    @State private var pickerItem: PhotosPickerItem?
    @State private var avatarImage: UIImage?
    @State private var creating = false
    @State private var errorMessage: String?

    // Success
    @State private var created: ChatPreview?

    private var inviteLink: String {
        guard let code = created?.inviteCode, !code.isEmpty else { return "" }
        return "https://u.allinechat.com/join/\(code)"
    }

    var body: some View {
        NavigationStack {
            Group {
                if created == nil { formView } else { createdView }
            }
            .navigationTitle(created == nil ? "New Group" : "Group Created")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if created == nil { Button("Cancel") { dismiss() } }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    if created == nil {
                        if creating {
                            ProgressView()
                        } else {
                            Button("Create") { create() }
                                .fontWeight(.semibold)
                                .disabled(name.trimmedValue.isEmpty)
                        }
                    }
                }
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(28)
        .interactiveDismissDisabled(creating)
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

    // MARK: - Form

    private var formView: some View {
        Form {
            Section {
                HStack { Spacer(); photoPicker; Spacer() }
                    .padding(.vertical, 8)
                    .listRowBackground(Color.clear)
            }

            Section("Group name") {
                TextField("e.g. Design Team", text: $name)
                    .textInputAutocapitalization(.words)
            }

            Section(footer: Text("A short description members will see.")) {
                TextField("Description (optional)", text: $groupDescription, axis: .vertical)
                    .lineLimit(1...4)
            }

            Section(footer: Text(isPublic
                ? "Anyone with the link can find and join. Public groups are not end-to-end encrypted."
                : "Only people you share the invite link with can join. Messages stay end-to-end encrypted.")) {
                Picker("Privacy", selection: $isPublic) {
                    Label("Private", systemImage: "lock.fill").tag(false)
                    Label("Public", systemImage: "globe").tag(true)
                }
                .pickerStyle(.menu)
            }

            Section(footer: Text("No need to pick people — members join through the invite link you'll get after creating.")) {
                Label("Members join via invite link", systemImage: "link")
                    .foregroundStyle(.secondary)
            }

            if let errorMessage {
                Section { Text(errorMessage).foregroundStyle(.red).font(.footnote) }
            }
        }
    }

    private var photoPicker: some View {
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
    }

    // MARK: - Success (invite link)

    private var createdView: some View {
        Form {
            Section {
                VStack(spacing: 12) {
                    GroupAvatarView(name: created?.name ?? name, avatarURL: created?.avatar, size: 84)
                    Text(created?.name ?? name)
                        .font(.title3.weight(.bold))
                    Label(isPublic ? "Public group" : "Private group",
                          systemImage: isPublic ? "globe" : "lock.fill")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .listRowBackground(Color.clear)
            }

            Section("Invite link") {
                Text(inviteLink)
                    .font(.system(.footnote, design: .monospaced))
                    .foregroundStyle(.secondary)
                    .textSelection(.enabled)
                Button {
                    UIPasteboard.general.string = inviteLink
                    Haptics.success()
                } label: {
                    Label("Copy link", systemImage: "doc.on.doc")
                }
                if let url = URL(string: inviteLink) {
                    ShareLink(item: url,
                              message: Text("Join \"\(created?.name ?? name)\" on Alline")) {
                        Label("Share link", systemImage: "square.and.arrow.up")
                    }
                }
            }

            Section {
                Button { openGroup() } label: {
                    Label("Open Group", systemImage: "arrow.right.circle.fill")
                        .frame(maxWidth: .infinity)
                        .fontWeight(.semibold)
                }
                .buttonStyle(.borderedProminent)
            }
        }
    }

    // MARK: - Actions

    private func create() {
        guard let token = appState.authToken else { return }
        creating = true
        errorMessage = nil
        Task {
            var avatarURL: String?
            if let img = avatarImage {
                avatarURL = await NetworkAPI.shared.uploadImage(img, token: token)
            }
            let g = await NetworkAPI.shared.createGroup(
                name: name.trimmedValue,
                members: [],
                avatar: avatarURL,
                token: token,
                visibility: isPublic ? "public" : "private",
                description: groupDescription.trimmedValue.isEmpty ? nil : groupDescription.trimmedValue
            )
            await MainActor.run {
                creating = false
                guard let g else {
                    errorMessage = "Couldn't create the group. Please try again."
                    return
                }
                created = g
                Haptics.success()
            }
        }
    }

    private func openGroup() {
        guard let g = created else { return }
        let me = appState.currentUser?.username ?? ""
        let members = g.participants.isEmpty ? [me] : g.participants
        onCreated(GroupInfo(id: g.id, name: g.name, members: members, avatar: g.avatar))
        dismiss()
    }
}

private extension String {
    var trimmedValue: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
