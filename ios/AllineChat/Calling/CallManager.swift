//
//  CallManager.swift
//  AllineChat
//
//  Orchestrates 1:1 voice/video calls: the call state machine, the
//  Socket.IO signaling (start/accept/reject/end + WebRTC offer/answer/
//  ICE), the WebRTCClient media, and CallKit for the native call UI +
//  audio routing.
//
//  Lifecycle (mirrors Android MainActivity.kt):
//    Outgoing:  startCall → emit start_call → (peer) call_accepted →
//               create offer → answer → ICE → connected
//    Incoming:  incoming_call → CallKit rings → user answers →
//               emit accept_call → receive offer → send answer → ICE
//
//  Killed-app ringing additionally needs a server VoIP push + PushKit;
//  this client rings whenever the socket is alive (foreground/background).
//

import Foundation
import Combine
import CallKit
import AVFoundation
import AudioToolbox
import UIKit
import WebRTC

@MainActor
final class CallManager: NSObject, ObservableObject {

    static let shared = CallManager()

    enum Phase { case idle, outgoing, incoming, active, ended }

    @Published private(set) var phase: Phase = .idle
    @Published private(set) var peer: String = ""
    @Published private(set) var isVideo: Bool = true
    @Published private(set) var connected = false
    @Published private(set) var remoteVideoTrack: RTCVideoTrack?
    @Published private(set) var remoteCameraOn = true

    @Published var micEnabled = true
    @Published var cameraEnabled = true
    @Published var speakerOn = true
    /// Front camera active → the local PiP must be mirrored (selfie view).
    @Published private(set) var usingFrontCamera = true

    /// What the local PiP should actually do: the selfie flip is a preference,
    /// and it never applies to the rear camera (a mirrored world reads wrong).
    var mirrorLocalPreview: Bool { usingFrontCamera && CallPrefs.mirrorFrontCamera }

    /// Local camera preview track (for the PiP tile).
    var localVideoTrack: RTCVideoTrack? { webRTC?.currentLocalVideoTrack }

    /// Set by AppState on sign-in/restore — the local username used as
    /// `sender` in every signaling payload.
    var currentUsername: String?

    private var webRTC: WebRTCClient?
    private var callUUID = UUID()
    private var isInitiator = false
    private var remoteDescriptionSet = false
    private var pendingCandidates: [RTCIceCandidate] = []

    /// Repeating buzz for an incoming call ("Ringtone vibration"), and the
    /// screen brightness we borrowed for "Dim video in calls".
    private var ringVibrationTimer: Timer?
    private var brightnessBeforeCall: CGFloat?
    private var dimmedScreen: UIScreen?

    // CallKit
    private let callController = CXCallController()
    private lazy var provider: CXProvider = {
        let config = CXProviderConfiguration()
        config.supportsVideo = true
        config.maximumCallsPerCallGroup = 1
        config.supportedHandleTypes = [.generic]
        let p = CXProvider(configuration: config)
        p.setDelegate(self, queue: nil)
        return p
    }()

    private override init() {
        super.init()
        configureAudioSessionForWebRTC()
        // Instantiate the CXProvider now so its delegate is registered
        // before any CXTransaction is requested — otherwise CallKit has
        // nowhere to deliver the start/answer/end actions.
        _ = provider
    }

    private func log(_ s: String) { print("📞 [Call] \(s)") }

    /// Call once after the socket connects so we receive call signaling.
    func attach() {
        SocketClient.shared.onCallSignal = { signal in
            Task { @MainActor in CallManager.shared.handle(signal) }
        }
        log("attached to socket signaling")
    }

    // MARK: - Public: start / hang up / controls

    func startCall(peer: String, video: Bool) {
        log("startCall → \(peer) video=\(video) (me=\(currentUsername ?? "nil"))")
        guard phase == .idle, let me = currentUsername else {
            log("…startCall blocked (phase=\(phase) me=\(currentUsername ?? "nil"))")
            return
        }
        self.peer = peer
        self.isVideo = video
        self.isInitiator = true
        self.cameraEnabled = video && !CallPrefs.startWithVideoOff
        self.micEnabled = true
        self.phase = .outgoing
        self.callUUID = UUID()

        let handle = CXHandle(type: .generic, value: peer)
        let action = CXStartCallAction(call: callUUID, handle: handle)
        action.isVideo = video
        callController.request(CXTransaction(action: action)) { _ in }

        SocketClient.shared.startCall(sender: me, recipient: peer, kind: video ? "video" : "audio")
    }

