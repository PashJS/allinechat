//
//  ContactsView.swift
//  AllineChat
//
//  Android parity (ContactsPage.kt) built out of stock UIKit/SwiftUI
//  chrome rather than hand-drawn lookalikes: a large navigation title,
//  `.searchable`, a toolbar add button, and a segmented `Picker` row
//  for the All / Alline / Favourites tabs.
//
//  Three sources feed one deduped list, same as Android:
//    1. Saved Alline contacts (ContactsService, local)
//    2. People you already have a 1:1 chat with on Alline (server)
//    3. The device address book (Contacts framework)
//

import SwiftUI
import Contacts
import PhotosUI

struct ContactsView: View {
    @Environment(AppState.self) private var appState
    /// iPad split view: see `ChatsListView.splitSelection` — same idea,
    /// same shared `ChatDetailSelection` type, since tapping a contact here
    /// does exactly the same thing tapping a chat row does: open a 1:1 chat.
    var splitSelection: Binding<ChatDetailSelection?>? = nil
    @State private var contactsService = ContactsService.shared
    @State private var storyFeed = StoryFeedState.shared
    @State private var directory = UserDirectory.shared

    @State private var deviceContacts: [CNContact] = []
    @State private var allinePeers: [ChatPreview] = []
    @State private var permission: ContactsService.ContactsPermission = .notDetermined
    @State private var isLoading = false

    @State private var searchText = ""
    @State private var filter: ContactFilter = .all

    @State private var openedChat: ChatPreview?
    @State private var editingEntry: ContactEntry?
    @State private var creatingNew = false

    enum ContactFilter: String, CaseIterable, Identifiable {
        case all = "All", alline = "Alline", favourites = "Favourites"
        var id: String { rawValue }
    }

    // MARK: - Unified entries (saved ∪ Alline peers ∪ device, deduped)

    struct ContactEntry: Identifiable, Hashable {
        enum Kind { case saved, alline, device }

        let key: String
        let name: String
        let username: String
        let phone: String
        let avatar: String?
        let favorite: Bool
        let kind: Kind
        let saved: SavedContact?
        var id: String { key }

        /// Anyone with an Alline handle can be favourited — an unsaved
        /// chat peer just gets saved on the spot when you tap the star.
        var isAlline: Bool { !username.isEmpty }

        static func == (l: ContactEntry, r: ContactEntry) -> Bool { l.key == r.key }
        func hash(into hasher: inout Hasher) { hasher.combine(key) }
    }

    private var entries: [ContactEntry] {
        var out: [ContactEntry] = contactsService.saved.map { s in
            ContactEntry(
                key: "saved:\(s.username.lowercased())",
                // A name you typed yourself wins (that's the point of saving
                // someone as "Mum"); otherwise use the real profile name the
                // server holds, and only then the bare handle.
                name: s.userChosenLabel ?? directory.name(for: s.username) ?? s.displayName,
                username: s.username,
                phone: s.phone ?? "",
                // Same order for the photo: your own upload, else their real
                // profile picture from the server.
                avatar: s.avatar ?? directory.avatar(for: s.username),
                favorite: s.favorite,
                kind: .saved,
                saved: s
            )
        }

        let savedUsernames = Set(contactsService.saved.map { $0.username.lowercased() })

        // People you already talk to on Alline but never explicitly saved.
        // Android gets these for free because a chat peer IS a contact there;
        // here the two stores are separate, so merge them.
        for peer in allinePeers where !peer.isGroup {
            let handle = peer.name.lowercased()
            guard !handle.isEmpty, !savedUsernames.contains(handle) else { continue }
            out.append(ContactEntry(
                key: "alline:\(handle)",
                name: peer.displayName ?? directory.name(for: handle) ?? peer.name,
                username: peer.name,
                phone: "",
                avatar: peer.avatar ?? directory.avatar(for: handle),
                favorite: false,
                kind: .alline,
                saved: nil
            ))
        }

        let savedPhones = Set(
            contactsService.saved.compactMap { $0.phone.map(Self.digitsOnly) }.filter { !$0.isEmpty }
        )
        for device in deviceContacts {
            let phone = device.phoneNumbers.first?.value.stringValue ?? ""
            let digits = Self.digitsOnly(phone)
            if !digits.isEmpty && savedPhones.contains(digits) { continue }
            let name = [device.givenName, device.familyName]
                .filter { !$0.isEmpty }
                .joined(separator: " ")
            out.append(ContactEntry(
                key: "device:\(device.identifier)",
                name: name.isEmpty ? "Unnamed" : name,
                username: "",
                phone: phone,
                avatar: nil,
                favorite: false,
                kind: .device,
                saved: nil
            ))
        }

        switch filter {
        case .all: break
        case .alline: out = out.filter(\.isAlline)
        case .favourites: out = out.filter(\.favorite)
        }

        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !q.isEmpty {
            out = out.filter {
                $0.name.lowercased().contains(q)
                    || $0.username.lowercased().contains(q)
                    || $0.phone.contains(q)
            }
        }

        return out.sorted { a, b in
            if a.favorite != b.favorite { return a.favorite }
            return a.name.localizedCaseInsensitiveCompare(b.name) == .orderedAscending
        }
    }

