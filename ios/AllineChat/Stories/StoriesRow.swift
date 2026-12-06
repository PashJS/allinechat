//
//  StoriesRow.swift
//  AllineChat
//
//  Port of Android's StoryRingAvatar (Components.kt:94) and InboxStoriesRow
//  (StoryFeedUi.kt:34). Geometry, colours and behaviour are matched to the
//  Android originals so the two clients read as the same product:
//
//    • ring width  = size × 0.05, clamped 2…3 pt
//    • inner gap   = size × 0.04, clamped 2…3 pt
//    • unseen ring = sweep(accent → #34C759 → #FF9500 → accent)
//    • seen ring   = sweep(#8E8E93 → #C7C7CC → #8E8E93)
//    • publishing  = the ring alone rotates (~1.5 turns/s) while the avatar
//                    stays still, then settles
//    • cell width  = 68 pt, 64 pt avatar, 14 pt spacing, 12 pt label
//

import SwiftUI

// MARK: - Ring avatar

struct StoryRingAvatar: View {
    let name: String
    var avatarURL: String? = nil
    let hasStory: Bool
    var seen: Bool = false
    var size: CGFloat = 54
    /// Publish in progress. Shows the bright (unseen) ring so there IS a
    /// signal, but deliberately does NOT animate — see the note on `body`.
    var spinning: Bool = false
    var onTap: (() -> Void)? = nil

    private var ringWidth: CGFloat { min(max(size * 0.05, 2), 3) }
    private var gap: CGFloat { min(max(size * 0.04, 2), 3) }

    private var ringGradient: AngularGradient {
        let colors: [Color] = (seen && !spinning)
            ? [Color(hex: 0x8E8E93), Color(hex: 0xC7C7CC), Color(hex: 0x8E8E93)]
            : [.accentColor, Color(hex: 0x34C759), Color(hex: 0xFF9500), .accentColor]
        return AngularGradient(colors: colors, center: .center)
    }

    // Android whirls this ring while a story uploads. That was ported and it
    // was wrong here twice over: a `repeatForever` animation can't be stopped
    // by animating the same property to the same value, so the ring never
    // actually settled — it just span for the rest of the session. And a
    // never-ending SwiftUI animation sitting in a scrolling list is the same
    // invalidation problem that made the chat scroll by itself.
    //
    // So: no motion. `spinning` still forces the bright ring, which is enough
    // to say "this is going out" without anything moving.
    var body: some View {
        Group {
            if hasStory || spinning {
                ZStack {
                    Circle().strokeBorder(ringGradient, lineWidth: ringWidth)
                    AvatarView(name: name, avatarURL: avatarURL, size: size - 2 * (ringWidth + gap))
                }
                .frame(width: size, height: size)
            } else {
                AvatarView(name: name, avatarURL: avatarURL, size: size)
            }
        }
        .contentShape(Circle())
        .onTapGesture { onTap?() }
    }
}

// MARK: - Inbox row

/// The horizontal stories strip at the top of the inbox: "Your Story" first
/// (tap to add), then everyone with an active story, unseen first.
struct InboxStoriesRow: View {
    let me: User
    let onAddStory: () -> Void
    let onOpenUser: (String) -> Void

    @State private var feed = StoryFeedState.shared