    /// End from our own UI — routes through CallKit so its state stays in
    /// sync; the provider delegate does the emit + teardown.
    func hangUp() {
        guard phase != .idle else { return }
        let action = CXEndCallAction(call: callUUID)
        callController.request(CXTransaction(action: action)) { [weak self] error in
            if error != nil { Task { @MainActor in self?.finishLocally(notifyPeer: true) } }
        }
    }

    func toggleMic() {
        micEnabled.toggle()
        webRTC?.setMicEnabled(micEnabled)
    }

    func toggleCamera() {
        cameraEnabled.toggle()
        webRTC?.setCameraEnabled(cameraEnabled)
        if let me = currentUsername {
            SocketClient.shared.cameraToggle(sender: me, recipient: peer, enabled: cameraEnabled)
        }
    }

    func switchCamera() {
        guard let front = webRTC?.switchCamera() else { return }
        usingFrontCamera = front
    }

    func toggleSpeaker() {
        speakerOn.toggle()
        let session = RTCAudioSession.sharedInstance()
        session.lockForConfiguration()
        try? session.overrideOutputAudioPort(speakerOn ? .speaker : .none)
        session.unlockForConfiguration()
    }

    func attachLocalRenderer(_ renderer: RTCVideoRenderer) { webRTC?.renderLocalVideo(to: renderer) }
    func attachRemoteRenderer(_ renderer: RTCVideoRenderer) { webRTC?.renderRemoteVideo(to: renderer) }

    // MARK: - Signaling

    private func handle(_ signal: CallSignal) {
        // ── Multi-party routing ──
        // A group invite (incoming_call carrying a roster) starts the mesh.
        if case let .incoming(from, kind, others) = signal, !others.isEmpty {
            GroupCallManager.shared.receiveInvite(from: from, kind: kind, others: others, chatName: "")
            return
        }
        // While a group call is live, let the mesh consume its own signals.
        if GroupCallManager.shared.isActive, GroupCallManager.shared.handle(signal) { return }

        switch signal {
        case .incoming(let from, let kind, _):
            log("incoming_call from \(from) kind=\(kind)")
            handleIncoming(from: from, kind: kind)

        case .accepted(let from):
            log("call_accepted from \(from) (isInitiator=\(isInitiator) phase=\(phase) peer=\(peer))")
            guard isInitiator, isPeer(from), phase == .outgoing else {
                log("…ignored call_accepted (guard failed)")
                return
            }
            phase = .active
            startMediaAndOffer()

        case .offer(let from, let sdp):
            log("webrtc_offer from \(from)")
            guard !isInitiator, isPeer(from), let client = webRTC else { return }
            let desc = RTCSessionDescription(type: .offer, sdp: sdp)
            client.setRemoteSdp(desc) { [weak self] _ in
                Task { @MainActor in
                    guard let self else { return }
                    self.remoteDescriptionSet = true
                    self.drainPendingCandidates()
                    client.answer { ans in
                        Task { @MainActor in
                            guard let me = self.currentUsername else { return }
                            SocketClient.shared.sendAnswer(sender: me, recipient: self.peer, sdp: ans.sdp)
                        }
                    }
                }
            }

        case .answer(let from, let sdp):
            log("webrtc_answer from \(from)")
            guard isInitiator, isPeer(from), let client = webRTC else { return }
            client.setRemoteSdp(RTCSessionDescription(type: .answer, sdp: sdp)) { [weak self] _ in
                Task { @MainActor in
                    self?.remoteDescriptionSet = true
                    self?.drainPendingCandidates()
                }
            }

        case .ice(let from, let mid, let idx, let cand):
            guard isPeer(from) else { return }
            let candidate = RTCIceCandidate(sdp: cand, sdpMLineIndex: idx, sdpMid: mid?.isEmpty == true ? nil : mid)
            if remoteDescriptionSet, let client = webRTC {
                client.add(remoteCandidate: candidate)
            } else {
                pendingCandidates.append(candidate)
            }

        case .cameraToggle(let from, let enabled):
            guard isPeer(from) else { return }
            remoteCameraOn = enabled

        case .rejected(let from):
            log("call_rejected from \(from)")
            guard isPeer(from) else { return }
            reportRemoteEnded()
            finishLocally(notifyPeer: false)

        case .ended(let from):
            log("call_ended from \(from)")
            guard isPeer(from) else { return }
            reportRemoteEnded()
            finishLocally(notifyPeer: false)

        case .unavailable(let from):
            log("call_unavailable from \(from)")
            guard isPeer(from) else { return }
            reportRemoteEnded()
            finishLocally(notifyPeer: false)

        case .participantJoined, .participantAdded, .participantLeft:
            break   // only meaningful inside a group call (routed above)
        }
    }

