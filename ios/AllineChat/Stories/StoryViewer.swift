//
//  StoryViewer.swift
//  AllineChat
//
//  Port of Android's StoryViewer.kt. The behaviours and timings are matched to
//  the original so both clients feel identical:
//
//    • opens by scaling up out of the tapped story circle (340 ms) and closes
//      back into it (280 ms), corner radius easing 200 → 0
//    • segmented progress bars; images run 5 s, videos run their REAL length
//    • hold anywhere to pause; tap the left third for previous, right for next
//    • swipe between AUTHORS with the 3-D cube transition — each page pivots
//      around the shared edge
//    • "Reply privately…" (an E2E DM to the author), like, and comment
//    • cycling translucent comment bubbles bottom-right, rotating every 3 s
//    • slide-up comment composer + a full comments sheet with per-comment likes
//

import SwiftUI
import AVKit

// MARK: - Pager (cube between authors)

struct StoryPagerViewer: View {
    let users: [String]
    let startIndex: Int
    let me: String
    /// Screen rect of the circle that was tapped, so the viewer can grow out of
    /// it. Nil → plain scale from centre.
    let sourceBounds: CGRect?
    let onDismiss: () -> Void

    @State private var page: Int
    /// 0 = closed (at the tapped circle), 1 = fully open.
    @State private var enter: CGFloat = 0
    @State private var closing = false

    init(users: [String], startIndex: Int, me: String,
         sourceBounds: CGRect?, onDismiss: @escaping () -> Void) {
        self.users = users
        self.me = me
        self.sourceBounds = sourceBounds
        self.onDismiss = onDismiss
        let clamped = min(max(startIndex, 0), max(users.count - 1, 0))
        self.startIndex = clamped
        _page = State(initialValue: clamped)
    }

    var body: some View {
        GeometryReader { geo in
            ZStack {
                // Scrim fades with the open/close progress.
                Color.black.opacity(enter).ignoresSafeArea()

                cube(in: geo.size)
                    .scaleEffect(enter)
                    .offset(openOffset(in: geo.size))
                    .clipShape(RoundedRectangle(cornerRadius: (1 - enter) * 200, style: .continuous))
            }
            .ignoresSafeArea()
        }
        .onAppear {
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.34)) { enter = 1 }
        }
    }

    /// Grows out of (and shrinks back into) the tapped circle's position.
    private func openOffset(in size: CGSize) -> CGSize {
        guard let b = sourceBounds, b.width > 1 else { return .zero }
        let t = 1 - enter
        return CGSize(
            width: (b.midX - size.width / 2) * t,
            height: (b.midY - size.height / 2) * t
        )
    }

    private func requestExit() {
        guard !closing else { return }
        closing = true
        withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.28)) { enter = 0 }
        Task {
            try? await Task.sleep(for: .milliseconds(290))
            onDismiss()
        }
    }

    /// Horizontal pager with the cube rotation. Built by hand rather than with
    /// TabView so each page can pivot around the shared edge.
    private func cube(in size: CGSize) -> some View {
        StoryCubePager(count: users.count, page: $page, width: size.width) { index in
            StoryPage(
                username: users[index],
                me: me,
                isActive: page == index && !closing,
                onFinished: {
                    if index < users.count - 1 {
                        withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.36)) { page = index + 1 }
                    } else {
                        requestExit()
                    }
                },
                onPrevUser: {
                    if index > 0 {
                        withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.36)) { page = index - 1 }
                    }
                },
                onExit: { requestExit() }
            )
        }
    }
}

/// Paging container that reports each page's signed distance from centre so the
/// page can rotate around the edge it shares with its neighbour.
private struct StoryCubePager<Content: View>: View {
    let count: Int
    @Binding var page: Int
    let width: CGFloat
    @ViewBuilder let content: (Int) -> Content

    @State private var drag: CGFloat = 0

