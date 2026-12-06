//
//  SharedContentView.swift
//  AllineChat
//
//  Group "Media / Files / Links" viewers, built from the decrypted message
//  list (GroupMediaMessage). Mirrors the Android GroupSharedContentScreen.
//

import SwiftUI
import UIKit

enum SharedKind {
    case media, files, links

    var title: String {
        switch self {
        case .media: return "Media"
        case .files: return "Files"
        case .links: return "Links"
        }
    }

    func matches(_ text: String) -> Bool {
        switch self {
        case .media: return text.hasPrefix("[IMAGE]") || text.hasPrefix("[VIDEO]")
        case .files: return text.hasPrefix("[FILE]")
        case .links: return MessageAttachment.firstURL(in: text) != nil
        }
    }
}

struct SharedContentView: View {
    let kind: SharedKind
    let messages: [GroupMediaMessage]

    private var items: [GroupMediaMessage] { messages.filter { kind.matches($0.text) }.reversed() }

    var body: some View {
        Group {
            if items.isEmpty {
                ContentUnavailableView("No \(kind.title)", systemImage: kind == .links ? "link" : (kind == .files ? "doc" : "photo"))
            } else {
                switch kind {
                case .media: mediaGrid
                case .files: filesList
                case .links: linksList
                }
            }
        }
        .navigationTitle(kind.title)
        .navigationBarTitleDisplayMode(.inline)
    }

    private var mediaGrid: some View {
        ScrollView {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 3), count: 3), spacing: 3) {
                ForEach(items) { MediaThumb(text: $0.text) }
            }
            .padding(3)
        }
    }

    private var filesList: some View {
        List(items) { m in
            FileRowView(text: m.text)
                .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
        }
        .listStyle(.plain)
    }

    private var linksList: some View {
        List(items) { m in
            if let url = MessageAttachment.firstURL(in: m.text) {
                LinkPreviewCard(url: url, compact: true)
                    .listRowInsets(EdgeInsets(top: 6, leading: 14, bottom: 6, trailing: 14))
                    .listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain)
    }
}

private struct MediaThumb: View {
    let text: String
    var body: some View {
        let att = MessageAttachment.parse(text)
        let isVideo: Bool = { if case .video = att { return true } else { return false } }()
        let url: URL? = {
            switch att {
            case .image(let u, _, _): return u
            case .video(_, let thumb, _, _): return thumb
            default: return nil
            }
        }()
        Rectangle()
            .fill(Color.gray.opacity(0.1))
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                if let url {
                    AsyncImage(url: url) { img in img.resizable().scaledToFill() } placeholder: { Color.gray.opacity(0.1) }
                }
            }
            .overlay(alignment: .center) {
                if isVideo {
                    Image(systemName: "play.circle.fill").font(.system(size: 28)).foregroundStyle(.white.opacity(0.9))
                }
            }
            .clipped()
            .contentShape(Rectangle())
    }
}

/// A file attachment row (Files tab) — thumbnail/skin or doc icon + name + meta.
struct FileRowView: View {
    let text: String
    var body: some View {
        let att = MessageAttachment.parse(text)
        if case let .file(url, name, size, skin, _) = att {
            let meta = [name.fileExt, MessageAttachment.fileSizeString(size)].filter { !$0.isEmpty }.joined(separator: " • ")
            Button {
                UIApplication.shared.open(url)
            } label: {
                HStack(spacing: 12) {
                    ZStack {
                        let ty = fileTypeSymbol(name)
                        RoundedRectangle(cornerRadius: 10).fill(ty.color.opacity(0.14))
                        if !skin.isEmpty, let su = AvatarView.resolve(skin) {
                            AsyncImage(url: su) { i in i.resizable().scaledToFill() } placeholder: { Color.clear }
                        } else {
                            Image(systemName: ty.symbol).foregroundStyle(ty.color)
                        }
                    }
                    .frame(width: 44, height: 44)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(name).font(.system(size: 15, weight: .semibold)).foregroundStyle(.primary).lineLimit(1)
                        if !meta.isEmpty { Text(meta).font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(1) }
                    }
                    Spacer()
                    Image(systemName: "arrow.down.circle").foregroundStyle(.secondary)
                }
            }
            .buttonStyle(.plain)
        } else {
            EmptyView()
        }
    }
}

// MARK: - In-chat message search

struct ChatSearchSheet: View {
    let messages: [GroupMediaMessage]
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    private var results: [GroupMediaMessage] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return [] }
        return messages.reversed().filter {
            MessageAttachment.previewText($0.text).lowercased().contains(q) || $0.sender.lowercased().contains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List(results) { m in
                VStack(alignment: .leading, spacing: 2) {
                    Text(m.sender.isEmpty ? "You" : m.sender).font(.system(size: 14, weight: .semibold))
                    Text(MessageAttachment.previewText(m.text)).font(.system(size: 14)).foregroundStyle(.secondary).lineLimit(2)
                }
            }
            .listStyle(.plain)
            .overlay {
                if query.isEmpty {
                    ContentUnavailableView("Search messages", systemImage: "magnifyingglass")
                } else if results.isEmpty {
                    ContentUnavailableView.search(text: query)
                }
            }
            .searchable(text: $query, prompt: "Search messages")
            .navigationTitle("Search")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarTrailing) { Button("Done") { dismiss() } } }
        }
    }
}

extension String {
    /// Uppercased file extension, e.g. "PDF" — for the file meta line.
    var fileExt: String {
        guard let dot = lastIndex(of: "."), dot < endIndex else { return "" }
        return String(self[index(after: dot)...]).uppercased()
    }
}
