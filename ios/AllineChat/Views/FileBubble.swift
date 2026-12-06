//
//  FileBubble.swift
//  AllineChat
//
//  File attachment UI: the message bubble, the "+" attachment menu, and the
//  send-preview sheet (rename + custom "skin" picture + caption).
//

import SwiftUI
import PhotosUI
import UIKit
import Combine
import QuickLook

// MARK: - File type → icon mapping

/// Maps a filename's extension to an SF Symbol + tint. mp3 → audio note,
/// webp/html → browser globe, etc. Mirrors Android's `fileTypeIcon`.
func fileTypeSymbol(_ name: String) -> (symbol: String, color: Color) {
    let ext = (name as NSString).pathExtension.lowercased()
    switch ext {
    case "mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "wma", "aiff":
        return ("music.note", .pink)
    case "webp", "html", "htm", "xht", "xhtml", "url", "webloc":
        return ("globe", .blue)
    case "jpg", "jpeg", "png", "gif", "heic", "heif", "bmp", "svg", "tif", "tiff":
        return ("photo.fill", .green)
    case "mp4", "mov", "avi", "mkv", "webm", "m4v", "wmv", "flv", "3gp":
        return ("film.fill", .purple)
    case "pdf":
        return ("doc.richtext.fill", .red)
    case "zip", "rar", "7z", "tar", "gz", "bz2", "xz":
        return ("archivebox.fill", .brown)
    case "doc", "docx", "odt", "pages", "rtf":
        return ("doc.text.fill", .blue)
    case "xls", "xlsx", "csv", "ods", "numbers":
        return ("tablecells.fill", .green)
    case "ppt", "pptx", "odp", "key":
        return ("rectangle.on.rectangle.fill", .orange)
    case "js", "ts", "jsx", "tsx", "py", "java", "kt", "kts", "c", "cpp", "cs",
         "go", "rs", "rb", "php", "swift", "json", "xml", "css", "sh", "yml", "yaml":
        return ("chevron.left.forwardslash.chevron.right", .teal)
    case "txt", "md", "log":
        return ("doc.plaintext.fill", .gray)
    default:
        return ("doc.fill", .gray)
    }
}

// MARK: - Download with progress

/// Streams a remote file to a temp location, publishing download progress so
/// the bubble can show a progress bar. On finish, the local URL is presented
/// via Quick Look.
final class FileDownloader: NSObject, ObservableObject, URLSessionDownloadDelegate {
    enum Phase: Equatable { case idle, downloading, ready, failed }
    @Published var progress: Double = 0
    @Published var phase: Phase = .idle
    private(set) var fileURL: URL?
    private var suggestedName = "file"
    private var session: URLSession?

    func start(remote: URL, name: String) {
        guard phase != .downloading else { return }
        suggestedName = name.isEmpty ? "file" : name
        progress = 0
        phase = .downloading
        let s = URLSession(configuration: .default, delegate: self, delegateQueue: nil)
        session = s
        s.downloadTask(with: remote).resume()
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didWriteData bytesWritten: Int64, totalBytesWritten: Int64,
                    totalBytesExpectedToWrite: Int64) {
        guard totalBytesExpectedToWrite > 0 else { return }
        let p = Double(totalBytesWritten) / Double(totalBytesExpectedToWrite)
        DispatchQueue.main.async { self.progress = p }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didFinishDownloadingTo location: URL) {
        // Must relocate synchronously — `location` is removed once this returns.
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("downloads", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let safe = suggestedName.replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "\\", with: "_")
        let dest = dir.appendingPathComponent(safe.isEmpty ? "file" : safe)
        try? FileManager.default.removeItem(at: dest)
        do {
            try FileManager.default.moveItem(at: location, to: dest)
            DispatchQueue.main.async { self.fileURL = dest; self.progress = 1; self.phase = .ready }
        } catch {
            DispatchQueue.main.async { self.phase = .failed }
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if error != nil { DispatchQueue.main.async { if self.phase != .ready { self.phase = .failed } } }
    }
}

// MARK: - File bubble

struct FileMessageBubble: View {
    let url: URL
    let name: String
    let size: Int64
    let skin: String
    let caption: String
    let isMine: Bool

    @StateObject private var dl = FileDownloader()
    @State private var previewURL: URL?