    var body: some View {
        HStack(spacing: 0) {
            ForEach(0..<count, id: \.self) { index in
                content(index)
                    .frame(width: width)
                    .modifier(CubeFace(distance: distance(for: index)))
            }
        }
        .frame(width: width, alignment: .leading)
        .offset(x: -CGFloat(page) * width + drag)
        .contentShape(Rectangle())
        .simultaneousGesture(
            DragGesture(minimumDistance: 18)
                .onChanged { drag = $0.translation.width }
                .onEnded { value in
                    let threshold = width * 0.22
                    var next = page
                    if value.translation.width < -threshold, page < count - 1 { next = page + 1 }
                    if value.translation.width > threshold, page > 0 { next = page - 1 }
                    withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 0.36)) {
                        page = next
                        drag = 0
                    }
                }
        )
    }

    /// −1 … 1: how far this page is from being the centred one.
    private func distance(for index: Int) -> CGFloat {
        guard width > 0 else { return 0 }
        let raw = CGFloat(index - page) - drag / width
        return min(max(raw, -1), 1)
    }
}

/// One cube face: pivots on its leading edge when incoming from the right and
/// its trailing edge when leaving to the left.
private struct CubeFace: ViewModifier {
    let distance: CGFloat

    func body(content: Content) -> some View {
        content
            .rotation3DEffect(
                .degrees(Double(90 * distance)),
                axis: (x: 0, y: 1, z: 0),
                anchor: distance > 0 ? .leading : .trailing,
                perspective: 0.55
            )
            .opacity(abs(distance) > 0.98 ? 0 : 1)
    }
}

// MARK: - One author's stories

private struct StoryPage: View {
    let username: String
    let me: String
    let isActive: Bool
    let onFinished: () -> Void
    let onPrevUser: () -> Void
    let onExit: () -> Void

    @Environment(AppState.self) private var appState

    @State private var stories: [Story]?
    @State private var index = 0
    @State private var pressing = false
    @State private var replyText = ""
    @State private var replyFocused = false
    @State private var commentMode = false
    @State private var showComments = false
    @State private var videoDuration: TimeInterval?
    /// 0…1 for the CURRENT segment. Driven by a display-linked clock rather
    /// than an implicit animation so hold-to-pause can freeze it mid-run.
    @State private var progress: Double = 0
    @State private var segmentStart = Date()
    @State private var bubbleIndex = 0

    @FocusState private var replyFieldFocused: Bool

    private var isMe: Bool { username.caseInsensitiveCompare(me) == .orderedSame }

    private var paused: Bool {
        pressing || commentMode || showComments || replyFocused || !isActive
    }

    var body: some View {
        ZStack {
            Color.black
            switch stories {
            case .none:
                ProgressView().tint(.white)
            case .some(let list) where list.isEmpty:
                Color.clear.onAppear { onFinished() }
            case .some(let list):
                content(list)
            }
        }
        .task(id: username) { await load() }
    }

    @ViewBuilder
    private func content(_ list: [Story]) -> some View {
        let safeIndex = min(max(index, 0), list.count - 1)
        let story = list[safeIndex]

        ZStack {
            media(story)
            tapZones(list: list, safeIndex: safeIndex)
            VStack(spacing: 0) {
                progressBars(list: list, safeIndex: safeIndex)
                header(story)
                Spacer()
            }
            if !story.comments.isEmpty && !commentMode && !showComments {
                commentBubbles(story)
            }
            VStack {
                Spacer()
                bottomBar(story)
            }
        }
        .overlay { if commentMode { composerOverlay(story) } }
        .overlay { if showComments { StoryCommentsSheet(
            story: story,
            onDismiss: { showComments = false },
            onToggleCommentLike: { toggleCommentLike($0, on: story) },
            onSend: { send(comment: $0, on: story) }
        ) } }
        // Segment clock. Restarts on story change, freezes while paused.
        .onChange(of: story.id) { _, _ in resetSegment() }
        .onChange(of: paused) { _, nowPaused in
            if !nowPaused { segmentStart = Date().addingTimeInterval(-progress * segmentDuration(story)) }
        }
        .modifier(SegmentClock(paused: paused, duration: segmentDuration(story), start: segmentStart) { p in
            progress = p
            if p >= 1 {
                if safeIndex < list.count - 1 { index = safeIndex + 1 } else { onFinished() }
            }
        })
    }

    /// Images run 5 s; videos run their real length once the player reports it.
    private func segmentDuration(_ story: Story) -> TimeInterval {
        story.isVideo ? (videoDuration ?? 15) : 5
    }

