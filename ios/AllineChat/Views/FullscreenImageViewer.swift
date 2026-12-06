//
//  FullscreenImageViewer.swift
//  AllineChat
//
//  Tap an image bubble → this opens full-screen with a native zoom
//  transition (the bubble grows into the viewer). Mirrors Android's
//  FullscreenImageViewer (ChatScreen.kt:5021): black backdrop, fit-scaled
//  image, a Liquid-Glass chevron to dismiss, and a three-dot menu (the
//  native iOS glass menu) for Save / Share. Adds pinch-zoom + double-tap
//  and a swipe-down-to-dismiss gesture that feels at home on iOS.
//

import SwiftUI
import UIKit

/// What `ChatView` presents in its `fullScreenCover(item:)`. `id` matches
/// the `matchedTransitionSource` on the source bubble so the zoom lands
/// on the right image.
struct FullscreenImageItem: Identifiable, Hashable {
    let url: URL
    let caption: String
    var id: String { url.absoluteString }
}

struct FullscreenImageViewer: View {
    let item: FullscreenImageItem
    @Environment(\.dismiss) private var dismiss

    @State private var scale: CGFloat = 1
    @State private var lastScale: CGFloat = 1
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero
    /// Vertical drag while at rest → swipe-to-dismiss (fades the backdrop).
    @State private var dragDismiss: CGSize = .zero
    @State private var chromeVisible = true

    private var backdropOpacity: Double {
        let d = min(abs(dragDismiss.height), 300)
        return 1 - Double(d / 300) * 0.85
    }

    var body: some View {
        ZStack {
            Color.black
                .opacity(backdropOpacity)
                .ignoresSafeArea()

            image
                .scaleEffect(scale)
                .offset(x: offset.width + dragDismiss.width,
                        y: offset.height + dragDismiss.height)
                .gesture(magnification)
                .simultaneousGesture(dragGesture)
                .onTapGesture(count: 2) { toggleZoom() }
                .onTapGesture { withAnimation(.easeInOut(duration: 0.2)) { chromeVisible.toggle() } }

            if chromeVisible {
                chrome
                    .transition(.opacity)
            }
        }
        .statusBarHidden()
    }

    // MARK: - Image

    private var image: some View {
        AsyncImage(url: item.url, transaction: Transaction(animation: .smooth(duration: 0.2))) { phase in
            switch phase {
            case .success(let img):
                img.resizable().scaledToFit()
            case .failure:
                Image(systemName: "photo.badge.exclamationmark")
                    .font(.largeTitle)
                    .foregroundStyle(.white.opacity(0.6))
            default:
                ProgressView().tint(.white)
            }
        }
    }

    // MARK: - Chrome (chevron + three-dot menu + caption)

    private var chrome: some View {
        VStack {
            HStack(alignment: .top) {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.down")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 44)
                        .glassEffect(.regular.interactive(), in: Circle())
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)

                Spacer()

                Menu {
                    Button {
                        ImageSaver.save(from: item.url)
                    } label: { Label("Save Image", systemImage: "square.and.arrow.down") }

                    ShareLink(item: item.url) { Label("Share", systemImage: "square.and.arrow.up") }

                    Button {
                        UIPasteboard.general.url = item.url
                        Haptics.selection()
                    } label: { Label("Copy Link", systemImage: "link") }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 44, height: 44)
                        .glassEffect(.regular.interactive(), in: Circle())
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)

            Spacer()

            if !item.caption.isEmpty {
                Text(item.caption)
                    .font(.system(size: 15, design: .rounded))
                    .foregroundStyle(.white)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 14)
                    .frame(maxWidth: .infinity)
                    .background(
                        LinearGradient(
                            colors: [.clear, .black.opacity(0.55)],
                            startPoint: .top, endPoint: .bottom
                        )
                        .ignoresSafeArea()
                    )
            }
        }
    }

    // MARK: - Gestures

    private var magnification: some Gesture {
        MagnifyGesture()
            .onChanged { value in
                scale = max(1, min(lastScale * value.magnification, 5))
            }
            .onEnded { _ in
                lastScale = scale
                if scale <= 1 { withAnimation(.spring) { resetTransform() } }
            }
    }

    private var dragGesture: some Gesture {
        DragGesture()
            .onChanged { value in
                if scale > 1 {
                    // Pan the zoomed image.
                    offset = CGSize(width: lastOffset.width + value.translation.width,
                                    height: lastOffset.height + value.translation.height)
                } else {
                    // At rest: track a vertical drag for swipe-to-dismiss.
                    dragDismiss = value.translation
                }
            }
            .onEnded { value in
                if scale > 1 {
                    lastOffset = offset
                } else if abs(value.translation.height) > 140 {
                    dismiss()
                } else {
                    withAnimation(.spring) { dragDismiss = .zero }
                }
            }
    }

    private func toggleZoom() {
        withAnimation(.spring(duration: 0.3)) {
            if scale > 1 { resetTransform() } else { scale = 2.5; lastScale = 2.5 }
        }
    }

    private func resetTransform() {
        scale = 1; lastScale = 1; offset = .zero; lastOffset = .zero
    }
}

// MARK: - Image saver

/// Downloads a remote image and writes it to the user's photo library.
/// Requires `NSPhotoLibraryAddUsageDescription` in Info.plist.
enum ImageSaver {
    static func save(from url: URL) {
        Task.detached {
            guard let (data, _) = try? await URLSession.shared.data(from: url),
                  let image = UIImage(data: data) else {
                await MainActor.run { Haptics.error() }
                return
            }
            await MainActor.run {
                UIImageWriteToSavedPhotosAlbum(image, nil, nil, nil)
                Haptics.success()
            }
        }
    }
}
