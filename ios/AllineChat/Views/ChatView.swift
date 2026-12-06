//
//  ChatView.swift
//  AllineChat
//
//  Message thread. Bubbles use the iMessage-style tail shape (ported
//  from Android's IMessageTailShape), the background is the same
//  tiled SVG wallpaper as Android, and the composer has a + button
//  that opens a native PhotosPicker for image attachments.
//

import SwiftUI
import PhotosUI
import UniformTypeIdentifiers
import AVFoundation
import LocalAuthentication

struct ChatView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var viewModel: ChatViewModel
    @State private var draft: String = ""
    @State private var savedContact: SavedContact?
    @State private var showSaveContact = false
    @State private var showProfile = false
    @State private var tabBarVisibility = TabBarVisibility.shared

    // Photo picker state.
    @State private var pickerItems: [PhotosPickerItem] = []
    /// Photos waiting to be sent, shown as a strip above the composer.
    ///
    /// Replaces the old one-photo-at-a-time flow, where picking an image
    /// immediately opened a modal caption sheet. Staging them here instead
    /// means several can be queued and sent together, and any one of them
    /// can be dropped before sending.
    @State private var stagedPhotos: [StagedPhoto] = []

    // Fullscreen image viewer (zoom-in transition source namespace).
    @State private var fullscreenImage: FullscreenImageItem?
    @Namespace private var imageZoom

    // Video staging + playback.
    @State private var stagedVideo: StagedVideo?
    @State private var stagedVideoCaption: String = ""
    @State private var fullscreenVideo: VideoPlayerItem?

    // Group info + attachments + search + countdown events.
    @State private var showGroupInfo = false
    @State private var showAttachMenu = false
    /// Device-to-device messaging with no internet (the + menu's last entry).
    @State private var showOfflineMessaging = false
    @State private var showPhotoPicker = false
    @State private var showFileImporter = false
    @State private var pendingFileURL: URL?
    @State private var pendingFileName = ""
    @State private var pendingFileSize: Int64 = 0
    @State private var showFilePreview = false
    @State private var showSearch = false
    @State private var groupDetail: GroupDetails?
    @State private var firedEvent: GroupEvent?
    @State private var eventDismissed = false
    /// Non-nil while showing "that word is blocked" after a banned-keyword hit.
    @State private var bannedWordAlert: String?

    // Channels: comment threads + poll composer. Voice: recorder + mic prompt.
    @State private var commentsTarget: CommentsTarget?
    @State private var showPollComposer = false
    @State private var recorder = VoiceRecorder()
    @State private var micDenied = false
    // Channel subscriber actions: mute state + the owner DM this bar opens.
    @State private var channelMuted = false
    @State private var channelDM: ChannelDMTarget?

    let peer: String
    let chatId: String
    let peerAvatar: String?
    let peerStatus: String?
    let group: GroupInfo?
    /// Present the thread under a different identity than `peer`. Set when a
    /// channel opens a DM to its owner: the conversation really is with them,
    /// but it is shown as the channel, so nothing may fall back to the owner's
    /// username or avatar.
    let identity: ChatIdentity?
    /// This thread IS the secret chat with `peer` — a separate conversation
    /// with its own `chatId`, not a mode the ordinary chat toggles into. It
    /// changes how sends are addressed (by chatId, so the server routes them
    /// to the secret thread) and turns on the secret-chat defaults below.
    let isSecret: Bool
    /// Whoever raised the still-unanswered secret-chat request on this
    /// thread, lowercased — nil once it's settled. When it's me I'm waiting;
    /// when it's them, the pill offers Approve / Decline.
    let secretRequestFrom: String?
    /// This thread's disappearing timer as the opening row knew it, 0 when
    /// off — so the pull affordance doesn't offer to turn on something that
    /// is already on before the first refresh lands.
    let initialDisappearingTtlMs: Int

    /// Secret chats open veiled until Face ID / Touch ID passes (Android's
    /// secret-chat default #2). Device passcode is deliberately NOT accepted
    /// as a factor, matching Android's biometric-only prompt.
    @State private var secretUnlocked = false
    /// Why the veil is still up, when it isn't simply "hasn't asked yet".
    @State private var secretVeilReason: String?
    /// Surfaced when accepting or declining a secret chat fails.
    @State private var secretActionError: String?
    /// True while the screen is being recorded or mirrored. Android's
    /// secret-chat default #1 is FLAG_SECURE, which has NO iOS equivalent —
    /// nothing can stop a screenshot here. What iOS does expose is whether a
    /// capture is in progress, so a secret chat at least blanks itself while
    /// it's being recorded rather than pretending the protection exists.
    @State private var screenCaptured = false
    /// Live copy of `secretRequestFrom`, so answering the request updates
    /// this screen immediately instead of waiting for the inbox to refetch
    /// and rebuild it.
    @State private var secretRequestPending: String?

    // ── Pull past the bottom to arm the disappearing timer ──
    // Port of Android's `disappearingPull` (ChatScreen.kt:1131). At the end of
    // the thread, keep dragging UP: the messages come up with your finger and
    // the affordance is revealed in the gap underneath. Pull far enough and a
    // ring fills over one second; release a full ring to turn disappearing
    // messages on. Easing back down abandons it.
    @State private var pullPx: CGFloat = 0
    @State private var pullProgress: CGFloat = 0
    @State private var pullChargeTask: Task<Void, Never>?
    /// Set once the ring completes; the ONLY thing release checks. Kept
    /// separate from `pullProgress` because letting go snaps the overscroll
    /// back to zero immediately, which would wipe the progress before the
    /// release is even handled.
    @State private var pullCharged = false
    /// Live timer for this thread, 0 when off. Seeded from the row that
    /// opened us and kept current by `disappearing_changed`.
    @State private var disappearingTtlMs = 0

    /// Ring starts filling here; the affordance stops growing past
    /// `pullMaxPx`. Same numbers as Android (64dp / 112dp). No damping
    /// factor of our own — unlike Compose, the iOS scroll view's rubber band
    /// already applies exactly that to the overscroll we read.
    private let pullArmPx: CGFloat = 64
    private let pullMaxPx: CGFloat = 112
    /// Nothing is drawn until the pull passes this. Android can start
    /// revealing from the first pixel because a Compose list doesn't rubber-
    /// band on its own — every pixel there is deliberate. An iOS ScrollView
    /// bounces at the end of any flick, so without a floor the affordance
    /// flashed up on ordinary scrolling.
    private let pullRevealPx: CGFloat = 40

    /// Screen position of the end of the thread, and of the top of the
    /// composer. Their gap is what tells us the thread is at its end — see
    /// `threadAtEnd`.
    @State private var sentinelBottomY: CGFloat = 0
    @State private var composerTopY: CGFloat = 0
    /// Running drag translation, so each callback contributes only its delta.
    @State private var lastPullDrag: CGFloat = 0

    /// Routes `showProfile` to the push destination only when this chat is
    /// NOT in the iPad split-view detail column — see the `.inspector()`
    /// site below for the iPad half of this split.
    private var showProfilePush: Binding<Bool> {
        Binding(
            get: { horizontalSizeClass == .regular ? false : showProfile },
            set: { showProfile = $0 }
        )
    }
    private var showProfileInspector: Binding<Bool> {
        Binding(
            get: { horizontalSizeClass == .regular ? showProfile : false },
            set: { showProfile = $0 }
        )
    }

    /// Same iPhone/iPad split as the profile bindings above, for group info:
    /// a full-screen cover on iPhone, a small native floating window on iPad.
    private var showGroupInfoCover: Binding<Bool> {
        Binding(
            get: { horizontalSizeClass == .regular ? false : showGroupInfo },
            set: { showGroupInfo = $0 }
        )
    }
    private var showGroupInfoWindow: Binding<Bool> {
        Binding(
            get: { horizontalSizeClass == .regular ? showGroupInfo : false },
            set: { showGroupInfo = $0 }
        )
    }

    private var isGroup: Bool { group != nil }
    /// Upgrade-only: either the row we were opened from OR `GET /groups/:id`
    /// saying so makes this a channel. Never the reverse — a server that omits
    /// `isChannel` on one payload must not be able to demote a channel back
    /// into a writable group.
    private var isChannel: Bool { group?.isChannel == true || groupDetail?.isChannel == true }
    /// The channel owner, preferring the server's copy over the row's.
    private var channelCreator: String? {
        if let c = groupDetail?.creator, !c.isEmpty { return c }
        if let c = group?.creator, !c.isEmpty { return c }
        return nil
    }
    /// Channels are owner-broadcast: only the creator composes posts. If we
    /// can't establish who the owner is we stay read-only — guessing wrong
    /// that way only hides a composer; the other way lets a subscriber post
    /// into someone else's channel.
    private var canPost: Bool {
        guard isChannel else { return true }
        guard let owner = channelCreator else { return false }
        let me = appState.currentUser?.username ?? ""
        return owner.caseInsensitiveCompare(me) == .orderedSame
    }
    /// Polls live in plaintext spaces (channels + public groups); channels
    /// restrict creation to the owner.
    private var canCreatePoll: Bool {
        guard let group else { return false }
        if isChannel { return canPost }
        return (groupDetail?.visibility ?? group.visibility) == "public"
    }

    init(
        peer: String,
        chatId: String,
        peerAvatar: String? = nil,
        peerStatus: String? = nil,
        initialPending: Bool = false,
        iSentRequest: Bool = false,
        identity: ChatIdentity? = nil,
        isSecret: Bool = false,
        secretRequestFrom: String? = nil,
        initialDisappearingTtlMs: Int = 0
    ) {
        self.peer = peer
        self.chatId = chatId
        self.peerAvatar = peerAvatar
        self.peerStatus = peerStatus
        self.group = nil
        self.identity = identity
        self.isSecret = isSecret
        self.secretRequestFrom = secretRequestFrom
        self.initialDisappearingTtlMs = initialDisappearingTtlMs
        _viewModel = State(initialValue: ChatViewModel(
            peer: peer, chatId: chatId,
            initialPending: initialPending, iSentRequest: iSentRequest,
            isSecret: isSecret
        ))
    }

    init(group: GroupInfo) {
        self.peer = group.name
        self.chatId = group.id
        self.peerAvatar = group.avatar
        self.peerStatus = nil
        self.group = group
        self.identity = nil
        self.isSecret = false
        self.secretRequestFrom = nil
        self.initialDisappearingTtlMs = 0
        _viewModel = State(initialValue: ChatViewModel(group: group))
    }

    var body: some View {
        chatContent
            // iPad: profile opens as a small native floating window (a form-
            // sized `.sheet`, which iPadOS renders as a centered card with
            // its own chrome), not a panel that shoulders the chat aside —
            // see the `.navigationDestination` site below for the iPhone
            // half of this split, which stays a genuine push.
            .sheet(isPresented: showProfileInspector) {
                profileWindow
            }
            // Secret-chat default: the thread opens veiled until Face ID /
            // Touch ID passes. The veil is drawn OVER the real content
            // rather than replacing it, so nothing about the chat's own
            // state (scroll position, drafts, live socket) is torn down and
            // rebuilt by unlocking.
            .overlay { if isSecret && !secretUnlocked { secretVeil } }
            .overlay { if isSecret && secretCaptureActive { captureVeil } }
            .task(id: isSecret) { await unlockSecretChatIfNeeded() }
            .onAppear {
                if isSecret {
                    screenCaptured = UIScreen.main.isCaptured
                    secretRequestPending = secretRequestFrom
                }
            }
            .onReceive(NotificationCenter.default.publisher(
                for: UIScreen.capturedDidChangeNotification
            )) { _ in
                if isSecret { screenCaptured = UIScreen.main.isCaptured }
            }
    }

    /// Recording/mirroring is live — blank the thread until it stops.
    private var secretCaptureActive: Bool { screenCaptured && secretUnlocked }

    /// Non-nil while this secret thread's request is unanswered. `iAsked`
    /// picks which half of the pill to draw: my own pending request is a
    /// "waiting for them" note, theirs is an Approve / Decline prompt.
    private var secretPendingFrom: (from: String, iAsked: Bool)? {
        guard isSecret, let from = secretRequestPending, !from.isEmpty else { return nil }
        let me = appState.currentUser?.username.lowercased() ?? ""
        return (from, from.lowercased() == me)
    }

    private func answerSecretRequest(approve: Bool) {
        Task {
            if approve {
                let ok = await SecretChatStore.shared.approve(peer: peer, appState: appState)
                await MainActor.run {
                    if ok {
                        secretRequestPending = nil
                        Haptics.success()
                        NotificationCenter.default.post(name: .allineSecretApproved, object: nil,
                                                        userInfo: ["peer": peer])
                    } else {
                        // Previously a bare error haptic: the button appeared
                        // to do nothing at all, which is indistinguishable
                        // from "approving is broken".
                        Haptics.error()
                        secretActionError = "Couldn't accept the secret chat. \(displayName) may have cancelled the request, or you're offline."
                    }
                }
            } else {
                await SecretChatStore.shared.decline(peer: peer, appState: appState)
                await MainActor.run {
                    secretRequestPending = nil
                    Haptics.light()
                    NotificationCenter.default.post(name: .allineSecretDeclined, object: nil)
                    dismiss()
                }
            }
        }
    }

    private var captureVeil: some View {
        ZStack {
            Rectangle().fill(.regularMaterial).ignoresSafeArea()
            VStack(spacing: 12) {
                Image(systemName: "eye.slash.fill")
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(.tint)
                Text("Hidden while recording")
                    .font(.system(.headline, design: .rounded))
                Text("This secret chat stays covered until screen recording or mirroring stops.")
                    .font(.system(.subheadline, design: .rounded))
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .padding(32)
        }
    }

    /// Frosted cover shown until the biometric check passes. Deliberately
    /// offers no "skip" — the way past it is the back button, matching
    /// Android, where declining leaves the veil up.
    private var secretVeil: some View {
        ZStack {
            Rectangle().fill(.ultraThinMaterial).ignoresSafeArea()
            VStack(spacing: 14) {
                Image(systemName: "lock.fill")
                    .font(.system(size: 34, weight: .semibold))
                    .foregroundStyle(.tint)
                Text("Secret chat")
                    .font(.system(.title3, design: .rounded, weight: .bold))
                Text(secretVeilReason ?? "Verify it's you to read this conversation.")
                    .font(.system(.subheadline, design: .rounded))
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button("Unlock") {
                    Task { await unlockSecretChatIfNeeded(force: true) }
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .padding(.top, 4)
            }
            .padding(32)
        }
        // The veil covers the whole screen, chat header included — so the
        // real back chevron is underneath it and unreachable. Without this,
        // declining Face ID (or having none enrolled, which no longer fails
        // open) left the thread with no way out but killing the app.
        .overlay(alignment: .topLeading) {
            Button {
                dismiss()
            } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(.blue)
                    .frame(width: 40, height: 40)
                    .glassEffect(.regular.interactive(), in: Circle())
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .padding(.leading, 12)
            .accessibilityLabel("Back")
        }
    }

    /// Face ID / Touch ID and NOTHING else.
    ///
    /// `.deviceOwnerAuthenticationWithBiometrics` (never
    /// `.deviceOwnerAuthentication`) is what keeps the device passcode out of
    /// it, and blanking `localizedFallbackTitle` removes the fallback button
    /// the prompt would otherwise offer. Android makes the same call by never
    /// requesting DEVICE_CREDENTIAL.
    ///
    /// It does NOT fail open. An earlier version unlocked the chat when no
    /// biometrics were enrolled, which quietly turned "requires Face ID" into
    /// "requires Face ID, unless you have none" — the one case where the
    /// guarantee mattered most. Without biometrics the thread simply stays
    /// closed and says why.
    private func unlockSecretChatIfNeeded(force: Bool = false) async {
        guard isSecret, !secretUnlocked else { return }
        let ctx = LAContext()
        ctx.localizedFallbackTitle = ""
        var err: NSError?
        guard ctx.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &err) else {
            secretVeilReason = "This device has no Face ID or Touch ID set up. Secret chats can only be opened with biometrics."
            return
        }
        do {
            let ok = try await ctx.evaluatePolicy(
                .deviceOwnerAuthenticationWithBiometrics,
                localizedReason: "Verify it's you to read this conversation"
            )
            if ok {
                secretUnlocked = true
                secretVeilReason = nil
            }
        } catch {
            secretVeilReason = "Face ID didn't match. Tap Unlock to try again."
        }
    }

    /// Wrapped in its own `NavigationStack` (unlike the iPhone push, which
    /// rides ChatView's own stack) purely so this popup gets a real toolbar
    /// slot for the close button — the exact same `ToolbarItem` construct
    /// `GroupInfoView` uses, not a hand-placed overlay, so the two popups'
    /// close buttons are pixel-identical instead of two different things
    /// that happen to use the same SF Symbol.
    private var profileWindow: some View {
        NavigationStack {
            UserProfilePage(
                username: peer,
                peerOnline: viewModel.peerOnline,
                lastSeenAt: viewModel.peerLastSeenAt,
                seedAvatar: displayAvatar,
                seedName: displayName,
                isPresented: showProfileInspector,
                floatingGlassCard: true,
                chatId: chatId,
                onEditContact: { showProfile = false; showSaveContact = true },
                onMuteChanged: { m in viewModel.addMuteNotice(muted: m) },
                onChatDeleted: { dismiss() }
            )
            .environment(appState)
            .toolbar {
                // Same as GroupInfoView's close button — `Button(_:systemImage:)`
                // so the system builds, sizes and hit-tests a real Label-backed
                // button, instead of a bare `Image` label whose tap area is
                // only the glyph itself.
                ToolbarItem(placement: .topBarLeading) {
                    Button("Close", systemImage: "xmark") {
                        showProfileInspector.wrappedValue = false
                    }
                }
            }
        }
        .presentationSizing(.form)
        .presentationCornerRadius(28)
        .presentationDragIndicator(.hidden)
    }

    private var chatContent: some View {
        ZStack {
            ChatBackground()
            // Messages fill the whole screen and scroll BEHIND the glass
            // header + composer (which are safe-area insets), so you can
            // see bubbles refracting through the Liquid Glass.
            messageScroll
        }
        .safeAreaInset(edge: .top, spacing: 0) { header }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            bottomBar
                .background(
                    GeometryReader { g in
                        Color.clear.preference(
                            key: PullComposerKey.self,
                            value: g.frame(in: .global).minY
                        )
                    }
                )
        }
        // Where the composer actually starts — the line the thread rests on.
        //
        // This MUST come after the `.safeAreaInset` that installs the
        // composer. Preferences travel up the view tree, so an observer
        // attached earlier in the chain sits BELOW the bar in that tree and
        // never sees its value — which left `composerTopY` at zero and the
        // whole gesture inert.
        .onPreferenceChange(PullComposerKey.self) { y in
            composerTopY = y
        }
        // Hidden, not unset: the system still reads this as this screen's
        // title even though its own bar never draws it — it's what labels
        // the REAL back button (and the long-press stack preview) on
        // whatever gets pushed on top, e.g. the profile page.
        .navigationTitle(isGroup ? (group?.name ?? "Group") : displayName)
        // Hide the system nav bar — we draw our own header.
        .toolbar(.hidden, for: .navigationBar)
        // Tab-bar visibility MUST be read from here (the content actually on
        // screen) — it propagates up to the enclosing TabView via a
        // preference key, which setting it on the TabView itself does not
        // participate in. The VALUE, though, comes from TabBarVisibility,
        // which the presenting view (chats list / contacts / discover) flips
        // the instant its own navigation state changes — not gated by this
        // view's own appear/disappear, which is what raced the zoom
        // transition and caused the tab bar to reappear late.
        .toolbar(tabBarVisibility.hidden ? .hidden : .automatic, for: .tabBar)
        .sheet(isPresented: $showSaveContact) {
            SaveContactSheet(
                username: peer,
                existing: savedContact,
                onSaved: { contact in
                    savedContact = contact
                    showSaveContact = false
                }
            )
            .presentationDetents([.medium])
        }
        .sheet(item: $stagedVideo) { video in
            VideoPreviewSheet(
                staged: video,
                caption: $stagedVideoCaption,
                onSend: { sendStagedVideo(video) },
                onCancel: { stagedVideo = nil; stagedVideoCaption = "" }
            )
            .presentationDetents([.large])
        }
        .onChange(of: pickerItems) { _, picked in
            guard !picked.isEmpty else { return }
            // Clear the selection immediately so re-opening the picker starts
            // fresh, then stage each pick in the order it was chosen.
            pickerItems = []
            Task {
                for item in picked { await loadPickedMedia(item) }
            }
        }
        // Fullscreen image viewer with a native zoom transition from the
        // tapped bubble (iOS 18+ matchedTransitionSource / zoom).
        .fullScreenCover(item: $fullscreenImage) { item in
            FullscreenImageViewer(item: item)
                .navigationTransition(.zoom(sourceID: item.id, in: imageZoom))
        }
        .fullScreenCover(item: $fullscreenVideo) { item in
            VideoPlayerScreen(item: item)
        }
        // Peer profile. On iPhone: a genuine `NavigationStack` PUSH (this
        // view already lives in the stack ChatsListView/ContactsView/
        // DiscoverView owns), not a modal cover with a hand-drawn back
        // button standing in for one — that's what actually gets the real
        // system long-press-to-preview-the-previous-screen behavior.
        //
        // On iPad this chat sits in the split view's detail column with no
        // stack to push onto (and no back button — see the header above),
        // so profile instead opens as the `profileGlassCard` HStack sibling
        // in `body` above, which nudges the chat narrower rather than
        // covering it — the direct SwiftUI equivalent of the web app's own
        // right-side profile panel ("the chat shrinks to make room for it").
        .navigationDestination(isPresented: showProfilePush) {
            UserProfilePage(
                username: peer,
                peerOnline: viewModel.peerOnline,
                lastSeenAt: viewModel.peerLastSeenAt,
                seedAvatar: displayAvatar,
                seedName: displayName,
                isPresented: showProfilePush,
                chatId: chatId,
                onEditContact: { showProfile = false; showSaveContact = true },
                onMuteChanged: { m in viewModel.addMuteNotice(muted: m) },
                onChatDeleted: { dismiss() }
            )
            .environment(appState)
        }
        // ── Group info ──
        .fullScreenCover(isPresented: showGroupInfoCover) {
            if let group {
                GroupInfoView(
                    group: group,
                    messages: viewModel.messages.map {
                        GroupMediaMessage(id: $0.id, sender: $0.sender, text: viewModel.displayText($0), timestamp: $0.timestamp)
                    },
                    onSearch: { showSearch = true },
                    onLeft: { dismiss() },
                    onMuteChanged: { muted in viewModel.addMuteNotice(muted: muted) },
                    onDetailChanged: { d in
                        groupDetail = d
                        viewModel.applyGroupDetail(d)
                    }
                )
                .environment(appState)
            }
        }
        // iPad: same small native floating window as the profile popup.
        .sheet(isPresented: showGroupInfoWindow) {
            if let group {
                GroupInfoView(
                    group: group,
                    messages: viewModel.messages.map {
                        GroupMediaMessage(id: $0.id, sender: $0.sender, text: viewModel.displayText($0), timestamp: $0.timestamp)
                    },
                    onSearch: { showSearch = true },
                    onLeft: { dismiss() },
                    onMuteChanged: { muted in viewModel.addMuteNotice(muted: muted) },
                    onDetailChanged: { d in
                        groupDetail = d
                        viewModel.applyGroupDetail(d)
                    }
                )
                .environment(appState)
                .presentationSizing(.form)
                .presentationCornerRadius(28)
            }
        }
        // ── Attachments ──
        .sheet(isPresented: $showAttachMenu) {
            AttachmentMenuSheet(
                onGallery: { showPhotoPicker = true },
                onFiles: { showFileImporter = true },
                onMusic: { showFileImporter = true },
                onLocation: { showAttachMenu = false },
                onContacts: { showAttachMenu = false },
                onPoll: canCreatePoll ? { showPollComposer = true } : nil,
                onOffline: { showOfflineMessaging = true }
            )
        }
        .sheet(isPresented: $showOfflineMessaging) {
            OfflineMessagingSheet()
                .environment(appState)
        }
        // ── Channel: poll composer + comment threads ──
        .sheet(isPresented: $showPollComposer) {
            PollComposerSheet { question, options, multiple, quiz, correct in
                viewModel.createPoll(question: question, options: options,
                                     multiple: multiple, quiz: quiz, correct: correct)
            }
        }
        .fullScreenCover(item: $commentsTarget) { target in
            if let group {
                CommentsView(channel: group, post: target.post, postText: target.postText)
                    .environment(appState)
            }
        }
        // Channel → owner DM, worn as the channel.
        .fullScreenCover(item: $channelDM) { dm in
            NavigationStack {
                ChatView(
                    peer: dm.owner,
                    chatId: dm.owner,
                    peerAvatar: dm.channelAvatar,
                    identity: ChatIdentity(name: dm.channelName, avatar: dm.channelAvatar)
                )
                .environment(appState)
            }
        }
        .alert("Microphone access needed", isPresented: $micDenied) {
            Button("OK", role: .cancel) {}
        } message: {
            Text("Allow microphone access in Settings to record voice messages.")
        }
        .alert("Secret chat", isPresented: Binding(
            get: { secretActionError != nil },
            set: { if !$0 { secretActionError = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(secretActionError ?? "")
        }
        .alert("Message blocked", isPresented: Binding(
            get: { bannedWordAlert != nil },
            set: { if !$0 { bannedWordAlert = nil } }
        )) {
            Button("OK", role: .cancel) {}
        } message: {
            Text("\"\(bannedWordAlert ?? "")\" isn't allowed in this group.")
        }
        // Multi-select: several photos can be staged in one trip to the
        // library. `selectionBehavior: .ordered` so they stage in the order
        // they were tapped rather than library order.
        .photosPicker(
            isPresented: $showPhotoPicker,
            selection: $pickerItems,
            maxSelectionCount: 10,
            selectionBehavior: .ordered,
            matching: .any(of: [.images, .videos]),
            photoLibrary: .shared()
        )
        .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.item], allowsMultipleSelection: false) { result in
            if case let .success(urls) = result, let url = urls.first {
                pendingFileURL = url
                pendingFileName = url.lastPathComponent
                pendingFileSize = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize).flatMap { Int64($0) } ?? 0
                showFilePreview = true
            }
        }
        .sheet(isPresented: $showFilePreview) {
            FilePreviewSheet(initialName: pendingFileName, sizeBytes: pendingFileSize) { name, caption, skin in
                if let url = pendingFileURL {
                    viewModel.sendFile(localURL: url, displayName: name, size: pendingFileSize, caption: caption, skinImage: skin, appState: appState)
                }
                pendingFileURL = nil
            }
        }
        .sheet(isPresented: $showSearch) {
            ChatSearchSheet(messages: viewModel.messages.map {
                GroupMediaMessage(id: $0.id, sender: $0.sender, text: viewModel.displayText($0), timestamp: $0.timestamp)
            })
        }
        // ── Event "it's time" alert ──
        .alert(firedEvent?.title ?? "", isPresented: Binding(get: { firedEvent != nil }, set: { if !$0 { firedEvent = nil } })) {
            Button("OK") { firedEvent = nil }
        } message: {
            if let ev = firedEvent {
                Text("It's time for \(ev.title)\nYou are receiving this alert because you are in \(group?.name ?? "this") group.")
            }
        }
        .task(id: chatId) { await loadGroupEvent() }
        .task { await viewModel.start(appState: appState) }
        // The header pill falls back to the bare handle until the real name
        // is known. Whichever screen opened this chat may already have it
        // (ChatsListView primes the directory from /chats' displayName), but
        // a chat opened any other way — search, a deep link, this preview
        // hook — had nothing, and the pill sat on the @handle forever. One
        // per-peer lookup here means it's never left depending on the caller.
        .task(id: peer) {
            guard !isGroup, let token = appState.authToken else { return }
            await UserDirectory.shared.resolveNames(for: [peer], token: token)
        }
        // Same reasoning for a group: message bubbles show each sender's
        // real name + photo (see `senderDisplayName`/`senderAvatarURL`
        // below), not the bare @handle — which needs the directory primed
        // for every member, not just the one peer the 1:1 case above covers.
        .task(id: group?.id) {
            guard let group, let token = appState.authToken else { return }
            await UserDirectory.shared.resolveNames(for: group.members, token: token)
        }
        .onDisappear { viewModel.stop() }
        // Either side changed the timer — keep this thread's affordance and
        // menu row honest without a refetch.
        .onReceive(NotificationCenter.default.publisher(for: .allineDisappearingChanged)) { note in
            guard let id = note.userInfo?["chatId"] as? String, id == chatId,
                  let ttl = note.userInfo?["ttlMs"] as? Int else { return }
            withAnimation(.snappy) { disappearingTtlMs = ttl }
            DisappearingStore.setTtlMs(chatId, ttl)
        }
        .onAppear {
            savedContact = ContactsService.shared.savedContact(forUsername: peer)
            channelMuted = MuteStore.isMuted(chatId)
            // Prefer what the inbox row knew; fall back to the device mirror
            // so a thread opened from anywhere else still starts correct.
            disappearingTtlMs = initialDisappearingTtlMs > 0
                ? initialDisappearingTtlMs
                : DisappearingStore.ttlMs(chatId)
        }
    }

    /// An identity override outranks a saved contact name — the whole point
    /// is that the person behind this thread stays unnamed. Below that: a
    /// name you gave them, then their real profile name from the server, and
    /// only then the bare @handle.
    private var displayName: String {
        identity?.name
            ?? savedContact?.userChosenLabel
            ?? UserDirectory.shared.name(for: peer)
            ?? peer
    }
    private var displayAvatar: String? { identity?.avatar ?? peerAvatar ?? UserDirectory.shared.avatar(for: peer) }

    /// Same precedence as `displayName`, for a group message's sender
    /// instead of the 1:1 peer: a name you gave them beats their real
    /// profile name, which beats the bare @handle.
    private func senderDisplayName(_ username: String) -> String {
        ContactsService.shared.savedContact(forUsername: username)?.userChosenLabel
            ?? UserDirectory.shared.name(for: username)
            ?? username
    }
    private func senderAvatarURL(_ username: String) -> String? {
        UserDirectory.shared.avatar(for: username)
    }

    private var statusText: String {
        if viewModel.peerIsTyping { return "typing…" }
        if viewModel.peerOnline { return "Online" }
        // Offline: prefer the server's real lastSeenAt; fall back to the
        // latest message timestamp; never surface the chat-request state.
        let epochMarker = "1970-01-01T00:00:00.000Z"
        if let ls = viewModel.peerLastSeenAt, ls != epochMarker,
           let formatted = Self.lastSeen(from: ls) {
            return "Last seen \(formatted)"
        }
        if let ts = viewModel.messages.last?.timestamp,
           let formatted = Self.lastSeen(from: ts) {
            return "Last seen \(formatted)"
        }
        return "Last seen recently"
    }

    /// ISO-8601 timestamp → "12:27 PM" (today), "Yesterday 12:27 PM", or
    /// "Mar 14, 12:27 PM". Returns nil if the string isn't parseable.
    private static func lastSeen(from iso: String) -> String? {
        let parser = ISO8601DateFormatter()
        parser.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        let date = parser.date(from: iso)
            ?? { let p = ISO8601DateFormatter(); return p.date(from: iso) }()
        guard let date else { return nil }
        let cal = Calendar.current
        let time = date.formatted(.dateTime.hour().minute())
        if cal.isDateInToday(date) { return time }
        if cal.isDateInYesterday(date) { return "Yesterday \(time)" }
        return "\(date.formatted(.dateTime.month().day())), \(time)"
    }

    // MARK: - Header

    /// Custom nav: glass chevron (exit), a centered profile chip — the
    /// avatar overlapping a glass pill with the name + status — and a
    /// glass video-call button. Tapping the chip opens the save-contact
    /// sheet (where the old toolbar menu's actions now live).
    private var header: some View {
        // Real iMessage layout: a top row carrying just the back button and
        // (top-right) one merged call/video pill, then a SEPARATE centered
        // block below it — big avatar, small name pill underneath. Not one
        // inline row; the identity block is its own centered tier.
        VStack(spacing: -34) {
            // One container so the back button and the call pill are real
            // fluid Liquid Glass siblings — same render pass, so they can
            // morph into each other (e.g. the call pill sliding out for a
            // channel) instead of two independently-drawn static shapes.
            GlassEffectContainer(spacing: 10) {
                HStack(alignment: .center) {
                    // On iPad this chat sits in the split view's detail
                    // column, not pushed onto a stack — there's nothing
                    // for a back chevron to pop, and the chat list is
                    // already visible right there in the content column.
                    if horizontalSizeClass != .regular {
                        Button { dismiss() } label: {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 18, weight: .semibold))
                                .foregroundStyle(.blue)
                                .frame(width: 40, height: 40)
                                .glassEffect(.regular.interactive(), in: Circle())
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Back")
                    }

                    Spacer()

                    // Channels don't do calls — keep the slot so nothing else
                    // in the row reflows when it's hidden.
                    if !isChannel {
                        callPill
                    }
                }
            }

            if isGroup { groupChip } else { profileChip }
        }
        .padding(.horizontal, 12)
        .padding(.top, 0)
        .padding(.bottom, 4)
        // Soft white fade (no opaque bar) so messages melt out as they
        // scroll up behind the glass header.
        .background(
            LinearGradient(
                stops: [
                    .init(color: Color(uiColor: .systemBackground).opacity(1.0), location: 0),
                    .init(color: Color(uiColor: .systemBackground).opacity(0.92), location: 0.82),
                    .init(color: Color(uiColor: .systemBackground).opacity(0.0), location: 1),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea(edges: .top)
        )
    }

    /// Voice + video sharing ONE capsule rather than two floating circles —
    /// they're the same kind of action on the same person, and two separate
    /// discs read as two unrelated tools. No rule between the glyphs: the
    /// capsule already reads as one control, and the hairline only chopped it.
    private var callPill: some View {
        HStack(spacing: 0) {
            Button { isGroup ? startGroupCall(video: false) : startCall(video: false) } label: {
                Image(systemName: "phone.fill")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(.blue)
                    .frame(width: 44, height: 40)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isGroup ? "Group voice call" : "Voice call")

            Button { isGroup ? startGroupCall() : startCall(video: true) } label: {
                Image(systemName: "video.fill")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(.blue)
                    .frame(width: 44, height: 40)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isGroup ? "Group video call" : "Video call")
        }
        .glassEffect(.regular.interactive(), in: Capsule())
        .contentShape(Capsule())
    }

    private var profileChip: some View {
        // Real iMessage 1:1 header: a big centered avatar with a small,
        // content-hugging pill underneath — name + a trailing chevron
        // hinting it opens the contact card. Not inline, not full-width.
        // Under an identity override the chip is inert: its tap opens
        // SaveContactSheet, which would print the peer's real @username.
        Button { if identity == nil { showProfile = true } } label: {
            // ZStack rather than a VStack with spacing: the avatar needs to
            // sit IN FRONT of and overlapping the pill's top edge (declared
            // last so it draws on top), not just stacked above it.
            ZStack(alignment: .top) {
                HStack(spacing: 6) {
                    VStack(alignment: .center, spacing: 0) {
                        Text(displayName)
                            .font(.system(size: 15, weight: .bold, design: .rounded))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        // Presence line — no dot, just the label. When the peer
                        // goes offline the line pulls down: the old state
                        // ("Online") scrolls out while "Last seen …" drops in.
                        ZStack {
                            Text(statusText)
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(statusColor)
                                .lineLimit(1)
                                .fixedSize()
                                .id(statusText)
                                .transition(.push(from: .top).combined(with: .opacity))
                        }
                        .clipped()
                    }
                    Image(systemName: "chevron.right")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.tertiary)
                }
                .padding(.leading, 22)
                .padding(.trailing, 18)
                .padding(.vertical, 5)
                .glassEffect(.regular.interactive(), in: Capsule())
                .contentShape(Capsule())
                .animation(.easeInOut(duration: 0.28), value: statusText)
                // Pushes the pill down so the avatar's bottom edge sinks into
                // its top by ~16pt, like the screenshot.
                .padding(.top, 48)

                // `name:` drives the gradient-initial fallback, so it must be
                // the DISPLAYED name — otherwise a channel DM whose avatar
                // fails to load falls back to the owner's initial.
                AvatarView(name: displayName, avatarURL: displayAvatar, size: 60)
                    .shadow(color: .black.opacity(0.1), radius: 4, x: 0, y: 2)
                    // Only the avatar moves here — the pill's position (and
                    // therefore the overlap amount) is untouched.
                    .offset(y: -5)
            }
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("chatHeaderProfilePill")
    }

    /// Group header chip: group avatar + name + "N members".
    private var groupChip: some View {
        // Same centered-avatar-over-pill layout as profileChip.
        Button { showGroupInfo = true } label: {
            // Same overlap trick as profileChip: pill declared first (behind),
            // avatar declared last so it draws in front and sinks into it.
            ZStack(alignment: .top) {
                HStack(spacing: 6) {
                    VStack(alignment: .center, spacing: 0) {
                        Text(group?.name ?? "Group")
                            .font(.system(size: 15, weight: .bold, design: .rounded))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Text(isChannel
                             ? "\(compactCount(viewModel.memberCount)) subscriber\(viewModel.memberCount == 1 ? "" : "s")"
                             : "\(viewModel.memberCount) member\(viewModel.memberCount == 1 ? "" : "s")")
                            .font(.system(size: 11, weight: .medium))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .contentTransition(.numericText())
                            .animation(.snappy, value: viewModel.memberCount)
                    }
                    Image(systemName: "chevron.right")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.tertiary)
                }
                .padding(.leading, 22)
                .padding(.trailing, 18)
                .padding(.vertical, 5)
                .glassEffect(.regular.interactive(), in: Capsule())
                .contentShape(Capsule())
                .padding(.top, 48)

                GroupAvatarView(name: group?.name ?? "Group", avatarURL: group?.avatar, size: 60)
                    .shadow(color: .black.opacity(0.1), radius: 4, x: 0, y: 2)
                    .offset(y: -5)
            }
        }
        .buttonStyle(.plain)
    }

    private var statusColor: Color {
        if viewModel.peerIsTyping { return .blue }
        if viewModel.peerOnline { return Color(red: 0.137, green: 0.788, blue: 0.396) }
        return .secondary
    }

    private func startCall(video: Bool) {
        Haptics.light()
        CallManager.shared.startCall(peer: peer, video: video)
    }

    /// Group video call — rings every other member (uses the live roster).
    private func startGroupCall() {
        startGroupCall(video: true)
    }

    private func startGroupCall(video: Bool) {
        guard let group else { return }
        Haptics.light()
        let meLc = (appState.currentUser?.username ?? "").lowercased()
        let all = viewModel.liveMembers ?? group.members
        let members = all.filter { $0.lowercased() != meLc }
        guard !members.isEmpty else { return }
        GroupCallManager.shared.startGroupCall(members: members, groupName: group.name, video: video)
    }

    // MARK: - Scroll

    private var messageScroll: some View {
        GeometryReader { viewport in
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 4) {
                    if isChannel {
                        ChannelTopBanner(name: group?.name ?? "Channel")
                            .padding(.bottom, 4)
                    } else {
                        EncryptionHeader()
                            .padding(.bottom, 4)
                    }
                    ForEach(chatItems) { item in
                        switch item {
                        case .notice(let n):
                            NoticeRow(text: n.text, systemImage: n.systemImage)
                                .id(n.id)
                        case .message(let msg):
                            let mine = msg.isFromMe(currentUsername: appState.currentUser?.username ?? "")
                            let idx = viewModel.messages.firstIndex(where: { $0.id == msg.id }) ?? 0
                            MessageRow(
                                message: msg,
                                displayText: viewModel.displayText(msg),
                                replyText: viewModel.replyDisplay(msg),
                                isMine: mine,
                                isGroupStart: isGroupStart(at: idx),
                                isGroupEnd: isGroupEnd(at: idx),
                                isGroup: isGroup,
                                // Channels: no avatar gutter/name — the channel
                                // name renders INSIDE the bubble instead. The
                                // real name + photo, never the bare @handle.
                                senderName: (isGroup && !mine && !isChannel) ? senderDisplayName(msg.sender) : nil,
                                senderAvatarURL: (isGroup && !mine && !isChannel) ? senderAvatarURL(msg.sender) : nil,
                                status: viewModel.status(for: msg),
                                shouldAnimateEntry: viewModel.shouldAnimateEntry(msg.id),
                                zoomNamespace: imageZoom,
                                myUsername: appState.currentUser?.username ?? "",
                                channelName: isChannel ? (group?.name ?? "Channel") : nil,
                                uploadProgress: viewModel.uploadProgress[msg.id],
                                onReply: { viewModel.setReply(msg) },
                                onEdit: { startEditing(msg) },
                                onDelete: { viewModel.deleteMessage(msg) },
                                onOpenImage: { url, caption in
                                    fullscreenImage = FullscreenImageItem(url: url, caption: caption)
                                },
                                onOpenVideo: { url in
                                    fullscreenVideo = VideoPlayerItem(url: url)
                                },
                                onReact: { emoji in viewModel.react(msg, emoji: emoji) },
                                onVotePoll: { idx in viewModel.votePoll(msg, optionIndex: idx) },
                                onOpenComments: {
                                    commentsTarget = CommentsTarget(post: msg, postText: viewModel.displayText(msg))
                                }
                            )
                            .id(msg.id)
                        }
                    }
                    if viewModel.peerIsTyping {
                        TypingIndicator()
                            .id("typing")
                    }
                    // `Color.clear`, not `Spacer()`: a Spacer in a stack is a
                    // flexible zero-width element, and this needs a real,
                    // full-width frame for the GeometryReader below to
                    // measure reliably.
                    Color.clear
                        .frame(maxWidth: .infinity)
                        .frame(height: 8)
                        .id("bottom")
                        // Where the thread actually ends on screen.
                        .background(
                            GeometryReader { g in
                                Color.clear.preference(
                                    key: PullSentinelKey.self,
                                    value: g.frame(in: .global).maxY
                                )
                            }
                        )
                }
                .padding(.vertical, 12)
                .padding(.horizontal, 12)
            }
            // Keep the content pinned to the bottom: this is what makes a new
            // message (or the keyboard opening, or a bubble/image finishing its
            // layout) settle at the VERY bottom instead of landing short when
            // scrollTo fires before layout completes.
            .defaultScrollAnchor(.bottom)
            // The pull past the end IS the bounce, so it has to exist even in
            // a thread too short to scroll — otherwise the gesture is simply
            // dead in a new conversation, which is where someone is most
            // likely to reach for it.
            .scrollBounceBehavior(.always, axes: .vertical)
            .scrollDismissesKeyboard(.interactively)
            // Only on ARRIVAL. The merge also REMOVES rows (an optimistic echo
            // replaced by its server copy), and scrolling on those made the
            // view lurch for reasons the user never caused.
            .onChange(of: viewModel.messages.count) { old, new in
                if new > old { scrollToBottom(proxy) }
            }
            .onChange(of: viewModel.notices.count) { old, new in
                if new > old { scrollToBottom(proxy) }
            }
            .onChange(of: viewModel.peerIsTyping) {
                scrollToBottom(proxy)
            }
            .onAppear {
                proxy.scrollTo("bottom", anchor: .bottom)
            }
            .onPreferenceChange(PullSentinelKey.self) { y in
                sentinelBottomY = y
                noteScrollBottom(viewport.frame(in: .global), viewport.safeAreaInsets.bottom)
            }
            .onAppear {
                noteScrollBottom(viewport.frame(in: .global), viewport.safeAreaInsets.bottom)
            }
            // NO manual offset of the messages. Moving them here fought the
            // scroll view's own rubber band — the thread got displaced twice
            // and juddered. The gesture is tracked invisibly instead; the
            // only thing that appears is the affordance.
            .simultaneousGesture(
                DragGesture(minimumDistance: 12)
                    .onChanged { pullDragChanged($0.translation.height) }
                    .onEnded { _ in pullDragEnded() }
            )
            // Revealed in the space the bounce opens under the thread. The
            // scroll view's frame runs BEHIND the composer (that bar is a
            // `safeAreaInset`, which shrinks the safe area but not the
            // frame), so a plain bottom alignment puts this underneath it.
            // `safeAreaPadding` lifts it by exactly the composer + home
            // indicator, whatever they currently measure.
            .overlay(alignment: .bottom) {
                if pullPx >= pullRevealPx && pullEnabled {
                    disappearingPullAffordance
                        .safeAreaPadding(.bottom)
                        .padding(.bottom, 14)
                }
            }
        }
        }
    }

    // MARK: - Disappearing-messages pull

    /// Channels are broadcast spaces nobody should be able to time out with a
    /// drag; everywhere else the pull is available in BOTH directions.
    private var pullEnabled: Bool { !isChannel }

    /// The same pull turns the timer off again when it's already on, so the
    /// gesture that armed it is also the way back — otherwise the only route
    /// out is the profile menu, which is a strange place to have to go for
    /// something you switched on from here.
    private var pullTurnsOff: Bool { disappearingTtlMs > 0 }

    /// Is the thread showing its last message — the only place reaching
    /// further means "past the end" rather than "scroll down"?
    ///
    /// Measured from two view frames that cannot be misread: where the thread
    /// actually ends on screen, and where the composer actually starts. At
    /// rest the last message sits just above the composer; scrolled up, the
    /// end marker is far below it.
    ///
    /// Deliberately not `ScrollGeometry`: its contentOffset / contentInsets /
    /// containerSize relationship is ambiguous enough that two readings of
    /// Apple's own wording differ by the header's height — one armed the
    /// timer while sitting still, the other never triggered at all.
    private var threadAtEnd: Bool {
        guard composerTopY > 0, sentinelBottomY != 0 else { return false }
        return (composerTopY - sentinelBottomY) > -24
    }

    /// The bottom of the message list's *visible* area, in screen space:
    /// the scroll view's own frame less its safe-area inset, which is exactly
    /// where the composer begins.
    ///
    /// Measured from the scroll view rather than from the composer itself.
    /// The composer lives inside a `safeAreaInset`, and preferences emitted
    /// there do NOT reach the modified view's ancestors — that branch is not
    /// part of the subtree they propagate through. Its reading stayed 0
    /// forever, which silently made `threadAtEnd` false and swallowed every
    /// drag.
    private func noteScrollBottom(_ frame: CGRect, _ safeBottom: CGFloat) {
        // `frame.maxY` already IS that line: this GeometryReader sits inside
        // the ZStack the composer's `safeAreaInset` is applied to, so its own
        // bounds are already reduced by it. Subtracting `safeBottom` as well
        // double-counted the composer and pushed the line ~95pt too high, so
        // the end marker always looked as if it were below the visible area.
        _ = safeBottom
        if abs(frame.maxY - composerTopY) > 0.5 { composerTopY = frame.maxY }
    }

    /// Driven by a real drag, NOT by scroll overscroll.
    ///
    /// The overscroll version could never work: a chat short enough to fit on
    /// screen isn't scrollable at all (the accessibility tree reports the
    /// scroll bar as "1 page"), so there is no bounce to measure and the
    /// affordance was dead in exactly the threads most likely to have it
    /// used. Android has the same requirement and solves it the same way —
    /// its nested-scroll connection takes the leftover drag whether or not
    /// the list itself could scroll.
    private func pullDragChanged(_ translation: CGFloat) {
        guard pullEnabled else { return }
        let delta = translation - lastPullDrag
        lastPullDrag = translation
        if delta < 0 {
            // Reaching up past the end. Rubber-banded by half, like Android,
            // so it gets heavier the further it goes.
            guard threadAtEnd else { return }
            pullPx = min(pullPx - delta * 0.5, pullMaxPx)
        } else if pullPx > 0 {
            pullPx = max(0, pullPx - delta * 0.5)
        } else {
            return
        }
        if pullPx >= pullArmPx {
            if pullChargeTask == nil { startPullCharge() }
        } else {
            cancelPullCharge()
        }
    }

    private func pullDragEnded() {
        lastPullDrag = 0
        if pullCharged {
            pullCommit()
        } else {
            cancelPullCharge()
            withAnimation(.spring(response: 0.34, dampingFraction: 0.62)) { pullPx = 0 }
        }
    }

    /// Only a fully-charged ring commits. Idempotent: `cancelPullCharge`
    /// clears `pullCharged`, so the geometry path and the scroll-phase path
    /// can both call this without acting twice.
    private func pullCommit() {
        guard pullCharged else { return }
        let turningOff = pullTurnsOff
        cancelPullCharge()
        withAnimation(.spring(response: 0.32, dampingFraction: 0.7)) { pullPx = 0 }
        applyDisappearing(turningOff ? 0 : Disappearing.defaultTtlMs)
    }

    /// The ring charges only while the finger is held past the arm point.
    private func startPullCharge() {
        pullChargeTask = Task { @MainActor in
            let started = Date()
            while !Task.isCancelled {
                let elapsed = Date().timeIntervalSince(started)
                pullProgress = min(max(elapsed, 0), 1)
                if pullProgress >= 1 {
                    pullCharged = true
                    // Same "it landed" feedback a long press gives on Android.
                    Haptics.success()
                    break
                }
                try? await Task.sleep(for: .milliseconds(16))
            }
        }
    }

    private func cancelPullCharge() {
        pullChargeTask?.cancel()
        pullChargeTask = nil
        pullProgress = 0
        pullCharged = false
    }

    /// Optimistic, reverted on failure — the UI must never claim messages are
    /// timing out when the server didn't accept it.
    private func applyDisappearing(_ ttlMs: Int) {
        guard let token = appState.authToken else { return }
        let previous = disappearingTtlMs
        withAnimation(.snappy) { disappearingTtlMs = ttlMs }
        DisappearingStore.setTtlMs(chatId, ttlMs)
        Task {
            let ok = await NetworkAPI.shared.setDisappearing(
                peer: isGroup ? nil : peer, chatId: chatId, ttlMs: ttlMs, token: token
            )
            if !ok {
                await MainActor.run {
                    withAnimation(.snappy) { disappearingTtlMs = previous }
                    DisappearingStore.setTtlMs(chatId, previous)
                    Haptics.error()
                }
            }
        }
    }

    /// Lives in the gap the pulled-up thread opens underneath itself, so it's
    /// revealed by the gesture rather than floating over the messages.
    private var disappearingPullAffordance: some View {
        let charging = pullProgress > 0
        let ready = pullProgress >= 1
        // Ramps from the reveal floor to the arm point, not from zero — so it
        // fades in over the deliberate part of the pull instead of being
        // half-visible for the whole rubber band.
        let reveal = min(max((pullPx - pullRevealPx) / (pullArmPx - pullRevealPx), 0), 1)
        return VStack(spacing: 7) {
            ZStack {
                if charging {
                    Circle()
                        .stroke(Color.primary.opacity(0.18), lineWidth: 2)
                        .frame(width: 30, height: 30)
                    Circle()
                        .trim(from: 0, to: pullProgress)
                        .stroke(
                            ready ? Color(red: 0.137, green: 0.788, blue: 0.396) : Color.accentColor,
                            style: StrokeStyle(lineWidth: 2, lineCap: .round)
                        )
                        .frame(width: 30, height: 30)
                        .rotationEffect(.degrees(-90))
                }
                // `timer.slash` does not exist as an SF Symbol (it renders as
                // a blank placeholder); `clock.badge.xmark` does.
                Image(systemName: pullTurnsOff ? "clock.badge.xmark" : "timer")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(ready
                        ? AnyShapeStyle(Color(red: 0.137, green: 0.788, blue: 0.396))
                        : AnyShapeStyle(Color.primary.opacity(0.6)))
            }
            .frame(width: 30, height: 30)

            Text(pullLabel(ready: ready, charging: charging))
                .font(.system(size: 12, weight: .semibold, design: .rounded))
                .foregroundStyle(ready
                    ? AnyShapeStyle(Color(red: 0.137, green: 0.788, blue: 0.396))
                    : AnyShapeStyle(Color.primary.opacity(0.6)))
        }
        // Rises out of the gap as it opens.
        .offset(y: (1 - reveal) * 28)
        .opacity(reveal)
        .allowsHitTesting(false)
    }

    /// Android's three states, in the direction the pull is actually going.
    private func pullLabel(ready: Bool, charging: Bool) -> String {
        let what = pullTurnsOff ? "to turn off disappearing messages"
                                : "for disappearing messages"
        if ready { return "Release \(what)" }
        if charging { return "Hold \(what)" }
        return "Pull up \(what)"
    }

    /// Jump to the very bottom on a new/sent message. `defaultScrollAnchor(.bottom)`
    /// then keeps it pinned as the inserted row finishes laying out, so it
    /// settles at the true bottom rather than landing short.
    private func scrollToBottom(_ proxy: ScrollViewProxy) {
        withAnimation(.smooth(duration: 0.28)) {
            proxy.scrollTo("bottom", anchor: .bottom)
        }
    }

    /// Messages + centered notices merged into one timeline, sorted by
    /// timestamp. Bubble grouping (start/end) still indexes into
    /// `viewModel.messages`, so a notice renders between bubbles without
    /// disturbing their tail/name run.
    private var chatItems: [ChatItem] {
        var items = viewModel.messages.map { ChatItem.message($0) }
        items.append(contentsOf: viewModel.notices.map { ChatItem.notice($0) })
        return items.sorted { $0.timestamp < $1.timestamp }
    }

    /// A bubble is "group-end" (and therefore wears the tail) if it's
    /// either the last message or the next message has a different
    /// sender. Mirrors Android's BubbleFlags.isGroupEnd.
    private func isGroupEnd(at idx: Int) -> Bool {
        let msgs = viewModel.messages
        guard idx < msgs.count - 1 else { return true }
        return msgs[idx].sender != msgs[idx + 1].sender
    }

    /// A bubble is "group-start" (wears the sender name) if it's the first
    /// message or the previous one is from a different sender.
    private func isGroupStart(at idx: Int) -> Bool {
        let msgs = viewModel.messages
        guard idx > 0 else { return true }
        return msgs[idx].sender != msgs[idx - 1].sender
    }

    // MARK: - Bottom bar (composer vs. message-request states)

    @ViewBuilder
    private var bottomBar: some View {
        VStack(spacing: 0) {
            if !viewModel.deviceTrusted && !isChannel { deviceApprovalBanner }
            // Secret chat still waiting on an answer: the pill is the ONLY
            // place either side can settle it. It sits above the composer
            // rather than replacing it, because the thread is real either
            // way — it just has nothing in it until the request is granted.
            if let pending = secretPendingFrom {
                SecretRequestPill(
                    contactName: displayName,
                    waiting: pending.iAsked,
                    onApprove: { answerSecretRequest(approve: true) },
                    onDecline: { answerSecretRequest(approve: false) }
                )
                .padding(.bottom, 6)
            }
            if !stagedPhotos.isEmpty { stagedPhotoStrip }
            if isGroup, !isChannel, !mentionCandidates.isEmpty { mentionSuggestionStrip }
            // Groups are always an open thread — never a message request.
            if isGroup {
                if isChannel && !canPost {
                    channelActionBar
                } else {
                    composer
                }
            } else {
                switch viewModel.requestPhase {
                case .accepted:
                    composer
                case .sent:
                    requestSentBanner
                case .incoming:
                    acceptRequestBanner
                }
            }
        }
    }

    /// Subscribers can't post, so the composer slot carries the three things
    /// they CAN do: Share and Message as round balls either side of a wide,
    /// short Mute capsule.
    private var channelActionBar: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(spacing: 10) {
                ShareLink(item: channelShareURL,
                          subject: Text(group?.name ?? "Channel"),
                          message: Text("Join \"\(group?.name ?? "this channel")\" on Alline")) {
                    ChannelActionBall.Face(icon: "square.and.arrow.up.fill")
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Share channel")
                .simultaneousGesture(TapGesture().onEnded { Haptics.selection() })

                ChannelActionCapsule(
                    icon: channelMuted ? "bell.fill" : "bell.slash.fill",
                    label: channelMuted ? "Unmute" : "Mute",
                    action: toggleChannelMute
                )

                ChannelActionBall(
                    icon: "paperplane.fill",
                    label: "Message",
                    // The DM goes to the owner, but nothing in this bar or the
                    // thread it opens names them — see `openChannelDM`.
                    enabled: channelCreator != nil,
                    action: openChannelDM
                )
            }
            .padding(.horizontal, 16)
            .padding(.top, 6)
            .padding(.bottom, 8)
        }
    }

    /// Invite link when the channel has a join code, else the bare site — the
    /// same fallback GroupInfoView uses, so Share is never a dead button.
    private var channelShareURL: URL {
        let code = groupDetail?.inviteCode ?? group?.inviteCode
        if let code, !code.isEmpty, let url = URL(string: "https://u.allinechat.com/join/\(code)") {
            return url
        }
        return URL(string: "https://allinechat.com")!
    }

    private func toggleChannelMute() {
        let next = !channelMuted
        channelMuted = next
        Haptics.selection()
        MuteStore.setMuted(chatId, muted: next)
        guard let token = appState.authToken else { return }
        Task { _ = await NetworkAPI.shared.setChatMuted(chatId: chatId, muted: next, token: token) }
    }

    /// Open a 1:1 with the channel's owner, presented under the CHANNEL's name
    /// and avatar. The owner's own identity never appears.
    private func openChannelDM() {
        guard let owner = channelCreator, let group else { return }
        Haptics.light()
        channelDM = ChannelDMTarget(
            owner: owner, channelName: group.name, channelAvatar: group.avatar
        )
    }

    /// Shown while THIS device is still pending E2E approval. Explains why
    /// messages may read "[unable to decrypt]" and how to fix it.
    private var deviceApprovalBanner: some View {
        HStack(spacing: 10) {
            Image(systemName: "lock.trianglebadge.exclamationmark")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(.orange)
            VStack(alignment: .leading, spacing: 2) {
                Text("Approve this device for encryption")
                    .font(.system(size: 13, weight: .bold, design: .rounded))
                    .foregroundStyle(.primary)
                Text("Open Settings ▸ Devices on your main device and approve this one"
                     + (viewModel.deviceCode.map { " — code \($0)" } ?? "") + ".")
                    .font(.system(size: 11, design: .rounded))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(Color.orange.opacity(0.45), lineWidth: 1)
        )
        .padding(.horizontal, 12)
        .padding(.bottom, 4)
    }

    private var requestSentBanner: some View {
        VStack(spacing: 4) {
            Text("Message request sent")
                .font(.system(.subheadline, design: .rounded, weight: .bold))
                .foregroundStyle(.primary)
            Text("You'll be able to chat with \(displayName) after they accept your request")
                .font(.system(.caption, design: .rounded))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.vertical, 16)
        .glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    private var acceptRequestBanner: some View {
        HStack(spacing: 14) {
            Text("Accept this request?")
                .font(.system(.subheadline, design: .rounded, weight: .semibold))
                .foregroundStyle(.primary)
            Spacer()
            Button {
                Task { await viewModel.accept(appState: appState) }
            } label: {
                Text("Accept")
                    .font(.system(.subheadline, design: .rounded, weight: .bold))
                    .padding(.horizontal, 18)
                    .padding(.vertical, 8)
                    .background(Capsule().fill(Color.blue))
                    .foregroundStyle(.white)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    // MARK: - Staged photos

    /// Photos queued for sending, above the composer. Each carries its own
    /// remove button; the whole strip goes out together on send.
    private var stagedPhotoStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(stagedPhotos) { photo in
                    Image(uiImage: photo.image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 68, height: 68)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(Color.primary.opacity(0.12), lineWidth: 0.5)
                        )
                        .overlay(alignment: .topTrailing) {
                            Button {
                                removeStagedPhoto(photo)
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .symbolRenderingMode(.palette)
                                    .foregroundStyle(.white, .black.opacity(0.55))
                                    .font(.system(size: 19))
                            }
                            .buttonStyle(.plain)
                            .padding(3)
                            .accessibilityLabel("Remove photo")
                        }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 2)
        }
        .frame(height: 78)
        .transition(.opacity.combined(with: .move(edge: .bottom)))
    }

    private func removeStagedPhoto(_ photo: StagedPhoto) {
        // Cancel the in-flight encode: the photo is being discarded, so the
        // work behind it is dead too.
        photo.encode?.cancel()
        withAnimation(.snappy(duration: 0.22)) {
            stagedPhotos.removeAll { $0.id == photo.id }
        }
        Haptics.light()
    }

    /// Send every staged photo, oldest first, so they land in the order they
    /// were picked. Captions are gone: any text in the composer is sent as
    /// its own message afterwards (see `send()`).
    private func sendStagedPhotos() {
        let photos = stagedPhotos
        stagedPhotos = []
        for photo in photos {
            viewModel.sendImage(
                image: photo.image,
                originalData: photo.data,
                preEncoded: photo.encode,
                caption: "",
                appState: appState
            )
        }
    }

    // MARK: - Mentions

    /// The "@partial" token currently being typed at the end of the draft, if
    /// any — text after the last `@`. Not anchored to whitespace before the
    /// `@` on purpose: showing suggestions a beat too eagerly is harmless,
    /// since tapping one just replaces from that `@` to the end.
    private var activeMentionQuery: String? {
        guard let r = draft.range(of: "@[A-Za-z0-9_]*$", options: .regularExpression) else { return nil }
        return String(draft[r].dropFirst())
    }

    /// Group members matching the in-progress "@partial" token, myself excluded.
    private var mentionCandidates: [String] {
        guard let query = activeMentionQuery else { return [] }
        let me = appState.currentUser?.username.lowercased() ?? ""
        let members = viewModel.liveMembers ?? group?.members ?? []
        return members
            .filter { $0.lowercased() != me && (query.isEmpty || $0.lowercased().hasPrefix(query.lowercased())) }
            .sorted { $0.lowercased() < $1.lowercased() }
            .prefix(6)
            .map { $0 }
    }

    private func insertMention(_ username: String) {
        guard let r = draft.range(of: "@[A-Za-z0-9_]*$", options: .regularExpression) else { return }
        draft.replaceSubrange(r, with: "@\(username) ")
        Haptics.selection()
    }

    private var mentionSuggestionStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(mentionCandidates, id: \.self) { name in
                    Button { insertMention(name) } label: {
                        HStack(spacing: 6) {
                            AvatarView(name: name, size: 20)
                            Text("@\(name.lowercased())")
                                .font(.system(size: 13, weight: .semibold, design: .rounded))
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .glassEffect(.regular.interactive(), in: Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
        }
        .padding(.bottom, 6)
        .transition(.opacity)
    }

    // MARK: - Composer

    // Liquid Glass composer. A separate glass `+` button on the left,
    // then a single glass capsule holding the text field + send button.
    // No opaque `.bar` background — the glass floats over the wallpaper.
    private var composer: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(alignment: .bottom, spacing: 10) {
                Button { showAttachMenu = true } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(.blue)
                        .frame(width: 44, height: 44)
                        .glassEffect(.regular.interactive(), in: Circle())
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Add attachment")

                // Reply/edit header + text field share ONE glass capsule, so
                // the bar grows upward as a single piece (Android parity)
                // instead of a separate floating banner.
                VStack(spacing: 0) {
                    // Link preview banner — above the reply header, like Android.
                    // Gated by Chat Settings → Link previews.
                    if ChatPrefs.linkPreviews, let link = MessageAttachment.firstURL(in: draft) {
                        LinkPreviewCard(url: link, compact: true)
                            .padding(.horizontal, 8)
                            .padding(.top, 8)
                            .transition(.opacity)
                    }
                    if viewModel.replyingTo != nil || viewModel.editingMessage != nil {
                        composeContextHeader
                            .transition(.opacity)
                    }
                    if recorder.isRecording {
                        // Voice recording replaces the text field; the arrow sends the clip.
                        HStack(alignment: .bottom, spacing: 6) {
                            RecordingStrip(startedAt: recorder.startedAt) {
                                recorder.cancel()
                            }
                            Button {
                                finishVoice()
                            } label: {
                                Image(systemName: "arrow.up")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 32, height: 32)
                                    .background(Circle().fill(Color.blue))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Send voice message")
                            .padding(.trailing, 6)
                            .padding(.bottom, 6)
                        }
                    } else {
                    HStack(alignment: .bottom, spacing: 6) {
                        TextField("Message", text: $draft, axis: .vertical)
                            .lineLimit(1...6)
                            .textFieldStyle(.plain)
                            .padding(.vertical, 11)
                            .padding(.leading, 16)
                            .onChange(of: draft) {
                                // Chat Settings → Enter is send: a trailing newline
                                // (the Return key) sends instead of inserting a line.
                                if ChatPrefs.enterIsSend, draft.hasSuffix("\n") {
                                    draft = String(draft.dropLast())
                                    send()
                                    return
                                }
                                viewModel.userIsTyping(appState: appState, hasText: !draft.isEmpty)
                            }

                        // Send once there's something to send — text, staged
                        // photos, or an edit being saved; otherwise the slot
                        // shows the voice-message mic.
                        if !draft.trimmed().isEmpty || !stagedPhotos.isEmpty || viewModel.editingMessage != nil {
                            Button {
                                send()
                            } label: {
                                Image(systemName: viewModel.editingMessage != nil ? "checkmark" : "arrow.up")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 32, height: 32)
                                    .background(Circle().fill(Color.blue))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(viewModel.editingMessage != nil ? "Save edit" : "Send message")
                            .padding(.trailing, 6)
                            .padding(.bottom, 6)
                            .transition(.scale.combined(with: .opacity))
                        } else {
                            Button {
                                recorder.start(onDenied: { micDenied = true })
                            } label: {
                                Image(systemName: "mic.fill")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(.secondary)
                                    .frame(width: 32, height: 32)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Record voice message")
                            .padding(.trailing, 6)
                            .padding(.bottom, 6)
                            .transition(.scale.combined(with: .opacity))
                        }
                    }
                    .animation(.spring(response: 0.28, dampingFraction: 0.82), value: draft.trimmed().isEmpty)
                    .animation(.spring(response: 0.28, dampingFraction: 0.82), value: viewModel.editingMessage?.id)
                    }
                }
                // Rounded RECTANGLE (not a capsule) so the reply header +
                // multi-line drafts grow as a clean rectangle.
                .glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .contentShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                // Grow/shrink as one piece — critically damped (Android NoBouncy).
                .animation(.spring(response: 0.31, dampingFraction: 1.0), value: viewModel.replyingTo?.id)
                .animation(.spring(response: 0.31, dampingFraction: 1.0), value: viewModel.editingMessage?.id)
            }
            .padding(.horizontal, 12)
            .padding(.top, 6)
            .padding(.bottom, 8)
        }
      // Soft white fade rising behind the composer (no opaque bar) so
      // messages stay visible refracting through the glass.
      .background(
            LinearGradient(
                colors: [
                    Color(uiColor: .systemBackground).opacity(0.0),
                    Color(uiColor: .systemBackground).opacity(0.92),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea(edges: .bottom)
        )
    }

    /// Quoted-reply / editing strip that sits INSIDE the input capsule (above
    /// the text field), matching Android: a blue rail, "Replying to X" /
    /// "Reply to yourself" / "Editing message", the quoted preview, and an ✕.
    private var composeContextHeader: some View {
        let isEdit = viewModel.editingMessage != nil
        let me = appState.currentUser?.username ?? ""
        let rep = viewModel.replyingTo
        let title: String = {
            if isEdit { return "Editing message" }
            guard let rep else { return "" }
            return rep.sender.caseInsensitiveCompare(me) == .orderedSame
                ? "Reply to yourself" : "Replying to \(rep.sender)"
        }()
        let bodyText: String = {
            if isEdit { return viewModel.editingMessage.map { viewModel.displayText($0) } ?? "" }
            return rep.map { viewModel.displayText($0) } ?? ""
        }()
        return HStack(spacing: 10) {
            RoundedRectangle(cornerRadius: 2)
                .fill(Color.blue)
                .frame(width: 3, height: 34)
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                    .font(.system(size: 12, weight: .bold, design: .rounded))
                    .foregroundStyle(.blue)
                    .lineLimit(1)
                Text(MessageAttachment.previewText(bodyText))
                    .font(.system(size: 13, design: .rounded))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer()
            Button {
                draft = ""
                viewModel.cancelComposeContext()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
            }
            .buttonStyle(.plain)
        }
        .padding(.leading, 14)
        .padding(.trailing, 6)
        .padding(.top, 8)
        .padding(.bottom, 4)
    }

    // MARK: - Actions

    private func send() {
        let text = draft.trimmed()
        let hasPhotos = !stagedPhotos.isEmpty
        guard !text.isEmpty || hasPhotos else { return }
        // Owner command in a group: "?kick <username>" (also "/kick") removes a
        // member instead of sending a message. Server enforces owner-only.
        if isGroup, let target = parseKickCommand(text) {
            draft = ""
            Task { await kick(target) }
            return
        }
        // Enforced here, before the text is ever encrypted/dispatched — the
        // server can't see this group's plaintext to police it itself. Checked
        // before ANY of it goes out, so a blocked word doesn't leave the
        // photos already sent.
        if !text.isEmpty, let hit = viewModel.bannedKeywordHit(in: text) {
            Haptics.error()
            bannedWordAlert = hit
            return
        }
        Haptics.light()
        // Photos first, then the text as its OWN message — so it appears as a
        // separate bubble under the photos rather than as a caption baked
        // into the last one.
        if hasPhotos { sendStagedPhotos() }
        if !text.isEmpty {
            viewModel.send(text: text, appState: appState)
            draft = ""
        }
    }

    /// Returns the target username for a "?kick name" / "/kick name" command.
    private func parseKickCommand(_ text: String) -> String? {
        let lower = text.lowercased()
        for prefix in ["?kick ", "/kick "] where lower.hasPrefix(prefix) {
            var name = String(text.dropFirst(prefix.count)).trimmed()
            if name.hasPrefix("@") { name.removeFirst() }
            return name.isEmpty ? nil : name
        }
        return nil
    }

    private func kick(_ username: String) async {
        guard let group, let token = appState.authToken else { return }
        viewModel.markPendingKick(username) // before the request, to dedup the notice
        let result = await NetworkAPI.shared.removeGroupMember(groupId: group.id, member: username, token: token)
        await MainActor.run {
            if result != nil {
                viewModel.addKickNotice(target: username, success: true)
                Haptics.success()
            } else {
                viewModel.unmarkPendingKick(username)
                viewModel.addKickNotice(target: username, success: false)
                Haptics.error()
            }
        }
    }

    private func startEditing(_ msg: Message) {
        draft = viewModel.displayText(msg)
        viewModel.beginEdit(msg)
    }

    /// Stop the recorder and ship the clip (uploads → [VOICE]url|ms payload).
    private func finishVoice() {
        guard let clip = recorder.finish() else { return }
        Haptics.light()
        viewModel.sendVoice(fileURL: clip.url, durationMs: clip.durationMs, appState: appState)
    }

    /// Fetch the group's events and pop the in-app alert when the nearest one
    /// arrives while the chat is open. (Backgrounded devices get the FCM push.)
    private func loadGroupEvent() async {
        guard let group, let token = appState.authToken else { return }
        guard let detail = await NetworkAPI.shared.getGroupDetails(groupId: group.id, token: token) else { return }
        await MainActor.run {
            groupDetail = detail
            viewModel.applyGroupDetail(detail)
        }
        let now = Date().timeIntervalSince1970 * 1000
        guard let next = detail.events
                .filter({ ($0.targetMs ?? 0) > now })
                .min(by: { ($0.targetMs ?? 0) < ($1.targetMs ?? 0) }),
              let ms = next.targetMs else { return }
        let wait = ms / 1000 - Date().timeIntervalSince1970
        if wait > 0 {
            try? await Task.sleep(for: .seconds(min(wait, 86_400)))
            if Task.isCancelled { return }
        }
        await MainActor.run { firedEvent = next }
    }

    @MainActor
    private func loadPickedMedia(_ item: PhotosPickerItem) async {
        // Decide image vs video by the item's declared content types.
        let isVideo = item.supportedContentTypes.contains {
            $0.conforms(to: .movie) || $0.conforms(to: .audiovisualContent)
        }
        if isVideo {
            await loadPickedVideo(item)
        } else {
            await loadPickedImage(item)
        }
    }

    @MainActor
    private func loadPickedImage(_ item: PhotosPickerItem) async {
        guard let data = try? await item.loadTransferable(type: Data.self) else {
            print("🎞️ [Media] image load failed")
            return
        }
        // Decode off the main actor and only to preview size. `UIImage(data:)`
        // on the main actor inflated a 12 MP HEIC to a full bitmap exactly
        // where it blocks the UI — the hitch on every pick.
        let preview = await Task.detached(priority: .userInitiated) {
            ImageDownsampler.decode(data: data, maxPixel: 2048) ?? UIImage(data: data)
        }.value
        guard let preview else {
            print("🎞️ [Media] image decode failed")
            return
        }
        // Encode NOW, while the photo sits in the strip. By the time Send is
        // tapped the JPEG is in hand and the upload starts immediately.
        withAnimation(.snappy(duration: 0.25)) {
            stagedPhotos.append(StagedPhoto(
                image: preview,
                data: data,
                encode: Self.encodeTask(originalData: data, fallback: preview)
            ))
        }
    }

    /// Detached downsample + JPEG encode at the current HD setting.
    private static func encodeTask(originalData: Data?, fallback: UIImage) -> Task<ImageUploadPayload?, Never> {
        // Mobile-data rules can override the HD request: Data Saver,
        // "Downscale photos" and "Disable HD uploads" all exist to stop a
        // 4K JPEG going out over cellular, and Battery saver joins them.
        let budget = DataPrefs.uploadBudget(hdRequested: ChatPrefs.hdPhotoUpload)
        let maxPixel: CGFloat = budget.maxPixel
        let quality: CGFloat = budget.quality
        return Task.detached(priority: .userInitiated) {
            if let originalData,
               let fast = ImageDownsampler.jpegForUpload(data: originalData, maxPixel: maxPixel, quality: quality) {
                return fast
            }
            let resized = fallback.resizedForUpload(maxDimension: maxPixel)
            guard let bytes = resized.jpegData(compressionQuality: quality) else { return nil }
            return ImageUploadPayload(data: bytes, pixelSize: resized.pixelSize)
        }
    }

    @MainActor
    private func loadPickedVideo(_ item: PhotosPickerItem) async {
        // Prefer the file-URL transferable; fall back to raw bytes → temp
        // file (the custom Transferable can fail to match some video UTIs).
        var fileURL: URL?
        if let movie = try? await item.loadTransferable(type: Movie.self) {
            fileURL = movie.url
        } else if let data = try? await item.loadTransferable(type: Data.self) {
            let tmp = FileManager.default.temporaryDirectory
                .appendingPathComponent(UUID().uuidString + ".mov")
            try? data.write(to: tmp)
            fileURL = tmp
        }
        guard let fileURL else {
            print("🎞️ [Media] video load failed (no file URL)")
            Haptics.error()
            return
        }
        // Thumbnail is best-effort — if it fails we still let the user send
        // with a placeholder poster rather than dropping the video.
        let result = await VideoThumbnailer.make(url: fileURL)
        if result == nil { print("🎞️ [Media] thumbnail generation failed; using placeholder") }
        stagedVideoCaption = ""
        stagedVideo = StagedVideo(
            url: fileURL,
            thumbnail: result?.thumbnail ?? Self.placeholderPoster(),
            size: result?.size ?? .zero
        )
    }

    /// Solid poster used when we can't decode a video's first frame.
    private static func placeholderPoster() -> UIImage {
        let size = CGSize(width: 320, height: 240)
        return UIGraphicsImageRenderer(size: size).image { ctx in
            UIColor.darkGray.setFill()
            ctx.fill(CGRect(origin: .zero, size: size))
        }
    }

    private func sendStagedVideo(_ video: StagedVideo) {
        let caption = stagedVideoCaption
        stagedVideo = nil
        stagedVideoCaption = ""
        Haptics.light()
        viewModel.sendVideo(
            fileURL: video.url, thumbnail: video.thumbnail,
            size: video.size, caption: caption, appState: appState
        )
    }

}

// MARK: - Delivery status

/// The inputs needed to render my last message's delivery status. The
/// visible text is resolved against a live clock (see `text(now:)`) so it
/// can transition between states without the view model holding a timer:
///   • pending (still a `local-*` id) and < 3s old → show nothing
///   • pending and ≥ 3s old → "Queued" (no response from the connection yet)
///   • acked by the server (real id), not read → "Delivered"
///   • read by the peer → "Read • <when>" ("Just now" / "18:33" / "Sunday")
struct MessageStatusInput: Equatable {
    let isPending: Bool
    let readAtISO: String?
    let sentAtISO: String
    /// Group only: members (other than me) who have read this message. While
    /// some — but not all — have read, the view shows their avatars instead
    /// of any text.
    var groupReaders: [String] = []
    /// Group only: every other member has read this message.
    var everyoneRead: Bool = false

    func text(now: Date) -> String? {
        // Group, partially read → avatars are shown by the view, no text.
        if !everyoneRead && !groupReaders.isEmpty { return nil }
        // Read (1:1 peer read, or group everyone-read) → "Read • <when>".
        let isRead = everyoneRead || (readAtISO != nil && groupReaders.isEmpty)
        if isRead {
            if let readAtISO, let read = Self.parseISO(readAtISO) {
                return "Read • " + Self.relative(read, now: now)
            }
            return "Read • Just now"
        }
        if !isPending { return "Delivered" }
        if let sent = Self.parseISO(sentAtISO), now.timeIntervalSince(sent) >= 3 {
            return "Queued"
        }
        return nil   // within the first 3 seconds — show nothing
    }

    /// "Just now" (<1 min) → "18:33" (today) → "Sunday" (this week) → "Jun 12".
    static func relative(_ date: Date, now: Date) -> String {
        if now.timeIntervalSince(date) < 60 { return "Just now" }
        let cal = Calendar.current
        if cal.isDate(date, inSameDayAs: now) { return timeFmt.string(from: date) }
        let days = cal.dateComponents(
            [.day], from: cal.startOfDay(for: date), to: cal.startOfDay(for: now)
        ).day ?? 0
        if days < 7 { return weekdayFmt.string(from: date) }
        return dateFmt.string(from: date)
    }

    // ISO from the server carries fractional seconds; the optimistic local
    // timestamp doesn't — try both.
    static func parseISO(_ s: String) -> Date? {
        if let d = isoFrac.date(from: s) { return d }
        return isoPlain.date(from: s)
    }

    private static let isoFrac: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]; return f
    }()
    private static let isoPlain: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime]; return f
    }()
    private static let timeFmt: DateFormatter = {
        let f = DateFormatter(); f.dateFormat = "HH:mm"; return f
    }()
    private static let weekdayFmt: DateFormatter = {
        let f = DateFormatter(); f.dateFormat = "EEEE"; return f
    }()
    private static let dateFmt: DateFormatter = {
        let f = DateFormatter(); f.dateFormat = "MMM d"; return f
    }()
}

