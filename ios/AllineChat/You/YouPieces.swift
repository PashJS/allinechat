//
//  YouPieces.swift
//  AllineChat
//
//  The remaining You-tab surfaces ported from YouPage.kt:
//
//    • ProfileQrSheet     — YouPage.kt:2244, share link https://allinechat.com/add/<user>
//    • PostsGrid          — YouPage.kt:1966, 3-column square grid
//    • PostComposerSheet  — YouPage.kt:2122, text + optional photo
//    • PostDetailOverlay  — YouPage.kt:2072
//    • ProfileMusicLine   — YouPage.kt:1124, the song pill under the header
//    • ProfilePlaylistSheet — YouPage.kt:1264
//

import SwiftUI
import PhotosUI
import CoreImage.CIFilterBuiltins
import AVFoundation

// MARK: - QR

/// Android builds the same link and offers Copy / Share.
struct ProfileQrSheet: View {
    let username: String
    let onDismiss: () -> Void

    private var link: String { "https://allinechat.com/add/\(username.lowercased())" }

    var body: some View {
        ZStack {
            Color.black.opacity(0.55).ignoresSafeArea().onTapGesture { onDismiss() }

            VStack(spacing: 0) {
                Text("Share profile")
                    .font(.system(size: 20, weight: .heavy, design: .rounded))
                Spacer().frame(height: 4)
                Text("@\(username.lowercased())")
                    .font(.system(size: 14))
                    .foregroundStyle(.primary.opacity(0.5))
                Spacer().frame(height: 18)

                Group {
                    if let image = Self.qrImage(from: link) {
                        Image(uiImage: image)
                            .interpolation(.none)
                            .resizable()
                            .frame(width: 220, height: 220)
                    } else {
                        ProgressView().frame(width: 220, height: 220)
                    }
                }
                .padding(18)
                .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(.white))

                Spacer().frame(height: 18)
                HStack(spacing: 10) {
                    Button {
                        UIPasteboard.general.string = link
                        Haptics.success()
                    } label: {
                        Text("Copy link")
                            .font(.system(size: 14, weight: .bold, design: .rounded))
                            .padding(.horizontal, 22).padding(.vertical, 11)
                            .background(Capsule().fill(Color(uiColor: .secondarySystemGroupedBackground)))
                    }
                    .buttonStyle(.plain)

                    ShareLink(item: URL(string: link)!,
                              message: Text("Add me on Alline: \(link)")) {
                        Text("Share")
                            .font(.system(size: 14, weight: .bold, design: .rounded))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 22).padding(.vertical, 11)
                            .background(Capsule().fill(Color.accentColor))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(24)
            .background(
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(Color(uiColor: .systemGroupedBackground))
            )
            .padding(32)
        }
    }

    /// CoreImage QR — the native equivalent of Android's `qrBitmap`.
    static func qrImage(from string: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
        let context = CIContext()
        guard let cg = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

// MARK: - Posts grid

struct PostsGrid: View {
    let posts: [Post]
    let onOpen: (Post) -> Void

    private let columns = [
        GridItem(.flexible(), spacing: 2),
        GridItem(.flexible(), spacing: 2),
        GridItem(.flexible(), spacing: 2),
    ]

    var body: some View {
        if posts.isEmpty {
            VStack(spacing: 8) {
                Image(systemName: "square.grid.3x3")
                    .font(.system(size: 30))
                    .foregroundStyle(.secondary)
                Text("No posts yet")
                    .font(.system(size: 14, design: .rounded))
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 40)
        } else {
            LazyVGrid(columns: columns, spacing: 2) {
                ForEach(posts) { post in
                    PostTile(post: post)
                        .onTapGesture { onOpen(post) }
                }
            }
        }
    }
}

private struct PostTile: View {
    let post: Post

    var body: some View {
        Color.clear
            .aspectRatio(1, contentMode: .fill)
            .overlay {
                if let url = post.resolvedMedia {
                    CachedAsyncImage(url: url, maxPixel: 600) { phase in
                        switch phase {
                        case .success(let image): image.resizable().scaledToFill()
                        case .loading: Color(uiColor: .secondarySystemBackground)
                        case .failure: textTile
                        }
                    }
                } else {
                    textTile
                }
            }
            .clipped()
            .overlay(alignment: .topTrailing) {
                if post.isVideo {
                    Image(systemName: "play.fill")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(5)
                }
            }
    }

    private var textTile: some View {
        ZStack {
            Color(uiColor: .secondarySystemGroupedBackground)
            Text(post.text)
                .font(.system(size: 12, design: .rounded))
                .foregroundStyle(.primary.opacity(0.75))
                .lineLimit(4)
                .padding(8)
        }
    }
}

// MARK: - Post detail

struct PostDetailOverlay: View {
    let post: Post
    let onClose: () -> Void

    var body: some View {
        ZStack {
            Color.black.opacity(0.9).ignoresSafeArea().onTapGesture { onClose() }
            VStack(spacing: 14) {
                if let url = post.resolvedMedia {
                    CachedAsyncImage(url: url, maxPixel: 2000) { phase in
                        if case .success(let image) = phase {
                            image.resizable().scaledToFit()
                        } else {
                            ProgressView().tint(.white)
                        }
                    }
                }
                if !post.text.isEmpty {
                    Text(post.text)
                        .font(.system(size: 15, design: .rounded))
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                }
                Text(storyTimeAgo(post.createdAt))
                    .font(.system(size: 12))
                    .foregroundStyle(.white.opacity(0.5))
            }
            VStack {
                HStack {
                    Button(action: onClose) {
                        Image(systemName: "xmark")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(.black.opacity(0.4)))
                    }
                    .buttonStyle(.plain)
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.top, 8)
                Spacer()
            }
        }
    }
}

// MARK: - Post composer

struct PostComposerSheet: View {
    let onPosted: () -> Void

    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var text = ""
    @State private var pickerItem: PhotosPickerItem?
    @State private var showPicker = false
    @State private var image: UIImage?
    @State private var imageData: Data?
    @State private var posting = false

    private var canPost: Bool {
        !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || imageData != nil
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("What's happening?", text: $text, axis: .vertical)
                        .lineLimit(3...10)
                }
                Section {
                    if let image {
                        Image(uiImage: image)
                            .resizable().scaledToFit()
                            .frame(maxHeight: 240)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        Button("Remove photo", role: .destructive) {
                            self.image = nil; imageData = nil
                        }
                    } else {
                        Button {
                            showPicker = true
                        } label: {
                            Label("Add photo", systemImage: "photo")
                        }
                    }
                }
            }
            .navigationTitle("New Post")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if posting { ProgressView() }
                    else {
                        Button("Post") { Task { await post() } }
                            .fontWeight(.semibold)
                            .disabled(!canPost)
                    }
                }
            }
            .photosPicker(isPresented: $showPicker, selection: $pickerItem,
                          matching: .images, photoLibrary: .shared())
            .onChange(of: pickerItem) { _, item in
                guard let item else { return }
                Task {
                    defer { pickerItem = nil }
                    guard let data = try? await item.loadTransferable(type: Data.self) else { return }
                    let encoded = await Task.detached(priority: .userInitiated) {
                        ImageDownsampler.jpegForUpload(data: data, maxPixel: 1920, quality: 0.85)
                    }.value
                    guard let encoded else { return }
                    imageData = encoded.data
                    image = UIImage(data: encoded.data)
                }
            }
        }
    }

    private func post() async {
        guard let token = appState.authToken else { return }
        posting = true
        defer { posting = false }

        var hosted: String?
        if let imageData {
            hosted = await NetworkAPI.shared.uploadImageData(imageData, mimeType: "image/jpeg", token: token)
            if hosted == nil { return }
        }
        let ok = await NetworkAPI.shared.createPost(
            text: text.trimmingCharacters(in: .whitespacesAndNewlines),
            mediaUrl: hosted,
            mediaType: hosted == nil ? nil : "image",
            token: token
        )
        if ok {
            Haptics.success()
            onPosted()
            dismiss()
        }
    }
}

