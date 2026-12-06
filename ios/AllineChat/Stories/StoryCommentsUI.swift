//
//  StoryCommentsUI.swift
//  AllineChat
//
//  The two comment surfaces from Android's StoryViewer.kt:
//
//    • StoryCommentComposer — a slide-up bar that pulls the keyboard with it,
//      dimming the story behind. Opening it must NOT push the story's own
//      controls up; it's its own overlay above the keyboard.
//    • StoryCommentsSheet   — 62%-height sheet listing every comment with
//      per-comment likes and an inline input pinned at the bottom.
//
//  Both are dark-on-dark by design: they sit over full-bleed media, so they
//  don't follow the app's light/dark theme.
//

import SwiftUI

// MARK: - Slide-up composer

struct StoryCommentComposer: View {
    let onDismiss: () -> Void
    let onSend: (String) -> Void

    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        ZStack(alignment: .bottom) {
            Color.black.opacity(0.35)
                .ignoresSafeArea()
                .onTapGesture { onDismiss() }

            HStack(alignment: .bottom, spacing: 10) {
                ZStack(alignment: .topLeading) {
                    if text.isEmpty {
                        Text("Add a comment…")
                            .font(.system(size: 14))
                            .foregroundStyle(.white.opacity(0.5))
                            .padding(.horizontal, 16)
                            .padding(.vertical, 13)
                    }
                    TextField("", text: $text, axis: .vertical)
                        .textFieldStyle(.plain)
                        .lineLimit(1...4)
                        .font(.system(size: 14))
                        .foregroundStyle(.white)
                        .tint(.white)
                        .focused($focused)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 13)
                }
                .frame(minHeight: 46)
                .background(
                    RoundedRectangle(cornerRadius: 23, style: .continuous)
                        .fill(Color(hex: 0x1C1C1E).opacity(0.92))
                )

                Button {
                    let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !trimmed.isEmpty else { return }
                    Haptics.light()
                    onSend(trimmed)
                } label: {
                    Image(systemName: "paperplane.fill")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 46, height: 46)
                        .background(
                            Circle().fill(
                                text.trimmingCharacters(in: .whitespaces).isEmpty
                                    ? AnyShapeStyle(Color.white.opacity(0.18))
                                    : AnyShapeStyle(Color.accentColor)
                            )
                        )
                }
                .buttonStyle(.plain)
                .disabled(text.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
        }
        .transition(.opacity)
        .task {
            // Let the slide-in start before pulling the keyboard up.
            try? await Task.sleep(for: .milliseconds(120))
            focused = true
        }
    }
}

// MARK: - Full comments sheet

struct StoryCommentsSheet: View {
    let story: Story
    let onDismiss: () -> Void
    let onToggleCommentLike: (StoryComment) -> Void
    let onSend: (String) -> Void

    @State private var text = ""
    @State private var offset: CGFloat = 0

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .bottom) {
                Color.black.opacity(0.45)
                    .ignoresSafeArea()
                    .onTapGesture { onDismiss() }

                sheet
                    .frame(height: geo.size.height * 0.62)
                    .offset(y: max(0, offset))
                    .gesture(
                        DragGesture()
                            .onChanged { offset = $0.translation.height }
                            .onEnded { value in
                                if value.translation.height > 110 {
                                    onDismiss()
                                } else {
                                    withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) { offset = 0 }
                                }
                            }
                    )
            }
        }
        .ignoresSafeArea(.container, edges: .bottom)
        .transition(.move(edge: .bottom).combined(with: .opacity))
    }

    private var sheet: some View {
        VStack(spacing: 0) {
            Capsule()
                .fill(.white.opacity(0.22))
                .frame(width: 36, height: 5)
                .padding(.top, 9)

            Text("Comments" + (story.comments.isEmpty ? "" : " (\(story.comments.count))"))
                .font(.system(size: 16, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
                .padding(.vertical, 12)

            if story.comments.isEmpty {
                Spacer()
                Text("No comments yet — say something")
                    .font(.system(size: 13))
                    .foregroundStyle(.white.opacity(0.45))
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 14) {
                        ForEach(story.comments) { comment in
                            row(comment)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 4)
                }
            }

            input
        }
        .frame(maxWidth: .infinity)
        .background(
            UnevenRoundedRectangle(
                topLeadingRadius: 26, bottomLeadingRadius: 0,
                bottomTrailingRadius: 0, topTrailingRadius: 26,
                style: .continuous
            )
            .fill(Color(hex: 0x141416))
        )
    }

    private func row(_ comment: StoryComment) -> some View {
        HStack(alignment: .top, spacing: 10) {
            AvatarView(name: comment.sender, size: 32)
            VStack(alignment: .leading, spacing: 1) {
                HStack(spacing: 7) {
                    Text(comment.sender)
                        .font(.system(size: 13, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                    Text(storyTimeAgo(comment.at))
                        .font(.system(size: 11))
                        .foregroundStyle(.white.opacity(0.4))
                }
                Text(comment.text)
                    .font(.system(size: 14, design: .rounded))
                    .foregroundStyle(.white.opacity(0.92))
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 10)
            Button {
                Haptics.selection()
                onToggleCommentLike(comment)
            } label: {
                VStack(spacing: 1) {
                    Image(systemName: comment.myLiked ? "heart.fill" : "heart")
                        .font(.system(size: 15))
                        .foregroundStyle(comment.myLiked ? Color(hex: 0xFF3B5C) : .white.opacity(0.6))
                    if comment.likes > 0 {
                        Text("\(comment.likes)")
                            .font(.system(size: 10))
                            .foregroundStyle(.white.opacity(0.6))
                    }
                }
            }
            .buttonStyle(.plain)
        }
    }

    private var input: some View {
        HStack(spacing: 9) {
            ZStack(alignment: .leading) {
                if text.isEmpty {
                    Text("Add a comment…")
                        .font(.system(size: 13))
                        .foregroundStyle(.white.opacity(0.45))
                }
                TextField("", text: $text)
                    .textFieldStyle(.plain)
                    .font(.system(size: 13))
                    .foregroundStyle(.white)
                    .tint(.white)
            }
            .padding(.horizontal, 14)
            .frame(height: 42)
            .background(Capsule().fill(.white.opacity(0.08)))

            Button {
                let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !trimmed.isEmpty else { return }
                Haptics.light()
                onSend(trimmed)
                text = ""
            } label: {
                Image(systemName: "paperplane.fill")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 42, height: 42)
                    .background(
                        Circle().fill(
                            text.trimmingCharacters(in: .whitespaces).isEmpty
                                ? AnyShapeStyle(Color.white.opacity(0.14))
                                : AnyShapeStyle(Color.accentColor)
                        )
                    )
            }
            .buttonStyle(.plain)
            .disabled(text.trimmingCharacters(in: .whitespaces).isEmpty)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .padding(.bottom, 8)
    }
}
