//
//  MessageAttachment.swift
//  AllineChat
//
//  Decoder for the inline-attachment payload format used over the
//  Android wire. The server treats every message as a string; image
//  messages encode their metadata inside that string with a tagged
//  prefix:
//
//      [IMAGE]<url>|<width>x<height>|<caption>
//      [VIDEO]<videoUrl>|<thumbUrl>|<width>x<height>|<caption>
//      [VOICE]<url>|<durationMs>|<waveform>
//
//  This file just turns one of those strings into a Swift enum so the
//  message bubble can switch on it. Plain text messages fall through
//  unchanged.
//

import Foundation
import CoreGraphics

enum MessageAttachment: Equatable {
    case text(String)
    case image(url: URL, size: CGSize?, caption: String)
    case video(videoURL: URL, thumbURL: URL, size: CGSize?, caption: String)
    case voice(url: URL, durationMs: Int)
    case file(url: URL, name: String, size: Int64, skin: String, caption: String)
}

extension MessageAttachment {
    static func parse(_ text: String) -> MessageAttachment {
        if text.hasPrefix("[IMAGE]") {
            return parseImage(stripping: "[IMAGE]", from: text)
        }
        if text.hasPrefix("[VIDEO]") {
            return parseVideo(text)
        }
        if text.hasPrefix("[VOICE]") {
            return parseVoice(text)
        }
        if text.hasPrefix("[FILE]") {
            return parseFile(text)
        }
        return .text(text)
    }

    private static func parseFile(_ text: String) -> MessageAttachment {
        let body = String(text.dropFirst("[FILE]".count))
        let parts = body.split(separator: "|", maxSplits: 4, omittingEmptySubsequences: false).map(String.init)
        guard let url = parts.first.flatMap(URL.init(string:)) else { return .text(text) }
        let name = (parts.count >= 2 && !parts[1].isEmpty) ? parts[1] : "File"
        let size = parts.count >= 3 ? (Int64(parts[2]) ?? 0) : 0
        let skin = parts.count >= 4 ? parts[3] : ""
        let caption = parts.count >= 5 ? parts[4] : ""
        return .file(url: url, name: name, size: size, skin: skin, caption: caption)
    }

    /// First http(s) URL in a plain-text message, or nil. Skips attachment
    /// marker payloads ([IMAGE]/[FILE]/…).
    static func firstURL(in text: String) -> String? {
        if text.hasPrefix("[") { return nil }
        guard let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue) else { return nil }
        let range = NSRange(text.startIndex..., in: text)
        if let url = detector.firstMatch(in: text, options: [], range: range)?.url,
           url.scheme == "http" || url.scheme == "https" {
            return url.absoluteString
        }
        return nil
    }

    /// "12.3 MB" etc.
    static func fileSizeString(_ bytes: Int64) -> String {
        guard bytes > 0 else { return "" }
        let kb = 1024.0, mb = kb * 1024, gb = mb * 1024
        let b = Double(bytes)
        switch b {
        case gb...: return String(format: "%.1f GB", b / gb)
        case mb...: return String(format: "%.1f MB", b / mb)
        case kb...: return String(format: "%.0f KB", b / kb)
        default: return "\(bytes) B"
        }
    }

    private static func parseImage(stripping prefix: String, from text: String) -> MessageAttachment {
        let body = String(text.dropFirst(prefix.count))
        let parts = body.split(separator: "|", maxSplits: 2, omittingEmptySubsequences: false).map(String.init)
        guard let url = parts.first.flatMap(URL.init(string:)) else {
            return .text(text)
        }
        let size: CGSize? = parts.count >= 2 ? parseSize(parts[1]) : nil
        let caption = parts.count >= 3 ? parts[2] : ""
        return .image(url: url, size: size, caption: caption)
    }

    private static func parseVideo(_ text: String) -> MessageAttachment {
        let body = String(text.dropFirst("[VIDEO]".count))
        let parts = body.split(separator: "|", maxSplits: 3, omittingEmptySubsequences: false).map(String.init)
        guard parts.count >= 2,
              let videoURL = URL(string: parts[0]),
              let thumbURL = URL(string: parts[1]) else {
            return .text(text)
        }
        let size: CGSize? = parts.count >= 3 ? parseSize(parts[2]) : nil
        let caption = parts.count >= 4 ? parts[3] : ""
        return .video(videoURL: videoURL, thumbURL: thumbURL, size: size, caption: caption)
    }

    private static func parseVoice(_ text: String) -> MessageAttachment {
        let body = String(text.dropFirst("[VOICE]".count))
        // url | durationMs | waveform. maxSplits: 1 left the waveform attached
        // to the duration ("1234|0357…"), which parsed as nil and showed 0:00
        // everywhere a voice message was summarised.
        let parts = body.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        guard let url = parts.first.flatMap(URL.init(string:)) else {
            return .text(text)
        }
        let durationMs = parts.count >= 2 ? (Int(parts[1]) ?? 0) : 0
        return .voice(url: url, durationMs: durationMs)
    }

    /// A short one-line label for a quoted reply / context banner — turns
    /// attachment payloads into "📷 Photo" etc. instead of the raw tag.
    static func previewText(_ text: String) -> String {
        switch parse(text) {
        case .text(let s): return s
        case .image(_, _, let caption): return caption.isEmpty ? "📷 Photo" : "📷 \(caption)"
        case .video(_, _, _, let caption): return caption.isEmpty ? "🎬 Video" : "🎬 \(caption)"
        case .voice: return "🎤 Voice message"
        case .file(_, let name, _, _, _): return "📄 \(name)"
        }
    }

    private static func parseSize(_ s: String) -> CGSize? {
        let comps = s.lowercased().split(separator: "x").compactMap { Int($0) }
        guard comps.count == 2 else { return nil }
        return CGSize(width: comps[0], height: comps[1])
    }
}

// MARK: - Encoders (for the local-send path)

enum MessageAttachmentEncoder {
    /// Build an `[IMAGE]url|wxh|caption` payload exactly the way the
    /// Android client does (ChatScreen.kt:728). Use after `/upload/image`
    /// returns a hosted URL.
    static func image(url: String, size: CGSize?, caption: String) -> String {
        "[IMAGE]\(url)|\(sizePart(size))|\(caption)"
    }

    /// Build a `[VIDEO]videoUrl|thumbUrl|wxh|caption` payload exactly the way
    /// Android does (ChatScreen.kt:730), so any client renders it identically.
    static func video(url: String, thumbURL: String, size: CGSize?, caption: String) -> String {
        "[VIDEO]\(url)|\(thumbURL)|\(sizePart(size))|\(caption)"
    }

    /// Build a `[FILE]url|name|size|skin|caption` payload.
    static func file(url: String, name: String, size: Int64, skin: String, caption: String) -> String {
        let safeName = name.replacingOccurrences(of: "|", with: "/")
        return "[FILE]\(url)|\(safeName)|\(size)|\(skin)|\(caption)"
    }

    private static func sizePart(_ size: CGSize?) -> String {
        if let s = size, s.width > 0, s.height > 0 {
            return "\(Int(s.width))x\(Int(s.height))"
        }
        return "0x0"
    }
}