/// Renders `MessageStatusInput` with its own 1-second clock and a smooth
/// fade. It seeds from "nothing" on appear, so a freshly-composed row — e.g.
/// a just-delivered message that arrives as a brand-new row when the
/// optimistic local copy is swapped out — fades its label IN rather than
/// popping. State changes (Delivered → Read • <when>) cross-fade in place.
private struct DeliveryStatusView: View {
    let status: MessageStatusInput
    @State private var appeared = false

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            // Group, partially read → reader avatars; otherwise the text label.
            let showAvatars = !status.everyoneRead && !status.groupReaders.isEmpty
            let text = (appeared && !showAvatars) ? status.text(now: context.date) : nil
            ZStack(alignment: .trailing) {
                if showAvatars {
                    readerAvatars(status.groupReaders)
                        .transition(.opacity)
                } else if let text {
                    Text(text)
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(.secondary.opacity(0.9))
                        .contentTransition(.opacity)
                        .transition(.opacity)
                }
            }
            .animation(.easeInOut(duration: 0.45), value: text)
            .animation(.easeInOut(duration: 0.3), value: status.groupReaders)
        }
        .padding(.trailing, 4)
        // Breathing room below the label so a "Read" line under an earlier
        // message clears the next ("Delivered") bubble.
        .padding(.bottom, 7)
        .onAppear { appeared = true }
    }

    /// Tiny overlapping avatars of the group members who've read my message.
    private func readerAvatars(_ readers: [String]) -> some View {
        HStack(spacing: -5) {
            ForEach(readers.prefix(5), id: \.self) { name in
                AvatarView(name: name, avatarURL: nil, size: 16)
                    .overlay(Circle().stroke(Color(uiColor: .systemBackground), lineWidth: 1.5))
            }
        }
    }
}