    private let cellWidth: CGFloat = 68
    private let avatarSize: CGFloat = 64

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 14) {
                yourStoryCell
                ForEach(feed.orderedAuthors) { entry in
                    storyCell(
                        label: entry.displayName.isEmpty ? entry.username : entry.displayName,
                        labelColor: feed.isUnseen(entry.username) ? .primary : .secondary
                    ) {
                        StoryRingAvatar(
                            name: entry.displayName.isEmpty ? entry.username : entry.displayName,
                            avatarURL: entry.avatar,
                            hasStory: true,
                            seen: !feed.isUnseen(entry.username),
                            size: avatarSize,
                            onTap: { onOpenUser(entry.username) }
                        )
                        .captureStoryBounds(for: entry.username)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
        }
    }

    private var yourStoryCell: some View {
        storyCell(label: "Your Story", labelColor: .primary) {
            ZStack(alignment: .bottomTrailing) {
                StoryRingAvatar(
                    name: me.username,
                    avatarURL: me.avatar,
                    hasStory: feed.myHasStory,
                    seen: false,
                    size: avatarSize,
                    spinning: feed.publishing,
                    onTap: feed.myHasStory ? { onOpenUser(me.username) } : onAddStory
                )
                .captureStoryBounds(for: me.username)
                // The always-present "add without thinking" affordance.
                Image(systemName: "plus")
                    .font(.system(size: 11, weight: .heavy))
                    .foregroundStyle(.white)
                    .frame(width: 19, height: 19)
                    .background(Circle().fill(Color.accentColor))
                    .overlay(Circle().stroke(Color(uiColor: .systemBackground), lineWidth: 1.5))
                    .contentShape(Circle())
                    .onTapGesture { onAddStory() }
            }
        }
    }

    private func storyCell<Avatar: View>(
        label: String,
        labelColor: Color,
        @ViewBuilder avatar: () -> Avatar
    ) -> some View {
        VStack(spacing: 5) {
            avatar()
            Text(label)
                .font(.system(size: 12, weight: .medium, design: .rounded))
                .foregroundStyle(labelColor)
                .lineLimit(1)
                .truncationMode(.tail)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
        }
        .frame(width: cellWidth)
    }
}

// MARK: - Bounds capture

private struct StoryBoundsCapture: ViewModifier {
    let username: String

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { proxy in
                Color.clear
                    .onAppear { record(proxy.frame(in: .global)) }
                    .onChange(of: proxy.frame(in: .global)) { _, rect in record(rect) }
            }
        )
    }

    private func record(_ rect: CGRect) {
        StoryFeedState.shared.setBounds(rect, for: username)
    }
}

extension View {
    /// Remember where this circle sits on screen, so the viewer can grow out
    /// of it and shrink back into it.
    func captureStoryBounds(for username: String) -> some View {
        modifier(StoryBoundsCapture(username: username))
    }
}

// MARK: - Viewer entry point

/// Opens the full-screen viewer for one author, with the cube-swipe order set
/// to the feed's order (unseen first). Your own story views alone; an author
/// somehow absent from the feed is put at the front.
struct UserStoriesViewer: View {
    let username: String
    let me: String
    let onDismiss: () -> Void

    var body: some View {
        let target = username.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let isMe = target == me.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let users: [String] = {
            if isMe { return [target] }
            let ordered = StoryFeedState.shared.orderedAuthors.map(\.username)
            return ordered.contains(target) ? ordered : [target] + ordered
        }()
        StoryPagerViewer(
            users: users,
            startIndex: users.firstIndex(of: target) ?? 0,
            me: me,
            sourceBounds: StoryFeedState.shared.bounds(for: target),
            onDismiss: onDismiss
        )
    }
}

// MARK: - Helpers

extension Color {
    /// 0xRRGGBB literal, so the Android hex constants can be transcribed as-is.
    init(hex: UInt32) {
        self.init(
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255
        )
    }
}

// MARK: - Presentation plumbing

/// Identifiable box so the inbox can `fullScreenCover(item:)` an author.
struct StoryViewTarget: Identifiable {
    let username: String
    var id: String { username.lowercased() }
}

/// `fullScreenCover` paints an opaque system background behind its content,
/// which would sit in front of the shrinking story and kill the close
/// animation. This clears the host window's backing colour so the scrim the
/// viewer draws itself is the only thing there.
struct ClearCoverBackground: UIViewRepresentable {
    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        DispatchQueue.main.async {
            view.superview?.superview?.backgroundColor = .clear
        }
        return view
    }
    func updateUIView(_ uiView: UIView, context: Context) {}
}