    private func resetSegment() {
        progress = 0
        videoDuration = nil
        bubbleIndex = 0
        segmentStart = Date()
    }

    // MARK: media

    @ViewBuilder
    private func media(_ story: Story) -> some View {
        if let url = story.resolvedURL {
            if story.isVideo {
                StoryVideoPlayer(url: url, paused: paused) { videoDuration = $0 }
                    .id(story.id)
            } else {
                CachedAsyncImage(url: url, maxPixel: 2400) { phase in
                    switch phase {
                    case .success(let image): image.resizable().scaledToFit()
                    case .loading: ProgressView().tint(.white)
                    case .failure: Image(systemName: "photo").font(.largeTitle).foregroundStyle(.white.opacity(0.4))
                    }
                }
                .id(story.id)
            }
        }
    }

    // MARK: gestures

    private func tapZones(list: [Story], safeIndex: Int) -> some View {
        GeometryReader { geo in
            HStack(spacing: 0) {
                Color.clear.contentShape(Rectangle())
                    .frame(width: geo.size.width * 0.33)
                    .onTapGesture {
                        if safeIndex > 0 { index = safeIndex - 1; resetSegment() } else { onPrevUser() }
                    }
                Color.clear.contentShape(Rectangle())
                    .onTapGesture {
                        if safeIndex < list.count - 1 { index = safeIndex + 1; resetSegment() } else { onFinished() }
                    }
            }
        }
        .padding(.top, 84)
        .padding(.bottom, 104)
        // Hold anywhere to pause.
        .simultaneousGesture(
            DragGesture(minimumDistance: 0)
                .onChanged { _ in if !pressing { pressing = true } }
                .onEnded { _ in pressing = false }
        )
    }

    // MARK: chrome

    private func progressBars(list: [Story], safeIndex: Int) -> some View {
        HStack(spacing: 4) {
            ForEach(Array(list.enumerated()), id: \.element.id) { i, _ in
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(.white.opacity(0.3))
                        Capsule().fill(.white)
                            .frame(width: geo.size.width * fill(for: i, current: safeIndex))
                    }
                }
                .frame(height: 3)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }

    private func fill(for i: Int, current: Int) -> Double {
        if i < current { return 1 }
        if i == current { return min(max(progress, 0), 1) }
        return 0
    }

    private func header(_ story: Story) -> some View {
        let entry = StoryFeedState.shared.entry(for: username)
        let name = entry?.displayName.isEmpty == false ? entry!.displayName : username
        return HStack(spacing: 0) {
            AvatarView(name: name, avatarURL: entry?.avatar, size: 34)
            Spacer().frame(width: 9)
            Text(isMe ? "Your Story" : name)
                .font(.system(size: 14, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
                .lineLimit(1)
                .frame(maxWidth: 190, alignment: .leading)
            Spacer().frame(width: 7)
            Text(storyTimeAgo(story.createdAt))
                .font(.system(size: 12))
                .foregroundStyle(.white.opacity(0.65))
            Spacer(minLength: 4)
            if isMe {
                circleButton("trash") { Task { await deleteCurrent(story) } }
                Spacer().frame(width: 8)
            }
            circleButton("xmark") { onExit() }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 14)
    }

    private func circleButton(_ systemName: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .background(Circle().fill(.black.opacity(0.4)))
        }
        .buttonStyle(.plain)
    }

    /// Translucent bubbles bottom-right, rotating every 3 s.
    private func commentBubbles(_ story: Story) -> some View {
        let visible = story.comments[bubbleIndex % story.comments.count]
        return VStack {
            Spacer()
            HStack {
                Spacer()
                VStack(alignment: .leading, spacing: 1) {
                    Text(visible.sender)
                        .font(.system(size: 11, weight: .bold, design: .rounded))
                        .foregroundStyle(.white.opacity(0.85))
                    Text(visible.text)
                        .font(.system(size: 13, design: .rounded))
                        .foregroundStyle(.white)
                        .lineLimit(2)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(maxWidth: 230, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(.black.opacity(0.35)))
                .id(visible.id)
                .transition(.asymmetric(
                    insertion: .move(edge: .bottom).combined(with: .opacity),
                    removal: .move(edge: .top).combined(with: .opacity)
                ))
                .onTapGesture { showComments = true }
            }
            .padding(.trailing, 12)
            .padding(.bottom, 112)
        }
        .animation(.easeInOut(duration: 0.26), value: visible.id)
        .task(id: "\(story.id)-\(story.comments.count)") {
            guard story.comments.count > 1 else { return }
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(3))
                if !paused { bubbleIndex += 1 }
            }
        }
    }

