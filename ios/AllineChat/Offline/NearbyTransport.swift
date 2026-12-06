//
//  NearbyTransport.swift
//  AllineChat
//
//  iPhone ↔ iPhone with no internet, via MultipeerConnectivity.
//
//  Why this one for Apple-to-Apple: MPC drives Bluetooth AND peer-to-peer
//  Wi-Fi (AWDL) together, picking whichever is available, and it brings its
//  own discovery, session management and encryption. No router, no hotspot,
//  no pairing UI to build. Range is tens of metres and throughput is high
//  enough that text is instant.
//
//  Its hard limit is that it is Apple-only — there is no Android peer. That
//  is exactly why `BluetoothTransport` exists alongside it.
//

import Foundation
import MultipeerConnectivity

@MainActor
protocol OfflineTransportDelegate: AnyObject {
    func transport(_ route: OfflinePeer.Route, didUpdate peers: [OfflinePeer])
    func transport(_ route: OfflinePeer.Route, didReceive message: OfflineMessage)
}

/// Service type must be ≤15 chars, lowercase alphanumerics + hyphen, and has
/// to be declared in Info.plist under `NSBonjourServices` or iOS silently
/// refuses to browse.
private let kNearbyService = "alline-chat"

@MainActor
final class NearbyTransport: NSObject {
    weak var delegate: OfflineTransportDelegate?

    private let localPeer: MCPeerID
    private var session: MCSession?
    private var advertiser: MCNearbyServiceAdvertiser?
    private var browser: MCNearbyServiceBrowser?

    /// Everyone we can currently see, keyed by display name.
    private var found: [String: MCPeerID] = [:]
    private var connected: Set<String> = []

    init(displayName: String) {
        // MCPeerID's display name is capped at 63 UTF-8 bytes.
        let trimmed = String(displayName.prefix(40))
        localPeer = MCPeerID(displayName: trimmed.isEmpty ? UIDevice.current.name : trimmed)
        super.init()
    }

    func start() {
        guard session == nil else { return }
        let s = MCSession(peer: localPeer, securityIdentity: nil, encryptionPreference: .required)
        s.delegate = self
        session = s

        let a = MCNearbyServiceAdvertiser(peer: localPeer, discoveryInfo: nil, serviceType: kNearbyService)
        a.delegate = self
        a.startAdvertisingPeer()
        advertiser = a

        let b = MCNearbyServiceBrowser(peer: localPeer, serviceType: kNearbyService)
        b.delegate = self
        b.startBrowsingForPeers()
        browser = b
    }

    func stop() {
        advertiser?.stopAdvertisingPeer()
        browser?.stopBrowsingForPeers()
        session?.disconnect()
        advertiser = nil
        browser = nil
        session = nil
        found.removeAll()
        connected.removeAll()
        publish()
    }

    /// Returns false when nothing is connected, so the caller can say so
    /// rather than pretending the message went somewhere.
    @discardableResult
    func send(_ message: OfflineMessage) -> Bool {
        guard let session, !session.connectedPeers.isEmpty, let data = message.data else { return false }
        do {
            try session.send(data, toPeers: session.connectedPeers, with: .reliable)
            return true
        } catch {
            return false
        }
    }

    private func publish() {
        let peers = found.map { name, _ in
            OfflinePeer(id: "nearby-\(name)", name: name, route: .nearby, connected: connected.contains(name))
        }
        .sorted { $0.name < $1.name }
        delegate?.transport(.nearby, didUpdate: peers)
    }
}

extension NearbyTransport: MCNearbyServiceBrowserDelegate {
    nonisolated func browser(_ browser: MCNearbyServiceBrowser, foundPeer peerID: MCPeerID,
                             withDiscoveryInfo info: [String: String]?) {
        Task { @MainActor in
            found[peerID.displayName] = peerID
            publish()
            // Invite immediately: for a chat app the useful default is that
            // being in range IS the connection. Both sides invite, and MPC
            // settles the duplicate itself.
            if let session {
                browser.invitePeer(peerID, to: session, withContext: nil, timeout: 15)
            }
        }
    }

    nonisolated func browser(_ browser: MCNearbyServiceBrowser, lostPeer peerID: MCPeerID) {
        Task { @MainActor in
            found.removeValue(forKey: peerID.displayName)
            connected.remove(peerID.displayName)
            publish()
        }
    }
}

extension NearbyTransport: MCNearbyServiceAdvertiserDelegate {
    nonisolated func advertiser(_ advertiser: MCNearbyServiceAdvertiser,
                                didReceiveInvitationFromPeer peerID: MCPeerID,
                                withContext context: Data?,
                                invitationHandler: @escaping (Bool, MCSession?) -> Void) {
        Task { @MainActor in
            // Accept anyone running this app nearby. The session is encrypted
            // (`.required`), but note this is NOT the app's end-to-end
            // identity — see the warning shown in the offline sheet.
            invitationHandler(true, session)
        }
    }
}

extension NearbyTransport: MCSessionDelegate {
    nonisolated func session(_ session: MCSession, peer peerID: MCPeerID, didChange state: MCSessionState) {
        Task { @MainActor in
            switch state {
            case .connected:
                found[peerID.displayName] = peerID
                connected.insert(peerID.displayName)
            case .connecting:
                break
            case .notConnected:
                connected.remove(peerID.displayName)
            @unknown default:
                break
            }
            publish()
        }
    }

    nonisolated func session(_ session: MCSession, didReceive data: Data, fromPeer peerID: MCPeerID) {
        guard let message = OfflineMessage.decode(data) else { return }
        Task { @MainActor in
            delegate?.transport(.nearby, didReceive: message)
        }
    }

    nonisolated func session(_ session: MCSession, didReceive stream: InputStream,
                             withName streamName: String, fromPeer peerID: MCPeerID) {}
    nonisolated func session(_ session: MCSession, didStartReceivingResourceWithName resourceName: String,
                             fromPeer peerID: MCPeerID, with progress: Progress) {}
    nonisolated func session(_ session: MCSession, didFinishReceivingResourceWithName resourceName: String,
                             fromPeer peerID: MCPeerID, at localURL: URL?, withError error: Error?) {}
}

import UIKit
