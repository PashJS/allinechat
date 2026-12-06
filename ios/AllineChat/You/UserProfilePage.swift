//
//  UserProfilePage.swift
//  AllineChat
//
//  Someone else's profile — the page the chat header's name/presence pill
//  opens. Port of Android's `UserInfoScreen` (UserInfoScreen.kt:118).
//
//  This IS the You tab's own pull-to-expand header (`ProfileHeaderState` /
//  `ProfileExpandingHeader`) — same pull gesture, same one-element-grows
//  photo, same frosted overlay. Differences from the You tab:
//
//    the ScrollView here ignores the top safe area, and the header is told
//    the REAL safe-area inset (not 0) to lay out against — together that's
//    what lets a FULLY pulled-open photo reach the true top of the screen,
//    behind the Dynamic Island, instead of stopping at the safe-area line
//    the way it does on the You tab (whose ScrollView still respects it)
//
//    presence — the peer's online/last-seen line, composed twice like the
//    song pill: under the collapsed handle, and again in the expanded
//    photo's frosted overlay
//
//  Everything here is read-only — the editing affordances stay on You.
//  There are no quick-action buttons here — call/video live in the chat
//  header this page is pushed from.
//

import SwiftUI

struct UserProfilePage: View {
    let username: String
    let peerOnline: Bool
    let lastSeenAt: String?
    /// Seeded from the chat header so the face is right on the first frame
    /// instead of flashing a letter tile until `/search` lands.
    var seedAvatar: String?
    var seedName: String?
    /// The SAME `Bool` the caller's `.navigationDestination(isPresented:)` is
    /// bound to. Popping this destination (via the real back button, or by
    /// setting this to false ourselves) is the one thing that can't desync
    /// from what's on screen — there is only one variable, and this page is
    /// holding the other half of it.
    @Binding var isPresented: Bool
    /// iPad: this page is drawn inside a floating Liquid Glass card in
    /// ChatView's `.inspector()`, not a plain pushed screen — the glass
    /// needs to show through, so the usual opaque grouped background is
    /// skipped in favor of the card's own glass fill behind it.
    var floatingGlassCard: Bool = false

    // ── Overflow menu context (Android's UserInfoScreen AppDropdown) ──
    //
    // The chat-scoped actions (mute, delete, disappearing) need the thread
    // this profile was opened from. Nil when there is no such thread — the
    // menu then offers only what makes sense without one, rather than
    // showing rows that would silently no-op.
    var chatId: String? = nil
    /// ChatView owns the save-contact sheet (and the `savedContact` state it
    /// writes back into), so "Edit" is handed up rather than duplicated here.
    var onEditContact: (() -> Void)? = nil
    /// → ChatView posts its centered "You muted…" notice in the thread.
    var onMuteChanged: ((Bool) -> Void)? = nil
    /// → ChatView closes the thread once the chat is gone.
    var onChatDeleted: (() -> Void)? = nil

    @Environment(AppState.self) private var appState
    @State private var header = ProfileHeaderState()
    @State private var directory = UserDirectory.shared
    @State private var player = PeerMusicPlayer.shared
    @State private var tabBarVisibility = TabBarVisibility.shared

    @State private var profile: PeerProfile?
    @State private var posts: [Post] = []
    @State private var openPost: Post?
    @State private var showPlaylist = false
    @State private var atTop = true
    @State private var lastDrag: CGFloat = 0
    @State private var copied = false

    // Overflow menu.
    @State private var muted = false
    @State private var confirmDelete = false
    @State private var confirmSecret = false
    @State private var showDisappearing = false
    @State private var disappearingTtlMs = 0
    @State private var menuError: String?

    private var handle: String { "@\(username.lowercased())" }

    /// Same precedence the chat list and header use: a name you chose for them
    /// beats their own, which beats the bare handle.
    private var displayName: String {
        ContactsService.shared.savedContact(forUsername: username)?.userChosenLabel
            ?? profile?.name.nilIfBlank
            ?? seedName?.nilIfBlank
            ?? directory.name(for: username)
            ?? username
    }