// MARK: - Centered system notice

/// An ephemeral, centered status line in the thread ("X joined the group",
/// "You muted …"). Carries an ISO timestamp so it interleaves with messages.
struct ChatNotice: Identifiable, Hashable {
    let id: String
    let text: String
    let systemImage: String
    let timestamp: String

    init(id: String = UUID().uuidString, text: String, systemImage: String, timestamp: String) {
        self.id = id
        self.text = text
        self.systemImage = systemImage
        self.timestamp = timestamp
    }
}

/// Screen position of the end of the thread, and of the top of the composer.
/// The gap between them is how far the thread has been pulled past its end —
/// see `ChatView.threadAtEnd`, which explains why this is measured from
/// real view frames rather than from `ScrollGeometry`.
private struct PullSentinelKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}
private struct PullComposerKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}

/// A picked photo waiting in the composer's staging strip.
struct StagedPhoto: Identifiable {
    let id = UUID()
    /// Downsampled preview for the thumbnail and the optimistic bubble.
    let image: UIImage
    /// Original picked bytes, so the upload downsamples from the source
    /// rather than re-encoding the already-decoded preview.
    let data: Data?
    /// Encode kicked off at pick time, awaited at send time — so tapping
    /// send starts the upload with the JPEG already in hand.
    let encode: Task<ImageUploadPayload?, Never>?
}