    private func handleIncoming(from: String, kind: String) {
        // Busy → auto-reject so the caller isn't left ringing.
        guard phase == .idle, let me = currentUsername else {
            SocketClient.shared.rejectCall(sender: currentUsername ?? "", recipient: from)
            return
        }
        peer = from
        isVideo = (kind == "video")
        cameraEnabled = isVideo && !CallPrefs.startWithVideoOff
        isInitiator = false
        phase = .incoming
        callUUID = UUID()
        _ = me // (sender used on accept)

        let update = CXCallUpdate()
        update.remoteHandle = CXHandle(type: .generic, value: from)
        update.hasVideo = isVideo
        update.localizedCallerName = from
        provider.reportNewIncomingCall(with: callUUID, update: update) { [weak self] error in
            guard let self else { return }
            Task { @MainActor in
                if error != nil { self.finishLocally(notifyPeer: true); return }
                // Only buzz once CallKit has actually accepted the call —
                // a rejected report never rings, so it must never vibrate.
                self.startRingVibration()
            }
        }
    }

    // MARK: - Ringing haptics

    /// CallKit owns the ringtone; the buzz alongside it is ours, so
    /// "Ringtone vibration" is the only thing that can switch it off.
    private func startRingVibration() {
        guard CallPrefs.ringtoneVibration else { return }
        stopRingVibration()
        AudioServicesPlaySystemSound(kSystemSoundID_Vibrate)
        let timer = Timer(timeInterval: 2.0, repeats: true) { _ in
            AudioServicesPlaySystemSound(kSystemSoundID_Vibrate)
        }
        // Common mode so the buzz survives a scroll or any other tracking
        // run loop the user might be in when the call arrives.
        RunLoop.main.add(timer, forMode: .common)
        ringVibrationTimer = timer
    }

    private func stopRingVibration() {
        ringVibrationTimer?.invalidate()
        ringVibrationTimer = nil
    }

    // MARK: - Media bring-up

    private func startMediaAndOffer() {
        let client = makeClient()
        client.offer { [weak self] sdp in
            Task { @MainActor in
                guard let self, let me = self.currentUsername else { return }
                SocketClient.shared.sendOffer(sender: me, recipient: self.peer, sdp: sdp.sdp)
            }
        }
    }

    private func makeClient() -> WebRTCClient {
        let client = WebRTCClient(isVideo: isVideo, cameraEnabled: cameraEnabled)
        client.delegate = self
        client.setMicEnabled(micEnabled)
        webRTC = client
        // "Start calls with video off" leaves a video call with a live video
        // sender and no frames; without telling the peer, they'd stare at a
        // black rectangle instead of the avatar we show for a muted camera.
        if isVideo, !cameraEnabled, let me = currentUsername {
            SocketClient.shared.cameraToggle(sender: me, recipient: peer, enabled: false)
        }
        applyVideoDimming()
        return client
    }

    // MARK: - Screen brightness

    /// "Dim video in calls": the display is the biggest drain while video is
    /// up. We remember the user's own level and hand it back at teardown —
    /// never leave someone's phone dark after a call. The screen is held onto
    /// rather than looked up again, so we always restore the one we dimmed
    /// even if the scene arrangement changed during the call.
    private func applyVideoDimming() {
        guard isVideo, BatteryPrefs.dimVideoInCalls, dimmedScreen == nil,
              let screen = foregroundScreen else { return }
        brightnessBeforeCall = screen.brightness
        dimmedScreen = screen
        screen.brightness = min(screen.brightness, 0.35)
    }

    private func restoreBrightness() {
        guard let screen = dimmedScreen, let saved = brightnessBeforeCall else { return }
        dimmedScreen = nil
        brightnessBeforeCall = nil
        screen.brightness = saved
    }