    // MARK: bottom bar

    private func bottomBar(_ story: Story) -> some View {
        HStack(spacing: 0) {
            if !isMe {
                replyField(story)
                Spacer().frame(width: 12)
                Button {
                    toggleLike(story)
                } label: {
                    Image(systemName: story.myLiked ? "heart.fill" : "heart")
                        .font(.system(size: 24))
                        .foregroundStyle(story.myLiked ? Color(hex: 0xFF3B5C) : .white)
                }
                .buttonStyle(.plain)
                Spacer().frame(width: 14)
            } else {
                Spacer()
                if story.likes > 0 {
                    Image(systemName: "heart.fill")
                        .font(.system(size: 18))
                        .foregroundStyle(Color(hex: 0xFF3B5C))
                    Spacer().frame(width: 5)
                    Text("\(story.likes)")
                        .font(.system(size: 13, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                    Spacer().frame(width: 14)
                }
            }
            commentButton(story)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 12)
    }

    private func replyField(_ story: Story) -> some View {
        HStack(spacing: 8) {
            TextField("", text: $replyText, prompt:
                Text("Reply privately...").foregroundStyle(.white.opacity(0.6)))
                .textFieldStyle(.plain)
                .font(.system(size: 14))
                .foregroundStyle(.white)
                .tint(.white)
                .focused($replyFieldFocused)
            if !replyText.trimmingCharacters(in: .whitespaces).isEmpty {
                Button {
                    sendPrivateReply()
                } label: {
                    Image(systemName: "paperplane.fill")
                        .font(.system(size: 16))
                        .foregroundStyle(.white)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
        .frame(height: 44)
        .frame(maxWidth: .infinity)
        .overlay(Capsule().stroke(.white.opacity(0.55), lineWidth: 1))
        .onChange(of: replyFieldFocused) { _, focused in replyFocused = focused }
    }

    private func commentButton(_ story: Story) -> some View {
        Button { commentMode = true } label: {
            Image(systemName: "bubble.right")
                .font(.system(size: 22))
                .foregroundStyle(.white)
                .overlay(alignment: .topTrailing) {
                    if !story.comments.isEmpty {
                        Text("\(story.comments.count)")
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 4)
                            .padding(.vertical, 1)
                            .background(Capsule().fill(Color.accentColor))
                            .offset(x: 8, y: -5)
                    }
                }
        }
        .buttonStyle(.plain)
    }

    private func composerOverlay(_ story: Story) -> some View {
        StoryCommentComposer(
            onDismiss: { commentMode = false },
            onSend: { text in
                send(comment: text, on: story)
                commentMode = false
            }
        )
    }

    // MARK: data

    private func load() async {
        guard let token = appState.authToken else { return }
        let loaded = await NetworkAPI.shared.getStories(username: username, token: token)
        stories = loaded
        index = 0
        resetSegment()
        if let newest = loaded.map(\.createdAt).max() {
            StoryFeedState.shared.markSeen(username, upTo: newest)
        }
    }

    private func update(_ updated: Story) {
        stories = stories?.map { $0.id == updated.id ? updated : $0 }
    }

    private func toggleLike(_ story: Story) {
        Haptics.light()
        var optimistic = story
        optimistic.myLiked.toggle()
        optimistic.likes = max(0, story.likes + (story.myLiked ? -1 : 1))
        update(optimistic)
        guard let token = appState.authToken else { return }
        Task {
            if let r = await NetworkAPI.shared.likeStory(id: story.id, token: token) {
                var settled = optimistic
                settled.myLiked = r.liked
                settled.likes = r.likes
                update(settled)
            }
        }
    }

    private func toggleCommentLike(_ comment: StoryComment, on story: Story) {
        var optimistic = story
        optimistic.comments = story.comments.map { c in
            guard c.id == comment.id else { return c }
            var n = c
            n.myLiked.toggle()
            n.likes = max(0, c.likes + (c.myLiked ? -1 : 1))
            return n
        }
        update(optimistic)
        guard let token = appState.authToken else { return }
        Task {
            if let r = await NetworkAPI.shared.likeStoryComment(
                storyId: story.id, commentId: comment.id, token: token
            ) {
                var settled = optimistic
                settled.comments = optimistic.comments.map { c in
                    guard c.id == comment.id else { return c }
                    var n = c; n.myLiked = r.liked; n.likes = r.likes; return n
                }
                update(settled)
            }
        }
    }

    private func send(comment text: String, on story: Story) {
        guard let token = appState.authToken else { return }
        Task {
            if let c = await NetworkAPI.shared.addStoryComment(
                storyId: story.id, text: text, token: token
            ) {
                var updated = story
                updated.comments.append(c)
                update(updated)
            }
        }
    }

    private func deleteCurrent(_ story: Story) async {
        guard let token = appState.authToken else { return }
        guard await NetworkAPI.shared.deleteStory(id: story.id, token: token) else { return }
        let remaining = await NetworkAPI.shared.getStories(username: username, token: token)
        stories = remaining
        index = 0
        resetSegment()
        if remaining.isEmpty { onExit() }
    }

    /// A normal 1:1 DM to the author, E2E-encrypted to their trusted devices
    /// exactly like a chat send — same path ChatView uses.
    private func sendPrivateReply() {
        let text = replyText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, let user = appState.currentUser else { return }
        replyText = ""
        replyFieldFocused = false
        Haptics.light()
        let body = "↩️ Story reply: \(text)"
        Task {
            // Never a story reply in the clear: can't seal it → not sent.
            guard let payload = await CryptoSession.shared.encrypt(
                body, to: username, myUsername: user.username, appState: appState
            ) else { return }
            SocketClient.shared.send(sender: user.username, recipient: username, text: payload)
        }
    }
}

// MARK: - Segment clock

/// Drives 0…1 over `duration`, freezing while paused. A display-linked clock
/// rather than an implicit animation, so hold-to-pause stops it mid-run and
/// resuming continues from where it stopped.
private struct SegmentClock: ViewModifier {
    let paused: Bool
    let duration: TimeInterval
    let start: Date
    let onTick: (Double) -> Void

    func body(content: Content) -> some View {
        content.overlay {
            if !paused {
                TimelineView(.animation) { timeline in
                    Color.clear.onChange(of: timeline.date) { _, now in
                        guard duration > 0 else { return }
                        onTick(min(now.timeIntervalSince(start) / duration, 1))
                    }
                }
                .allowsHitTesting(false)
            }
        }
    }
}

// MARK: - Video

/// AVPlayer sized to the story, reporting its real duration so the progress bar
/// runs for exactly the clip's length.
private struct StoryVideoPlayer: View {
    let url: URL
    let paused: Bool
    let onDuration: (TimeInterval) -> Void

    @State private var player = AVPlayer()

    var body: some View {
        PlayerLayerView(player: player)
            .onAppear {
                player.replaceCurrentItem(with: AVPlayerItem(url: url))
                player.isMuted = false
                player.play()
                Task { await reportDuration() }
            }
            .onDisappear { player.pause() }
            .onChange(of: paused) { _, isPaused in
                isPaused ? player.pause() : player.play()
            }
    }

    private func reportDuration() async {
        guard let item = player.currentItem else { return }
        guard let duration = try? await item.asset.load(.duration) else { return }
        let seconds = CMTimeGetSeconds(duration)
        if seconds.isFinite, seconds > 0 { onDuration(seconds) }
    }
}

// MARK: - Helpers

/// "now" / "3m" / "2h" / "1d" from an ISO timestamp.
func storyTimeAgo(_ iso: String) -> String {
    let formatter = ISO8601DateFormatter()
    formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    let date = formatter.date(from: iso) ?? ISO8601DateFormatter().date(from: iso)
    guard let date else { return "" }
    let minutes = max(0, Int(Date().timeIntervalSince(date) / 60))
    switch minutes {
    case 0: return "now"
    case ..<60: return "\(minutes)m"
    case ..<(60 * 24): return "\(minutes / 60)h"
    default: return "\(minutes / (60 * 24))d"
    }
}
