//
//  OfflineMessage.swift
//  AllineChat
//
//  What actually travels between two phones with no internet involved.
//
//  Deliberately tiny and self-describing. One of the two transports is
//  Bluetooth LE, where the usable payload per write is a couple of hundred
//  bytes and throughput is measured in kilobytes per second — so this is
//  plain text only, JSON-encoded, and chunked by the transport that needs
//  chunking. Photos and files are out of scope offline for that reason:
//  pretending otherwise would mean a "sent" photo that takes minutes or
//  silently never lands.
//

import Foundation

/// One offline-delivered message. `id` is what makes redelivery safe — the
/// same envelope can arrive over Bluetooth AND over the nearby-Wi-Fi
/// transport at once, and both sides drop duplicates on it.
struct OfflineMessage: Codable, Identifiable, Hashable, Sendable {
    let id: String
    /// Alline username of the sender when known. Offline peers may not be
    /// signed in to the same account system at all, so this can be a bare
    /// device name — it is display metadata, never an identity claim.
    let sender: String
    let text: String
    /// ISO-8601, taken from the SENDING device's clock. Two offline phones
    /// have no shared time source, so this orders a conversation loosely and
    /// must not be treated as authoritative.
    let sentAt: String

    init(id: String = UUID().uuidString, sender: String, text: String, sentAt: String? = nil) {
        self.id = id
        self.sender = sender
        self.text = text
        self.sentAt = sentAt ?? ISO8601DateFormatter().string(from: Date())
    }

    var data: Data? { try? JSONEncoder().encode(self) }

    static func decode(_ data: Data) -> OfflineMessage? {
        try? JSONDecoder().decode(OfflineMessage.self, from: data)
    }
}

/// A device found nearby, over whichever transport saw it.
struct OfflinePeer: Identifiable, Hashable, Sendable {
    enum Route: String, Sendable {
        /// Apple's peer-to-peer stack: Bluetooth + AWDL Wi-Fi, iPhone↔iPhone
        /// (and iPad/Mac) only. Fast and reliable, but Apple-only.
        case nearby
        /// Bluetooth LE GATT. Slow, but the one route an Android phone can
        /// also speak, so it is what makes cross-platform work.
        case bluetooth
    }

    let id: String
    let name: String
    let route: Route
    var connected: Bool = false

    var routeLabel: String {
        switch route {
        case .nearby: return "Wi-Fi Direct"
        case .bluetooth: return "Bluetooth"
        }
    }

    var crossPlatform: Bool { route == .bluetooth }
}