    private var avatarURL: String? {
        profile?.avatar ?? seedAvatar ?? directory.avatar(for: username)
    }

    private var bio: String { profile?.bio ?? "" }
    private var tracks: [ProfileMusicDTO] { profile?.tracks ?? [] }
    private var song: ProfileMusicDTO? { profile?.music ?? tracks.first }

    var body: some View {
        // Same opaque grouped background either way — the iPad popup used to
        // stay clear here so ChatView's own glass card could show through it,
        // but now that popup IS a plain `.sheet`, an unfilled background just
        // showed the sheet's own default material instead, which reads as a
        // different color than GroupInfoView's popup right next to it (that
        // one has always painted this same grouped background itself). One
        // fill, used everywhere, is what makes the two popups match.
        ZStack {
            Color(uiColor: .systemGroupedBackground).ignoresSafeArea()
            scroll
        }
        // No `NavigationStack` of its own, and no hand-drawn back button:
        // this page is pushed onto the SAME stack the chat screen already
        // lives in (see ChatView's `.navigationDestination(isPresented:)`),
        // so the back chevron is the real system one — with the actual
        // long-press-to-preview-the-previous-screen behavior that no amount
        // of styling a custom button could ever reproduce, because that
        // feature belongs to genuine push/pop, not to how a button looks.
        .navigationBarTitleDisplayMode(.inline)
        // Hidden only on the iPhone push, where the photo needs to bleed
        // edge-to-edge behind a transparent bar. The iPad popup instead
        // wants the SAME plain, visible nav bar GroupInfoView's popup has —
        // this was the actual reason the two close buttons looked different
        // despite identical button code: one sat on real toolbar chrome, the
        // other floated bare with none.
        .toolbarBackground(floatingGlassCard ? .automatic : .hidden, for: .navigationBar)
        // Same rule ChatView's own comment documents: `.toolbar(_:for:.tabBar)`
        // only takes effect on whatever content is actually front-most.
        // While this page is pushed on top of the chat screen, THAT'S this
        // page, not ChatView underneath it — so this page has to re-declare
        // the same hidden/automatic state (still driven by the one shared
        // `TabBarVisibility.shared.hidden`), or the tab bar reappears the
        // moment this page becomes the visible view, with nothing else in
        // the stack still asserting it should stay hidden.
        .toolbar(tabBarVisibility.hidden ? .hidden : .automatic, for: .tabBar)
        .toolbar { overflowMenu }
        .task { await load() }
        .onAppear {
            if let chatId {
                muted = MuteStore.isMuted(chatId)
                disappearingTtlMs = DisappearingStore.ttlMs(chatId)
            }
        }
        .onDisappear { player.stop() }
        .confirmationDialog("Delete chat?", isPresented: $confirmDelete, titleVisibility: .visible) {
            Button("Delete for me", role: .destructive) { deleteChat(alsoForPeer: false) }
            Button("Delete for everyone", role: .destructive) { deleteChat(alsoForPeer: true) }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This removes the conversation with \(displayName).")
        }
        .confirmationDialog("Start a secret chat?", isPresented: $confirmSecret, titleVisibility: .visible) {
            Button("Send Request") { requestSecretChat() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("\(displayName) has to accept before the secret chat opens.")
        }
        .sheet(isPresented: $showDisappearing) {
            DisappearingPickerSheet(currentTtlMs: disappearingTtlMs) { ttl in
                setDisappearing(ttl)
            }
        }
        .alert("Something went wrong", isPresented: .init(
            get: { menuError != nil },
            set: { if !$0 { menuError = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(menuError ?? "")
        }
        .sheet(isPresented: $showPlaylist) {
            PeerPlaylistSheet(title: "\(displayName)'s playlist", tracks: tracks, fallbackArtworkURL: avatarURL)
                .environment(appState)
        }
        .fullScreenCover(item: $openPost) { post in
            PostDetailOverlay(post: post) { openPost = nil }
                .background(ClearCoverBackground())
        }
        .fullScreenCover(isPresented: Binding(
            get: { header.viewerOpen },
            set: { if !$0 { header.viewerOpen = false; header.reset() } }
        )) {
            ProfilePhotoViewer(
                avatarURL: avatarURL,
                title: displayName,
                onClose: { header.viewerOpen = false; header.reset() }
            )
            .background(ClearCoverBackground())
        }
    }

    // MARK: - Overflow menu
    //
    // Port of Android's `UserInfoScreen` AppDropdown (UserInfoScreen.kt:472):
    // Share, Edit, Mute/Unmute, Delete, Secret chat, Disappearing — same
    // order, same destructive styling on Delete, and the disappearing row
    // states its timer rather than just naming the feature, so the menu
    // answers "is it on?" without having to be opened.
    //
    // Separately-typed `ToolbarContent`: inlining items in `.toolbar { }`
    // can leave the compiler unable to pick between its `ViewBuilder` and
    // `ToolbarContentBuilder` overloads.
    @ToolbarContentBuilder
    private var overflowMenu: some ToolbarContent {
        ToolbarItem(placement: .topBarTrailing) {
            Menu {
                ShareLink(item: shareURL, message: Text("\(displayName) on Alline — \(handle)")) {
                    Label("Share", systemImage: "square.and.arrow.up")
                }
                if let onEditContact {
                    Button("Edit", systemImage: "square.and.pencil", action: onEditContact)
                }
                if chatId != nil {
                    Button(
                        muted ? "Unmute" : "Mute",
                        systemImage: muted ? "bell" : "bell.slash"
                    ) { toggleMute() }
                }
                Button("Secret Chat", systemImage: "lock") { confirmSecret = true }
                if chatId != nil {
                    Button(
                        disappearingTtlMs > 0
                            ? "Disappearing · \(Disappearing.label(disappearingTtlMs))"
                            : "Disappearing Messages",
                        systemImage: "timer"
                    ) { showDisappearing = true }
                    Divider()
                    Button("Delete Chat", systemImage: "trash", role: .destructive) {
                        confirmDelete = true
                    }
                }
            } label: {
                Label("More", systemImage: "ellipsis")
            }
        }
    }

    /// No public per-profile web page exists, so this shares the app itself
    /// alongside the handle in the message — the same fallback GroupInfoView
    /// uses when a space has no invite code, rather than a link that 404s.
    private var shareURL: URL { URL(string: "https://allinechat.com")! }

    private func toggleMute() {
        guard let chatId else { return }
        let next = !muted
        muted = next
        MuteStore.setMuted(chatId, muted: next)
        Haptics.selection()
        onMuteChanged?(next)
        guard let token = appState.authToken else { return }
        Task { _ = await NetworkAPI.shared.setChatMuted(chatId: chatId, muted: next, token: token) }
    }

    private func deleteChat(alsoForPeer: Bool) {
        guard let chatId, let token = appState.authToken else { return }
        Task {
            let ok = await NetworkAPI.shared.deleteChat(
                chatId: chatId, alsoForPeer: alsoForPeer, token: token
            )
            await MainActor.run {
                if ok {
                    MuteStore.setMuted(chatId, muted: false)
                    Haptics.success()
                    isPresented = false      // pop this page…
                    onChatDeleted?()         // …then let ChatView close the thread
                } else {
                    Haptics.error()
                    menuError = "The chat couldn't be deleted. Check your connection and try again."
                }
            }
        }
    }

    private func requestSecretChat() {
        Task {
            let ok = await SecretChatStore.shared.request(peer: username, appState: appState)
            await MainActor.run {
                if ok {
                    Haptics.success()
                    // The requester gets `secret_request_sent` over the
                    // socket, but only while it's connected — post it locally
                    // too so the inbox picks up the brand-new secret row
                    // either way.
                    NotificationCenter.default.post(
                        name: .allineSecretRequestSent, object: nil,
                        userInfo: ["peer": username]
                    )
                } else {
                    Haptics.error()
                    menuError = "The secret-chat request couldn't be sent. Check your connection and try again."
                }
            }
        }
    }

    private func setDisappearing(_ ttlMs: Int) {
        guard let token = appState.authToken else { return }
        Task {
            let ok = await NetworkAPI.shared.setDisappearing(
                peer: username, chatId: chatId, ttlMs: ttlMs, token: token
            )
            await MainActor.run {
                if ok {
                    disappearingTtlMs = ttlMs
                    if let chatId { DisappearingStore.setTtlMs(chatId, ttlMs) }
                    Haptics.success()
                } else {
                    Haptics.error()
                    menuError = "The timer couldn't be updated. Check your connection and try again."
                }
            }
        }
    }

    // MARK: - Scroll

    private var scroll: some View {
        ScrollView {
            VStack(spacing: 0) {
                headerBlock
                infoCard
                postsSection
                Spacer(minLength: 120)
            }
            .background(
                GeometryReader { proxy in
                    Color.clear.onChange(of: proxy.frame(in: .named("peer")).minY) { _, y in
                        atTop = y >= -0.5
                    }
                }
            )
        }
        .coordinateSpace(name: "peer")
        // The header itself needs to be free to render above the ScrollView's
        // own top edge once fully pulled open — otherwise the viewport clips
        // it at the safe-area line no matter what the header's own offset
        // math says, and "reaches the Dynamic Island" never actually shows.
        // The glass card isn't anchored to the physical screen edge at all
        // (it floats, inset by padding, inside ChatView's HStack), so there
        // is no real safe area for it to reach past — ignoring it there
        // would just fight the card's own bounds for no benefit.
        .ignoresSafeArea(edges: floatingGlassCard ? [] : .top)
        .scrollDisabled(header.stretch > 0)
        // Same nested-scroll stand-in as the You tab: read the drag here so a
        // pull past the top grows the photo instead of rubber-banding.
        .simultaneousGesture(
            DragGesture(minimumDistance: 4)
                .onChanged { value in
                    header.drag(value.translation.height - lastDrag, atTop: atTop)
                    lastDrag = value.translation.height
                }
                .onEnded { _ in
                    lastDrag = 0
                    header.settle()
                }
        )
    }

    private var headerBlock: some View {
        ProfileExpandingHeader(
            header: header,
            avatarURL: avatarURL,
            name: displayName,
            handle: handle,
            bio: bio,
            onPhotoTap: { if avatarURL?.isEmpty == false { header.viewerOpen = true } },
            showRing: StoryFeedState.shared.hasStory(username),
            subtitle: { onPhoto in AnyView(presenceLine(onPhoto: onPhoto)) },
            // The ScrollView now ignores the top safe area itself (see
            // `scroll`), so this header sits at the SAME coordinate origin
            // real safe-area-aware siblings do — pass the true inset, not 0.
            // The glass card has no physical safe area to align with (it's
            // a floating panel, not screen content), so a flat small gap
            // reads correctly there instead.
            safeTopOverride: floatingGlassCard ? 20 : UIApplication.shared.safeAreaTop,
            placeholder: {
                ZStack {
                    Rectangle().fill(
                        LinearGradient(colors: [.blue, .purple],
                                       startPoint: .topLeading, endPoint: .bottomTrailing)
                    )
                    Text(displayName.prefix(1).uppercased())
                        .font(.system(size: 40, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                }
            },
            musicLine: { onPhoto in
                if let song {
                    PeerMusicLine(track: song, onPhoto: onPhoto, fallbackArtworkURL: avatarURL) { showPlaylist = true }
                }
            }
        )
        .onAppear {
            // Android's two overrides for this page, not invented here.
            header.collapsible = false
            header.bottomGap = 92
        }
    }

    /// Android's `PeerPresenceLine` (UserInfoScreen.kt:538).
    private func presenceLine(onPhoto: Bool) -> some View {
        HStack(spacing: 5) {
            Circle()
                .fill(peerOnline ? Color.green : (onPhoto ? .white.opacity(0.5) : Color.secondary.opacity(0.5)))
                .frame(width: 7, height: 7)
            Text(peerOnline ? "Online" : lastSeenLabel)
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(peerOnline ? AnyShapeStyle(Color.green) : (onPhoto ? AnyShapeStyle(.white.opacity(0.7)) : AnyShapeStyle(.secondary)))
        }
    }

    private var lastSeenLabel: String {
        // The server's epoch marker means "this user has blocked you"; every
        // other value falls back to the vague label, same as Android.
        guard let lastSeenAt, !lastSeenAt.isEmpty,
              lastSeenAt != "1970-01-01T00:00:00.000Z" else { return "Offline" }
        return "Last seen recently"
    }

    // MARK: - Info card

    /// Bio only when they've set one — an empty Bio row on someone else's
    /// profile is noise, unlike on your own where it's a prompt (Android:1337).
    private var infoCard: some View {
        VStack(spacing: 0) {
            if !bio.isEmpty {
                InfoCardRow(systemImage: "text.quote", title: "Bio", value: bio)
                Divider().padding(.leading, 56)
            }
            Button {
                UIPasteboard.general.string = handle
                Haptics.success()
                withAnimation(.snappy) { copied = true }
                Task {
                    try? await Task.sleep(for: .seconds(1.6))
                    withAnimation(.snappy) { copied = false }
                }
            } label: {
                InfoCardRow(
                    systemImage: copied ? "checkmark.circle.fill" : "at",
                    title: "Username",
                    value: copied ? "Copied" : handle
                )
            }
            .buttonStyle(.plain)
            // The 30-digit code covering every device on both accounts — how
            // you know nobody was added in between.
            if let me = appState.currentUser?.username, me.caseInsensitiveCompare(username) != .orderedSame {
                Divider().padding(.leading, 56)
                NavigationLink {
                    SecurityCodeView(me: me, peer: username)
                        .environment(appState)
                } label: {
                    InfoCardRow(systemImage: "lock.shield", title: "Security code", value: "Verify")
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.vertical, 6)
        .background(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .fill(Color(uiColor: .secondarySystemGroupedBackground))
        )
        .padding(.horizontal, 20)
    }

    // MARK: - Posts

    private var postsSection: some View {
        VStack(spacing: 0) {
            HStack {
                Text("POSTS")
                    .font(.system(size: 12, weight: .semibold))
                    .kerning(0.6)
                    .foregroundStyle(.primary.opacity(0.4))
                Spacer()
            }
            .padding(.horizontal, 28)
            .padding(.top, 26)
            .padding(.bottom, 8)

            if posts.isEmpty {
                ContentUnavailableView(
                    "No posts yet",
                    systemImage: "camera",
                    description: Text("When \(displayName) posts, it shows up here.")
                )
                .padding(.vertical, 10)
            } else {
                PostsGrid(posts: posts) { openPost = $0 }
                    .padding(.horizontal, 20)
            }
        }
    }

    // MARK: - Actions

    private func load() async {
        guard let token = appState.authToken else { return }
        async let profileTask = NetworkAPI.shared.getPeerProfile(username: username, token: token)
        async let postsTask = NetworkAPI.shared.getPosts(username: username, token: token)
        let (fetched, fetchedPosts) = await (profileTask, postsTask)
        if let fetched {
            profile = fetched
            // Everything else that draws this face gets it for free.
            directory.note(username: fetched.username, name: fetched.name, avatar: fetched.avatar)
        }
        posts = fetchedPosts
    }
}

// MARK: - Peer music line

/// The song pill on someone else's profile. Mirrors `ProfileMusicLine`, but
/// driven by their published track rather than your own library.
struct PeerMusicLine: View {
    let track: ProfileMusicDTO
    let onPhoto: Bool
    /// The profile owner's photo — used as the Dynamic Island / lock-screen
    /// artwork when this particular track has no cover of its own.
    var fallbackArtworkURL: String? = nil
    let onOpenPlaylist: () -> Void

    @Environment(AppState.self) private var appState
    @State private var player = PeerMusicPlayer.shared

    var body: some View {
        HStack(spacing: 8) {
            Button {
                player.toggle(track, artworkURL: track.artUrl ?? fallbackArtworkURL, token: appState.authToken)
            } label: {
                ZStack {
                    Circle().fill(.black.opacity(0.35)).frame(width: 26, height: 26)
                    if player.loading && player.isCurrent(track) {
                        ProgressView().controlSize(.mini).tint(.white)
                    } else {
                        Image(systemName: player.isPlaying(track) ? "pause.fill" : "play.fill")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundStyle(.white)
                    }
                }
            }
            .buttonStyle(.plain)

            Text("\(track.title) — \(track.artist)")
                .font(.system(size: 12.5, weight: .medium, design: .rounded))
                .foregroundStyle(onPhoto ? AnyShapeStyle(.white) : AnyShapeStyle(Color.primary.opacity(0.6)))
                .lineLimit(1)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(
            Capsule().fill(onPhoto ? AnyShapeStyle(.white.opacity(0.18))
                                   : AnyShapeStyle(Color(uiColor: .secondarySystemGroupedBackground)))
        )
        .contentShape(Capsule())
        .onTapGesture { onOpenPlaylist() }
    }
}

// MARK: - Peer playlist

/// Their published songs. Read-only twin of `ProfilePlaylistSheet` — no
/// import, no reorder, no publish; tapping a row plays it.
struct PeerPlaylistSheet: View {
    let title: String
    let tracks: [ProfileMusicDTO]
    /// Same fallback as `PeerMusicLine` — the profile owner's photo, used when
    /// the tapped track has no cover of its own.
    var fallbackArtworkURL: String? = nil

    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    @State private var player = PeerMusicPlayer.shared

    var body: some View {
        NavigationStack {
            List {
                if tracks.isEmpty {
                    ContentUnavailableView(
                        "No music here…",
                        systemImage: "music.note.list",
                        description: Text("They haven't published any songs to their profile.")
                    )
                    .listRowBackground(Color.clear)
                } else {
                    ForEach(tracks) { track in
                        Button {
                            player.toggle(track, artworkURL: track.artUrl ?? fallbackArtworkURL, token: appState.authToken)
                        } label: {
                            HStack(spacing: 12) {
                                ZStack {
                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                        .fill(Color.accentColor.opacity(0.15))
                                        .frame(width: 44, height: 44)
                                    if player.loading && player.isCurrent(track) {
                                        ProgressView().controlSize(.small)
                                    } else {
                                        Image(systemName: player.isPlaying(track) ? "pause.fill" : "play.fill")
                                            .font(.system(size: 15, weight: .bold))
                                            .foregroundStyle(Color.accentColor)
                                    }
                                }
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(track.title.isEmpty ? "Untitled" : track.title)
                                        .font(.body.weight(.semibold))
                                        .lineLimit(1)
                                    Text(track.artist.isEmpty ? "Unknown artist" : track.artist)
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

// MARK: - Helpers

// File-private: GroupInfoView.swift already declares its own `nilIfBlank`,
// also file-private. Two internal copies would collide.
private extension String {
    /// Nil for an empty-or-whitespace string, so `??` chains read as intended.
    var nilIfBlank: String? {
        trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : self
    }
}