/// One row in the merged timeline: a real message or a centered notice.
private enum ChatItem: Identifiable {
    case message(Message)
    case notice(ChatNotice)

    var id: String {
        switch self {
        case .message(let m): return "m_" + m.id
        case .notice(let n): return "n_" + n.id
        }
    }
    var timestamp: String {
        switch self {
        case .message(let m): return m.timestamp
        case .notice(let n): return n.timestamp
        }
    }
}

/// Centered E2E banner pinned at the very top of every thread.
private struct EncryptionHeader: View {
    var body: some View {
        VStack(spacing: 3) {
            Image(systemName: "lock.fill")
                .font(.system(size: 17, weight: .semibold))
                .padding(.bottom, 1)
            Text("Alline Chat")
                .font(.system(size: 14, weight: .bold, design: .rounded))
            Text("Encrypted")
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.secondary)
        }
        .foregroundStyle(.secondary)
        .frame(maxWidth: .infinity, alignment: .center)
        .padding(.vertical, 16)
    }
}

/// Channel threads open with a broadcast banner instead of the E2E header —
/// channel posts are public-by-design, not end-to-end encrypted.
private struct ChannelTopBanner: View {
    let name: String
    var body: some View {
        VStack(spacing: 3) {
            Image(systemName: "megaphone.fill")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(channelAccent(name))
                .padding(.bottom, 1)
            Text(name)
                .font(.system(size: 14, weight: .bold, design: .rounded))
            Text("Channel")
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.secondary)
        }
        .foregroundStyle(.secondary)
        .frame(maxWidth: .infinity, alignment: .center)
        .padding(.vertical, 16)
    }
}

