//
//  CreateChannelSheet.swift
//  AllineChat
//
//  Port of Android's `ChannelCreateSheet` (ChannelCreate.kt:148) — same two
//  steps (details, then the invite link), same fields, same server call —
//  built from stock SwiftUI instead of Android's hand-drawn glass sheet:
//  a `Form` in a `NavigationStack`, a native `PhotosPicker`, a `Picker` for
//  visibility, and `ShareLink` for the invite.
//
//  A channel is a group with `isChannel: true`. The difference is who may
//  post: only the creator broadcasts, everyone else subscribes and reads.
//  Channel posts are plaintext by design — the server has to read them to
//  count views and tally polls — which is stated plainly in the form rather
//  than left for someone to discover.
//

import SwiftUI
import PhotosUI

struct CreateChannelSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    let onCreated: (GroupInfo) -> Void

    // Form
    @State private var name = ""
    @State private var channelDescription = ""
    @State private var isPublic = true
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
            .navigationTitle(created == nil ? "New Channel" : "Channel Created")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { toolbarContent }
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

    /// Separately-typed `ToolbarContent` — inlining items in `.toolbar { }`
    /// can leave the compiler unable to choose between its `ViewBuilder` and
    /// `ToolbarContentBuilder` overloads.
    @ToolbarContentBuilder
    private var toolbarContent: some ToolbarContent {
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
                        .disabled(name.trimmedChannelValue.isEmpty)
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

            Section("Channel name") {
                TextField("e.g. Alline News", text: $name)
                    .textInputAutocapitalization(.words)
            }

            Section(footer: Text("Shown to people who open the channel before subscribing.")) {
                TextField("Description (optional)", text: $channelDescription, axis: .vertical)
                    .lineLimit(1...4)
            }

            Section(footer: Text(isPublic
                ? "Anyone with the link can find and subscribe."
                : "Only people you share the invite link with can subscribe.")) {
                Picker("Visibility", selection: $isPublic) {
                    Label("Public", systemImage: "globe").tag(true)
                    Label("Private", systemImage: "lock.fill").tag(false)
                }
                .pickerStyle(.menu)
            }

            Section(footer: Text("Only you can post. Subscribers read, react and comment. Channel posts are not end-to-end encrypted — the server reads them to count views and tally polls.")) {
                Label("You are the only broadcaster", systemImage: "megaphone.fill")
                    .foregroundStyle(.secondary)
                Label("Subscribers join via invite link", systemImage: "link")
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
                            LinearGradient(colors: [.orange, .pink],
                                           startPoint: .topLeading, endPoint: .bottomTrailing)
                            Image(systemName: "megaphone.fill")
                                .font(.system(size: 36, weight: .semibold))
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
                    Label(isPublic ? "Public channel" : "Private channel",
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
                              message: Text("Subscribe to \"\(created?.name ?? name)\" on Alline")) {
                        Label("Share link", systemImage: "square.and.arrow.up")
                    }
                }
            }

            Section {
                Button { openChannel() } label: {
                    Label("Open Channel", systemImage: "arrow.right.circle.fill")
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
            let result = await NetworkAPI.shared.createSpace(
                name: name.trimmedChannelValue,
                members: [],
                avatar: avatarURL,
                token: token,
                visibility: isPublic ? "public" : "private",
                description: channelDescription.trimmedChannelValue.isEmpty
                    ? nil : channelDescription.trimmedChannelValue,
                isChannel: true
            )
            await MainActor.run {
                creating = false
                guard let channel = result.space else {
                    // Prefer the server's own wording: hitting the per-account
                    // channel cap is not something retrying will fix, so
                    // "try again" would be actively misleading.
                    errorMessage = result.error ?? "Couldn't create the channel. Please try again."
                    return
                }
                created = channel
                Haptics.success()
            }
        }
    }

    private func openChannel() {
        guard let c = created else { return }
        let me = appState.currentUser?.username ?? ""
        onCreated(GroupInfo(
            id: c.id,
            name: c.name,
            members: c.participants.isEmpty ? [me] : c.participants,
            avatar: c.avatar,
            // Carried through so the thread opens as a CHANNEL: owner-only
            // composer, plaintext sends, views/comments footer. Dropping
            // these would open it as an ordinary group and encrypt the first
            // post into a space subscribers can't decrypt.
            isChannel: true,
            creator: c.creator ?? me,
            visibility: isPublic ? "public" : "private",
            inviteCode: c.inviteCode
        ))
        dismiss()
    }
}

private extension String {
    var trimmedChannelValue: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
