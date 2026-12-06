//
//  GroupCallManager.swift
//  AllineChat
//
//  Multi-party (group) video/audio calls as a FULL MESH: every participant
//  holds one RTCPeerConnection to every other participant, all sharing ONE
//  local mic+camera capture. Pure-client mesh over the server's existing
//  multi-party relay (add_to_call / accept_call+otherParticipants →
//  participant_joined, participant_left, peer-addressed webrtc_*). No CallKit
//  (that's 1:1 only) — this is an in-app call surface (GroupCallView).
//
//  Glare avoidance: for any pair, the lexicographically-smaller username is
//  the OFFERER; the other answers. So each edge of the mesh is negotiated once.
//
//  NOTE: this is a first implementation that needs on-device testing — mesh
//  timing (ICE ordering, late joins) and the audio session are finicky.
//

import Foundation
import Combine
import AVFoundation
import WebRTC

@MainActor
final class GroupCallManager: NSObject, ObservableObject {

    static let shared = GroupCallManager()

    struct Participant: Identifiable, Equatable {
        let id: String        // lowercased username
        var name: String
        var connected: Bool   // ICE connected
        var cameraOn: Bool
        var ringing: Bool
    }

    @Published private(set) var isActive = false   // in a call → GroupCallView shown
    @Published private(set) var isRinging = false  // incoming invite → banner
    @Published private(set) var isVideo = true
    @Published private(set) var groupName = ""
    @Published private(set) var participants: [Participant] = []
    @Published private(set) var remoteTracks: [String: RTCVideoTrack] = [:]  // peer.lc → track

    @Published var micEnabled = true
    @Published var cameraEnabled = true
    @Published var speakerOn = true
    @Published private(set) var usingFrontCamera = true

    /// Set by AppState — the local username (sender on every signaling payload).
    var currentUsername: String?
    private var meLc: String { (currentUsername ?? "").lowercased() }

    var localPreviewTrack: RTCVideoTrack? { localVideoTrack }

    // Incoming invite (while ringing)
    private var incomingFrom: String?
    private var incomingKind = "video"
    private var incomingOthers: [String] = []
    private var pendingChatName = ""

    // Mesh state (all lowercased usernames)
    private var roster: Set<String> = []        // peers that are present (joined)
    private var ringing: Set<String> = []       // invited, not yet joined (UI only)
    private var connectedPeers: Set<String> = []
    private var cameraOffPeers: Set<String> = []
    private var peers: [String: MeshPeer] = [:]
    private var pendingCandidates: [String: [RTCIceCandidate]] = [:]
    private var remoteSet: Set<String> = []     // peers whose remote SDP is applied

    // Shared local media
    private var localAudioTrack: RTCAudioTrack?
    private var localVideoTrack: RTCVideoTrack?
    private var videoCapturer: RTCCameraVideoCapturer?

    private func log(_ s: String) { print("📞👥 [GroupCall] \(s)") }

    // MARK: - Public: start / accept / decline / hang up

    /// Start a group call: invite everyone in `members` (excluding me).
    func startGroupCall(members: [String], groupName: String, video: Bool) {
        guard !isActive, !isRinging, let me = currentUsername else { return }
        let others = members.map { $0.lowercased() }.filter { $0 != meLc && !$0.isEmpty }
        guard !others.isEmpty else { return }

        self.isVideo = video
        self.cameraEnabled = video
        self.micEnabled = true
        self.groupName = groupName
        self.ringing = Set(others)
        self.roster = []
        self.isActive = true

        startLocalMedia()
        activateAudio()

        // Invite each member with the full invited roster (minus them) so late
        // joiners still learn everyone, and existing members get participant_added.
        for m in others {
            let othersForM = ([meLc] + others).filter { $0 != m }
            SocketClient.shared.addToCall(sender: me, recipient: m, others: othersForM, kind: video ? "video" : "audio")
        }
        rebuild()
        log("startGroupCall invited=\(others)")
    }

    /// A group invite arrived (incoming_call carrying otherParticipants).
    func receiveInvite(from: String, kind: String, others: [String], chatName: String) {
        // Busy with another call → ignore (the 1:1 CallManager auto-rejects 1:1s).
        guard !isActive else { return }
        incomingFrom = from
        incomingKind = kind
        incomingOthers = others.map { $0.lowercased() }.filter { !$0.isEmpty }
        pendingChatName = chatName
        isVideo = (kind == "video")
        isRinging = true
        log("receiveInvite from=\(from) others=\(others)")
    }

