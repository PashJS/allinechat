//
//  CallSignaling.swift
//  AllineChat
//
//  The call/WebRTC half of the Socket.IO contract, matching Android
//  1:1 (MainActivity.kt + WebRtcCallManager.kt):
//
//    emit  start_call            { sender, recipient, kind }
//    emit  accept_call           { sender, recipient }
//    emit  reject_call           { sender, recipient }
//    emit  end_call              { sender, recipient }
//    emit  camera_toggle         { sender, recipient, enabled }
//    emit  webrtc_offer          { sender, recipient, type, sdp }
//    emit  webrtc_answer         { sender, recipient, type, sdp }
//    emit  webrtc_ice_candidate  { sender, recipient, sdpMid, sdpMLineIndex, candidate }
//
//    on    incoming_call, call_accepted, call_rejected, call_ended,
//          call_unavailable, webrtc_offer, webrtc_answer,
//          webrtc_ice_candidate, camera_toggle
//

import Foundation
import SocketIO

/// A parsed inbound call/WebRTC event. `from` is always the peer's
/// username (the event's `sender`).
enum CallSignal {
    /// `others` is non-empty only for a multi-party (group) invite — the roster
    /// the invitee should connect to. 1:1 calls leave it empty.
    case incoming(from: String, kind: String, others: [String])
    case accepted(from: String)
    case rejected(from: String)
    case ended(from: String)
    case unavailable(from: String)
    case offer(from: String, sdp: String)
    case answer(from: String, sdp: String)
    case ice(from: String, sdpMid: String?, sdpMLineIndex: Int32, candidate: String)
    case cameraToggle(from: String, enabled: Bool)
    // Multi-party roster deltas.
    case participantJoined(joiner: String)
    case participantAdded(participant: String)
    case participantLeft(from: String)
}

extension SocketClient {

    // MARK: - Emit

    func startCall(sender: String, recipient: String, kind: String) {
        socket?.emit("start_call", ["sender": sender, "recipient": recipient, "kind": kind])
    }

    func acceptCall(sender: String, recipient: String) {
        socket?.emit("accept_call", ["sender": sender, "recipient": recipient])
    }

    func rejectCall(sender: String, recipient: String) {
        socket?.emit("reject_call", ["sender": sender, "recipient": recipient])
    }

    func endCall(sender: String, recipient: String) {
        socket?.emit("end_call", ["sender": sender, "recipient": recipient])
    }

    func cameraToggle(sender: String, recipient: String, enabled: Bool) {
        socket?.emit("camera_toggle", ["sender": sender, "recipient": recipient, "enabled": enabled])
    }

    func sendOffer(sender: String, recipient: String, sdp: String) {
        socket?.emit("webrtc_offer", [
            "sender": sender, "recipient": recipient, "type": "offer", "sdp": sdp,
        ])
    }

    func sendAnswer(sender: String, recipient: String, sdp: String) {
        socket?.emit("webrtc_answer", [
            "sender": sender, "recipient": recipient, "type": "answer", "sdp": sdp,
        ])
    }

    func sendIce(sender: String, recipient: String, sdpMid: String?, sdpMLineIndex: Int32, candidate: String) {
        socket?.emit("webrtc_ice_candidate", [
            "sender": sender,
            "recipient": recipient,
            "sdpMid": sdpMid ?? "",
            "sdpMLineIndex": Int(sdpMLineIndex),
            "candidate": candidate,
        ])
    }

    // MARK: - Multi-party (group) emits

    /// Invite `recipient` into a group call; `others` is everyone else in the
    /// call (so the invitee learns the full roster, and the server fans out a
    /// `participant_added` to each of `others`).
    func addToCall(sender: String, recipient: String, others: [String], kind: String) {
        socket?.emit("add_to_call", [
            "sender": sender, "recipient": recipient,
            "otherParticipants": others, "kind": kind,
        ])
    }

    /// Accept a group invite. `others` (the rest of the roster) get a
    /// `participant_joined` so they open a connection back to me.
    func acceptGroupCall(sender: String, recipient: String, others: [String]) {
        socket?.emit("accept_call", [
            "sender": sender, "recipient": recipient, "otherParticipants": others,
        ])
    }

