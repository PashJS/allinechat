//
//  ChannelUI.swift
//  AllineChat
//
//  Channel functionality, matching Android's ChannelPosts/ChatScreen work:
//    • ReactionChips     — in-message emoji chips w/ counts, tap to toggle
//    • PollBubbleView    — live poll with % bars, votes over the socket
//    • PollComposerSheet — owner creates polls (multiple / quiz modes)
//    • ChannelPostFooter — always-visible view count + comments button
//    • CommentsView      — a post's discussion thread (plaintext), rendered
//                          with the same bubbles/background as a real chat
//
//  Channels are PLAINTEXT spaces (the server tallies votes, counts views,
//  fans out comments) — none of this touches the E2E path.
//

import SwiftUI

// MARK: - Quick reactions (shared with the context menu)

let quickReactions = ["👍", "❤️", "🔥", "😂", "😮", "😢"]

// MARK: - Reaction chips

/// The chips row under a bubble: one capsule per emoji with its count,
/// highlighted when it contains MY reaction. Tap = toggle that emoji.
struct ReactionChips: View {
    let reactions: [String: [String]]
    let myUsername: String
    let isMine: Bool
    let onTap: (String) -> Void

    private var sorted: [(emoji: String, users: [String])] {
        reactions
            .map { (emoji: $0.key, users: $0.value) }
            .filter { !$0.users.isEmpty }
            .sorted { $0.users.count == $1.users.count ? $0.emoji < $1.emoji : $0.users.count > $1.users.count }
    }

    var body: some View {
        if !sorted.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 5) {
                    ForEach(sorted, id: \.emoji) { r in
                        let mine = r.users.contains { $0.caseInsensitiveCompare(myUsername) == .orderedSame }
                        Button {
                            Haptics.selection()
                            onTap(r.emoji)
                        } label: {
                            HStack(spacing: 4) {
                                Text(r.emoji).font(.system(size: 13))
                                Text(compactCount(r.users.count))
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(mine ? Color.white : Color.primary)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(
                                Capsule().fill(mine ? Color.blue : Color.primary.opacity(0.08))
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .frame(maxWidth: 260, alignment: isMine ? .trailing : .leading)
        }
    }
}

/// 12 → "12", 35_300 → "35.3K", 1_200_000 → "1.2M".
func compactCount(_ n: Int) -> String {
    switch n {
    case ..<1000: return "\(n)"
    case ..<1_000_000:
        let v = Double(n) / 1000
        return v.truncatingRemainder(dividingBy: 1) < 0.05 ? String(format: "%.0fK", v) : String(format: "%.1fK", v)
    default: return String(format: "%.1fM", Double(n) / 1_000_000)
    }
}

// MARK: - Poll bubble

struct PollBubbleView: View {
    let poll: PollData
    let myUsername: String
    let isMine: Bool
    let onVote: (Int) -> Void

    private var myVotes: Set<Int> { poll.myVotes(myUsername) }
    private var answered: Bool { !myVotes.isEmpty }
    private var fg: Color { isMine ? .white : .primary }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(poll.question)
                .font(.system(size: 15, weight: .semibold, design: .rounded))
                .foregroundStyle(fg)
                .fixedSize(horizontal: false, vertical: true)

            Text(pollKindLabel)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(fg.opacity(0.65))

            ForEach(Array(poll.options.enumerated()), id: \.offset) { idx, opt in
                optionRow(idx: idx, option: opt)
            }

            Text("\(compactCount(poll.totalVotes)) vote\(poll.totalVotes == 1 ? "" : "s")")
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(fg.opacity(0.65))
        }
        .frame(minWidth: 200, maxWidth: 250, alignment: .leading)
    }

    private var pollKindLabel: String {
        if poll.quiz { return "Quiz" }
        return poll.multiple ? "Poll · multiple answers" : "Poll"
    }

    @ViewBuilder
    private func optionRow(idx: Int, option: PollData.Option) -> some View {
        let total = max(1, poll.totalVotes)
        let share = Double(option.votes.count) / Double(total)
        let mine = myVotes.contains(idx)
        // Quiz colouring: after answering, the correct option shows green;
        // my wrong pick shows red.
        let barColor: Color = {
            if poll.quiz && answered {
                if idx == poll.correct { return .green }
                if mine { return .red }
            }
            return isMine ? Color.white.opacity(0.85) : .blue
        }()

        Button {
            // Quiz answers are one-shot; polls allow toggling/re-voting.
            if poll.quiz && answered { return }
            Haptics.selection()
            onVote(idx)
        } label: {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Image(systemName: mine
                          ? "checkmark.circle.fill"
                          : (poll.quiz && answered && idx == poll.correct ? "checkmark.circle" : "circle"))
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(mine || (poll.quiz && answered && idx == poll.correct) ? barColor : fg.opacity(0.5))
                    Text(option.text)
                        .font(.system(size: 14, design: .rounded))
                        .foregroundStyle(fg)
                        .multilineTextAlignment(.leading)
                    Spacer(minLength: 4)
                    if answered || isMine {
                        Text("\(Int((share * 100).rounded()))%")
                            .font(.system(size: 12, weight: .semibold).monospacedDigit())
                            .foregroundStyle(fg.opacity(0.75))
                    }
                }
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(fg.opacity(0.15)).frame(height: 4)
                        Capsule().fill(barColor)
                            .frame(width: max(answered || isMine ? 4 : 0, geo.size.width * share), height: 4)
                    }
                }
                .frame(height: 4)
                .animation(.smooth(duration: 0.3), value: option.votes.count)
            }
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Poll composer

