//
//  LinkPreviewView.swift
//  AllineChat
//
//  OpenGraph link-preview cards: a full card (above message bubbles + the
//  input banner) and a compact row (Links tab). Fetched via /link-preview.
//

import SwiftUI
import UIKit

/// Returns an AttributedString with every http(s) URL coloured + underlined.
/// In a group, also bolds "@username" tokens (mentions) when
/// `highlightMentions` is set — purely cosmetic here; whether a mention
/// actually notifies anyone is decided at send time by
/// `ChatViewModel.extractMentions`, not by this styling pass.
func linkAttributedString(
    _ s: String, color: Color,
    highlightMentions: Bool = false, mentionColor: Color = .orange
) -> AttributedString {
    var attr = AttributedString(s)
    let ns = s as NSString
    if let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue) {
        for m in detector.matches(in: s, range: NSRange(location: 0, length: ns.length)) {
            guard let scheme = m.url?.scheme, scheme == "http" || scheme == "https" else { continue }
            let sub = ns.substring(with: m.range)
            if let r = attr.range(of: sub) {
                attr[r].foregroundColor = color
                attr[r].underlineStyle = .single
            }
        }
    }
    if highlightMentions, let regex = try? NSRegularExpression(pattern: "@[A-Za-z0-9_]+") {
        for m in regex.matches(in: s, range: NSRange(location: 0, length: ns.length)) {
            let sub = ns.substring(with: m.range)
            if let r = attr.range(of: sub) {
                attr[r].foregroundColor = mentionColor
                attr[r].inlinePresentationIntent = .stronglyEmphasized
            }
        }
    }
    return attr
}

private func linkHost(_ url: String, _ preview: LinkPreview?) -> String {
    if let s = preview?.siteName, !s.isEmpty { return s }
    if let h = URL(string: url)?.host { return h.hasPrefix("www.") ? String(h.dropFirst(4)) : h }
    return url
}

private func linkTitle(_ url: String, _ preview: LinkPreview?) -> String {
    if let t = preview?.title, !t.isEmpty { return t }
    return linkHost(url, preview)
}

/// Full link card — image on top, site + title + description. Used above
/// message bubbles and as the composer's link banner.
struct LinkPreviewCard: View {
    let url: String
    var compact: Bool = false
    @Environment(AppState.self) private var appState
    @State private var preview: LinkPreview?

    var body: some View {
        Button { open() } label: { content }
            .buttonStyle(.plain)
            .task { await load() }
    }

    @ViewBuilder private var content: some View {
        if compact {
            HStack(spacing: 10) {
                thumb(size: 46)
                VStack(alignment: .leading, spacing: 2) {
                    Text(linkTitle(url, preview)).font(.system(size: 14, weight: .semibold)).foregroundStyle(.primary).lineLimit(1)
                    Text(linkHost(url, preview)).font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(8)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color.primary.opacity(0.05)))
        } else {
            VStack(alignment: .leading, spacing: 0) {
                if let img = preview?.image, !img.isEmpty, let u = URL(string: img) {
                    AsyncImage(url: u) { image in image.resizable().scaledToFill() } placeholder: { Color.primary.opacity(0.05) }
                        .frame(height: 140).frame(maxWidth: .infinity).clipped()
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(linkHost(url, preview).uppercased()).font(.system(size: 10, weight: .bold)).foregroundStyle(.blue).lineLimit(1)
                    Text(linkTitle(url, preview)).font(.system(size: 14, weight: .semibold)).foregroundStyle(.primary).lineLimit(2)
                    if let d = preview?.description, !d.isEmpty {
                        Text(d).font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(2)
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(Color(uiColor: .systemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }

    @ViewBuilder private func thumb(size: CGFloat) -> some View {
        ZStack {
            RoundedRectangle(cornerRadius: 10).fill(Color.green.opacity(0.14))
            if let img = preview?.image, !img.isEmpty, let u = URL(string: img) {
                AsyncImage(url: u) { i in i.resizable().scaledToFill() } placeholder: { Color.clear }
            } else {
                Image(systemName: "link").foregroundStyle(.green)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }

    private func load() async {
        guard preview == nil, let token = appState.authToken else { return }
        // Privacy → "Disable link previews" is a privacy choice, not a
        // bandwidth one: fetching a preview tells our server (and the linked
        // site) that this link was received. It therefore wins outright.
        guard !PrivacyExtras.disableLinkPreviews else { return }
        // Mobile data → "Preload link previews" / Data Saver gate the fetch
        // on cellular only.
        guard DataPrefs.allowsDownload(.linkPreview) else { return }
        preview = await NetworkAPI.shared.getLinkPreview(url: url, token: token)
    }

    private func open() {
        if let u = URL(string: url) { UIApplication.shared.open(u) }
    }
}