    private static func digitsOnly(_ s: String) -> String {
        String(s.filter(\.isNumber))
    }

    // MARK: - Body

    var body: some View {
        if splitSelection != nil {
            // iPad split view: content column only — see ChatsListView.
            listCore
        } else {
            NavigationStack {
                listCore
                    .navigationDestination(item: $openedChat) { chat in
                        ChatView(peer: chat.name, chatId: chat.id, peerAvatar: chat.avatar, peerStatus: chat.status)
                    }
            }
        }
    }

    @ViewBuilder
    private var listCore: some View {
        List {
            filterPickerRow

            if isLoading && entries.isEmpty {
                HStack { Spacer(); ProgressView(); Spacer() }
                    .listRowSeparator(.hidden)
                    .padding(.vertical, 40)
            } else if entries.isEmpty {
                emptyStateRow
            } else {
                ForEach(entries) { entry in
                    contactRow(entry)
                }
            }
        }
        .listStyle(.plain)
        .navigationTitle("Contacts")
        .navigationBarTitleDisplayMode(.large)
        .searchable(text: $searchText, prompt: "Search contacts")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    creatingNew = true
                } label: {
                    Label("New Contact", systemImage: "person.crop.circle.badge.plus")
                }
            }
        }
        .refreshable { await reload() }
        .task { await reload() }
        // See ChatsListView's matching hook: tied to the navigation
        // state itself, not the pushed view's lifecycle, because TabView
        // keeps inactive tabs mounted and their onAppear/onDisappear
        // don't reliably fire on a tab switch. No-op on iPad (no tab bar).
        .onChange(of: openedChat) { _, new in
            TabBarVisibility.shared.setChatOpen(new != nil, for: "contacts")
        }
        .sheet(item: $editingEntry) { entry in
            ContactEditSheet(
                existing: entry.saved,
                prefillName: entry.name,
                prefillUsername: entry.username,
                prefillPhone: entry.phone
            ) {
                editingEntry = nil
            } onDeleted: {
                editingEntry = nil
            }
        }
        .sheet(isPresented: $creatingNew) {
            ContactEditSheet(existing: nil, prefillName: "", prefillUsername: "", prefillPhone: "") {
                creatingNew = false
            } onDeleted: {
                creatingNew = false
            }
        }
    }

    /// Native segmented control, carried as a real List row so it scrolls
    /// away under the collapsing large title (same pattern as ChatsListView).
    private var filterPickerRow: some View {
        Picker("Filter", selection: $filter) {
            ForEach(ContactFilter.allCases) { f in Text(f.rawValue).tag(f) }
        }
        .pickerStyle(.segmented)
        .listRowSeparator(.hidden)
        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 6, trailing: 16))
    }

    // MARK: - Row

    @ViewBuilder
    private func contactRow(_ entry: ContactEntry) -> some View {
        HStack(spacing: 12) {
            StoryRingAvatar(
                name: entry.name,
                avatarURL: entry.avatar,
                hasStory: entry.isAlline && storyFeed.hasStory(entry.username),
                size: 54
            )

            VStack(alignment: .leading, spacing: 2) {
                Text(entry.name)
                    .font(.body.weight(.semibold))
                    .lineLimit(1)
                Text(subtitle(entry))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Spacer(minLength: 8)

            if entry.isAlline {
                Button {
                    toggleFavorite(entry)
                } label: {
                    Image(systemName: entry.favorite ? "star.fill" : "star")
                        .font(.body)
                        .foregroundStyle(entry.favorite ? .yellow : .secondary)
                        .contentTransition(.symbolEffect(.replace))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(entry.favorite ? "Remove from favourites" : "Add to favourites")
            }
        }
        .contentShape(Rectangle())
        .onTapGesture { tap(entry) }
        .swipeActions(edge: .trailing) {
            if entry.kind == .saved {
                Button(role: .destructive) {
                    contactsService.remove(username: entry.username)
                } label: {
                    Label("Remove", systemImage: "trash")
                }
            }
            Button {
                editingEntry = entry
            } label: {
                Label(entry.kind == .saved ? "Edit" : "Save", systemImage: entry.kind == .saved ? "pencil" : "person.crop.circle.badge.plus")
            }
            .tint(.blue)
        }
        .swipeActions(edge: .leading) {
            if entry.isAlline {
                Button {
                    toggleFavorite(entry)
                } label: {
                    Label(entry.favorite ? "Unfavourite" : "Favourite",
                          systemImage: entry.favorite ? "star.slash" : "star")
                }
                .tint(.yellow)
            }
        }
    }

    private func subtitle(_ entry: ContactEntry) -> String {
        if !entry.username.isEmpty { return "@\(entry.username)" }
        if !entry.phone.isEmpty { return entry.phone }
        return "No details"
    }

    private var emptyStateRow: some View {
        ContentUnavailableView {
            Label(searchText.isEmpty ? "No contacts yet" : "No matches",
                  systemImage: searchText.isEmpty ? "person.crop.circle.badge.plus" : "magnifyingglass")
        } description: {
            Text(emptyDescription)
        } actions: {
            if searchText.isEmpty && permission == .notDetermined {
                Button("Allow Contacts Access") {
                    Task {
                        _ = await contactsService.ensureAccess()
                        permission = contactsService.currentPermission()
                        await reload()
                    }
                }
            } else if searchText.isEmpty && permission == .denied {
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                }
            }
        }
        .listRowSeparator(.hidden)
    }

    private var emptyDescription: String {
        if !searchText.isEmpty { return "Try a different search." }
        switch filter {
        case .favourites: return "Tap the star on a contact to keep them here."
        case .alline:     return "People you chat with on Alline show up here."
        case .all:        return permission == .authorized
            ? "Tap + to add someone."
            : "Allow access to your device contacts, or tap + to add someone."
        }
    }

    // MARK: - Actions

    private func tap(_ entry: ContactEntry) {
        if entry.isAlline {
            let chat = ChatPreview(
                id: entry.username,
                name: entry.username,
                lastMessage: "",
                time: "",
                avatar: entry.avatar
            )
            if let splitSelection { splitSelection.wrappedValue = .chat(chat) }
            else { openedChat = chat }
        } else {
            editingEntry = entry
        }
    }

    /// Favouriting an Alline peer we don't have saved yet saves them first —
    /// `favorite` lives on SavedContact, so there'd be nowhere to put the flag.
    private func toggleFavorite(_ entry: ContactEntry) {
        guard entry.isAlline else { return }
        if entry.saved == nil {
            contactsService.save(
                SavedContact(
                    username: entry.username,
                    displayName: entry.name,
                    phone: entry.phone.isEmpty ? nil : entry.phone,
                    avatar: entry.avatar,
                    favorite: true
                )
            )
        } else {
            contactsService.toggleFavorite(username: entry.username)
        }
        Haptics.selection()
    }

    private func reload() async {
        isLoading = true
        defer { isLoading = false }

        permission = contactsService.currentPermission()

        guard let token = appState.authToken else { return }

        if let user = appState.currentUser,
           let chats = await NetworkAPI.shared.getChatsOrNil(username: user.username, token: token) {
            allinePeers = chats.filter { !$0.isGroup }
            // Every 1:1 row already carries the peer's real name and photo —
            // hand them to the directory so those handles never cost a lookup.
            for peer in allinePeers {
                directory.note(username: peer.name, name: peer.displayName, avatar: peer.avatar)
            }
        }

        if permission == .authorized {
            deviceContacts = await contactsService.fetchDeviceContacts()
        }

        // One sweep paints real profile pictures for everyone on Alline...
        await directory.refreshDirectory(token: token)
        // ...and the handles still without a real name get one each.
        await directory.resolveNames(
            for: contactsService.saved.map(\.username) + allinePeers.map(\.name),
            token: token
        )

        await storyFeed.refresh(
            candidates: Array(Set(allinePeers.map(\.name) + contactsService.saved.map(\.username))),
            appState: appState
        )
    }
}