/// The little centered capsule that renders a ChatNotice.
private struct NoticeRow: View {
    let text: String
    let systemImage: String

    var body: some View {
        HStack(spacing: 5) {
            Image(systemName: systemImage)
                .font(.system(size: 10, weight: .semibold))
            Text(text)
                .font(.system(size: 12, weight: .medium))
                .multilineTextAlignment(.center)
        }
        .foregroundStyle(.secondary)
        .padding(.horizontal, 12)
        .padding(.vertical, 5)
        .background(.ultraThinMaterial, in: Capsule())
        .frame(maxWidth: .infinity, alignment: .center)
        .padding(.vertical, 3)
        .transition(.opacity.combined(with: .scale(scale: 0.92)))
    }
}

// MARK: - Message row

/// Wraps a bubble in the row-level avatar + alignment chrome. Split
/// out of ChatView so SwiftUI can recompute just the row when a new
/// message lands.
private struct MessageRow: View {
    let message: Message
    /// Decrypted (or plaintext) body to render — never the raw ciphertext.
    let displayText: String
    /// Decrypted quoted-reply text, when this message is a reply.
    let replyText: String?
    let isMine: Bool
    let isGroupStart: Bool
    let isGroupEnd: Bool
    /// Whether this message belongs to a real group thread (not a 1:1) — a
    /// channel counts too, since `senderName` already excludes it there and
    /// mention highlighting is harmless even when nobody could be tagged.
    var isGroup: Bool = false
    /// Chat Settings → Message text size (12–24). Reactive via @AppStorage.
    @AppStorage("set.chat.slider.Message text size") private var msgTextSize: Double = 16
    /// Personalization → Larger emoji: render standalone-emoji messages big
    /// and bubble-less (1–3 emoji), iMessage/Telegram-style.
    @AppStorage("set.personalization.Larger emoji") private var largerEmoji = true
    /// In a group, the incoming sender's real display name (never the bare
    /// @handle) — drives both the name label (on the first bubble of their
    /// run) and the avatar's fallback initial (on the last).
    var senderName: String? = nil
    /// Their real profile photo, when the directory has one — nil falls
    /// back to `AvatarView`'s own gradient + initial.
    var senderAvatarURL: String? = nil
    /// Delivery status inputs for the last own message, else nil.
    let status: MessageStatusInput?
    /// True for a just-sent message that should play the pop-in entry animation.
    let shouldAnimateEntry: Bool
    let zoomNamespace: Namespace.ID
    /// For reaction highlighting ("did I react") and poll vote state.
    var myUsername: String = ""
    /// Non-nil in channels: the channel's name, rendered INSIDE the bubble
    /// (accent-coloured) with the views/comments footer.
    var channelName: String? = nil
    /// 0…1 while this message's attachment is still uploading.
    var uploadProgress: Double? = nil
    let onReply: () -> Void
    let onEdit: () -> Void
    let onDelete: () -> Void
    let onOpenImage: (URL, String) -> Void
    let onOpenVideo: (URL) -> Void
    var onReact: (String) -> Void = { _ in }
    var onVotePoll: (Int) -> Void = { _ in }
    var onOpenComments: () -> Void = {}

    /// 0 → 1 entry progress (scale 1.4→1, slide up, fade). Starts at 0 so an
    /// animating row's first frame is already in the "launched" state.
    @State private var entryProgress: CGFloat = 0
    /// Live horizontal offset while swiping the bubble to reply.
    @State private var dragX: CGFloat = 0
    // Matches Android: 56dp trigger, drag clamped to 160dp.
    private let swipeTrigger: CGFloat = 56
    private let swipeMax: CGFloat = 160

    /// Swipe-to-reply: drag the peer's bubble RIGHT, or my own bubble LEFT,
    /// past the threshold to start a reply. Horizontal-only so vertical drags
    /// still scroll the list.
    private var swipeToReply: some Gesture {
        DragGesture(minimumDistance: 18)
            .onChanged { value in
                guard abs(value.translation.width) > abs(value.translation.height) else { return }
                let dx = value.translation.width
                dragX = isMine ? max(-swipeMax, min(0, dx)) : min(swipeMax, max(0, dx))
            }
            .onEnded { _ in
                let fire = abs(dragX) >= swipeTrigger
                // Spring back with a little bounce (Android: MediumBouncy).
                withAnimation(.spring(response: 0.31, dampingFraction: 0.5)) { dragX = 0 }
                if fire {
                    Haptics.light()
                    onReply()
                }
            }
    }

    var body: some View {
        // 1:1: bubbles hug their side, no avatar gutter. Group: incoming
        // bubbles get a leading avatar gutter (sender's picture on the last
        // bubble of their run) + a name label on the first.
        VStack(alignment: isMine ? .trailing : .leading, spacing: 2) {
            // Group: sender name above the FIRST bubble of their run, aligned
            // past the avatar gutter.
            if let senderName, isGroupStart {
                Text(senderName)
                    .font(.system(size: 11, weight: .semibold, design: .rounded))
                    .foregroundStyle(senderColor(senderName))
                    .padding(.leading, 46)
            }
            HStack(alignment: .bottom, spacing: 6) {
                if isMine {
                    Spacer(minLength: 48)
                    bubble
                        .offset(x: dragX)
                        .gesture(swipeToReply)
                } else {
                    // Group avatar gutter: the picture sits on the LAST bubble
                    // of a sender's run; earlier rows reserve the space so the
                    // stacked bubbles stay aligned.
                    if let senderName {
                        if isGroupEnd {
                            AvatarView(name: senderName, avatarURL: senderAvatarURL, size: 30)
                        } else {
                            Color.clear.frame(width: 30, height: 30)
                        }
                    }
                    bubble
                        .offset(x: dragX)
                        .gesture(swipeToReply)
                    Spacer(minLength: 48)
                }
            }
            // Reply hint revealed as the bubble is swiped — a circle + reply
            // icon, on the side the bubble heads toward (Android parity:
            // leading for my messages, trailing for the peer's).
            .overlay(alignment: isMine ? .leading : .trailing) {
                let progress = Double(min(1, abs(dragX) / swipeTrigger))
                if abs(dragX) > 2 {
                    Image(systemName: "arrowshape.turn.up.left.fill")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(.blue.opacity(progress))
                        .frame(width: 32, height: 32)
                        .background(Circle().fill(Color.primary.opacity(0.06 * progress)))
                        .scaleEffect(0.8 + 0.2 * progress)
                        .padding(isMine ? .leading : .trailing, 8)
                }
            }
            // Delivery status under the last own message — plus "Read" under my
            // last *read* message (iMessage style). Its own view owns the clock
            // and the fade so the label animates in/out smoothly even when it's
            // a freshly-composed row.
            if let status {
                DeliveryStatusView(status: status)
            }
        }
        .frame(maxWidth: .infinity, alignment: isMine ? .trailing : .leading)
        // Pop-in entry (my just-sent messages), matching Android: scale
        // 1.4→1.0, slide up 110, fade — all PAINT-ONLY (scaleEffect/offset/
        // opacity don't touch layout), so the row sits in its final slot from
        // frame one and never fights the scroll. A gentle spring gives it bounce.
        .scaleEffect(shouldAnimateEntry ? 1.4 - 0.4 * entryProgress : 1,
                     anchor: isMine ? .bottomTrailing : .bottomLeading)
        .opacity(shouldAnimateEntry ? Double(entryProgress) : 1)
        .offset(y: shouldAnimateEntry ? 110 * (1 - entryProgress) : 0)
        .onAppear {
            guard shouldAnimateEntry, entryProgress == 0 else { return }
            withAnimation(.spring(response: 0.42, dampingFraction: 0.72)) { entryProgress = 1 }
        }
    }

    /// Stable per-sender accent for the name label (like other group apps).
    private func senderColor(_ name: String) -> Color {
        let palette: [Color] = [.blue, .purple, .pink, .orange, .teal, .indigo, .green, .red]
        let idx = abs(name.lowercased().hashValue) % palette.count
        return palette[idx]
    }

    /// The emoji I currently have on this message, if any.
    private var myCurrentReaction: String? {
        message.reactions.first { $0.value.contains { $0.caseInsensitiveCompare(myUsername) == .orderedSame } }?.key
    }

    @ViewBuilder
    private var bubble: some View {
        let attachment = MessageAttachment.parse(displayText)

        VStack(alignment: isMine ? .trailing : .leading, spacing: 3) {
            if message.isDeleted {
                ChatBubble(isMine: isMine, showTail: isGroupEnd) {
                    Text("Message deleted")
                        .italic()
                        .foregroundStyle(.secondary)
                }
            } else if let poll = message.poll {
                // Poll post (channels + public groups) — server tallies live.
                ChatBubble(isMine: isMine, showTail: isGroupEnd) {
                    VStack(alignment: .leading, spacing: 6) {
                        channelNameHeader
                        PollBubbleView(poll: poll, myUsername: myUsername, isMine: isMine, onVote: onVotePoll)
                        inBubbleMeta
                    }
                }
                .contextMenu { menu(text: poll.question, isMedia: true, imageURL: nil) }
            } else {
                switch attachment {
                case .text(let s):
                    if largerEmoji, replyText == nil, channelName == nil, let n = standaloneEmojiCount(s) {
                        // Standalone emoji — big and bubble-less (1 = biggest).
                        Text(s)
                            .font(.system(size: n == 1 ? 56 : n == 2 ? 46 : 38))
                            .padding(.vertical, 2)
                            .padding(.horizontal, 2)
                            .contextMenu { menu(text: s, isMedia: false, imageURL: nil) }
                    } else {
                        ChatBubble(isMine: isMine, showTail: isGroupEnd) {
                            VStack(alignment: .leading, spacing: 5) {
                                channelNameHeader
                                if let replyText { replyQuote(replyText) }
                                if let link = MessageAttachment.firstURL(in: s) {
                                    LinkPreviewCard(url: link).frame(maxWidth: 240)
                                }
                                Text(linkAttributedString(
                                    s, color: isMine ? .white : .blue,
                                    highlightMentions: isGroup,
                                    mentionColor: isMine ? .white : .orange
                                ))
                                    .font(.system(size: msgTextSize, design: .rounded))
                                inBubbleMeta
                            }
                        }
                        .contextMenu { menu(text: s, isMedia: false, imageURL: nil) }
                    }

                case .file(let url, let name, let size, let skin, let caption):
                    FileMessageBubble(url: url, name: name, size: size, skin: skin, caption: caption, isMine: isMine)
                        .contextMenu { menu(text: caption, isMedia: true, imageURL: nil) }

                case .image(let url, let size, let caption):
                    // Everything lives in ONE bubble: the photo, any text
                    // that came with it, the channel meta, and the
                    // reactions — stacked in that order, so the meta and
                    // reactions still read as sitting below the content.
                    ChatBubble(isMine: isMine, showTail: isGroupEnd) {
                        VStack(alignment: .leading, spacing: 6) {
                            channelNameHeader
                            if let replyText { replyQuote(replyText) }
                            // Age → Blur sensitive media. The gate and its
                            // cover already existed but nothing ever used
                            // them, so flagged media was shown to everyone.
                            SensitiveMediaGuard(url: url.absoluteString, isFromMe: isMine) {
                                ImageBubble(
                                    url: url,
                                    intrinsicSize: size,
                                    caption: "",
                                    isMine: isMine,
                                    showTail: false,
                                    onTap: { onOpenImage(url, caption) },
                                    uploadProgress: uploadProgress,
                                    chromeless: true
                                )
                            }
                            .matchedTransitionSource(id: url.absoluteString, in: zoomNamespace)
                            if !caption.isEmpty {
                                Text(linkAttributedString(
                                    caption, color: isMine ? .white : .blue,
                                    highlightMentions: isGroup,
                                    mentionColor: isMine ? .white : .orange
                                ))
                                .font(.system(size: msgTextSize, design: .rounded))
                            }
                            inBubbleMeta
                        }
                    }
                    .contextMenu { menu(text: caption, isMedia: true, imageURL: url) }

                case .video(let videoURL, let thumbURL, let size, let caption):
                    VideoBubble(
                        thumbURL: thumbURL,
                        intrinsicSize: size,
                        caption: caption,
                        isMine: isMine,
                        showTail: isGroupEnd,
                        onTap: { onOpenVideo(videoURL) }
                    )
                    .contextMenu { menu(text: caption, isMedia: true, imageURL: nil) }

                case .voice(let url, let durationMs):
                    ChatBubble(isMine: isMine, showTail: isGroupEnd) {
                        VStack(alignment: .leading, spacing: 5) {
                            channelNameHeader
                            VoiceMessageBubble(url: url, durationMs: durationMs, isMine: isMine)
                            inBubbleMeta
                        }
                    }
                    .contextMenu { menu(text: "", isMedia: true, imageURL: nil) }
                }

                // File and video keep their own bubble chrome, so their meta
                // and reactions still hang underneath. Every other kind now
                // carries both INSIDE the bubble via `inBubbleMeta`.
                if hasOwnChrome(attachment) {
                    if channelName != nil {
                        ChannelPostFooter(
                            views: message.views,
                            commentCount: message.commentCount,
                            commenters: message.commenters,
                            commentsOn: true,
                            isMine: isMine,
                            onOpenComments: onOpenComments
                        )
                        .padding(.horizontal, 4)
                    }
                    if !message.isDeleted && !message.reactions.isEmpty {
                        ReactionChips(reactions: message.reactions, myUsername: myUsername, isMine: isMine, onTap: onReact)
                    }
                }
            }
            // A standalone emoji has no bubble to put anything inside.
            if isStandaloneEmoji, !message.isDeleted, !message.reactions.isEmpty {
                ReactionChips(reactions: message.reactions, myUsername: myUsername, isMine: isMine, onTap: onReact)
            }
            if message.isEdited && !message.isDeleted {
                Text("edited")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
    }

    /// Channel views/comments and reaction chips, for placing INSIDE a
    /// bubble underneath its content. Both used to sit outside, under the
    /// bubble; they now belong to it.
    @ViewBuilder
    private var inBubbleMeta: some View {
        if channelName != nil {
            ChannelPostFooter(
                views: message.views,
                commentCount: message.commentCount,
                commenters: message.commenters,
                commentsOn: true,
                isMine: isMine,
                onOpenComments: onOpenComments
            )
        }
        if !message.isDeleted && !message.reactions.isEmpty {
            ReactionChips(
                reactions: message.reactions,
                myUsername: myUsername,
                isMine: isMine,
                onTap: onReact
            )
        }
    }

    private func isMediaAttachment(_ a: MessageAttachment) -> Bool {
        switch a {
        case .image, .video, .file: return true
        default: return false
        }
    }

    /// Bubbles that paint their own chrome and so can't host the meta row.
    private func hasOwnChrome(_ a: MessageAttachment) -> Bool {
        switch a {
        case .video, .file: return true
        default: return false
        }
    }

    /// The one case with no bubble at all — a big bubble-less emoji.
    private var isStandaloneEmoji: Bool {
        guard largerEmoji, replyText == nil, channelName == nil, !message.isDeleted,
              message.poll == nil, case .text(let s) = MessageAttachment.parse(displayText)
        else { return false }
        return standaloneEmojiCount(s) != nil
    }

    /// Channel posts: the channel's name inside the bubble, accent-coloured
    /// (Telegram style — replaces the sender name + avatar).
    @ViewBuilder
    private var channelNameHeader: some View {
        if let channelName {
            Text(channelName)
                .font(.system(size: 13, weight: .bold, design: .rounded))
                .foregroundStyle(isMine ? Color.white.opacity(0.95) : channelAccent(channelName))
        }
    }

    /// In-bubble quoted-reply block — a coloured rail + the quoted line.
    @ViewBuilder
    private func replyQuote(_ quoted: String) -> some View {
        HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 1.5)
                .fill(isMine ? Color.white.opacity(0.8) : Color.blue)
                .frame(width: 3)
            Text(MessageAttachment.previewText(quoted))
                .font(.system(size: 13, design: .rounded))
                .foregroundStyle(isMine ? Color.white.opacity(0.85) : Color.secondary)
                .lineLimit(2)
        }
        .padding(.vertical, 1)
    }