    private var foregroundScreen: UIScreen? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return (scenes.first { $0.activationState == .foregroundActive } ?? scenes.first)?.screen
    }

    private func drainPendingCandidates() {
        guard let client = webRTC else { return }
        for c in pendingCandidates { client.add(remoteCandidate: c) }
        pendingCandidates.removeAll()
    }

    // MARK: - Teardown

    private func finishLocally(notifyPeer: Bool) {
        log("finishLocally(notifyPeer=\(notifyPeer)) phase=\(phase) peer=\(peer)")
        if notifyPeer, let me = currentUsername, !peer.isEmpty {
            if phase == .incoming {
                SocketClient.shared.rejectCall(sender: me, recipient: peer)
            } else {
                SocketClient.shared.endCall(sender: me, recipient: peer)
            }
        }
        stopRingVibration()
        restoreBrightness()
        webRTC?.close()
        webRTC = nil
        remoteVideoTrack = nil
        remoteDescriptionSet = false
        pendingCandidates.removeAll()
        connected = false
        remoteCameraOn = true
        usingFrontCamera = true
        peer = ""
        phase = .idle
    }

    private func reportRemoteEnded() {
        provider.reportCall(with: callUUID, endedAt: Date(), reason: .remoteEnded)
    }

    private func isPeer(_ name: String) -> Bool {
        name.caseInsensitiveCompare(peer) == .orderedSame
    }

    private func configureAudioSessionForWebRTC() {
        let config = RTCAudioSessionConfiguration.webRTC()
        config.category = AVAudioSession.Category.playAndRecord.rawValue
        config.mode = AVAudioSession.Mode.voiceChat.rawValue
        RTCAudioSessionConfiguration.setWebRTC(config)
        // CallKit drives activation — don't let WebRTC self-activate audio.
        RTCAudioSession.sharedInstance().useManualAudio = true
        RTCAudioSession.sharedInstance().isAudioEnabled = false
    }
}

// MARK: - WebRTCClientDelegate

extension CallManager: WebRTCClientDelegate {
    nonisolated func webRTC(_ client: WebRTCClient, didGenerate candidate: RTCIceCandidate) {
        Task { @MainActor in
            guard let me = self.currentUsername else { return }
            SocketClient.shared.sendIce(
                sender: me, recipient: self.peer,
                sdpMid: candidate.sdpMid, sdpMLineIndex: candidate.sdpMLineIndex,
                candidate: candidate.sdp
            )
        }
    }

    nonisolated func webRTC(_ client: WebRTCClient, didAddRemoteVideoTrack track: RTCVideoTrack) {
        Task { @MainActor in self.remoteVideoTrack = track }
    }

    nonisolated func webRTC(_ client: WebRTCClient, didChangeConnectionState state: RTCIceConnectionState) {
        Task { @MainActor in
            self.log("ICE state = \(state.rawValue)")
            let isUp = (state == .connected || state == .completed)
            let wasUp = self.connected
            self.connected = isUp
            // Let CallKit show the running call timer on the outgoing side.
            if isUp, self.isInitiator {
                self.provider.reportOutgoingCall(with: self.callUUID, connectedAt: Date())
            }
            // "Vibrate on connect" — once, on the edge only: ICE flips between
            // connected and completed, and a buzz per transition is a rattle.
            if isUp, !wasUp, CallPrefs.vibrateOnConnect { Haptics.success() }
        }
    }
}

// MARK: - CXProviderDelegate

extension CallManager: CXProviderDelegate {
    nonisolated func providerDidReset(_ provider: CXProvider) {
        Task { @MainActor in
            self.log("CXProvider didReset")
            self.finishLocally(notifyPeer: false)
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) {
        Task { @MainActor in
            self.stopRingVibration()
            self.phase = .active
            if let me = self.currentUsername {
                SocketClient.shared.acceptCall(sender: me, recipient: self.peer)
            }
            _ = self.makeClient()   // non-initiator: waits for the offer
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        Task { @MainActor in
            self.log("CXEndCallAction (CallKit ended the call)")
            self.finishLocally(notifyPeer: true)
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        Task { @MainActor in
            provider.reportOutgoingCall(with: action.callUUID, startedConnectingAt: Date())
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        Task { @MainActor in
            self.micEnabled = !action.isMuted
            self.webRTC?.setMicEnabled(self.micEnabled)
            action.fulfill()
        }
    }

    nonisolated func provider(_ provider: CXProvider, didActivate audioSession: AVAudioSession) {
        RTCAudioSession.sharedInstance().audioSessionDidActivate(audioSession)
        RTCAudioSession.sharedInstance().isAudioEnabled = true
    }

    nonisolated func provider(_ provider: CXProvider, didDeactivate audioSession: AVAudioSession) {
        RTCAudioSession.sharedInstance().audioSessionDidDeactivate(audioSession)
        RTCAudioSession.sharedInstance().isAudioEnabled = false
    }
}