// MARK: - Create / edit sheet

private struct ContactEditSheet: View {
    let existing: SavedContact?
    let prefillName: String
    let prefillUsername: String
    let prefillPhone: String
    let onSaved: () -> Void
    let onDeleted: () -> Void

    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var name: String
    @State private var username: String
    @State private var phone: String
    @State private var isFavorite: Bool
    @State private var avatarURL: String?
    @State private var localAvatar: UIImage?
    @State private var uploadingAvatar = false
    @State private var pickerItem: PhotosPickerItem?
    @State private var showDeleteConfirm = false

    init(
        existing: SavedContact?,
        prefillName: String,
        prefillUsername: String,
        prefillPhone: String,
        onSaved: @escaping () -> Void,
        onDeleted: @escaping () -> Void
    ) {
        self.existing = existing
        self.prefillName = prefillName
        self.prefillUsername = prefillUsername
        self.prefillPhone = prefillPhone
        self.onSaved = onSaved
        self.onDeleted = onDeleted
        _name = State(initialValue: existing?.displayName ?? prefillName)
        _username = State(initialValue: existing?.username ?? prefillUsername)
        _phone = State(initialValue: existing?.phone ?? prefillPhone)
        _isFavorite = State(initialValue: existing?.favorite ?? false)
        _avatarURL = State(initialValue: existing?.avatar)
    }