    /// The long-press menu. Mirrors Android's set (ChatScreen.kt:3881):
    /// Reply always; Copy/Edit on own text; Save/Share on images; Delete
    /// on own messages (destructive).
    @ViewBuilder
    private func menu(text: String, isMedia: Bool, imageURL: URL?) -> some View {
        // Telegram-style quick reactions across the top of the menu.
        ControlGroup {
            ForEach(quickReactions, id: \.self) { e in
                Button(e) { onReact(e) }
            }
        }
        .controlGroupStyle(.palette)
        if let mine = myCurrentReaction {
            Button { onReact(mine) } label: { Label("Remove reaction", systemImage: "face.dashed") }
        }

        Button { onReply() } label: { Label("Reply", systemImage: "arrowshape.turn.up.left") }

        if !isMedia {
            Button {
                UIPasteboard.general.string = text
                Haptics.selection()
            } label: { Label("Copy", systemImage: "doc.on.doc") }

            if isMine {
                Button { onEdit() } label: { Label("Edit", systemImage: "pencil") }
            }
        }

        if let imageURL {
            Button {
                ImageSaver.save(from: imageURL)
            } label: { Label("Save Image", systemImage: "square.and.arrow.down") }

            ShareLink(item: imageURL) { Label("Share Image", systemImage: "square.and.arrow.up") }
        }

        if isMine {
            Divider()
            Button(role: .destructive) { onDelete() } label: {
                Label("Delete", systemImage: "trash")
            }
        }
    }
}

// MARK: - Image bubble

private struct ImageBubble: View {
    let url: URL
    let intrinsicSize: CGSize?
    let caption: String
    let isMine: Bool
    let showTail: Bool
    var onTap: () -> Void = {}
    /// 0…1 while this bubble's photo is uploading; nil once it's hosted.
    var uploadProgress: Double? = nil
    /// Draw only the image — no bubble background, no tail — because a
    /// surrounding `ChatBubble` is already providing them.
    var chromeless: Bool = false

    // Chat Settings → Auto-download media. Your own sent images always render.
    @AppStorage("set.chat.Auto-download media") private var autoDownload = true
    @State private var loadRequested = false
    private var shouldLoad: Bool { autoDownload || isMine || loadRequested }

    private let maxWidth: CGFloat = 240
    private let maxHeight: CGFloat = 320

    /// Decode to roughly what the bubble occupies at 3×, not the photo's full
    /// resolution — a 4000 px JPEG in a 240 pt slot cost ~64 MB and a long
    /// main-thread decode on every appearance.
    private var decodePixels: CGFloat { max(sizing.width, sizing.height) * 3 }