    func acceptIncoming() {
        guard isRinging, let from = incomingFrom, let me = currentUsername else { return }
        isRinging = false
        isActive = true
        cameraEnabled = isVideo
        micEnabled = true
        groupName = pendingChatName.isEmpty ? "Group call" : pendingChatName

        // Everyone I should be connected to = the inviter + the others list.
        let knownRoster = Set([from.lowercased()] + incomingOthers).filter { $0 != meLc && !$0.isEmpty }
        ringing = knownRoster

        startLocalMedia()
        activateAudio()

        // Tell the inviter I accepted; the server forwards participant_joined to
        // `others` so they connect back to me.
        let othersForAccept = Array(knownRoster).filter { $0 != from.lowercased() }
        SocketClient.shared.acceptGroupCall(sender: me, recipient: from, others: othersForAccept)

        // Connect to everyone already present: the inviter (definitely present)
        // plus anyone whose participant_joined arrived while I was ringing.
        markPresent(from.lowercased())
        for p in knownRoster where roster.contains(p) || p == from.lowercased() {
            connect(to: p)
        }
        rebuild()
    }

    func declineIncoming() {
        guard isRinging, let from = incomingFrom, let me = currentUsername else { resetRinging(); return }
        SocketClient.shared.rejectCall(sender: me, recipient: from)
        resetRinging()
    }

    /// Leave the call (notifies everyone), then tear down locally.
    func hangUp() {
        guard isActive, let me = currentUsername else { teardown(); return }
        let everyone = Array(roster.union(ringing))
        if let first = everyone.first {
            let rest = everyone.filter { $0 != first }
            SocketClient.shared.leaveGroupCall(sender: me, recipient: first, others: rest)
        }
        teardown()
    }

    // MARK: - Controls

    func toggleMic() {
        micEnabled.toggle()
        localAudioTrack?.isEnabled = micEnabled
    }
    func toggleCamera() {
        cameraEnabled.toggle()
        localVideoTrack?.isEnabled = cameraEnabled
        if cameraEnabled { startCapture() } else { videoCapturer?.stopCapture() }
        guard let me = currentUsername else { return }
        for p in roster {
            SocketClient.shared.cameraToggle(sender: me, recipient: p, enabled: cameraEnabled)
        }
    }
    func switchCamera() {
        usingFrontCamera.toggle()
        startCapture()
    }
    func toggleSpeaker() {
        speakerOn.toggle()
        let session = RTCAudioSession.sharedInstance()
        session.lockForConfiguration()
        try? session.overrideOutputAudioPort(speakerOn ? .speaker : .none)
        session.unlockForConfiguration()
    }

    // MARK: - Signal routing (called by CallManager)

    /// Returns true if this signal belonged to the group call (so the 1:1
    /// CallManager skips it).
    func handle(_ signal: CallSignal) -> Bool {
        switch signal {
        case .participantJoined(let joiner):
            let j = joiner.lowercased()
            markPresent(j)
            if isActive { connect(to: j) }   // ringing → buffered, connects on accept
            rebuild()
            return true

        case .participantAdded(let p):
            let pl = p.lowercased()
            if pl != meLc, !roster.contains(pl) { ringing.insert(pl); rebuild() }
            return isActive

        case .participantLeft(let from):
            removePeer(from.lowercased())
            return true

        case .accepted(let from):
            // Someone I invited accepted → they're present, connect.
            guard isActive else { return false }
            let f = from.lowercased()
            markPresent(f)
            connect(to: f)
            rebuild()
            return true

        case .offer(let from, let sdp):
            guard isActive, isCallPeer(from) else { return false }
            onOffer(from: from.lowercased(), sdp: sdp)
            return true
        case .answer(let from, let sdp):
            guard isActive, isCallPeer(from) else { return false }
            peers[from.lowercased()]?.setRemote(RTCSessionDescription(type: .answer, sdp: sdp)) { [weak self] _ in
                Task { @MainActor in self?.markRemoteSet(from.lowercased()) }
            }
            return true
        case .ice(let from, let mid, let idx, let cand):
            guard isActive, isCallPeer(from) else { return false }
            let f = from.lowercased()
            let candidate = RTCIceCandidate(sdp: cand, sdpMLineIndex: idx, sdpMid: (mid?.isEmpty == true) ? nil : mid)
            if remoteSet.contains(f) { peers[f]?.add(candidate) }
            else { pendingCandidates[f, default: []].append(candidate) }
            return true
        case .cameraToggle(let from, let enabled):
            guard isActive, isCallPeer(from) else { return false }
            let f = from.lowercased()
            if enabled { cameraOffPeers.remove(f) } else { cameraOffPeers.insert(f) }
            rebuild()
            return true

        case .ended(let from), .rejected(let from), .unavailable(let from):
            guard isActive, isCallPeer(from) else { return false }
            removePeer(from.lowercased())
            return true

        case .incoming:
            return false   // handled by CallManager.receive routing
        }
    }

