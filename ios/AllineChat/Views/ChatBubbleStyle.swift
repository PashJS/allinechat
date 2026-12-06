//
//  ChatBubbleStyle.swift
//  AllineChat
//
//  Direct port of the Android chat-bubble visual:
//
//    * Rounded-rect bubble body (corner radius 18).
//    * An iMessage-style TAIL hanging off the bottom corner — same
//      cubic-bezier outline the Android `IMessageTailShape` uses
//      (ChatScreen.kt:4088). Filled in the same colour as the body so
//      they read as one shape.
//
//  We render body + tail as two SwiftUI shapes layered in a ZStack so
//  each remains simple (and antialiasing on iOS handles the seam where
//  they meet without needing one big combined path).
//

import SwiftUI

// MARK: - Tail shape

/// Verbatim port of Android's `IMessageTailShape`. 20×20 unit grid; we
/// scale every point by the actual rect size on draw.
struct ChatBubbleTail: Shape {
    let isMine: Bool

    func path(in rect: CGRect) -> Path {
        let s: CGFloat = 20
        let sx = rect.width / s
        let sy = rect.height / s

        // Horizontal mirror when isMine = true so the tail hangs off
        // the right side instead of the left.
        func x(_ v: CGFloat) -> CGFloat { isMine ? (s - v) * sx : v * sx }
        func y(_ v: CGFloat) -> CGFloat { v * sy }

        var path = Path()
        path.move(to: CGPoint(x: x(20), y: y(0)))
        path.addLine(to: CGPoint(x: x(20), y: y(11)))
        path.addCurve(
            to: CGPoint(x: x(5), y: y(17)),
            control1: CGPoint(x: x(20), y: y(15)),
            control2: CGPoint(x: x(14), y: y(17))
        )
        path.addCurve(
            to: CGPoint(x: x(13), y: y(0)),
            control1: CGPoint(x: x(10), y: y(15)),
            control2: CGPoint(x: x(13), y: y(12))
        )
        path.closeSubpath()
        return path
    }
}

// MARK: - Bubble background

/// Drop-in background for a chat bubble. Place behind a Text / VStack
/// in a ZStack(alignment: .bottomLeading|.bottomTrailing) so the tail
/// hooks onto the bottom edge.
struct ChatBubbleBackground: View {
    let isMine: Bool
    let showTail: Bool
    var fill: AnyShapeStyle

    init(isMine: Bool, showTail: Bool, fill: some ShapeStyle) {
        self.isMine = isMine
        self.showTail = showTail
        self.fill = AnyShapeStyle(fill)
    }

    /// `@AppStorage` so dragging the slider restyles live.
    @AppStorage(AppearancePrefs.cornerRadiusKey) private var cornerRadius: Double = 20

    private var bubbleRadius: CGFloat { max(0, min(32, CGFloat(cornerRadius))) }

    var body: some View {
        // Copied verbatim from Android (ChatScreen.kt:4137 + 4604):
        // a CIRCULAR-corner 20pt rounded rect with the tail glued to the
        // bottom corner — size 16×18, offset x ±10.2, y +1.5 — the SAME
        // for every bubble regardless of how many rows it spans. (Using
        // `.continuous` here is what made the tail drift on tall bubbles.)
        // Radius comes from Personalization → Corner radius (0…32, default
        // 24 there but 20 here to preserve the Android-matched look when the
        // slider has never been touched). It was previously hardcoded, which
        // is why that slider did nothing.
        RoundedRectangle(cornerRadius: bubbleRadius)
            .fill(fill)
            .overlay(alignment: isMine ? .bottomTrailing : .bottomLeading) {
                if showTail {
                    ChatBubbleTail(isMine: isMine)
                        .fill(fill)
                        .frame(width: 16, height: 18)
                        .offset(x: isMine ? 10.2 : -10.2, y: 1.5)
                        .allowsHitTesting(false)
                }
            }
    }
}

// MARK: - Bubble container

/// What an actual chat bubble looks like — text (or arbitrary content)
/// wrapped in the styled background, with the right horizontal
/// alignment + max width.
struct ChatBubble<Content: View>: View {
    let isMine: Bool
    let showTail: Bool
    let content: Content

    init(isMine: Bool, showTail: Bool, @ViewBuilder content: () -> Content) {
        self.isMine = isMine
        self.showTail = showTail
        self.content = content()
    }

    var body: some View {
        content
            .padding(.vertical, 9)
            .padding(.horizontal, 13)
            .background(
                ChatBubbleBackground(
                    isMine: isMine,
                    showTail: showTail,
                    fill: isMine
                        ? AnyShapeStyle(Color.blue)
                        : AnyShapeStyle(Color(uiColor: .secondarySystemBackground))
                )
            )
            .foregroundStyle(isMine ? .white : .primary)
    }
}

#Preview {
    VStack(spacing: 12) {
        HStack {
            ChatBubble(isMine: false, showTail: true) {
                Text("Hey, this is incoming.")
            }
            Spacer()
        }
        HStack {
            ChatBubble(isMine: false, showTail: false) {
                Text("Another line.")
            }
            Spacer()
        }
        HStack {
            Spacer()
            ChatBubble(isMine: true, showTail: true) {
                Text("And this is my reply.")
            }
        }
    }
    .padding()
    .background(Color(uiColor: .systemBackground))
}