    private var tapToLoad: some View {
        ZStack {
            Color(uiColor: .secondarySystemBackground)
            VStack(spacing: 6) {
                Image(systemName: "arrow.down.circle.fill").font(.system(size: 30)).foregroundStyle(.secondary)
                Text("Tap to load").font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Group {
                if let uploadProgress {
                    // Outgoing, still on the wire — real byte progress.
                    MediaLoadingBox(size: sizing, progress: uploadProgress)
                } else if shouldLoad {
                    CachedAsyncImage(url: url, maxPixel: decodePixels) { phase in
                        switch phase {
                        case .loading:
                            // Incoming — same box, indeterminate.
                            MediaLoadingBox(size: sizing, progress: nil)
                        case .success(let image):
                            image
                                .resizable()
                                .scaledToFill()
                                .transition(.opacity)
                        case .failure:
                            failed
                        }
                    }
                } else {
                    Button { loadRequested = true } label: { tapToLoad }
                        .buttonStyle(.plain)
                }
            }
            .frame(width: sizing.width, height: sizing.height)
            .clipped()
            .overlay(alignment: .bottomLeading) {
                if !caption.isEmpty {
                    Text(caption)
                        .font(.system(.subheadline, design: .rounded))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(
                            LinearGradient(
                                colors: [.clear, .black.opacity(0.5)],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        // `chromeless`: the photo is being placed INSIDE a real `ChatBubble`
        // alongside the text, footer and reactions, so it must not paint a
        // second bubble of its own — just the rounded image.
        .clipShape(RoundedRectangle(cornerRadius: chromeless ? 14 : 20))
        .background(
            Group {
                if !chromeless {
                    ChatBubbleBackground(
                        isMine: isMine,
                        showTail: showTail,
                        fill: isMine ? AnyShapeStyle(Color.blue) : AnyShapeStyle(Color(uiColor: .secondarySystemBackground))
                    )
                }
            }
        )
        .contentShape(RoundedRectangle(cornerRadius: chromeless ? 14 : 20))
        .onTapGesture { Haptics.light(); onTap() }
    }

    private var sizing: CGSize {
        if let s = intrinsicSize, s.width > 0, s.height > 0 {
            let ratio = s.height / s.width
            let w = min(maxWidth, s.width)
            let h = min(maxHeight, w * ratio)
            return CGSize(width: w, height: h)
        }
        return CGSize(width: maxWidth, height: maxWidth * 0.75)
    }

    private var placeholder: some View {
        ZStack {
            Color(uiColor: .tertiarySystemBackground)
            ProgressView()
        }
    }

    private var failed: some View {
        ZStack {
            Color(uiColor: .tertiarySystemBackground)
            Image(systemName: "photo.badge.exclamationmark")
                .font(.title2)
                .foregroundStyle(.secondary)
        }
    }
}


// MARK: - Standalone-emoji detection (Personalization → Larger emoji)

private extension Character {
    /// True for a grapheme that renders as emoji — including emoji-presentation
    /// scalars, ZWJ sequences, flags, and the common emoji blocks.
    var isEmoji: Bool {
        guard let first = unicodeScalars.first else { return false }
        if first.properties.isEmojiPresentation { return true }
        if first.properties.isEmoji && unicodeScalars.count > 1 { return true }
        switch first.value {
        case 0x1F000...0x1FAFF,            // pictographs, supplemental symbols
             0x2600...0x27BF,              // misc symbols + dingbats
             0x1F1E6...0x1F1FF,            // regional indicators (flags)
             0xFE00...0xFE0F,             // variation selectors
             0x2B00...0x2BFF, 0x2190...0x21FF:
            return true
        default:
            return false
        }
    }
}

/// If `raw` is nothing but 1–3 standalone emoji (spaces allowed), returns the
/// count; otherwise nil. Used to render emoji-only messages big + bubble-less.
private func standaloneEmojiCount(_ raw: String) -> Int? {
    let s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !s.isEmpty else { return nil }
    var count = 0
    for ch in s {
        if ch.isEmoji { count += 1 }
        else if ch == " " { continue }
        else { return nil }
    }
    return (1...3).contains(count) ? count : nil
}

// MARK: - Typing indicator

private struct TypingIndicator: View {
    @State private var phase: Int = 0

    var body: some View {
        HStack(spacing: 6) {
            HStack(spacing: 3) {
                ForEach(0..<3) { i in
                    Circle()
                        .fill(Color.secondary)
                        .frame(width: 6, height: 6)
                        .scaleEffect(phase == i ? 1.0 : 0.55)
                }
            }
            .padding(.vertical, 8).padding(.horizontal, 12)
            .background(
                ChatBubbleBackground(
                    isMine: false,
                    showTail: true,
                    fill: Color(uiColor: .secondarySystemBackground)
                )
            )
            Spacer()
        }
        .onAppear {
            Task {
                while !Task.isCancelled {
                    try? await Task.sleep(for: .milliseconds(300))
                    withAnimation(.easeInOut(duration: 0.3)) {
                        phase = (phase + 1) % 3
                    }
                }
            }
        }
    }
}

// MARK: - Save contact sheet

private struct SaveContactSheet: View {
    let username: String
    let existing: SavedContact?
    let onSaved: (SavedContact) -> Void

    @State private var displayName: String
    @State private var phone: String

    init(username: String, existing: SavedContact?, onSaved: @escaping (SavedContact) -> Void) {
        self.username = username
        self.existing = existing
        self.onSaved = onSaved
        _displayName = State(initialValue: existing?.displayName ?? username)
        _phone = State(initialValue: existing?.phone ?? "")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        AvatarView(name: existing?.displayName ?? username, size: 56)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("@\(username)")
                                .font(.system(.headline, design: .rounded))
                            Text("Alline contact")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                    }
                }

                Section("Display name") {
                    TextField("e.g. Mom", text: $displayName)
                        .textInputAutocapitalization(.words)
                }

                Section("Phone number (optional)") {
                    TextField("Phone", text: $phone)
                        .keyboardType(.phonePad)
                    Text("Required only if you want to push this contact out to the iOS Contacts app.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                if existing != nil {
                    Section {
                        Button(role: .destructive) {
                            ContactsService.shared.remove(username: username)
                            onSaved(SavedContact(username: username, displayName: username))
                        } label: {
                            Label("Remove saved contact", systemImage: "trash")
                        }
                    }
                }
            }
            .navigationTitle(existing == nil ? "Save Contact" : "Edit Contact")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }
                        .disabled(displayName.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }

    private func save() {
        let contact = SavedContact(
            username: username,
            displayName: displayName.trimmingCharacters(in: .whitespaces),
            phone: phone.trimmingCharacters(in: .whitespaces).isEmpty ? nil : phone
        )
        ContactsService.shared.save(contact)
        Haptics.success()
        onSaved(contact)
    }
}

// MARK: - View model

@MainActor
@Observable
final class ChatViewModel {
    enum RequestPhase { case accepted, sent, incoming }

    var messages: [Message] = []
    /// Centered, ephemeral system notices interleaved with messages (joins,
    /// leaves, mute changes). Not persisted — they live for the session.
    var notices: [ChatNotice] = []
    /// Live group membership, updated from `group_updated`. Falls back to the
    /// members the group opened with until the first update arrives.
    var liveMembers: [String]?
    var memberCount: Int { liveMembers?.count ?? group?.members.count ?? 0 }
    /// Lower-cased member set we last knew, for diffing joins/leaves.
    private var knownMembers: [String] = []
    /// Members I'm kicking — suppresses the auto "X left" notice for them on my
    /// own client (I get a "You removed @x" instead). Lower-cased.
    private var pendingKicks: Set<String> = []
    var peerIsTyping = false
    var isUploadingImage = false
    /// Message id → 0…1 of its attachment uploaded. Present only while in
    /// flight; drives the loading box on that bubble.
    var uploadProgress: [String: Double] = [:]
    /// .accepted = normal composer; .sent = I requested (blocked);
    /// .incoming = they requested (show Accept).
    var requestPhase: RequestPhase = .accepted

    /// Live presence for the peer (header dot + "Online"/"Last seen …").
    var peerOnline = false
    var peerLastSeenAt: String?

    /// False while THIS device is still pending approval — peers can't wrap
    /// E2E messages to it, so we surface an "approve this device" hint.
    var deviceTrusted = true
    var deviceCode: String? { CryptoSession.shared.ownDeviceCode }

    /// Compose-bar context: a message we're replying to, or one we're
    /// editing in place. Mutually exclusive (setting one clears the other).
    var replyingTo: Message?
    var editingMessage: Message?

    private let peer: String
    private let chatId: String
    private var chatIdForAccept: String
    private var myUsername: String?
    /// Non-nil → this is a group thread (addressed by chatId, fanned out).
    let group: GroupInfo?
    var isGroup: Bool { group != nil }
    /// This thread is the SECRET chat with `peer`. Like a group it's
    /// addressed by chatId on the wire (the server matches the secret thread
    /// before the group one), because `recipient`-addressed sends would land
    /// in the ordinary conversation with the same person instead.
    private(set) var isSecret = false
    /// Filled from `GET /groups/:id`; kept separate from `group` (whatever the
    /// row that opened us knew) so the two can be OR'd.
    private var serverIsChannel = false
    private var serverVisibility: String?
    var isChannel: Bool { group?.isChannel == true || serverIsChannel }
    /// Channels + public groups are PLAINTEXT spaces — the server must read
    /// them (view counts, poll tallies, public preview), so sends skip E2E.
    private var plaintextSpace: Bool {
        guard let group else { return false }
        return isChannel || (serverVisibility ?? group.visibility) == "public"
    }

    /// Reconcile against the server's copy. Upgrade-only on the channel flag:
    /// encrypting a post into a channel corrupts it for every subscriber, so a
    /// payload that merely omits `isChannel` must never clear one we had.
    func applyGroupDetail(_ detail: GroupDetails) {
        if detail.isChannel { serverIsChannel = true }
        if let v = detail.visibility, !v.isEmpty { serverVisibility = v }
        bannedKeywords = detail.bannedKeywords
    }

    /// Owner-set words that block a send in this group — see GroupSettingsView.
    private(set) var bannedKeywords: [String] = []

    /// The first banned keyword found in `text` (case-insensitive, whole
    /// substring match), or nil if it's clear to send.
    func bannedKeywordHit(in text: String) -> String? {
        guard isGroup, !bannedKeywords.isEmpty else { return nil }
        let lower = text.lowercased()
        return bannedKeywords.first { lower.contains($0) }
    }

    /// "@username" tokens in `text` that match a real, current group member —
    /// sent alongside the (possibly encrypted) body so the server can push a
    /// mute-bypassing notification to exactly the people tagged, without ever
    /// needing to read the message itself.
    private func extractMentions(in text: String) -> [String] {
        guard let group, let regex = Self.mentionRegex else { return [] }
        let members = Dictionary(uniqueKeysWithValues: (liveMembers ?? group.members).map { ($0.lowercased(), $0) })
        guard !members.isEmpty else { return [] }
        let ns = text as NSString
        var found: Set<String> = []
        regex.enumerateMatches(in: text, range: NSRange(location: 0, length: ns.length)) { match, _, _ in
            guard let match, match.numberOfRanges > 1 else { return }
            let token = ns.substring(with: match.range(at: 1)).lowercased()
            if members[token] != nil { found.insert(token) }
        }
        return Array(found)
    }
    private static let mentionRegex = try? NSRegularExpression(pattern: "@([A-Za-z0-9_]+)")
    /// Channel post ids already reported to view_posts this session.
    private var reportedViews: Set<String> = []
    /// Decrypted display text keyed by message id (computed once on merge).
    private var displayTexts: [String: String] = [:]
    /// Decrypted quoted-reply text keyed by message id.
    private var replyTexts: [String: String] = [:]
    /// Message ids that should play the pop-in entry animation (my sends).
    /// Kept for the session (cleared on chat exit); the flag is handed from a
    /// `local-*` id to its server id when the echo arrives (see applyMerge).
    private var animateEntryIds: Set<String> = []
    private var pollTask: Task<Void, Never>?
    private var socketTasks: [Task<Void, Never>] = []
    private var typingClearTask: Task<Void, Never>?
    private var lastTypingEmit = Date.distantPast

    init(
        peer: String, chatId: String,
        initialPending: Bool = false, iSentRequest: Bool = false,
        isSecret: Bool = false
    ) {
        self.peer = peer
        self.chatId = chatId
        self.chatIdForAccept = chatId
        self.group = nil
        self.isSecret = isSecret
        if initialPending {
            self.requestPhase = iSentRequest ? .sent : .incoming
        }
    }

    init(group: GroupInfo) {
        self.peer = group.name
        self.chatId = group.id
        self.chatIdForAccept = group.id
        self.group = group
        self.requestPhase = .accepted
        self.knownMembers = group.members.map { $0.lowercased() }
    }

    // MARK: - System notices (centered status)

    private func nowISO() -> String {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f.string(from: Date())
    }

    /// Apply a live group update: refresh the member count and emit
    /// "X joined / X left" notices for the delta (never for myself).
    func applyGroupUpdate(_ u: GroupUpdate) {
        guard u.chatId == chatId else { return }
        let meLc = myUsername?.lowercased() ?? ""
        let newLc = u.participants.map { $0.lowercased() }
        let oldLc = liveMembers?.map { $0.lowercased() } ?? knownMembers

        let joined = newLc.filter { !oldLc.contains($0) }
        let left = oldLc.filter { !newLc.contains($0) }
        for j in joined where j != meLc {
            let name = u.participants.first { $0.lowercased() == j } ?? j
            notices.append(ChatNotice(text: "\(name) joined the group",
                                      systemImage: "person.fill.badge.plus", timestamp: nowISO()))
        }
        for l in left where l != meLc {
            // I kicked them → I already show "You removed @x"; skip "x left".
            if pendingKicks.remove(l) != nil { continue }
            notices.append(ChatNotice(text: "\(l) left the group",
                                      systemImage: "person.fill.badge.minus", timestamp: nowISO()))
        }
        liveMembers = u.participants
        knownMembers = newLc
    }

    /// Mark a member as being kicked by me (call BEFORE the remove request so the
    /// incoming group_updated suppresses the "x left" notice for them).
    func markPendingKick(_ username: String) { pendingKicks.insert(username.lowercased()) }
    func unmarkPendingKick(_ username: String) { pendingKicks.remove(username.lowercased()) }

    /// Notice shown to the kicker after a `?kick` command.
    func addKickNotice(target: String, success: Bool) {
        let name = target.lowercased()
        notices.append(ChatNotice(
            text: success ? "You removed @\(name)" : "Couldn’t remove @\(name)",
            systemImage: success ? "person.fill.xmark" : "exclamationmark.triangle.fill",
            timestamp: nowISO()))
    }

    /// "You muted / unmuted <group>" — added when the user toggles mute.
    /// If the contact's devices changed since we last looked, say so in the
    /// thread (SecurityCodeView.swift). Neutral for an unverified contact —
    /// devices come and go — and loud when it undoes a verification.
    func checkSecurityCode(me: String, appState: AppState) async {
        guard !isGroup, !plaintextSpace, peer.caseInsensitiveCompare(me) != .orderedSame,
              let token = appState.authToken,
              let info = await SecurityCode.load(me: me, peer: peer, token: token) else { return }
        SafetyStore.observe(me: me, peer: peer, peerFp: info.peerFp)
        guard let wasVerified = SafetyStore.notice(me: me, peer: peer) else { return }
        notices.append(ChatNotice(
            text: wasVerified
                ? "@\(peer.lowercased())'s devices changed since you verified them — check the security code in their profile"
                : "Your security code with @\(peer.lowercased()) changed — verify it in their profile",
            systemImage: wasVerified ? "exclamationmark.shield.fill" : "lock.shield",
            timestamp: nowISO()))
    }

    func addMuteNotice(muted: Bool) {
        let name = group?.name ?? "this group"
        notices.append(ChatNotice(
            text: muted ? "You muted \(name)" : "You unmuted \(name)",
            systemImage: muted ? "bell.slash.fill" : "bell.fill",
            timestamp: nowISO()))
    }

    func start(appState: AppState) async {
        myUsername = appState.currentUser?.username
        // Seed from the last saved copy so history is on screen before (or
        // without) a round-trip. Bodies are stored exactly as the server sent
        // them — still encrypted — and decrypt in memory, same as a fetch.
        if messages.isEmpty,
           let cached = OfflineStore.load([Message].self, named: OfflineStore.messagesKey(for: chatId)) {
            mergeFromServer(cached)
        }
        await refresh(appState: appState)
        if !isGroup {
            await refreshStatus(appState: appState)
            await refreshPresence(appState: appState)
        }
        deviceTrusted = await CryptoSession.shared.isOwnDeviceTrusted(appState: appState)
        attachSocket(appState: appState)
        if isGroup {
            SocketClient.shared.markReadGroup(chatId: chatId)
        } else {
            markRead(appState: appState)
        }

        // Warm the E2E device-key cache so the FIRST message doesn't pay the
        // key-fetch round-trips inline (the main iOS→Android send lag).
        // Fire-and-forget — sends before it lands just take the cold path.
        if let me = myUsername {
            Task { [weak self] in
                guard let self else { return }
                if let group = self.group {
                    await CryptoSession.shared.prewarmGroup(members: group.members, myUsername: me, appState: appState)
                } else {
                    await CryptoSession.shared.prewarm(peer: self.peer, myUsername: me, appState: appState)
                    await self.checkSecurityCode(me: me, appState: appState)
                }
            }
        }

        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                // Battery → Battery saver / Match Low Power Mode stretch the
                // poll, and "Background sync" off stops it entirely once the
                // socket is carrying live updates anyway. Re-read every tick
                // so flipping the switch takes effect without reopening the
                // chat.
                guard BatteryPrefs.backgroundSync else {
                    try? await Task.sleep(for: .seconds(30))
                    continue
                }
                // Battery → Sync frequency (minutes) is the ceiling; the
                // open chat still polls far more often than that because it
                // is on screen, but the saver pulls it toward the user's
                // chosen interval instead of a fixed 4s.
                let base: Double = BatteryPrefs.saverActive
                    ? max(20, BatteryPrefs.syncMinutes * 60 / 10)
                    : 4
                let interval = base
                try? await Task.sleep(for: .seconds(interval))
                await self?.refresh(appState: appState)
            }
        }
    }

    /// One-shot presence on open; live deltas then flow via the socket.
    func refreshPresence(appState: AppState) async {
        guard let token = appState.authToken else { return }
        let p = await NetworkAPI.shared.getPresence(username: peer, token: token)
        peerOnline = p.online
        peerLastSeenAt = p.lastSeenAt
    }

    func stop() {
        pollTask?.cancel()
        for t in socketTasks { t.cancel() }
        socketTasks.removeAll()
        typingClearTask?.cancel()
    }

    func refresh(appState: AppState) async {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        let fresh: [Message]
        if let group {
            fresh = await NetworkAPI.shared.getGroupMessages(chatId: group.id, token: token)
        } else if isSecret {
            // Addressed by chatId, same as a group — `GET /messages?chatId=`
            // serves a secret thread through the identical path. The
            // pair-addressed `user1/user2` form returns the ORDINARY
            // conversation with this person, which is a different thread.
            fresh = await NetworkAPI.shared.getGroupMessages(chatId: chatId, token: token)
        } else {
            fresh = await NetworkAPI.shared.getMessages(user1: user.username, user2: peer, token: token)
        }
        mergeFromServer(pruneExpired(fresh))
        // While this device is still pending, keep checking — the banner
        // clears (and undecryptable messages retry to success) the moment it
        // gets approved from the main device.
        if !deviceTrusted {
            deviceTrusted = await CryptoSession.shared.isOwnDeviceTrusted(appState: appState)
        }
    }

    func send(text: String, appState: AppState) {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        // Editing an existing message takes priority over a fresh send.
        if let editing = editingMessage {
            editMessage(editing, newText: text, appState: appState)
            return
        }
        let reply = replyingTo
        let replyQuote = reply.map { displayText($0) }
        let mentions = isGroup ? extractMentions(in: text) : []
        // Optimistic bubble shows the plaintext; the wire payload is
        // E2E-encrypted (or plaintext when neither side has keys yet).
        let localId = appendOptimistic(
            sender: user.username, text: text,
            replyToId: reply?.id, replyToSender: reply?.sender, replyToText: replyQuote
        )
        replyingTo = nil
        if !isGroup {
            SocketClient.shared.setTyping(sender: user.username, recipient: peer, isTyping: false)
        }
        Task { [weak self] in
            guard let self else { return }
            guard let payload = await self.encryptBody(text, user: user.username, appState: appState) else {
                self.refuseInsecure(localId); return
            }
            // Reply context is encrypted alongside the body (the peer reveals
            // the quote only after decryption).
            var replyPayload: String?
            if let q = replyQuote {
                guard let rp = await self.encryptBody(String(q.prefix(200)), user: user.username, appState: appState) else {
                    self.refuseInsecure(localId); return
                }
                replyPayload = rp
            }
            self.dispatch(
                sender: user.username, text: payload, token: token, appState: appState,
                replyToId: reply?.id, replyToSender: reply?.sender, replyToText: replyPayload,
                mentions: mentions
            )
            if !self.isGroup && self.requestPhase == .accepted {
                try? await Task.sleep(for: .seconds(1.2))
                await self.refreshStatus(appState: appState)
            }
        }
    }

    /// Encrypt a body for the current thread — to the group's member devices
    /// when this is a group, otherwise to the 1:1 peer. Channels + public
    /// groups stay plaintext (the server reads them by design).
    /// nil = this message can't be sent securely (keys missing / device not
    /// approved / sealing failed). The callers refuse to send — never plaintext.
    private func encryptBody(_ text: String, user: String, appState: AppState) async -> String? {
        if plaintextSpace { return text }
        if let group {
            return await CryptoSession.shared.encryptForGroup(
                text, members: group.members, myUsername: user, appState: appState
            )
        }
        return await CryptoSession.shared.encrypt(
            text, to: peer, myUsername: user, appState: appState
        )
    }

    /// Take back an optimistic bubble that couldn't be sealed, and say why in the thread.
    private func refuseInsecure(_ localId: String?) {
        if let localId { messages.removeAll { $0.id == localId } }
        Haptics.error()
        notices.append(ChatNotice(
            text: "Not sent — this chat's encryption keys aren't available yet. Try again in a moment.",
            systemImage: "lock.slash", timestamp: nowISO()))
    }

    // MARK: - Reactions / polls / channel plumbing

    /// The emoji I currently have on a message (one per user).
    func myReaction(_ m: Message) -> String? {
        let meLc = (myUsername ?? "").lowercased()
        return m.reactions.first { $0.value.contains { $0.lowercased() == meLc } }?.key
    }

    /// Toggle a reaction: tapping my current emoji clears it, anything else
    /// replaces it. Optimistic — the server's message_reaction echo settles it.
    func react(_ m: Message, emoji: String) {
        guard let me = myUsername else { return }
        let meLc = me.lowercased()
        let current = myReaction(m)
        let target = current == emoji ? "" : emoji
        var rx = m.reactions
        if let current {
            rx[current] = (rx[current] ?? []).filter { $0.lowercased() != meLc }
            if rx[current]?.isEmpty == true { rx.removeValue(forKey: current) }
        }
        if !target.isEmpty { rx[target, default: []].append(me) }
        if let idx = messages.firstIndex(where: { $0.id == m.id }) {
            messages[idx] = messages[idx].copy(reactions: rx)
        }
        SocketClient.shared.react(messageId: m.id, emoji: target)
    }

    func votePoll(_ m: Message, optionIndex: Int) {
        SocketClient.shared.votePoll(messageId: m.id, optionIndex: optionIndex)
    }

    func createPoll(question: String, options: [String], multiple: Bool, quiz: Bool, correct: Int) {
        guard let group else { return }
        SocketClient.shared.createPoll(
            chatId: group.id, question: question, options: options,
            multiple: multiple, quiz: quiz, correct: correct
        )
    }

    /// Channels: report every post in view as seen — the server counts unique
    /// viewers per post and broadcasts the totals (never the names).
    private func reportChannelViews() {
        guard isChannel, let group else { return }
        let fresh = messages
            .filter { !$0.id.hasPrefix("local-") && !reportedViews.contains($0.id) }
            .map(\.id)
        guard !fresh.isEmpty else { return }
        reportedViews.formUnion(fresh)
        SocketClient.shared.viewPosts(chatId: group.id, messageIds: fresh)
    }

    /// Record + upload done in the view; this ships the [VOICE] payload.
    func sendVoice(fileURL: URL, durationMs: Int, appState: AppState) {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        Task { [weak self] in
            guard let self else { return }
            guard let data = try? Data(contentsOf: fileURL), !data.isEmpty else { Haptics.error(); return }
            guard let url = await NetworkAPI.shared.uploadFile(data: data, ext: "wav", token: token) else {
                Haptics.error(); return
            }
            try? FileManager.default.removeItem(at: fileURL)
            let payload = MessageAttachmentEncoder.voice(url: url, durationMs: durationMs)
            guard let encrypted = await self.encryptBody(payload, user: user.username, appState: appState) else {
                self.refuseInsecure(nil); return
            }
            self.appendOptimistic(sender: user.username, text: payload)
            self.dispatch(sender: user.username, text: encrypted, token: token, appState: appState)
        }
    }

    // MARK: - Edit / delete / reply

    func setReply(_ message: Message) {
        editingMessage = nil
        replyingTo = message
    }

    func beginEdit(_ message: Message) {
        replyingTo = nil
        editingMessage = message
    }

    func cancelComposeContext() {
        replyingTo = nil
        editingMessage = nil
    }

    func editMessage(_ message: Message, newText: String, appState: AppState) {
        guard let user = appState.currentUser else { return }
        editingMessage = nil
        // Optimistic: show the new text immediately.
        if let idx = messages.firstIndex(where: { $0.id == message.id }) {
            displayTexts[message.id] = newText
            messages[idx] = messages[idx].copy(text: newText, isEdited: true)
        }
        Task {
            guard let payload = await encryptBody(newText, user: user.username, appState: appState) else {
                refuseInsecure(nil); return
            }
            SocketClient.shared.editMessage(messageId: message.id, text: payload)
        }
    }

    func deleteMessage(_ message: Message) {
        if let idx = messages.firstIndex(where: { $0.id == message.id }) {
            displayTexts[message.id] = ""
            messages[idx] = messages[idx].copy(text: "", isDeleted: true)
        }
        SocketClient.shared.deleteMessage(messageId: message.id)
    }

    /// Authoritative request state from the server's chat list.
    func refreshStatus(appState: AppState) async {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        let chats = await NetworkAPI.shared.getChats(username: user.username, token: token)
        guard let c = chats.first(where: { $0.name.caseInsensitiveCompare(peer) == .orderedSame }) else { return }
        chatIdForAccept = c.id
        if c.status == "pending" {
            requestPhase = c.iSentRequest ? .sent : .incoming
        } else {
            requestPhase = .accepted
        }
    }

    func accept(appState: AppState) async {
        guard let token = appState.authToken else { return }
        let raw = chatIdForAccept.hasPrefix("req_") ? String(chatIdForAccept.dropFirst(4)) : chatIdForAccept
        if await NetworkAPI.shared.acceptChat(chatId: raw, token: token) {
            requestPhase = .accepted
        }
    }

    /// Upload + send an image message. Builds the same
    /// `[IMAGE]url|wxh|caption` payload Android uses, so the recipient
    /// (regardless of platform) renders the bubble identically.
    /// The bubble goes up FIRST and the upload fills it in behind. Previously
    /// nothing appeared until the upload finished, so on a slow link the app
    /// looked like it had swallowed the photo.
    func sendImage(
        image: UIImage,
        originalData: Data? = nil,
        preEncoded: Task<ImageUploadPayload?, Never>? = nil,
        caption: String,
        appState: AppState
    ) {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        let trimmedCaption = caption.trimmingCharacters(in: .whitespacesAndNewlines)

        // Chat Settings → HD photo upload: full resolution + quality.
        // Mobile-data rules can override the HD request: Data Saver,
        // "Downscale photos" and "Disable HD uploads" all exist to stop a
        // 4K JPEG going out over cellular, and Battery saver joins them.
        let budget = DataPrefs.uploadBudget(hdRequested: ChatPrefs.hdPhotoUpload)
        let maxPixel: CGFloat = budget.maxPixel
        let quality: CGFloat = budget.quality

        // 1. Optimistic bubble, addressed at the in-memory copy.
        let localImageID = LocalImageStore.put(image)
        let pending = MessageAttachmentEncoder.image(
            url: "\(LocalImageStore.scheme)://\(localImageID)",
            size: image.pixelSize,
            caption: trimmedCaption
        )
        let messageID = appendOptimistic(sender: user.username, text: pending)
        uploadProgress[messageID] = 0

        Task {
            // 2. Usually already encoded — the preview sheet starts that work
            //    the moment the photo is picked, so this returns immediately
            //    and the POST opens with no encode delay in front of it.
            let encoded: ImageUploadPayload?
            if let preEncoded {
                encoded = await preEncoded.value
            } else {
                encoded = await Task.detached(priority: .userInitiated) {
                    if let originalData,
                       let fast = ImageDownsampler.jpegForUpload(data: originalData, maxPixel: maxPixel, quality: quality) {
                        return fast
                    }
                    let resized = image.resizedForUpload(maxDimension: maxPixel)
                    guard let bytes = resized.jpegData(compressionQuality: quality) else { return nil }
                    return ImageUploadPayload(data: bytes, pixelSize: resized.pixelSize)
                }.value
            }
            guard let encoded else {
                failImageSend(messageID, localImageID: localImageID)
                return
            }

            // 3. Upload, reporting real bytes on the wire.
            let url = await NetworkAPI.shared.uploadImageData(
                encoded.data, mimeType: "image/jpeg", token: token
            ) { fraction in
                Task { @MainActor [weak self] in self?.uploadProgress[messageID] = fraction }
            }
            guard let url else {
                failImageSend(messageID, localImageID: localImageID)
                return
            }

            // 4. Repoint the bubble at the hosted URL and put it on the wire.
            let payload = MessageAttachmentEncoder.image(
                url: url, size: encoded.pixelSize, caption: trimmedCaption
            )
            guard let encrypted = await encryptBody(payload, user: user.username, appState: appState) else {
                uploadProgress[messageID] = nil
                LocalImageStore.drop(localImageID)
                refuseInsecure(messageID); return
            }
            replaceText(ofMessage: messageID, with: payload)
            uploadProgress[messageID] = nil
            LocalImageStore.drop(localImageID)
            dispatch(sender: user.username, text: encrypted, token: token, appState: appState)
        }
    }

    /// Upload died — drop the optimistic bubble rather than leaving a photo
    /// that looks sent but never was.
    private func failImageSend(_ messageID: String, localImageID: String) {
        uploadProgress[messageID] = nil
        messages.removeAll { $0.id == messageID }
        LocalImageStore.drop(localImageID)
        Haptics.error()
    }

    private func replaceText(ofMessage id: String, with text: String) {
        guard let idx = messages.firstIndex(where: { $0.id == id }) else { return }
        messages[idx] = messages[idx].copy(text: text)
        displayTexts[id] = text
    }

    /// Upload a video + its thumbnail, then send a `[VIDEO]` message. The
    /// video goes to /upload/video, the thumbnail to /upload/image.
    func sendVideo(fileURL: URL, thumbnail: UIImage, size: CGSize, caption: String, appState: AppState) {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        isUploadingImage = true

        Task {
            // Mobile data → "Compress videos" (and Data Saver / battery
            // saver) re-encode before upload rather than pushing the
            // camera's original bitrate over cellular.
            let squeeze = DataPrefs.compressVideos
                && (DataPrefs.onCellular || BatteryPrefs.saverActive)
            let sourceURL = squeeze
                ? (await VideoCompressor.compress(fileURL) ?? fileURL)
                : fileURL
            let videoData = (try? Data(contentsOf: sourceURL)) ?? Data()
            let thumbData = thumbnail.jpegData(compressionQuality: 0.8) ?? Data()
            await MainActor.run { DataUsage.shared.record(videoData.count + thumbData.count) }
            print("🎞️ [Media] uploading video bytes=\(videoData.count) thumb=\(thumbData.count)")

            async let videoUpload = NetworkAPI.shared.uploadVideoData(videoData, token: token)
            let thumbURL = await NetworkAPI.shared.uploadImageData(thumbData, mimeType: "image/jpeg", token: token)
            let videoURL = await videoUpload
            print("🎞️ [Media] upload result video=\(videoURL ?? "nil") thumb=\(thumbURL ?? "nil")")

            guard let videoURL, let thumbURL else {
                print("🎞️ [Media] upload FAILED — is the server deployed with /upload/video?")
                isUploadingImage = false
                Haptics.error()
                return
            }
            let payload = MessageAttachmentEncoder.video(
                url: videoURL, thumbURL: thumbURL, size: size,
                caption: caption.trimmingCharacters(in: .whitespacesAndNewlines)
            )
            isUploadingImage = false
            guard let encrypted = await encryptBody(payload, user: user.username, appState: appState) else {
                refuseInsecure(nil); return
            }
            appendOptimistic(sender: user.username, text: payload)
            dispatch(sender: user.username, text: encrypted, token: token, appState: appState)
        }
    }

    /// Upload + send a `[FILE]` message (optionally with a custom "skin" image).
    func sendFile(localURL: URL, displayName: String, size: Int64, caption: String, skinImage: UIImage?, appState: AppState) {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        Task {
            let access = localURL.startAccessingSecurityScopedResource()
            defer { if access { localURL.stopAccessingSecurityScopedResource() } }
            guard let data = try? Data(contentsOf: localURL), !data.isEmpty else { Haptics.error(); return }
            let ext = (displayName as NSString).pathExtension
            guard let fileURL = await NetworkAPI.shared.uploadFile(data: data, ext: ext, token: token) else {
                Haptics.error(); return
            }
            var skinURL = ""
            if let skinImage, let s = await NetworkAPI.shared.uploadImage(skinImage, token: token) { skinURL = s }
            let payload = MessageAttachmentEncoder.file(url: fileURL, name: displayName, size: size, skin: skinURL, caption: caption)
            guard let encrypted = await encryptBody(payload, user: user.username, appState: appState) else {
                refuseInsecure(nil); return
            }
            appendOptimistic(sender: user.username, text: payload)
            dispatch(sender: user.username, text: encrypted, token: token, appState: appState)
        }
    }

    func userIsTyping(appState: AppState, hasText: Bool) {
        guard !isGroup else { return }   // typing isn't routed for groups
        guard let user = appState.currentUser else { return }
        let now = Date()
        if hasText, now.timeIntervalSince(lastTypingEmit) > 2 {
            SocketClient.shared.setTyping(sender: user.username, recipient: peer, isTyping: true)
            lastTypingEmit = now
        } else if !hasText {
            SocketClient.shared.setTyping(sender: user.username, recipient: peer, isTyping: false)
            lastTypingEmit = .distantPast
        }
    }

    func markRead(appState: AppState) {
        SocketClient.shared.markRead(peer: peer)
    }

    // MARK: - Helpers

    @discardableResult
    private func appendOptimistic(
        sender: String, text: String,
        replyToId: String? = nil, replyToSender: String? = nil, replyToText: String? = nil
    ) -> String {
        let localId = "local-\(UUID().uuidString)"
        let nowISO = ISO8601DateFormatter().string(from: Date())
        if let q = replyToText { replyTexts[localId] = q }
        // Flag for the pop-in entry animation. The bubble itself animates
        // paint-only (scale/slide/fade) in the row — layout stays put — so we
        // do NOT wrap the append in withAnimation (that fought the scroll).
        animateEntryIds.insert(localId)
        messages.append(
            Message(
                id: localId,
                sender: sender,
                recipient: peer,
                text: text,
                timestamp: nowISO,
                replyToId: replyToId,
                replyToSender: replyToSender,
                replyToText: replyToText
            )
        )
        return localId
    }

    /// Should this message play the pop-in entry animation (my just-sent ones)?
    func shouldAnimateEntry(_ id: String) -> Bool { animateEntryIds.contains(id) }

    private func dispatch(
        sender: String, text: String, token: String, appState: AppState,
        replyToId: String? = nil, replyToSender: String? = nil, replyToText: String? = nil,
        mentions: [String] = []
    ) {
        if let group {
            SocketClient.shared.sendToGroup(
                sender: sender, chatId: group.id, text: text,
                replyToId: replyToId, replyToSender: replyToSender, replyToText: replyToText,
                mentions: mentions
            )
            return
        }
        // Secret chat: address by chatId, exactly like a group. The server
        // matches the secret thread before anything else (`send_message`
        // checks `chatId` + `secret` first), whereas a `recipient`-addressed
        // send has no way to say WHICH of the two conversations with this
        // person it belongs to — and would land in the ordinary one.
        if isSecret {
            SocketClient.shared.sendToGroup(
                sender: sender, chatId: chatId, text: text,
                replyToId: replyToId, replyToSender: replyToSender, replyToText: replyToText
            )
            return
        }
        if SocketClient.shared.state == .connected {
            SocketClient.shared.send(
                sender: sender, recipient: peer, text: text,
                replyToId: replyToId, replyToSender: replyToSender, replyToText: replyToText
            )
        } else {
            Task {
                _ = await NetworkAPI.shared.sendMessageHTTP(
                    sender: sender, recipient: peer, text: text, token: token
                )
                await refresh(appState: appState)
            }
        }
    }

    private func attachSocket(appState: AppState) {
        guard let user = appState.currentUser, let token = appState.authToken else { return }
        SocketClient.shared.connect(userId: user.id, username: user.username, token: token)

        let incoming = SocketClient.shared.messages()
        socketTasks.append(Task { [weak self] in
            for await msg in incoming {
                guard let self else { return }
                if let group = self.group {
                    // Group: anything tagged with our groupId belongs here.
                    if msg.chatId == group.id {
                        self.mergeFromServer([msg])
                        // Ack a peer's message as read so the sender sees our
                        // avatar appear (or "Read" once everyone has).
                        if msg.sender.caseInsensitiveCompare(self.myUsername ?? "") != .orderedSame {
                            SocketClient.shared.markReadGroup(chatId: group.id)
                        }
                    }
                    continue
                }
                // A secret message carries the same sender/recipient pair as
                // an ordinary one, so the pair test alone would show it in
                // BOTH threads. The chatId is the only thing that tells the
                // two conversations apart: the secret thread takes only its
                // own, and the ordinary thread refuses anything carrying a
                // secret thread's id.
                let pairMatches =
                    (msg.sender.caseInsensitiveCompare(self.peer) == .orderedSame &&
                     msg.recipient.caseInsensitiveCompare(user.username) == .orderedSame) ||
                    (msg.sender.caseInsensitiveCompare(user.username) == .orderedSame &&
                     msg.recipient.caseInsensitiveCompare(self.peer) == .orderedSame)
                let msgChatId = msg.chatId ?? ""
                let forThis = self.isSecret
                    ? msgChatId == self.chatId
                    : pairMatches && (msgChatId.isEmpty || msgChatId == self.chatId)
                if forThis {
                    self.mergeFromServer([msg])
                    // We're viewing this chat — immediately ack any inbound
                    // message as read so the sender's status flips to "Read"
                    // (Android ChatScreen.kt:1111).
                    let inbound = msg.sender.caseInsensitiveCompare(self.peer) == .orderedSame
                    if inbound { SocketClient.shared.markRead(peer: self.peer) }
                }
            }
        })

        // Live group membership → member count + join/leave notices.
        let groupUpdates = SocketClient.shared.groupUpdateStream()
        socketTasks.append(Task { [weak self] in
            for await u in groupUpdates {
                guard let self else { return }
                self.applyGroupUpdate(u)
            }
        })

        let starts = SocketClient.shared.typingStartStream()
        socketTasks.append(Task { [weak self] in
            for await sender in starts {
                guard let self else { return }
                if sender.caseInsensitiveCompare(self.peer) == .orderedSame {
                    self.peerIsTyping = true
                    self.scheduleTypingClear()
                }
            }
        })

        let stops = SocketClient.shared.typingStopStream()
        socketTasks.append(Task { [weak self] in
            for await sender in stops {
                guard let self else { return }
                if sender.caseInsensitiveCompare(self.peer) == .orderedSame {
                    self.peerIsTyping = false
                }
            }
        })

        // Read receipts — the peer read our messages. Stamp readAt on the
        // matching ids so the status line flips "Sent" → "Read".
        let receipts = SocketClient.shared.readReceiptStream()
        socketTasks.append(Task { [weak self] in
            for await r in receipts {
                guard let self else { return }
                guard r.reader.caseInsensitiveCompare(self.peer) == .orderedSame else { continue }
                let ids = Set(r.ids)
                // Animate so the "Read" line and any shifting status margin
                // reflow smoothly when the read anchor moves.
                withAnimation(.easeInOut(duration: 0.3)) {
                    self.messages = self.messages.map {
                        ids.contains($0.id) ? $0.copy(readAt: r.readAt.isEmpty ? "read" : r.readAt) : $0
                    }
                }
            }
        })

        // Group read receipts — a member read group messages. Add them to the
        // matching messages' readBy so my bubbles show reader avatars (and
        // flip to "Read • <when>" once everyone has read).
        let groupReads = SocketClient.shared.groupReadReceiptStream()
        socketTasks.append(Task { [weak self] in
            for await r in groupReads {
                guard let self else { return }
                guard let group = self.group, r.chatId == group.id else { continue }
                let ids = Set(r.ids)
                let readerLc = r.reader.lowercased()
                withAnimation(.easeInOut(duration: 0.3)) {
                    self.messages = self.messages.map { m in
                        guard ids.contains(m.id) else { return m }
                        var rb = m.readBy
                        if !rb.contains(where: { $0.lowercased() == readerLc }) { rb.append(r.reader) }
                        return m.copy(readAt: r.readAt.isEmpty ? nil : r.readAt, readBy: rb)
                    }
                }
            }
        })

        // Presence deltas for the peer.
        let presence = SocketClient.shared.presenceStream()
        socketTasks.append(Task { [weak self] in
            for await p in presence {
                guard let self else { return }
                if p.username.caseInsensitiveCompare(self.peer) == .orderedSame {
                    self.peerOnline = p.online
                }
            }
        })

        // Live edits — replace the body + mark edited (decrypting first).
        let edits = SocketClient.shared.messageEditStream()
        socketTasks.append(Task { [weak self] in
            for await e in edits {
                guard let self else { return }
                guard let idx = self.messages.firstIndex(where: { $0.id == e.id }) else { continue }
                let isMine = self.messages[idx].sender.caseInsensitiveCompare(self.myUsername ?? "") == .orderedSame
                // Cache only a successful decrypt; on failure clear it so the
                // poll merge retries (and recovers once trust is established).
                if E2ECrypto.isEncrypted(e.text) {
                    if let shown = CryptoSession.shared.decrypt(e.text, isFromMe: isMine) {
                        self.displayTexts[e.id] = shown
                    } else {
                        self.displayTexts.removeValue(forKey: e.id)
                    }
                } else {
                    self.displayTexts[e.id] = e.text
                }
                self.messages[idx] = self.messages[idx].copy(text: e.text, isEdited: true)
            }
        })

        // Live deletions — tombstone the bubble.
        let deletes = SocketClient.shared.messageDeleteStream()
        socketTasks.append(Task { [weak self] in
            for await id in deletes {
                guard let self else { return }
                guard let idx = self.messages.firstIndex(where: { $0.id == id }) else { continue }
                self.displayTexts[id] = ""
                self.messages[idx] = self.messages[idx].copy(text: "", isDeleted: true)
            }
        })

        // Device-trust changes. The key cache is already invalidated by the
        // time this fires (in SocketClient); here we react in the UI:
        //  • nil  → OUR OWN set changed — maybe THIS device just got approved.
        //           Re-check trust (clears the approve banner) and re-run the
        //           merge so anything we couldn't decrypt before retries now.
        //  • peer → that peer re-keyed; the cache drop is enough for the next
        //           send to re-wrap, so no display change is needed.
        let deviceUpdates = SocketClient.shared.deviceListUpdateStream()
        socketTasks.append(Task { [weak self] in
            for await affected in deviceUpdates {
                guard let self else { return }
                if affected == nil {
                    self.deviceTrusted = await CryptoSession.shared.isOwnDeviceTrusted(appState: appState)
                    await self.refresh(appState: appState)
                }
            }
        })

        // Live reactions on FEED messages (comment reactions route by
        // channelId+postId and are handled inside CommentsView).
        let reactions = SocketClient.shared.reactionStream()
        socketTasks.append(Task { [weak self] in
            for await r in reactions {
                guard let self, r.channelId == nil else { continue }
                if let idx = self.messages.firstIndex(where: { $0.id == r.id }) {
                    self.messages[idx] = self.messages[idx].copy(reactions: r.reactions)
                }
            }
        })

        // Live poll tallies.
        let polls = SocketClient.shared.pollUpdateStream()
        socketTasks.append(Task { [weak self] in
            for await p in polls {
                guard let self else { return }
                if let idx = self.messages.firstIndex(where: { $0.id == p.messageId }) {
                    self.messages[idx] = self.messages[idx].copy(poll: p.poll)
                }
            }
        })

        // Channel post view counts.
        let views = SocketClient.shared.postViewsStream()
        socketTasks.append(Task { [weak self] in
            for await v in views {
                guard let self, let group = self.group, v.chatId == group.id else { continue }
                for (id, count) in v.counts {
                    if let idx = self.messages.firstIndex(where: { $0.id == id }),
                       count > self.messages[idx].views {
                        self.messages[idx] = self.messages[idx].copy(views: count)
                    }
                }
            }
        })

        // Channel post comment footers (count + recent commenter avatars).
        let metas = SocketClient.shared.postMetaStream()
        socketTasks.append(Task { [weak self] in
            for await m in metas {
                guard let self, let group = self.group, m.chatId == group.id else { continue }
                if let idx = self.messages.firstIndex(where: { $0.id == m.postId }) {
                    self.messages[idx] = self.messages[idx].copy(
                        commentCount: m.commentCount, commenters: m.commenters
                    )
                }
            }
        })
    }

    private func scheduleTypingClear() {
        typingClearTask?.cancel()
        typingClearTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(5))
            await MainActor.run { self?.peerIsTyping = false }
        }
    }