    private func isCallPeer(_ name: String) -> Bool {
        let n = name.lowercased()
        return roster.contains(n) || ringing.contains(n) || peers[n] != nil
    }

    // MARK: - Mesh wiring

    private func markPresent(_ peer: String) {
        guard peer != meLc, !peer.isEmpty else { return }
        ringing.remove(peer)
        roster.insert(peer)
    }

    /// Open (or keep) the connection to a present peer. Deterministic offerer.
    private func connect(to peer: String) {
        guard isActive, peer != meLc, !peer.isEmpty, peers[peer] == nil, let me = currentUsername else { return }
        let mp = MeshPeer(peer: peer,
                          audio: localAudioTrack, video: localVideoTrack,
                          isVideo: isVideo, manager: self)
        peers[peer] = mp
        if meLc < peer {
            // I'm the offerer.
            mp.makeOffer { [weak self] sdp in
                Task { @MainActor in
                    SocketClient.shared.sendOffer(sender: me, recipient: peer, sdp: sdp)
                }
            }
        }
        // else: wait for their offer (handled in onOffer).
        rebuild()
        log("connect → \(peer) offerer=\(meLc < peer)")
    }

    private func onOffer(from peer: String, sdp: String) {
        guard let me = currentUsername else { return }
        let mp = peers[peer] ?? {
            let m = MeshPeer(peer: peer, audio: localAudioTrack, video: localVideoTrack, isVideo: isVideo, manager: self)
            peers[peer] = m
            return m
        }()
        mp.setRemote(RTCSessionDescription(type: .offer, sdp: sdp)) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                self.markRemoteSet(peer)
                mp.makeAnswer { ans in
                    Task { @MainActor in
                        SocketClient.shared.sendAnswer(sender: me, recipient: peer, sdp: ans)
                    }
                }
            }
        }
    }

    private func markRemoteSet(_ peer: String) {
        remoteSet.insert(peer)
        if let buffered = pendingCandidates.removeValue(forKey: peer) {
            for c in buffered { peers[peer]?.add(c) }
        }
    }

    private func removePeer(_ peer: String) {
        peers[peer]?.close()
        peers[peer] = nil
        roster.remove(peer)
        ringing.remove(peer)
        connectedPeers.remove(peer)
        cameraOffPeers.remove(peer)
        remoteSet.remove(peer)
        pendingCandidates[peer] = nil
        remoteTracks[peer] = nil
        rebuild()
        // Alone now → end the call.
        if roster.isEmpty && ringing.isEmpty { teardown() }
    }

    // MARK: - MeshPeer callbacks (from a background WebRTC thread → main)

    fileprivate func peer(_ peer: String, didGenerate candidate: RTCIceCandidate) {
        guard let me = currentUsername else { return }
        SocketClient.shared.sendIce(sender: me, recipient: peer,
                                    sdpMid: candidate.sdpMid, sdpMLineIndex: candidate.sdpMLineIndex,
                                    candidate: candidate.sdp)
    }
    fileprivate func peer(_ peer: String, didAddVideoTrack track: RTCVideoTrack) {
        remoteTracks[peer] = track
        rebuild()
    }
    fileprivate func peer(_ peer: String, didChangeState connected: Bool) {
        if connected { connectedPeers.insert(peer) } else { connectedPeers.remove(peer) }
        rebuild()
    }

    // MARK: - Local media + audio session

    private func startLocalMedia() {
        let factory = WebRTCClient.factory
        // Same Calls & Video switches the 1:1 path honours. This used to pass
        // nil constraints, so echo cancellation / noise suppression / AGC were
        // simply ignored in mesh calls — the settings worked in a 1:1 and
        // silently did nothing here.
        let audioSource = factory.audioSource(with: RTCMediaConstraints(
            mandatoryConstraints: [
                "googEchoCancellation": CallPrefs.echoCancellation ? "true" : "false",
                "googNoiseSuppression": CallPrefs.noiseSuppression ? "true" : "false",
                "googAutoGainControl": CallPrefs.autoGainControl ? "true" : "false",
            ],
            optionalConstraints: nil
        ))
        let audio = factory.audioTrack(with: audioSource, trackId: "ALLINE_audio")
        audio.isEnabled = micEnabled
        localAudioTrack = audio

        guard isVideo else { return }
        let videoSource = factory.videoSource()
        let capturer = RTCCameraVideoCapturer(delegate: videoSource)
        videoCapturer = capturer
        let video = factory.videoTrack(with: videoSource, trackId: "ALLINE_video")
        video.isEnabled = cameraEnabled
        localVideoTrack = video
        startCapture()
    }

    private func startCapture() {
        guard let capturer = videoCapturer else { return }
        let position: AVCaptureDevice.Position = usingFrontCamera ? .front : .back
        guard let device = RTCCameraVideoCapturer.captureDevices().first(where: { $0.position == position }) else { return }
        let formats = RTCCameraVideoCapturer.supportedFormats(for: device)
        // Resolution follows HD video / low-data / battery saver, exactly as
        // the 1:1 capturer does.
        let target = Int32(CallPrefs.captureHeight)
        let format = formats.min(by: { lhs, rhs in
            let l = CMVideoFormatDescriptionGetDimensions(lhs.formatDescription)
            let r = CMVideoFormatDescriptionGetDimensions(rhs.formatDescription)
            return abs(l.height - target) < abs(r.height - target)
        }) ?? formats.last
        guard let format else { return }
        let fps = format.videoSupportedFrameRateRanges.map { $0.maxFrameRate }.max() ?? 30
        // Halve the frame rate whenever anything has asked for less data.
        let fpsCap: Double = (CallPrefs.lowDataMode || CallPrefs.captureHeight <= 480) ? 15 : 30
        capturer.startCapture(with: device, format: format, fps: Int(min(fps, fpsCap)))
    }

    private func activateAudio() {
        // CallManager has already set the global WebRTC audio config
        // (playAndRecord / voiceChat) and useManualAudio. Group calls don't go
        // through CallKit, so we apply + activate the session ourselves.
        let session = RTCAudioSession.sharedInstance()
        session.lockForConfiguration()
        do {
            try session.setConfiguration(RTCAudioSessionConfiguration.webRTC(), active: true)
            session.isAudioEnabled = true
            try? session.overrideOutputAudioPort(speakerOn ? .speaker : .none)
        } catch { log("audio session error: \(error)") }
        session.unlockForConfiguration()
    }

    // MARK: - Teardown / UI rebuild

    private func resetRinging() {
        isRinging = false
        incomingFrom = nil
        incomingOthers = []
        pendingChatName = ""
    }

    private func teardown() {
        for (_, mp) in peers { mp.close() }
        peers.removeAll()
        roster.removeAll()
        ringing.removeAll()
        connectedPeers.removeAll()
        cameraOffPeers.removeAll()
        remoteSet.removeAll()
        pendingCandidates.removeAll()
        remoteTracks.removeAll()
        participants.removeAll()
        videoCapturer?.stopCapture()
        videoCapturer = nil
        localVideoTrack = nil
        localAudioTrack = nil
        let session = RTCAudioSession.sharedInstance()
        session.lockForConfiguration()
        session.isAudioEnabled = false
        session.unlockForConfiguration()
        isActive = false
        resetRinging()
        usingFrontCamera = true
        log("teardown")
    }

    private func displayName(_ lc: String) -> String {
        guard let first = lc.first else { return lc }
        return first.uppercased() + String(lc.dropFirst())
    }

    private func rebuild() {
        let known = roster.union(ringing).subtracting([meLc])
        participants = known.sorted().map { p in
            Participant(id: p, name: displayName(p),
                        connected: connectedPeers.contains(p),
                        cameraOn: !cameraOffPeers.contains(p),
                        ringing: ringing.contains(p) && !roster.contains(p))
        }
    }
}

