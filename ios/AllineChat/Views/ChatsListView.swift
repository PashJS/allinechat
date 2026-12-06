//
//  ChatsListView.swift
//  AllineChat
//
//  The Chats tab. Native `List` of conversations with `.searchable`,
//  swipe-to-delete, pull-to-refresh, and a `+` toolbar button that
//  opens NewChatSheet.
//
//  All chrome here is stock Apple — system list styling, system row
//  layout, system search bar. We don't try to redraw any of it.
//

import SwiftUI
import PhotosUI

struct ChatsListView: View {
    @Environment(AppState.self) private var appState
    @State private var viewModel = ChatsListViewModel()

    /// iPad split view: when set, this view renders as the CONTENT column
    /// only (no own `NavigationStack`, no push) and a chat/group tap writes
    /// here instead — the shell owns the DETAIL column and reads this same
    /// binding. `nil` (the default) keeps the iPhone behavior exactly as it
    /// was: a self-contained `NavigationStack` that pushes `ChatView`.
    var splitSelection: Binding<ChatDetailSelection?>? = nil

    @State private var searchText = ""
    @State private var showNewChat = false
    @State private var showCreateGroup = false
    @State private var showCreateChannel = false
    @State private var openedChat: ChatPreview?
    @State private var openedGroup: GroupInfo?
    @State private var folder: Folder = .inbox
    // Chat Settings → Archive read chats: when on, an Archived folder appears
    // and rows can be swiped to archive.
    @AppStorage(ChatPrefs.archiveReadChatsKey) private var archiveEnabled = false
    @State private var archivedIds: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "archived_chat_ids") ?? [])
    // Stories: the strip above the list, the viewer, and the add flow.
    @State private var storyFeed = StoryFeedState.shared
    @State private var openStoryUser: StoryViewTarget?
    @State private var storyPickerItem: PhotosPickerItem?
    @State private var showStoryPicker = false
    private enum Folder: Hashable { case inbox, archived, requests }

    var body: some View {
        if splitSelection != nil {
            // iPad split view: this IS the content column already (the
            // NavigationSplitView provides its navigation context), and the
            // shell's detail column owns ChatView — no second NavigationStack,
            // no navigationDestination push here.
            listCore
        } else {
            NavigationStack {
                listCore
                    .navigationDestination(item: $openedChat) { chat in
                        ChatView(
                            peer: chat.name,
                            chatId: chat.id,
                            peerAvatar: chat.avatar,
                            peerStatus: chat.status,
                            // A secret chat is its own accepted thread, not a
                            // message request — its `pending` status means
                            // "waiting on the secret-chat answer", which the
                            // request banner would otherwise misreport.
                            initialPending: !chat.secret && chat.status == "pending",
                            iSentRequest: chat.iSentRequest,
                            isSecret: chat.secret,
                            secretRequestFrom: chat.secretRequestFrom,
                            initialDisappearingTtlMs: chat.disappearingTtlMs
                        )
                    }
                    .navigationDestination(item: $openedGroup) { group in
                        ChatView(group: group)
                    }
            }
        }
    }

    /// Everything except how a selected chat/group is actually presented —
    /// shared verbatim between the iPhone push flow and the iPad content
    /// column. Picker + stories are ROWS inside whichever List is showing,
    /// not fixed chrome above it — that's what lets them scroll away and the
    /// "Chats" title collapse from large to inline together, the same
    /// native behavior every stock List-based screen has. A sibling VStack
    /// pinned above the List can't do this: the List scrolls, the VStack
    /// doesn't, so nothing above it ever moves.
    @ViewBuilder
    private var listCore: some View {
        Group {
            switch folder {
            case .requests: requestsContent
            default: inboxContent   // inbox + archived (filtered below)
            }
        }
        .onChange(of: archiveEnabled) { _, on in
            if !on && folder == .archived { folder = .inbox }
        }
        .navigationTitle("Chats")
        .navigationBarTitleDisplayMode(.large)
        .searchable(text: $searchText, prompt: "Search chats")
        .refreshable {
            await viewModel.refresh(appState: appState)
        }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button {
                        showCreateChannel = true
                    } label: {
                        Label("New Channel", systemImage: "megaphone.fill")
                    }
                    Button {
                        showCreateGroup = true
                    } label: {
                        Label("New Group", systemImage: "person.2.fill")
                    }
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel("Create group or channel")
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    showNewChat = true
                } label: {
                    Image(systemName: "square.and.pencil")
                }
                .accessibilityLabel("New chat")
            }
        }
        .sheet(isPresented: $showNewChat) {
            NewChatSheet { picked in
                showNewChat = false
                selectChat(ChatPreview(
                    id: picked.id,
                    name: picked.username,
                    lastMessage: "",
                    time: ""
                ))
            }
        }
        .sheet(isPresented: $showCreateGroup) {
            CreateGroupSheet { info in
                showCreateGroup = false
                selectGroup(info)
            }
        }
        .sheet(isPresented: $showCreateChannel) {
            CreateChannelSheet { info in
                showCreateChannel = false
                selectGroup(info)
            }
        }
        // Tied directly to the navigation state itself rather than
        // ChatView's own onAppear/onDisappear: TabView keeps every tab's
        // NavigationStack mounted even when it isn't the active tab, so
        // view-lifecycle hooks on the pushed view don't reliably fire on
        // a tab switch — which was leaving the tab bar visible over a
        // chat opened from a different tab (Contacts, Discover). Only
        // meaningful on iPhone — on iPad there's no bottom tab bar and
        // `openedChat`/`openedGroup` stay nil (selection goes through
        // `splitSelection` instead), so this is simply a no-op there.
        .onChange(of: openedChat) { _, _ in
            TabBarVisibility.shared.setChatOpen(openedChat != nil || openedGroup != nil, for: "chats")
        }
        .onChange(of: openedGroup) { _, _ in
            TabBarVisibility.shared.setChatOpen(openedChat != nil || openedGroup != nil, for: "chats")
        }
        .fullScreenCover(item: $openStoryUser) { target in
            UserStoriesViewer(
                username: target.username,
                me: appState.currentUser?.username ?? "",
                onDismiss: { openStoryUser = nil }
            )
            .environment(appState)
            .background(ClearCoverBackground())
        }
        .photosPicker(isPresented: $showStoryPicker, selection: $storyPickerItem,
                      matching: .any(of: [.images, .videos]), photoLibrary: .shared())
        .onChange(of: storyPickerItem) { _, item in
            guard let item else { return }
            Task { await publishStory(item) }
        }
        .task { await viewModel.start(appState: appState) }
        // A secret chat is a NEW row in this list, not a change to an
        // existing one, so the inbox has to re-fetch to show it at all —
        // asking for one, being asked, and either answer all reshape the
        // list. SocketClient already broadcasts these; nothing was
        // listening, so the row only appeared after a manual pull-to-refresh
        // or an app restart.
        .onReceive(NotificationCenter.default.publisher(for: .allineSecretRequestSent)) { _ in
            Task { await viewModel.refresh(appState: appState) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .allineSecretRequest)) { _ in
            Task { await viewModel.refresh(appState: appState) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .allineSecretApproved)) { _ in
            Task { await viewModel.refresh(appState: appState) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .allineSecretDeclined)) { _ in
            Task { await viewModel.refresh(appState: appState) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .allineSecretOff)) { _ in
            Task { await viewModel.refresh(appState: appState) }
        }
        .onDisappear { viewModel.stop() }
    }

    /// Routes a chat selection to the iPad shell's detail column when
    /// present, else falls back to this view's own push navigation.
    private func selectChat(_ chat: ChatPreview) {
        if let splitSelection { splitSelection.wrappedValue = .chat(chat) }
        else { openedChat = chat }
    }

    private func selectGroup(_ group: GroupInfo) {
        if let splitSelection { splitSelection.wrappedValue = .group(group) }
        else { openedGroup = group }
    }

    // MARK: - Subviews

    /// Folder picker, as a normal row rather than fixed chrome — it needs to
    /// be inside every List variant below so it scrolls away with the rest.
    private var folderPickerRow: some View {
        Picker("", selection: $folder) {
            Text("Inbox").tag(Folder.inbox)
            if archiveEnabled { Text("Archived").tag(Folder.archived) }
            Text(viewModel.requests.isEmpty ? "Requests"
                 : "Requests (\(viewModel.requests.count))").tag(Folder.requests)
        }
        .pickerStyle(.segmented)
        .listRowSeparator(.hidden)
        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 6, trailing: 16))
    }

    /// Stories, as a row — only meaningful above the inbox, not Requests.
    @ViewBuilder
    private var storiesRow: some View {
        if let user = appState.currentUser {
            VStack(spacing: 0) {
                InboxStoriesRow(
                    me: user,
                    onAddStory: { showStoryPicker = true },
                    onOpenUser: { openStoryUser = StoryViewTarget(username: $0) }
                )
                Divider().opacity(0.35)
            }
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets())
        }
    }

    @ViewBuilder
    private var inboxContent: some View {
        List {
            folderPickerRow
            storiesRow

            if viewModel.isInitialLoading {
                ProgressView()
                    .controlSize(.large)
                    .frame(maxWidth: .infinity)
                    .listRowSeparator(.hidden)
            } else if filtered.isEmpty {
                emptyStateRow
            } else {
                chatRows
            }
        }
        .listStyle(.plain)
    }

    @ViewBuilder
    private var requestsContent: some View {
        List {
            folderPickerRow

            if viewModel.requests.isEmpty {
                ContentUnavailableView(
                    "No message requests",
                    systemImage: "tray",
                    description: Text("Requests from people you haven't chatted with show up here.")
                )
                .listRowSeparator(.hidden)
            } else {
                ForEach(viewModel.requests) { req in
                    Button {
                        selectChat(ChatPreview(
                            id: req.rawChatId, name: req.sender,
                            lastMessage: req.text, time: "",
                            avatar: req.avatar, status: "pending", iSentRequest: false
                        ))
                    } label: {
                        RequestRow(request: req) {
                            Task {
                                if let chat = await viewModel.accept(req, appState: appState) {
                                    selectChat(chat)
                                    folder = .inbox
                                }
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .listRowSeparator(.hidden)
                }
            }
        }
        .listStyle(.plain)
    }

    @ViewBuilder
    private var chatRows: some View {
        ForEach(filtered) { chat in
            Button {
                if chat.isGroup {
                    selectGroup(GroupInfo(
                        id: chat.id, name: chat.name,
                        members: chat.participants, avatar: chat.avatar,
                        isChannel: chat.isChannel, creator: chat.creator,
                        visibility: chat.visibility, inviteCode: chat.inviteCode
                    ))
                } else {
                    selectChat(chat)
                }
            } label: {
                ChatRow(chat: chat, currentUsername: appState.currentUser?.username ?? "")
            }
            .buttonStyle(.plain)
            .listRowSeparator(.hidden)
            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                Button(role: .destructive) {
                    Task { await viewModel.deleteChat(chat, appState: appState) }
                } label: {
                    Label("Delete", systemImage: "trash.fill")
                }
            }
            .swipeActions(edge: .leading, allowsFullSwipe: true) {
                if archiveEnabled {
                    Button {
                        toggleArchive(chat.id)
                    } label: {
                        let isArch = archivedIds.contains(chat.id)
                        Label(isArch ? "Unarchive" : "Archive",
                              systemImage: isArch ? "tray.and.arrow.up.fill" : "archivebox.fill")
                    }
                    .tint(.indigo)
                }
            }
        }
    }

    private var emptyStateRow: some View {
        ContentUnavailableView {
            Label("No conversations yet", systemImage: "bubble.left.and.bubble.right")
        } description: {
            Text("Tap the compose button to start chatting with someone on Alline.")
        } actions: {
            Button("Start a chat") { showNewChat = true }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
        }
        .listRowSeparator(.hidden)
    }

    private var filtered: [ChatPreview] {
        let s = searchText.trimmingCharacters(in: .whitespaces).lowercased()
        var base = viewModel.chats
        if archiveEnabled {
            base = folder == .archived
                ? base.filter { archivedIds.contains($0.id) }
                : base.filter { !archivedIds.contains($0.id) }
        }
        guard !s.isEmpty else { return base }
        return base.filter {
            // `displayName` has to be in here: it is what the row actually
            // SHOWS, while `name` is the routing username underneath. Matching
            // only `name` meant searching for the person as they appear in the
            // list — "Alisa Pashayan" — returned nothing at all.
            $0.name.lowercased().contains(s)
                || ($0.displayName?.lowercased().contains(s) ?? false)
                || $0.lastMessage.lowercased().contains(s)
        }
    }

    /// Pick → upload → POST /stories. The "Your Story" ring spins for the
    /// whole round-trip and settles when the story is live.
    private func publishStory(_ item: PhotosPickerItem) async {
        defer { storyPickerItem = nil }
        guard let token = appState.authToken else { return }
        guard let data = try? await item.loadTransferable(type: Data.self), !data.isEmpty else { return }

        let isVideo = item.supportedContentTypes.contains {
            $0.conforms(to: .movie) || $0.conforms(to: .audiovisualContent)
        }
        storyFeed.publishing = true
        defer { storyFeed.publishing = false }

        let hosted: String?
        if isVideo {
            hosted = await NetworkAPI.shared.uploadVideoData(data, token: token)
        } else {
            // Same downsample the chat composer uses — a story doesn't need
            // the camera's full resolution and shouldn't pay for it.
            let encoded = await Task.detached(priority: .userInitiated) {
                ImageDownsampler.jpegForUpload(data: data, maxPixel: 1920, quality: 0.85)
            }.value
            guard let encoded else { return }
            hosted = await NetworkAPI.shared.uploadImageData(
                encoded.data, mimeType: "image/jpeg", token: token
            )
        }
        guard let hosted else { Haptics.error(); return }

        let ok = await NetworkAPI.shared.addStory(
            mediaUrl: hosted, mediaType: isVideo ? "video" : "image", token: token
        )
        if ok {
            Haptics.success()
            await refreshStories()
        } else {
            Haptics.error()
        }
    }

    /// Ask about the people worth asking about: chat peers + saved contacts.
    private func refreshStories() async {
        let peers = viewModel.chats.filter { !$0.isGroup }.map(\.name)
        let saved = ContactsService.shared.saved.map(\.username)
        await storyFeed.refresh(
            candidates: Array(Set(peers + saved)),
            appState: appState
        )
    }

    private func toggleArchive(_ id: String) {
        if archivedIds.contains(id) { archivedIds.remove(id) } else { archivedIds.insert(id) }
        UserDefaults.standard.set(Array(archivedIds), forKey: "archived_chat_ids")
        Haptics.selection()
    }
}

// MARK: - Row

private struct ChatRow: View {
    let chat: ChatPreview
    /// Needed only to tell "I asked them" from "they asked me" on a pending
    /// secret chat — the server reports who raised it, not which side we are.
    var currentUsername: String = ""

    /// The peer's real name when the server (or a saved contact) has one,
    /// otherwise the bare @handle. Display only — `chat.name` stays the
    /// routing key.
    private var rowLabel: String { chat.displayName ?? chat.name }

    /// The preview line for a secret chat that nobody has answered yet —
    /// nil once it's settled (or when this isn't a secret row at all), so
    /// the ordinary last-message preview takes over.
    private var secretRequestLabel: String? {
        guard let from = chat.secretRequestFrom, !from.isEmpty else { return nil }
        let me = currentUsername.lowercased()
        return from.lowercased() == me
            ? "Secret chat request sent"
            : "Wants to start a secret chat"
    }

    var body: some View {
        HStack(spacing: 12) {
            if chat.isGroup {
                GroupAvatarView(name: rowLabel, avatarURL: chat.avatar, size: 52)
            } else {
                AvatarView(name: rowLabel, avatarURL: chat.avatar, size: 52)
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    if chat.isGroup {
                        Image(systemName: "person.2.fill")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Text(rowLabel)
                        .font(.system(.body, design: .rounded, weight: .semibold))
                        .lineLimit(1)
                    // Secret chat — a lock beside the name (Android parity),
                    // so the list says which conversations are locked down
                    // without having to open them. This row is a SEPARATE
                    // conversation from the ordinary chat with the same
                    // person, which is exactly why the two need telling
                    // apart at a glance.
                    if chat.secret {
                        Image(systemName: "lock.fill")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.tint)
                            .accessibilityLabel("Secret chat")
                    }
                    if chat.isVerified {
                        Image(systemName: "checkmark.seal.fill")
                            .foregroundStyle(.blue)
                            .font(.caption)
                    }
                    Spacer()
                    Text(chat.time)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                HStack(spacing: 6) {
                    // A secret chat awaiting an answer says so in its OWN
                    // words — it isn't an ordinary message request, and
                    // labelling it "Request sent" (which is what happened
                    // before this row existed as its own thing) described
                    // the wrong feature entirely.
                    if let waitingOn = secretRequestLabel {
                        Label(waitingOn, systemImage: "lock")
                            .labelStyle(.titleOnly)
                            .foregroundStyle(.secondary)
                            .italic()
                    } else if chat.iSentRequest && !chat.isGroup {
                        Label("Request sent", systemImage: "paperplane")
                            .labelStyle(.titleOnly)
                            .foregroundStyle(.secondary)
                            .italic()
                    } else {
                        Text(chat.lastMessage.isEmpty ? " " : chat.lastMessage)
                            .lineLimit(1)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                }
                .font(.system(.subheadline, design: .rounded))
            }
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
    }
}

// MARK: - Request row

private struct RequestRow: View {
    let request: ChatRequest
    let onAccept: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            AvatarView(name: request.sender, avatarURL: request.avatar, size: 52)

            VStack(alignment: .leading, spacing: 3) {
                Text(request.sender)
                    .font(.system(.body, design: .rounded, weight: .semibold))
                    .lineLimit(1)
                Text(request.text.isEmpty ? "wants to chat with you" : request.text)
                    .font(.system(.subheadline, design: .rounded))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Spacer()

            Button(action: onAccept) {
                Text("Accept")
                    .font(.system(.subheadline, design: .rounded, weight: .semibold))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 7)
                    .background(Capsule().fill(Color.blue))
                    .foregroundStyle(.white)
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
    }
}

// MARK: - Avatar

struct AvatarView: View {
    let name: String
    /// Server avatar path or URL (may be relative — resolved against the
    /// API host the same way Android's `NetworkModule.absoluteUrl` does).
    var avatarURL: String? = nil
    var size: CGFloat = 44

    var body: some View {
        ZStack {
            // Gradient + initial always sits underneath as the fallback,
            // so we show something instantly and keep it if the image
            // is missing or fails to load.
            gradientFallback
            if let url = Self.resolve(avatarURL) {
                // Cached + decoded to avatar size, and served from disk when
                // offline. `AsyncImage` re-fetched the same face on every
                // 8-second inbox refresh and kept nothing across launches.
                // The `else` is load-bearing, not cosmetic: an empty content
                // closure makes this an EmptyView, and `.task` — which is what
                // starts the download — never runs on one. Without it no 1:1
                // avatar in the app was ever fetched.
                CachedAsyncImage(url: url, maxPixel: size * 3) { phase in
                    if case .success(let image) = phase {
                        image.resizable().scaledToFill().transition(.opacity)
                    } else {
                        Color.clear
                    }
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
    }

    private var gradientFallback: some View {
        let initial = String(name.prefix(1)).uppercased()
        return ZStack {
            Circle()
                .fill(LinearGradient(
                    colors: gradient(for: name),
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                ))
            Text(initial)
                .font(.system(size: size * 0.42, weight: .heavy, design: .rounded))
                .foregroundStyle(.white)
        }
    }

    private func gradient(for name: String) -> [Color] {
        let palettes: [[Color]] = [
            [.blue, .purple], [.pink, .orange],
            [.teal, .blue],   [.indigo, .pink],
            [.mint, .teal],   [.orange, .red],
        ]
        let i = abs(name.hashValue) % palettes.count
        return palettes[i]
    }

    /// Resolve a server avatar string into a loadable URL. Mirrors
    /// Android's `NetworkModule.absoluteUrl`: rewrite the legacy
    /// IP-prefixed host to the HTTPS domain, pass through absolute URLs,
    /// and prefix relative paths with the API host.
    static func resolve(_ s: String?) -> URL? {
        guard let s, !s.isEmpty else { return nil }
        let host = "https://allinechat.com"
        let legacy = "http://ORIGIN_SERVER_IP:5000"
        let str: String
        if s.hasPrefix(legacy) {
            str = host + String(s.dropFirst(legacy.count))
        } else if s.hasPrefix("http") {
            str = s
        } else {
            str = host + (s.hasPrefix("/") ? s : "/\(s)")
        }
        return URL(string: str)
    }
}

// MARK: - View model

@MainActor
@Observable
final class ChatsListViewModel {
    var chats: [ChatPreview] = []
    var requests: [ChatRequest] = []
    var isInitialLoading = true

    private var pollTask: Task<Void, Never>?

    func start(appState: AppState) async {
        // Paint the last known inbox before the network is consulted, so a
        // cold launch (offline or just slow) opens on your chats.
        if chats.isEmpty,
           let cached = OfflineStore.load([ChatPreview].self, named: OfflineStore.chatListKey) {
            chats = cached
            isInitialLoading = false
        }
        ImageDiskCache.trim()
        await refresh(appState: appState)
        isInitialLoading = false
        await refreshStoryFeed(appState: appState)
        // Light polling so the list refreshes without forcing the
        // user to swipe down. Socket pushes will arrive separately and
        // we just re-pull on demand for now — Part 3 will be smarter.
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(8))
                await self?.refresh(appState: appState)
            }
        }
    }

    func stop() {
        pollTask?.cancel()
        pollTask = nil
    }

    /// One round-trip paints every ring in the app. Candidates are the people
    /// worth asking about — 1:1 peers plus saved contacts.
    func refreshStoryFeed(appState: AppState) async {
        let peers = chats.filter { !$0.isGroup }.map(\.name)
        let saved = ContactsService.shared.saved.map(\.username)
        await StoryFeedState.shared.refresh(
            candidates: Array(Set(peers + saved)), appState: appState
        )
    }

    func refresh(appState: AppState) async {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        // nil = the call failed. Keep what is already on screen rather than
        // replacing a good inbox with an empty one.
        guard let result = await NetworkAPI.shared.getChatsOrNil(username: user.username, token: token) else {
            return
        }
        // Merge with locally-saved contact display names so a saved
        // contact's friendly name overrides the raw server-provided
        // one (e.g. you saved "Mom" for username "tania91").
        //
        // The friendly label goes in `displayName`, NOT `name`. It used to
        // overwrite `name` — which is also the routing key: `ChatView(peer:)`,
        // the story feed and every send address the peer by it. So saving
        // someone as "Mom" aimed the whole conversation at a user called
        // "Mom". Rows render `displayName ?? name`; routing keeps the handle.
        let saved = ContactsService.shared.saved
        chats = result.map { chat in
            let label = saved.first(where: { $0.username.caseInsensitiveCompare(chat.name) == .orderedSame })?.userChosenLabel
            return ChatPreview(
                id: chat.id,
                name: chat.name,
                displayName: label ?? chat.displayName,
                lastMessage: previewText(chat.lastMessage),
                time: chat.time,
                lastTimestamp: chat.lastTimestamp,
                isVerified: chat.isVerified,
                avatar: chat.avatar,
                status: chat.status,
                iSentRequest: chat.iSentRequest,
                // CRITICAL: carry the group flag + members through the remap.
                // Dropping them made every row look like a 1:1, so group rows
                // opened as 1:1 chats and the first send created a bogus
                // "message request sent" to a fake user named after the group.
                isGroup: chat.isGroup,
                participants: chat.participants,
                // Same trap, second time: the channel fields were dropped here
                // too, so a channel row opened from the inbox reached ChatView
                // as a plain group — composer enabled, and any post encrypted
                // into a space that is supposed to be plaintext. Discover only
                // looked right because it builds GroupInfo itself.
                visibility: chat.visibility,
                inviteCode: chat.inviteCode,
                isChannel: chat.isChannel,
                creator: chat.creator,
                // Third time for the same trap: dropped here, a secret row
                // would arrive indistinguishable from the ordinary chat with
                // the same person — no lock, no "Secret chat request sent",
                // and ChatView addressing its sends to the wrong thread.
                secret: chat.secret,
                secretRequestFrom: chat.secretRequestFrom,
                disappearingTtlMs: chat.disappearingTtlMs
            )
        }
        // Most recent conversation on top. The server already sorts, but we
        // re-sort here so ordering is right even against an older server and
        // stays stable after the display-name remap above.
        .sorted { $0.lastTimestamp > $1.lastTimestamp }
        // `/chats` is the source of truth for which threads are secret; the
        // store is the on-device mirror everything that needs the answer
        // synchronously reads. Nothing was populating it before, so it
        // stayed permanently empty.
        SecretChatStore.shared.sync(chats.filter(\.secret).map(\.name))
        OfflineStore.save(chats, as: OfflineStore.chatListKey)

        requests = await NetworkAPI.shared.getRequests(username: user.username, token: token)
            .sorted { $0.timestamp > $1.timestamp }
    }

    /// Decrypt an inbox preview and collapse attachment markers to a label.
    private func previewText(_ raw: String) -> String {
        let decrypted = E2ECrypto.isEncrypted(raw)
            ? (CryptoSession.shared.decrypt(raw, isFromMe: false) ?? "Encrypted message")
            : raw
        switch MessageAttachment.parse(decrypted) {
        case .image: return "Photo"
        case .video: return "Video"
        case .voice: return "Voice message"
        case .file(_, let name, _, _, _): return "📄 \(name)"
        case .text(let t): return t
        }
    }

    /// Accept a request, refresh, and return a ChatPreview to open.
    func accept(_ req: ChatRequest, appState: AppState) async -> ChatPreview? {
        guard let token = appState.authToken else { return nil }
        let ok = await NetworkAPI.shared.acceptChat(chatId: req.rawChatId, token: token)
        guard ok else { return nil }
        requests.removeAll { $0.id == req.id }
        await refresh(appState: appState)
        return ChatPreview(
            id: req.rawChatId, name: req.sender,
            lastMessage: req.text, time: "", avatar: req.avatar
        )
    }

    func deleteChat(_ chat: ChatPreview, appState: AppState) async {
        guard let token = appState.authToken else { return }
        let ok = await NetworkAPI.shared.deleteChat(chatId: chat.id, alsoForPeer: false, token: token)
        if ok {
            chats.removeAll { $0.id == chat.id }
        }
    }
}