// MARK: - Music line + playlist sheet

/// The song pill under the header (YouPage.kt:1124). Tapping the art plays or
/// pauses; tapping the text opens the playlist.
struct ProfileMusicLine: View {
    let onPhoto: Bool
    let onOpenPlaylist: () -> Void

    @State private var music = ProfileMusic.shared
    @State private var player = ProfileMusicPlayer.shared

    var body: some View {
        if let track = music.selected {
            HStack(spacing: 8) {
                Button {
                    player.toggle(track)
                } label: {
                    ZStack {
                        MusicArtwork(track: track, size: 26, corner: 7)
                        Circle().fill(.black.opacity(0.35)).frame(width: 26, height: 26)
                        Image(systemName: playingThis ? "pause.fill" : "play.fill")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundStyle(.white)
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
        } else {
            Button(action: onOpenPlaylist) {
                HStack(spacing: 6) {
                    Image(systemName: "music.note")
                        .font(.system(size: 11, weight: .semibold))
                    Text("Add a song")
                        .font(.system(size: 12.5, weight: .medium, design: .rounded))
                }
                .foregroundStyle(onPhoto ? AnyShapeStyle(.white) : AnyShapeStyle(Color.accentColor))
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(
                    Capsule().fill(onPhoto ? AnyShapeStyle(.white.opacity(0.18))
                                           : AnyShapeStyle(Color(uiColor: .secondarySystemGroupedBackground)))
                )
            }
            .buttonStyle(.plain)
        }
    }

    private var playingThis: Bool {
        player.playing && player.current?.id == music.selected?.id
    }
}

/// Cover art, falling back to a note glyph on a tinted plate.
struct MusicArtwork: View {
    let track: ProfileTrack
    var size: CGFloat = 44
    var corner: CGFloat = 10

    var body: some View {
        Group {
            if let art = track.artURL, let image = UIImage(contentsOfFile: art.path) {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                ZStack {
                    LinearGradient(colors: [.purple.opacity(0.8), .blue.opacity(0.8)],
                                   startPoint: .topLeading, endPoint: .bottomTrailing)
                    Image(systemName: "music.note")
                        .font(.system(size: size * 0.42, weight: .semibold))
                        .foregroundStyle(.white)
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
    }
}

/// The playlist: reorder, pick the profile song, add from Files, remove.
struct ProfilePlaylistSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var music = ProfileMusic.shared
    @State private var player = ProfileMusicPlayer.shared
    @State private var showImporter = false
    @State private var publishing = false

    var body: some View {
        NavigationStack {
            List {
                if music.playlist.isEmpty {
                    ContentUnavailableView(
                        "No songs yet",
                        systemImage: "music.note.list",
                        description: Text("Add a track and it shows on your profile — visitors can play the same song you picked.")
                    )
                    .listRowBackground(Color.clear)
                } else {
                    Section {
                        ForEach(music.playlist) { track in
                            row(track)
                        }
                        .onDelete { offsets in
                            offsets.map { music.playlist[$0] }.forEach(music.remove)
                        }
                        .onMove { music.move(from: $0, to: $1) }
                    } footer: {
                        Text("Tap a song to make it your profile song. Drag to reorder.")
                    }
                }

                Section {
                    Button {
                        showImporter = true
                    } label: {
                        Label("Add from Files", systemImage: "plus.circle.fill")
                    }
                    if !music.playlist.isEmpty {
                        Button {
                            Task {
                                publishing = true
                                await music.publish(appState: appState)
                                publishing = false
                            }
                        } label: {
                            HStack {
                                Label("Publish to profile", systemImage: "icloud.and.arrow.up")
                                if publishing { Spacer(); ProgressView() }
                            }
                        }
                        .disabled(publishing)
                    }
                }
            }
            .navigationTitle("Playlist")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
                ToolbarItem(placement: .primaryAction) { EditButton() }
            }
            .fileImporter(isPresented: $showImporter, allowedContentTypes: [.audio],
                          allowsMultipleSelection: false) { result in
                guard case .success(let urls) = result, let url = urls.first else { return }
                Task {
                    _ = await music.importTrack(from: url)
                    await music.publish(appState: appState)
                }
            }
            .overlay {
                if music.importing {
                    ZStack {
                        Color.black.opacity(0.25).ignoresSafeArea()
                        ProgressView("Importing…").padding(20)
                            .background(RoundedRectangle(cornerRadius: 16).fill(.regularMaterial))
                    }
                }
            }
        }
    }

    private func row(_ track: ProfileTrack) -> some View {
        HStack(spacing: 12) {
            Button {
                player.toggle(track)
            } label: {
                ZStack {
                    MusicArtwork(track: track, size: 44, corner: 10)
                    Circle().fill(.black.opacity(0.35)).frame(width: 26, height: 26)
                    Image(systemName: player.playing && player.current?.id == track.id
                          ? "pause.fill" : "play.fill")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.white)
                }
            }
            .buttonStyle(.plain)

            VStack(alignment: .leading, spacing: 2) {
                Text(track.title)
                    .font(.system(size: 15, weight: .semibold, design: .rounded))
                    .lineLimit(1)
                Text(track.artist)
                    .font(.system(size: 12.5))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer()
            if music.selected?.id == track.id {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(Color.accentColor)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture {
            music.select(track)
            Haptics.selection()
            Task { await music.publish(appState: appState) }
        }
    }
}