// MARK: - MeshPeer (one RTCPeerConnection to one remote, shared local tracks)

final class MeshPeer: NSObject, RTCPeerConnectionDelegate {
    let peer: String                 // lowercased
    private let pc: RTCPeerConnection
    private weak var manager: GroupCallManager?
    private let isVideo: Bool

    private static let iceServers: [RTCIceServer] = [
        RTCIceServer(urlStrings: [
            "stun:stun.l.google.com:19302",
            "stun:stun1.l.google.com:19302",
            "stun:stun2.l.google.com:19302",
        ]),
        RTCIceServer(urlStrings: [
            "turn:openrelay.metered.ca:80",
            "turn:openrelay.metered.ca:443",
            "turn:openrelay.metered.ca:443?transport=tcp",
        ], username: "openrelayproject", credential: "openrelayproject"),
    ]

    init(peer: String, audio: RTCAudioTrack?, video: RTCVideoTrack?, isVideo: Bool, manager: GroupCallManager) {
        self.peer = peer
        self.isVideo = isVideo
        self.manager = manager
        let config = RTCConfiguration()
        config.iceServers = MeshPeer.iceServers
        config.sdpSemantics = .unifiedPlan
        config.continualGatheringPolicy = .gatherContinually
        let constraints = RTCMediaConstraints(
            mandatoryConstraints: nil,
            optionalConstraints: ["DtlsSrtpKeyAgreement": kRTCMediaConstraintsValueTrue]
        )
        guard let pc = WebRTCClient.factory.peerConnection(with: config, constraints: constraints, delegate: nil) else {
            fatalError("MeshPeer: failed to create RTCPeerConnection")
        }
        self.pc = pc
        super.init()
        if let audio { pc.add(audio, streamIds: ["ALLINE_STREAM"]) }
        if isVideo, let video { pc.add(video, streamIds: ["ALLINE_STREAM"]) }
        pc.delegate = self
    }