struct PollComposerSheet: View {
    let onCreate: (_ question: String, _ options: [String], _ multiple: Bool, _ quiz: Bool, _ correct: Int) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var question = ""
    @State private var options: [String] = ["", ""]
    @State private var multiple = false
    @State private var quiz = false
    @State private var correct = 0

    private var validOptions: [String] {
        options.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    }
    private var canCreate: Bool {
        !question.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && validOptions.count >= 2
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("QUESTION") {
                    TextField("Ask something…", text: $question, axis: .vertical).lineLimit(1...3)
                }
                Section("OPTIONS") {
                    ForEach(options.indices, id: \.self) { i in
                        HStack {
                            TextField("Option \(i + 1)", text: $options[i])
                            if options.count > 2 {
                                Button {
                                    options.remove(at: i)
                                    if correct >= options.count { correct = 0 }
                                } label: {
                                    Image(systemName: "minus.circle.fill").foregroundStyle(.red)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    if options.count < 10 {
                        Button {
                            options.append("")
                        } label: {
                            Label("Add option", systemImage: "plus.circle.fill")
                        }
                    }
                }
                Section("MODE") {
                    Toggle("Multiple answers", isOn: $multiple).disabled(quiz)
                    Toggle("Quiz mode", isOn: $quiz)
                    if quiz {
                        Picker("Correct answer", selection: $correct) {
                            ForEach(Array(validOptions.enumerated()), id: \.offset) { i, opt in
                                Text(opt).tag(i)
                            }
                        }
                    }
                }
            }
            .navigationTitle("New Poll")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Create") {
                        onCreate(question.trimmingCharacters(in: .whitespacesAndNewlines),
                                 validOptions, multiple && !quiz, quiz, quiz ? correct : -1)
                        dismiss()
                    }
                    .disabled(!canCreate)
                }
            }
        }
    }
}

// MARK: - Channel post footer (views + comments)

/// Telegram-style always-visible post meta: an eye + view count, and a
/// comments pill with the recent commenters' avatars.
struct ChannelPostFooter: View {
    let views: Int
    let commentCount: Int
    let commenters: [String]
    let commentsOn: Bool
    let isMine: Bool
    let onOpenComments: () -> Void

    private var fg: Color { isMine ? .white : .secondary }

    var body: some View {
        HStack(spacing: 10) {
            HStack(spacing: 3) {
                Image(systemName: "eye.fill").font(.system(size: 10))
                Text(compactCount(max(views, 1)))
                    .font(.system(size: 11, weight: .semibold).monospacedDigit())
            }
            .foregroundStyle(fg.opacity(isMine ? 0.8 : 1))

            if commentsOn {
                Button {
                    onOpenComments()
                } label: {
                    HStack(spacing: 4) {
                        if !commenters.isEmpty {
                            HStack(spacing: -6) {
                                ForEach(commenters.suffix(3), id: \.self) { name in
                                    AvatarView(name: name, avatarURL: nil, size: 16)
                                        .overlay(Circle().stroke(Color(uiColor: .systemBackground), lineWidth: 1))
                                }
                            }
                        } else {
                            Image(systemName: "bubble.left").font(.system(size: 10, weight: .semibold))
                        }
                        Text(commentCount > 0 ? "\(compactCount(commentCount)) comments" : "Comment")
                            .font(.system(size: 11, weight: .semibold))
                    }
                    .foregroundStyle(isMine ? Color.white.opacity(0.9) : Color.blue)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Capsule().fill((isMine ? Color.white : Color.blue).opacity(0.14)))
                }
                .buttonStyle(.plain)
            }
            Spacer(minLength: 0)
        }
    }
}

