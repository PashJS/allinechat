//
//  OfflineMesh.swift
//  AllineChat
//
//  Runs both offline transports together and presents them as one thing.
//
//  Two routes, because no single one covers both cases:
//
//    • Wi-Fi Direct (MultipeerConnectivity) — iPhone↔iPhone. Bluetooth plus
//      peer-to-peer Wi-Fi, fast, self-encrypting. Apple devices only.
//    • Bluetooth LE (GATT) — iPhone↔Android. Slow, but the only radio both
//      platforms let third-party apps use to reach each other directly.
//
//  A third route is possible without new code on either side: if the phones
//  join the same hotspot (an Android phone sharing its connection, a router
//  with no uplink), MultipeerConnectivity already prefers that Wi-Fi link,
//  and the ordinary app works over the LAN. It needs no internet — only a
//  shared network — which is why it isn't a separate transport here.
//

import Foundation
import Observation
import UIKit

@MainActor
@Observable
final class OfflineMesh {
    static let shared = OfflineMesh()

    private(set) var peers: [OfflinePeer] = []
    /// Messages exchanged offline this session, oldest first.
    private(set) var messages: [OfflineMessage] = []
    private(set) var running = false
    /// Set when a send found nobody to send to.
    var lastError: String?

    private var nearby: NearbyTransport?
    private var bluetooth: BluetoothTransport?

    private var nearbyPeers: [OfflinePeer] = []
    private var blePeers: [OfflinePeer] = []
    /// Ids already surfaced, so the same envelope arriving over both routes
    /// is only shown once.
    private var seen: Set<String> = []

    private var displayName = UIDevice.current.name

    private init() {}

    var connectedCount: Int { peers.filter(\.connected).count }
    var hasAppleRoute: Bool { peers.contains { $0.route == .nearby && $0.connected } }
    var hasCrossPlatformRoute: Bool { peers.contains { $0.route == .bluetooth && $0.connected } }

    func start(as username: String?) {
        displayName = username?.isEmpty == false ? username! : UIDevice.current.name
        guard !running else { return }
        running = true

        let n = NearbyTransport(displayName: displayName)
        n.delegate = self
        n.start()
        nearby = n

        let b = BluetoothTransport(displayName: displayName)
        b.delegate = self
        b.start()
        bluetooth = b
    }

    func stop() {
        nearby?.stop()
        bluetooth?.stop()
        nearby = nil
        bluetooth = nil
        nearbyPeers = []
        blePeers = []
        peers = []
        running = false
    }

    /// Sends over EVERY connected route at once. The duplicate that reaches a
    /// peer on both is dropped by id on arrival — belt and braces beats
    /// picking one radio and hoping it was the live one.
    @discardableResult
    func send(_ text: String) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        let message = OfflineMessage(sender: displayName, text: trimmed)

        let viaNearby = nearby?.send(message) ?? false
        let viaBLE = bluetooth?.send(message) ?? false
        guard viaNearby || viaBLE else {
            lastError = "No device is connected yet. Keep both phones nearby with Alline open."
            return false
        }
        seen.insert(message.id)
        messages.append(message)
        return true
    }

    func clear() {
        messages.removeAll()
        seen.removeAll()
    }
}

extension OfflineMesh: OfflineTransportDelegate {
    func transport(_ route: OfflinePeer.Route, didUpdate updated: [OfflinePeer]) {
        switch route {
        case .nearby: nearbyPeers = updated
        case .bluetooth: blePeers = updated
        }
        // Connected first, then by name — the list is a thing people scan
        // for "is it working yet", so the answer belongs at the top.
        peers = (nearbyPeers + blePeers).sorted {
            $0.connected == $1.connected ? $0.name < $1.name : $0.connected
        }
    }

    func transport(_ route: OfflinePeer.Route, didReceive message: OfflineMessage) {
        guard seen.insert(message.id).inserted else { return }
        messages.append(message)
        Haptics.light()
    }
}