    private var offerAnswerConstraints: RTCMediaConstraints {
        RTCMediaConstraints(mandatoryConstraints: [
            kRTCMediaConstraintsOfferToReceiveAudio: kRTCMediaConstraintsValueTrue,
            kRTCMediaConstraintsOfferToReceiveVideo: isVideo ? kRTCMediaConstraintsValueTrue : kRTCMediaConstraintsValueFalse,
        ], optionalConstraints: nil)
    }

    func makeOffer(_ completion: @escaping (String) -> Void) {
        pc.offer(for: offerAnswerConstraints) { [weak self] sdp, _ in
            guard let self, let sdp else { return }
            self.pc.setLocalDescription(sdp) { _ in completion(sdp.sdp) }
        }
    }
    func makeAnswer(_ completion: @escaping (String) -> Void) {
        pc.answer(for: offerAnswerConstraints) { [weak self] sdp, _ in
            guard let self, let sdp else { return }
            self.pc.setLocalDescription(sdp) { _ in completion(sdp.sdp) }
        }
    }
    func setRemote(_ sdp: RTCSessionDescription, completion: @escaping (Error?) -> Void) {
        pc.setRemoteDescription(sdp, completionHandler: completion)
    }
    func add(_ candidate: RTCIceCandidate) { pc.add(candidate) { _ in } }
    func close() { pc.close() }

    // RTCPeerConnectionDelegate — background thread → hop to the manager (main).
    // Capture only the (Sendable) manager + peer name, never `self`.
    func peerConnection(_ pc: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        let mgr = manager, p = peer
        Task { @MainActor in mgr?.peer(p, didGenerate: candidate) }
    }
    func peerConnection(_ pc: RTCPeerConnection, didAdd rtpReceiver: RTCRtpReceiver, streams: [RTCMediaStream]) {
        if let track = rtpReceiver.track as? RTCVideoTrack {
            let mgr = manager, p = peer
            Task { @MainActor in mgr?.peer(p, didAddVideoTrack: track) }
        }
    }
    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        let up = (newState == .connected || newState == .completed)
        let mgr = manager, p = peer
        Task { @MainActor in mgr?.peer(p, didChangeState: up) }
    }
    // Unused protocol stubs.
    func peerConnection(_ pc: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    func peerConnection(_ pc: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    func peerConnectionShouldNegotiate(_ pc: RTCPeerConnection) {}
    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCSignalingState) {}
    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    func peerConnection(_ pc: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    func peerConnection(_ pc: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
}