/// Stable per-channel accent for the in-bubble channel name (mirrors
/// Android's avatarColorFor).
func channelAccent(_ name: String) -> Color {
    let palette: [Color] = [.blue, .purple, .pink, .orange, .teal, .indigo, .green, .red]
    return palette[abs(name.lowercased().hashValue) % palette.count]
}

// MARK: - Comments API

extension NetworkAPI {
    /// All comments on one channel post (plaintext).
    func getComments(channelId: String, postId: String, token: String) async -> [Message] {
        await getJSON(path: "/comments",
                      query: [("channelId", channelId), ("postId", postId)],
                      token: token,
                      defaultValue: [])
    }
}

// MARK: - Comments thread

/// A channel post's discussion — the same chat look (wallpaper, bubbles,
/// composer) with the post pinned on top. Comments are plaintext; anyone
/// who can read the channel can join in.
struct CommentsView: View {
    let channel: GroupInfo
    let post: Message
    /// The post's display text (already plaintext in channels).
    let postText: String

    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var comments: [Message] = []
    @State private var loading = true
    @State private var draft = ""
    @State private var replyingTo: Message?
    @State private var tasks: [Task<Void, Never>] = []

    private var me: String { appState.currentUser?.username ?? "" }
    private var isOwner: Bool { channel.creator?.caseInsensitiveCompare(me) == .orderedSame }