    /// Tolerant ISO-8601 parse (server stamps carry fractional seconds; some
    /// local stamps don't).
    static func parseTimestamp(_ s: String) -> Date? {
        let f1 = ISO8601DateFormatter()
        f1.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f1.date(from: s) { return d }
        return ISO8601DateFormatter().date(from: s)
    }

    /// Privacy → "Auto-delete old messages": drop anything past the window
    /// from this device's copy of the thread. Local only — it prunes what is
    /// held here and does not ask the server to delete for anyone else,
    /// which would be a different (and much louder) promise.
    private func pruneExpired(_ list: [Message]) -> [Message] {
        guard PrivacyExtras.autoDeleteOldMessages else { return list }
        let cutoff = Date().addingTimeInterval(-Self.autoDeleteWindow)
        return list.filter {
            guard let t = MessageStatusInput.parseISO($0.timestamp) else { return true }
            return t >= cutoff
        }
    }

    /// 30 days, matching the wording on the row ("Remove messages past your
    /// disappearing window") when no per-chat timer is set.
    private static let autoDeleteWindow: TimeInterval = 30 * 24 * 60 * 60

    private func mergeFromServer(_ fresh: [Message]) {
        // Re-attempt any message whose body / reply we DON'T yet have a
        // successful plaintext for. Crucially we only cache SUCCESSES — a
        // failed decrypt is never stored, so it's retried on every refresh
        // and recovers automatically once this device becomes trusted (it
        // gets added to senders' wrap maps) instead of being stuck showing
        // "[unable to decrypt]" forever.
        let me = (myUsername ?? "").lowercased()
        let pending = fresh.filter {
            displayTexts[$0.id] == nil || ($0.replyToText != nil && replyTexts[$0.id] == nil)
        }
        if pending.isEmpty { applyMerge(fresh); return }

        // RSA decryption is expensive and MUST NOT run on the main actor.
        Task.detached(priority: .userInitiated) { [weak self] in
            let priv = DeviceKeyStore.privateKey()
            let deviceId = DeviceKeyStore.deviceId
            // Returns nil on failure (so the caller doesn't cache it).
            func plain(_ s: String, _ mine: Bool) -> String? {
                guard E2ECrypto.isEncrypted(s) else { return s }
                return priv.flatMap {
                    E2ECrypto.decrypt(s, ownDeviceId: deviceId, ownPrivateKey: $0, isFromMe: mine)
                }
            }
            var disp: [String: String] = [:]
            var reps: [String: String] = [:]
            var failures = 0
            var firstFailReason: String?
            for m in pending {
                let mine = m.sender.lowercased() == me
                if let p = plain(m.text, mine) {
                    disp[m.id] = p
                } else if E2ECrypto.isEncrypted(m.text) {
                    failures += 1
                    if firstFailReason == nil {
                        firstFailReason = E2ECrypto.failureReason(m.text, ownDeviceId: deviceId, hasPrivateKey: priv != nil)
                    }
                }
                if let raw = m.replyToText, let p = plain(raw, mine) { reps[m.id] = p }
            }
            if failures > 0 {
                print("🔐 [E2E] \(failures) message(s) undecryptable — \(firstFailReason ?? "unknown"). myDeviceId=\(deviceId.prefix(8))")
            }
            await self?.applyDecrypted(disp, replies: reps, fresh: fresh, hadFailures: failures > 0)
        }
    }

    /// Stash off-main decryption results (successes only), then merge. If any
    /// message failed to decrypt, the peer's cached device set may be stale
    /// (it didn't wrap to us) — drop it so our next interaction refetches.
    private func applyDecrypted(_ disp: [String: String], replies: [String: String], fresh: [Message], hadFailures: Bool) {
        for (k, v) in disp { displayTexts[k] = v }
        for (k, v) in replies { replyTexts[k] = v }

        // Chat Settings → Save to gallery: auto-save freshly-arrived INCOMING
        // media. Gated to recent messages so opening a chat doesn't dump its
        // whole history into the camera roll.
        if ChatPrefs.saveToGallery {
            let meLc = (myUsername ?? "").lowercased()
            let now = Date()
            for m in fresh where disp[m.id] != nil && m.sender.lowercased() != meLc {
                if let ts = Self.parseTimestamp(m.timestamp), now.timeIntervalSince(ts) < 300 {
                    MediaSaver.saveIfNeeded(messageId: m.id, plaintext: disp[m.id] ?? "")
                }
            }
        }
        if hadFailures, !isGroup { CryptoSession.shared.invalidate(peer) }
        applyMerge(fresh)
    }

    private func applyMerge(_ fresh: [Message]) {
        var byId: [String: Message] = [:]
        for m in messages { byId[m.id] = m }
        for m in fresh {
            byId[m.id] = m
            // Drop the optimistic local echo of this server message — match
            // on sender + the DECRYPTED text (the optimistic copy holds
            // plaintext; the server copy is ciphertext, so we compare what
            // they render to). Removes the "double send" for E2E messages.
            if !m.id.hasPrefix("local-") {
                let serverDisplay = displayTexts[m.id] ?? m.text
                if let localId = byId.keys.first(where: { key in
                    key.hasPrefix("local-")
                        && byId[key]?.sender == m.sender
                        && byId[key]?.text == serverDisplay
                }) {
                    byId.removeValue(forKey: localId)
                    displayTexts.removeValue(forKey: localId)
                    // Hand the pop-in flag to the server id so the (real) bubble
                    // finishes the animation the local echo briefly started.
                    if animateEntryIds.remove(localId) != nil { animateEntryIds.insert(m.id) }
                }
            }
        }
        // `byId.values` has no defined order and `sorted` isn't stable, so two
        // messages sharing a timestamp could come out differently on each
        // 4-second poll — rows swapping places under a bottom-pinned
        // ScrollView reads as the chat scrolling by itself.
        messages = byId.values.sorted {
            $0.timestamp == $1.timestamp ? $0.id < $1.id : $0.timestamp < $1.timestamp
        }
        // Persist for the next offline open. Optimistic rows are skipped —
        // they have no server id and may never have made it out.
        OfflineStore.save(
            messages.filter { !$0.id.hasPrefix("local-") },
            as: OfflineStore.messagesKey(for: chatId)
        )
        // Channel: report anything new as viewed (server dedups per user).
        reportChannelViews()
    }

    /// The text a row should render. Decrypted bodies are cached; a still-
    /// encrypted (not-yet-decrypted) body shows a TRANSIENT placeholder that
    /// is not cached, so the row updates itself once decryption succeeds.
    func displayText(_ m: Message) -> String {
        if let cached = displayTexts[m.id] { return cached }
        return E2ECrypto.isEncrypted(m.text) ? "[unable to decrypt]" : m.text
    }

    /// Decrypted quoted-reply text for a row, if it's a reply.
    func replyDisplay(_ m: Message) -> String? {
        if let cached = replyTexts[m.id] { return cached.isEmpty ? nil : cached }
        guard let raw = m.replyToText else { return nil }
        return E2ECrypto.isEncrypted(raw) ? "[unable to decrypt]" : raw
    }

    /// The id of the most recent message *I* sent — it wears the live status
    /// line (nothing → Queued / Delivered / Read).
    var lastOwnId: String? {
        messages.last(where: {
            $0.sender.caseInsensitiveCompare(myUsername ?? "") == .orderedSame
        })?.id
    }

    /// The id of my most recent message the peer has *read*. When it's not the
    /// same as `lastOwnId`, it keeps a "Read • <when>" line so a newer
    /// "Delivered" message doesn't hide the fact the peer read the earlier one
    /// (iMessage style).
    var lastReadOwnId: String? {
        messages.last(where: {
            $0.sender.caseInsensitiveCompare(myUsername ?? "") == .orderedSame && $0.readAt != nil
        })?.id
    }

    /// Delivery status inputs for the status-bearing rows (nil for the rest).
    /// The text + fade transitions are resolved against a live clock in the
    /// view (MessageStatusInput.text(now:)).
    func status(for m: Message) -> MessageStatusInput? {
        // Channel posts are broadcasts — views replace Delivered/Read.
        if isChannel { return nil }
        if m.id == lastOwnId {
            let g = groupReadInfo(for: m)
            return MessageStatusInput(
                isPending: m.id.hasPrefix("local-"),
                readAtISO: m.readAt,
                sentAtISO: m.timestamp,
                groupReaders: g.readers,
                everyoneRead: g.everyone
            )
        }
        // The last read message keeps its "Read" line (or reader avatars) even
        // once a newer message is showing "Delivered".
        if m.id == lastReadOwnId {
            let g = groupReadInfo(for: m)
            return MessageStatusInput(
                isPending: false, readAtISO: m.readAt, sentAtISO: m.timestamp,
                groupReaders: g.readers, everyoneRead: g.everyone
            )
        }
        return nil
    }

    /// Group read state for one of my messages: which other members have read
    /// it, and whether all of them have. Empty/false for 1:1 threads.
    private func groupReadInfo(for m: Message) -> (readers: [String], everyone: Bool) {
        guard let group else { return ([], false) }
        let readByLc = Set(m.readBy.map { $0.lowercased() })
        let others = group.members.filter {
            $0.caseInsensitiveCompare(myUsername ?? "") != .orderedSame
        }
        let readers = others.filter { readByLc.contains($0.lowercased()) }
        let everyone = !others.isEmpty && readers.count == others.count
        return (readers, everyone)
    }
}

// MARK: - Helpers

private extension UIImage {
    /// Downscale before upload so we don't push a 20-MP camera capture
    /// over the wire. Caps the longer side at `maxDimension`, preserves
    /// aspect, and leaves smaller images untouched.
    /// Downscale so the longest edge is at most `maxDimension` PIXELS.
    ///
    /// Two traps, both of which were live here:
    ///   • `size` is in POINTS. On a 3× screen a "1920" check was measuring an
    ///     image really 5760 px across, so it often skipped resizing entirely.
    ///   • `UIGraphicsImageRenderer` defaults its format scale to the screen's,
    ///     so drawing into a 1920-point canvas produced a 5760 px bitmap — and
    ///     we JPEG-encoded and uploaded that. Photos were leaving the device
    ///     at roughly 9× the intended pixel count.
    nonisolated func resizedForUpload(maxDimension: CGFloat) -> UIImage {
        let longest = max(pixelSize.width, pixelSize.height)
        guard longest > maxDimension else { return self }
        let factor = maxDimension / longest
        let target = CGSize(
            width: (pixelSize.width * factor).rounded(),
            height: (pixelSize.height * factor).rounded()
        )
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: target, format: format).image { _ in
            draw(in: CGRect(origin: .zero, size: target))
        }
    }
}

private extension String {
    func trimmed() -> String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