    /// Leave a group call: `recipient` gets `call_ended`, everyone in `others`
    /// gets `participant_left`. One emit notifies the whole call.
    func leaveGroupCall(sender: String, recipient: String, others: [String]) {
        socket?.emit("end_call", [
            "sender": sender, "recipient": recipient, "otherParticipants": others,
        ])
    }

    // MARK: - Receive

    func registerCallHandlers(_ socket: SocketIOClient) {
        func sender(_ data: [Any]) -> String? {
            (data.first as? [String: Any])?["sender"] as? String
        }
        func dict(_ data: [Any]) -> [String: Any] {
            (data.first as? [String: Any]) ?? [:]
        }

        socket.on("incoming_call") { [weak self] data, _ in
            let d = dict(data)
            guard let from = d["sender"] as? String else { return }
            let kind = (d["kind"] as? String) ?? "video"
            let others = (d["otherParticipants"] as? [String]) ?? []
            Task { @MainActor in self?.onCallSignal?(.incoming(from: from, kind: kind, others: others)) }
        }
        socket.on("participant_joined") { [weak self] data, _ in
            guard let joiner = (data.first as? [String: Any])?["joiner"] as? String else { return }
            Task { @MainActor in self?.onCallSignal?(.participantJoined(joiner: joiner)) }
        }
        socket.on("participant_added") { [weak self] data, _ in
            guard let p = (data.first as? [String: Any])?["participant"] as? String else { return }
            Task { @MainActor in self?.onCallSignal?(.participantAdded(participant: p)) }
        }
        socket.on("participant_left") { [weak self] data, _ in
            guard let from = sender(data) else { return }
            Task { @MainActor in self?.onCallSignal?(.participantLeft(from: from)) }
        }
        socket.on("call_accepted") { [weak self] data, _ in
            guard let from = sender(data) else { return }
            Task { @MainActor in self?.onCallSignal?(.accepted(from: from)) }
        }
        socket.on("call_rejected") { [weak self] data, _ in
            guard let from = sender(data) else { return }
            Task { @MainActor in self?.onCallSignal?(.rejected(from: from)) }
        }
        socket.on("call_ended") { [weak self] data, _ in
            guard let from = sender(data) else { return }
            Task { @MainActor in self?.onCallSignal?(.ended(from: from)) }
        }
        socket.on("call_unavailable") { [weak self] data, _ in
            guard let from = sender(data) else { return }
            Task { @MainActor in self?.onCallSignal?(.unavailable(from: from)) }
        }
        socket.on("webrtc_offer") { [weak self] data, _ in
            let d = dict(data)
            guard let from = d["sender"] as? String, let sdp = d["sdp"] as? String else { return }
            Task { @MainActor in self?.onCallSignal?(.offer(from: from, sdp: sdp)) }
        }
        socket.on("webrtc_answer") { [weak self] data, _ in
            let d = dict(data)
            guard let from = d["sender"] as? String, let sdp = d["sdp"] as? String else { return }
            Task { @MainActor in self?.onCallSignal?(.answer(from: from, sdp: sdp)) }
        }
        socket.on("webrtc_ice_candidate") { [weak self] data, _ in
            let d = dict(data)
            guard let from = d["sender"] as? String, let candidate = d["candidate"] as? String else { return }
            let mid = d["sdpMid"] as? String
            let lineIndex = Int32((d["sdpMLineIndex"] as? Int) ?? 0)
            Task { @MainActor in
                self?.onCallSignal?(.ice(from: from, sdpMid: mid, sdpMLineIndex: lineIndex, candidate: candidate))
            }
        }
        socket.on("camera_toggle") { [weak self] data, _ in
            let d = dict(data)
            guard let from = d["sender"] as? String else { return }
            let enabled = (d["enabled"] as? Bool) ?? true
            Task { @MainActor in self?.onCallSignal?(.cameraToggle(from: from, enabled: enabled)) }
        }
    }
}