    var body: some View {
        ZStack {
            ChatBackground()
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 4) {
                        pinnedPost
                            .padding(.bottom, 8)
                        ForEach(sortedComments) { c in
                            commentRow(c)
                                .id(c.id)
                        }
                        if !loading && comments.isEmpty {
                            Text("No comments yet — start the discussion")
                                .font(.system(size: 13))
                                .foregroundStyle(.secondary)
                                .padding(.top, 24)
                        }
                        Spacer().frame(height: 8).id("bottom")
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 12)
                }
                .defaultScrollAnchor(.bottom)
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: comments.count) {
                    withAnimation(.smooth(duration: 0.25)) { proxy.scrollTo("bottom", anchor: .bottom) }
                }
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) { header }
        .safeAreaInset(edge: .bottom, spacing: 0) { composer }
        .task { await load() }
        .onAppear { attach() }
        .onDisappear { for t in tasks { t.cancel() }; tasks.removeAll() }
    }

    private var sortedComments: [Message] {
        comments.sorted { $0.timestamp < $1.timestamp }
    }

    // MARK: header

    private var header: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(spacing: 10) {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(.blue)
                        .frame(width: 40, height: 40)
                        .glassEffect(.regular.interactive(), in: Circle())
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)

                Spacer()

                VStack(spacing: 1) {
                    Text("Comments")
                        .font(.system(size: 15, weight: .bold, design: .rounded))
                    Text("\(comments.count) comment\(comments.count == 1 ? "" : "s")")
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(.secondary)
                        .contentTransition(.numericText())
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 7)
                .glassEffect(.regular.interactive(), in: Capsule())
                .contentShape(Capsule())

                Spacer()

                Color.clear.frame(width: 40, height: 40)
            }
        }
        .padding(.horizontal, 12)
        .padding(.top, 6)
        .padding(.bottom, 10)
        .background(
            LinearGradient(
                colors: [Color(uiColor: .systemBackground).opacity(0.92), .clear],
                startPoint: .top, endPoint: .bottom
            )
            .ignoresSafeArea(edges: .top)
        )
    }

    /// The post being discussed — a dramatic channel-style bubble with the
    /// channel name inside, pinned above the thread.
    private var pinnedPost: some View {
        HStack {
            ChatBubble(isMine: false, showTail: true) {
                VStack(alignment: .leading, spacing: 5) {
                    Text(channel.name)
                        .font(.system(size: 13, weight: .bold, design: .rounded))
                        .foregroundStyle(channelAccent(channel.name))
                    if let poll = post.poll {
                        Text("📊 \(poll.question)")
                            .font(.system(size: 15, design: .rounded))
                    } else {
                        Text(MessageAttachment.previewText(postText))
                            .font(.system(size: 15, design: .rounded))
                            .lineLimit(6)
                    }
                    HStack(spacing: 3) {
                        Image(systemName: "eye.fill").font(.system(size: 10))
                        Text(compactCount(max(post.views, 1)))
                            .font(.system(size: 11, weight: .semibold))
                    }
                    .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 48)
        }
    }

    // MARK: comment rows

    @ViewBuilder
    private func commentRow(_ c: Message) -> some View {
        let mine = c.isFromMe(currentUsername: me)
        VStack(alignment: mine ? .trailing : .leading, spacing: 2) {
            if !mine {
                Text(c.sender)
                    .font(.system(size: 11, weight: .semibold, design: .rounded))
                    .foregroundStyle(channelAccent(c.sender))
                    .padding(.leading, 14)
            }
            HStack(alignment: .bottom, spacing: 6) {
                if mine { Spacer(minLength: 48) }
                ChatBubble(isMine: mine, showTail: true) {
                    VStack(alignment: .leading, spacing: 4) {
                        if let quoted = c.replyToText, !quoted.isEmpty {
                            HStack(spacing: 6) {
                                RoundedRectangle(cornerRadius: 1.5)
                                    .fill(mine ? Color.white.opacity(0.8) : Color.blue)
                                    .frame(width: 3)
                                Text(MessageAttachment.previewText(quoted))
                                    .font(.system(size: 12.5, design: .rounded))
                                    .foregroundStyle(mine ? Color.white.opacity(0.85) : Color.secondary)
                                    .lineLimit(2)
                            }
                        }
                        if c.isDeleted {
                            Text("Comment deleted").italic().foregroundStyle(.secondary)
                        } else {
                            Text(c.text)
                                .font(.system(size: 15, design: .rounded))
                        }
                    }
                }
                .contextMenu {
                    ControlGroup {
                        ForEach(quickReactions, id: \.self) { e in
                            Button(e) { react(c, emoji: e) }
                        }
                    }
                    .controlGroupStyle(.palette)
                    Button { replyingTo = c } label: { Label("Reply", systemImage: "arrowshape.turn.up.left") }
                    Button {
                        UIPasteboard.general.string = c.text
                        Haptics.selection()
                    } label: { Label("Copy", systemImage: "doc.on.doc") }
                    if (mine || isOwner) && !c.isDeleted {
                        Divider()
                        Button(role: .destructive) {
                            SocketClient.shared.deleteComment(id: c.id)
                        } label: { Label("Delete", systemImage: "trash") }
                    }
                }
                if !mine { Spacer(minLength: 48) }
            }
            ReactionChips(reactions: c.reactions, myUsername: me, isMine: mine) { emoji in
                react(c, emoji: emoji)
            }
        }
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
    }

    // MARK: composer

    private var composer: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(alignment: .bottom, spacing: 10) {
                VStack(spacing: 0) {
                    if let rep = replyingTo {
                        HStack(spacing: 10) {
                            RoundedRectangle(cornerRadius: 2).fill(Color.blue).frame(width: 3, height: 30)
                            VStack(alignment: .leading, spacing: 1) {
                                Text("Replying to \(rep.sender)")
                                    .font(.system(size: 12, weight: .bold, design: .rounded))
                                    .foregroundStyle(.blue)
                                Text(rep.text)
                                    .font(.system(size: 13, design: .rounded))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Button { replyingTo = nil } label: {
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
                    }
                    HStack(alignment: .bottom, spacing: 6) {
                        TextField("Comment", text: $draft, axis: .vertical)
                            .lineLimit(1...5)
                            .textFieldStyle(.plain)
                            .padding(.vertical, 11)
                            .padding(.leading, 16)
                        if !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            Button {
                                send()
                            } label: {
                                Image(systemName: "arrow.up")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 32, height: 32)
                                    .background(Circle().fill(Color.blue))
                            }
                            .buttonStyle(.plain)
                            .padding(.trailing, 6)
                            .padding(.bottom, 6)
                        }
                    }
                }
                .glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                .contentShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            }
            .padding(.horizontal, 12)
            .padding(.top, 6)
            .padding(.bottom, 8)
        }
        .background(
            LinearGradient(
                colors: [.clear, Color(uiColor: .systemBackground).opacity(0.92)],
                startPoint: .top, endPoint: .bottom
            )
            .ignoresSafeArea(edges: .bottom)
        )
    }

    // MARK: data

    private func load() async {
        guard let token = appState.authToken else { return }
        comments = await NetworkAPI.shared.getComments(channelId: channel.id, postId: post.id, token: token)
        loading = false
    }

    private func attach() {
        // Live comments for THIS post.
        let stream = SocketClient.shared.commentStream()
        tasks.append(Task {
            for await c in stream {
                guard c.channelId == channel.id, c.postId == post.id else { continue }
                if !comments.contains(where: { $0.id == c.id }) { comments.append(c) }
            }
        })
        // Reactions on comments.
        let reactions = SocketClient.shared.reactionStream()
        tasks.append(Task {
            for await r in reactions {
                guard r.channelId == channel.id, r.postId == post.id else { continue }
                if let idx = comments.firstIndex(where: { $0.id == r.id }) {
                    comments[idx] = comments[idx].copy(reactions: r.reactions)
                }
            }
        })
        // Deletions.
        let deletes = SocketClient.shared.commentDeleteStream()
        tasks.append(Task {
            for await d in deletes {
                guard d.channelId == channel.id, d.postId == post.id else { continue }
                if let idx = comments.firstIndex(where: { $0.id == d.id }) {
                    comments[idx] = comments[idx].copy(text: "", isDeleted: true)
                }
            }
        })
    }

    private func send() {
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        Haptics.light()
        SocketClient.shared.addComment(
            channelId: channel.id, postId: post.id, text: text,
            replyToId: replyingTo?.id,
            replyToSender: replyingTo?.sender,
            replyToText: replyingTo.map { String($0.text.prefix(200)) }
        )
        draft = ""
        replyingTo = nil
    }

    private func react(_ c: Message, emoji: String) {
        let mineNow = c.reactions[emoji]?.contains { $0.caseInsensitiveCompare(me) == .orderedSame } ?? false
        SocketClient.shared.react(messageId: c.id, emoji: mineNow ? "" : emoji)
    }
}