    // Saved contacts are keyed by Alline username throughout the app
    // (chat opening, ChatView's lookup), so — unlike Android's freestanding
    // id — a username is required here. Phone is metadata only.
    private var cleanUsername: String {
        username
            .trimmingCharacters(in: .whitespaces)
            .trimmingCharacters(in: CharacterSet(charactersIn: "@"))
    }
    private var isValid: Bool { !cleanUsername.isEmpty }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        Spacer()
                        avatarPicker
                        Spacer()
                    }
                    .listRowBackground(Color.clear)
                }

                Section {
                    LabeledContent("Name") {
                        TextField("Name", text: $name)
                            .multilineTextAlignment(.trailing)
                    }
                    LabeledContent("Username") {
                        TextField("username", text: $username)
                            .multilineTextAlignment(.trailing)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                    LabeledContent("Phone") {
                        TextField("Optional", text: $phone)
                            .multilineTextAlignment(.trailing)
                            .keyboardType(.phonePad)
                    }
                } footer: {
                    if !isValid {
                        Text("Enter an Alline username to save this contact.")
                            .foregroundStyle(.red)
                    }
                }

                Section {
                    Toggle("Favourite", isOn: $isFavorite)
                }

                if existing != nil {
                    Section {
                        Button("Delete Contact", role: .destructive) {
                            showDeleteConfirm = true
                        }
                    }
                }
            }
            .navigationTitle(existing == nil ? "New Contact" : "Edit Contact")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }
                        .disabled(!isValid)
                        .fontWeight(.semibold)
                }
            }
            .onChange(of: pickerItem) { _, item in
                guard let item else { return }
                Task { await uploadAvatar(item) }
            }
            .confirmationDialog("Delete this contact?", isPresented: $showDeleteConfirm, titleVisibility: .visible) {
                Button("Delete", role: .destructive) {
                    if let existing {
                        ContactsService.shared.remove(username: existing.username)
                    }
                    Haptics.success()
                    onDeleted()
                    dismiss()
                }
                Button("Cancel", role: .cancel) {}
            }
        }
    }

    private var avatarPicker: some View {
        PhotosPicker(selection: $pickerItem, matching: .images, photoLibrary: .shared()) {
            ZStack(alignment: .bottomTrailing) {
                ZStack {
                    if let localAvatar {
                        Image(uiImage: localAvatar).resizable().scaledToFill()
                    } else if let url = AvatarView.resolve(avatarURL) {
                        CachedAsyncImage(url: url, maxPixel: 300) { phase in
                            if case .success(let image) = phase {
                                image.resizable().scaledToFill()
                            } else {
                                avatarFallback
                            }
                        }
                    } else {
                        avatarFallback
                    }
                    if uploadingAvatar {
                        Color.black.opacity(0.4)
                        ProgressView().tint(.white)
                    }
                }
                .frame(width: 104, height: 104)
                .clipShape(Circle())

                Image(systemName: "camera.fill")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(7)
                    .background(Circle().fill(Color.accentColor))
            }
        }
        .buttonStyle(.plain)
        .padding(.vertical, 8)
    }

    private var avatarFallback: some View {
        ZStack {
            LinearGradient(colors: [.blue, .purple], startPoint: .topLeading, endPoint: .bottomTrailing)
            Text((name.isEmpty ? (cleanUsername.isEmpty ? "?" : cleanUsername) : name).prefix(1).uppercased())
                .font(.system(size: 40, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
        }
    }

    private func uploadAvatar(_ item: PhotosPickerItem) async {
        defer { pickerItem = nil }
        guard let token = appState.authToken,
              let data = try? await item.loadTransferable(type: Data.self) else { return }
        uploadingAvatar = true
        defer { uploadingAvatar = false }

        let encodeTask = Task.detached(priority: .userInitiated) {
            ImageDownsampler.jpegForUpload(data: data, maxPixel: 600, quality: 0.9)
        }
        guard let encoded = await encodeTask.value else { return }
        localAvatar = UIImage(data: encoded.data)
        guard let hosted = await NetworkAPI.shared.uploadImageData(
            encoded.data, mimeType: "image/jpeg", token: token
        ) else {
            localAvatar = nil
            return
        }
        avatarURL = hosted
    }

    private func save() {
        guard isValid else { return }
        let cleanedPhone = phone.trimmingCharacters(in: .whitespaces)
        let cleanedName = name.trimmingCharacters(in: .whitespaces)

        // Renaming the handle re-keys the record; drop the old one so the
        // list doesn't end up holding both.
        if let existing, existing.username.caseInsensitiveCompare(cleanUsername) != .orderedSame {
            ContactsService.shared.remove(username: existing.username)
        }

        ContactsService.shared.save(
            SavedContact(
                username: cleanUsername,
                displayName: cleanedName.isEmpty ? cleanUsername : cleanedName,
                phone: cleanedPhone.isEmpty ? nil : cleanedPhone,
                avatar: avatarURL,
                favorite: isFavorite
            )
        )
        Haptics.success()
        onSaved()
        dismiss()
    }
}