    private var fg: Color { isMine ? .white : .primary }
    private var meta: String {
        [name.fileExt, MessageAttachment.fileSizeString(size)].filter { !$0.isEmpty }.joined(separator: " • ")
    }
    private var typeIcon: (symbol: String, color: Color) { fileTypeSymbol(name) }
    private var showBar: Bool { dl.phase == .downloading || (dl.progress > 0 && dl.progress < 1) }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                downloadButton                       // first priority: big round install button
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        if !skin.isEmpty, let su = AvatarView.resolve(skin) {
                            AsyncImage(url: su) { i in i.resizable().scaledToFill() } placeholder: { Color.clear }
                                .frame(width: 18, height: 18).clipShape(RoundedRectangle(cornerRadius: 5))
                        } else {
                            Image(systemName: typeIcon.symbol)
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(isMine ? fg.opacity(0.9) : typeIcon.color)
                        }
                        Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(fg).lineLimit(1)
                    }
                    if !meta.isEmpty {
                        Text(meta).font(.system(size: 12)).foregroundStyle(fg.opacity(0.7)).lineLimit(1)
                    }
                    if showBar {
                        ProgressView(value: dl.progress)
                            .progressViewStyle(.linear)
                            .tint(isMine ? .white : .blue)
                            .frame(height: 3)
                            .padding(.top, 2)
                    }
                }
                Spacer(minLength: 0)
            }
            if !caption.isEmpty {
                Text(caption).font(.system(size: 15)).foregroundStyle(fg)
            }
        }
        .padding(11)
        .frame(maxWidth: 280, alignment: .leading)
        .background(isMine ? Color.blue : Color(uiColor: .secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .quickLookPreview($previewURL)
    }

    private var downloadButton: some View {
        Button(action: tap) {
            ZStack {
                Circle().fill(fg.opacity(0.16))
                switch dl.phase {
                case .downloading:
                    Circle()
                        .trim(from: 0, to: max(0.02, dl.progress))
                        .stroke(fg, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                        .padding(4)
                    Image(systemName: "arrow.down").font(.system(size: 15, weight: .bold)).foregroundStyle(fg)
                case .ready:
                    Image(systemName: "arrow.up.forward").font(.system(size: 19, weight: .bold)).foregroundStyle(fg)
                default:
                    Image(systemName: "arrow.down").font(.system(size: 21, weight: .bold)).foregroundStyle(fg)
                }
            }
            .frame(width: 50, height: 50)
        }
        .buttonStyle(.plain)
    }

    private func tap() {
        switch dl.phase {
        case .ready:
            previewURL = dl.fileURL
        case .downloading:
            break
        default:
            dl.start(remote: url, name: name)
        }
    }
}

// MARK: - Attachment menu

struct AttachmentMenuSheet: View {
    var onGallery: () -> Void
    var onFiles: () -> Void
    var onMusic: () -> Void
    var onLocation: () -> Void
    var onContacts: () -> Void
    /// Non-nil in channels/public groups (the plaintext spaces polls work in).
    var onPoll: (() -> Void)? = nil
    /// Device-to-device messaging with no internet at all.
    var onOffline: () -> Void = {}
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            row("photo.fill", "Gallery", .green) { dismiss(); onGallery() }
            divider
            row("doc.fill", "Files", .blue) { dismiss(); onFiles() }
            divider
            row("music.note", "Music", .pink) { dismiss(); onMusic() }
            divider
            row("mappin.circle.fill", "Location", .teal) { dismiss(); onLocation() }
            divider
            row("person.crop.circle.fill", "Contacts", .orange) { dismiss(); onContacts() }
            divider
            row("antenna.radiowaves.left.and.right", "Offline Message", .purple) { dismiss(); onOffline() }
            if let onPoll {
                divider
                row("chart.bar.fill", "Poll", .purple) { dismiss(); onPoll() }
            }
            Spacer(minLength: 0)
        }
        .padding(.top, 12)
        .presentationDetents([.height(onPoll == nil ? 340 : 396)])
        .presentationDragIndicator(.visible)
    }

    private var divider: some View { Divider().padding(.leading, 62) }

    private func row(_ icon: String, _ label: String, _ color: Color, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon).font(.system(size: 19)).foregroundStyle(.white)
                    .frame(width: 34, height: 34).background(RoundedRectangle(cornerRadius: 10).fill(color))
                Text(label).font(.system(size: 17, weight: .semibold)).foregroundStyle(.primary)
                Spacer()
            }
            .padding(.horizontal, 20).padding(.vertical, 11)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

// MARK: - File send preview

struct FilePreviewSheet: View {
    let initialName: String
    let sizeBytes: Int64
    /// (display name, caption, optional custom skin image)
    let onSend: (String, String, UIImage?) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var name: String
    @State private var caption = ""
    @State private var skinItem: PhotosPickerItem?
    @State private var skinImage: UIImage?

    init(initialName: String, sizeBytes: Int64, onSend: @escaping (String, String, UIImage?) -> Void) {
        self.initialName = initialName
        self.sizeBytes = sizeBytes
        self.onSend = onSend
        self._name = State(initialValue: initialName)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        Spacer()
                        PhotosPicker(selection: $skinItem, matching: .images) {
                            ZStack(alignment: .bottomTrailing) {
                                Group {
                                    if let skinImage {
                                        Image(uiImage: skinImage).resizable().scaledToFill()
                                    } else {
                                        ZStack {
                                            RoundedRectangle(cornerRadius: 20).fill(Color.blue.opacity(0.12))
                                            VStack(spacing: 2) {
                                                Image(systemName: "doc.fill").font(.system(size: 28)).foregroundStyle(.blue)
                                                if !initialName.fileExt.isEmpty {
                                                    Text(initialName.fileExt).font(.system(size: 9, weight: .bold)).foregroundStyle(.blue)
                                                }
                                            }
                                        }
                                    }
                                }
                                .frame(width: 80, height: 80)
                                .clipShape(RoundedRectangle(cornerRadius: 20))
                                Image(systemName: "camera.fill").font(.system(size: 12, weight: .bold)).foregroundStyle(.white)
                                    .frame(width: 26, height: 26).background(Circle().fill(.blue))
                            }
                        }
                        Spacer()
                    }
                    .listRowBackground(Color.clear)
                }
                Section("Name") {
                    TextField("File name", text: $name)
                    if sizeBytes > 0 {
                        Text(MessageAttachment.fileSizeString(sizeBytes)).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                Section("Caption") {
                    TextField("Add a caption…", text: $caption, axis: .vertical).lineLimit(1...4)
                }
            }
            .navigationTitle("Send File")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Send") {
                        onSend(name.trimmingCharacters(in: .whitespacesAndNewlines), caption.trimmingCharacters(in: .whitespacesAndNewlines), skinImage)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .onChange(of: skinItem) { _, item in
                guard let item else { return }
                Task {
                    if let data = try? await item.loadTransferable(type: Data.self), let img = UIImage(data: data) {
                        await MainActor.run { skinImage = img }
                    }
                }
            }
        }
    }
}