// MARK: - Subscriber action row

/// Round icon-only action, flanking the centre capsule. Icon carries the
/// meaning; the label is for VoiceOver.
struct ChannelActionBall: View {
    let icon: String
    let label: String
    var enabled: Bool = true
    let action: () -> Void

    static let diameter: CGFloat = 46

    var body: some View {
        Button(action: action) { Face(icon: icon) }
            .buttonStyle(.plain)
            .disabled(!enabled)
            .opacity(enabled ? 1 : 0.4)
            .accessibilityLabel(label)
    }

    /// Visuals alone, so a ShareLink — which brings its own button behaviour —
    /// can wear the same face.
    struct Face: View {
        let icon: String
        var body: some View {
            Image(systemName: icon)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(.blue)
                .frame(width: ChannelActionBall.diameter, height: ChannelActionBall.diameter)
                .glassEffect(.regular.interactive(), in: Circle())
                .contentShape(Circle())
                .contentShape(Circle())
        }
    }
}

/// The wide, deliberately short capsule between the two balls.
struct ChannelActionCapsule: View {
    let icon: String
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: icon).font(.system(size: 13, weight: .semibold))
                Text(label)
                    .font(.system(size: 13, weight: .semibold, design: .rounded))
                    .lineLimit(1)
            }
            .foregroundStyle(.blue)
            .frame(maxWidth: .infinity)
            .frame(height: 34)
            .glassEffect(.regular.interactive(), in: Capsule())
            .contentShape(Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// A DM opened from a channel: addressed to `owner`, but worn as the channel.
struct ChannelDMTarget: Identifiable {
    let owner: String
    let channelName: String
    let channelAvatar: String?
    var id: String { owner.lowercased() }
}

/// The name + avatar a thread should be presented under, when that differs
/// from the account it is actually addressed to.
struct ChatIdentity: Hashable {
    let name: String
    let avatar: String?
}

/// Identifiable box so ChatView can fullScreenCover(item:) a post's thread.
struct CommentsTarget: Identifiable {
    let post: Message
    let postText: String
    var id: String { post.id }
}
