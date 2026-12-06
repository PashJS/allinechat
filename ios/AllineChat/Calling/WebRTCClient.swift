//
//  WebRTCClient.swift
//  AllineChat
//
//  1:1 WebRTC peer wrapper — the iOS counterpart to Android's
//  WebRtcCallManager. Owns one RTCPeerConnection, the local mic/camera
//  tracks, and surfaces offer/answer/ICE so CallManager can shuttle them
//  over the socket using the exact same wire format Android uses:
//
//      webrtc_offer  / webrtc_answer  { type, sdp }
//      webrtc_ice_candidate           { sdpMid, sdpMLineIndex, candidate }
//
//  ICE servers mirror WebRtcCallManager.kt:252 (Google STUN + openrelay
//  TURN) so both platforms traverse NAT identically.
//
//  Requires the `WebRTC` Swift package (github.com/stasel/WebRTC) added
//  to the app target. See ios/CALLING_SETUP.md.
//

import Foundation
import WebRTC

protocol WebRTCClientDelegate: AnyObject {
    func webRTC(_ client: WebRTCClient, didGenerate candidate: RTCIceCandidate)
    func webRTC(_ client: WebRTCClient, didAddRemoteVideoTrack track: RTCVideoTrack)
    func webRTC(_ client: WebRTCClient, didChangeConnectionState state: RTCIceConnectionState)
}

final class WebRTCClient: NSObject {

    weak var delegate: WebRTCClientDelegate?
    let isVideo: Bool

    // One factory for the whole process. RTCInitializeSSL() must run once
    // before any peer connection is created. Shared with GroupCallManager's
    // mesh peers so SSL is only initialized here.
    static let factory: RTCPeerConnectionFactory = {
        RTCInitializeSSL()
        let encoder = RTCDefaultVideoEncoderFactory()
        let decoder = RTCDefaultVideoDecoderFactory()
        return RTCPeerConnectionFactory(encoderFactory: encoder, decoderFactory: decoder)
    }()

    private let peerConnection: RTCPeerConnection
    private let streamId = "ALLINE_STREAM"

    private var videoCapturer: RTCCameraVideoCapturer?
    private var localVideoTrack: RTCVideoTrack?
    private var localAudioTrack: RTCAudioTrack?
    private var remoteVideoTrack: RTCVideoTrack?
    private var usingFrontCamera = true

    init(isVideo: Bool) {
        self.isVideo = isVideo

        let iceServers: [RTCIceServer] = [
            RTCIceServer(urlStrings: [
                "stun:stun.l.google.com:19302",
                "stun:stun1.l.google.com:19302",
                "stun:stun2.l.google.com:19302",
            ]),
            RTCIceServer(
                urlStrings: [
                    "turn:openrelay.metered.ca:80",
                    "turn:openrelay.metered.ca:443",
                    "turn:openrelay.metered.ca:443?transport=tcp",
                ],
                username: "openrelayproject",
                credential: "openrelayproject"
            ),
        ]

        let config = RTCConfiguration()
        config.iceServers = iceServers
        config.sdpSemantics = .unifiedPlan
        config.continualGatheringPolicy = .gatherContinually

        let constraints = RTCMediaConstraints(
            mandatoryConstraints: nil,
            optionalConstraints: ["DtlsSrtpKeyAgreement": kRTCMediaConstraintsValueTrue]
        )

        guard let pc = WebRTCClient.factory.peerConnection(
            with: config, constraints: constraints, delegate: nil
        ) else {
            fatalError("WebRTCClient: failed to create RTCPeerConnection")
        }
        self.peerConnection = pc
        super.init()

        createMediaSenders()
        peerConnection.delegate = self
    }

    // MARK: - SDP

    func offer(_ completion: @escaping (RTCSessionDescription) -> Void) {
        let constraints = RTCMediaConstraints(
            mandatoryConstraints: mediaConstraintDict, optionalConstraints: nil
        )
        peerConnection.offer(for: constraints) { [weak self] sdp, _ in
            guard let self, let sdp else { return }
            self.peerConnection.setLocalDescription(sdp) { _ in completion(sdp) }
        }
    }

    func answer(_ completion: @escaping (RTCSessionDescription) -> Void) {
        let constraints = RTCMediaConstraints(
            mandatoryConstraints: mediaConstraintDict, optionalConstraints: nil
        )
        peerConnection.answer(for: constraints) { [weak self] sdp, _ in
            guard let self, let sdp else { return }
            self.peerConnection.setLocalDescription(sdp) { _ in completion(sdp) }
        }
    }

    func setRemoteSdp(_ sdp: RTCSessionDescription, completion: @escaping (Error?) -> Void) {
        peerConnection.setRemoteDescription(sdp, completionHandler: completion)
    }

    func add(remoteCandidate: RTCIceCandidate) {
        peerConnection.add(remoteCandidate) { _ in }
    }

    private var mediaConstraintDict: [String: String] {
        [
            kRTCMediaConstraintsOfferToReceiveAudio: kRTCMediaConstraintsValueTrue,
            kRTCMediaConstraintsOfferToReceiveVideo: isVideo
                ? kRTCMediaConstraintsValueTrue : kRTCMediaConstraintsValueFalse,
        ]
    }

    // MARK: - Media setup

    private func createMediaSenders() {
        // Audio track — always present.
        let audioConstraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        let audioSource = WebRTCClient.factory.audioSource(with: audioConstraints)
        let audioTrack = WebRTCClient.factory.audioTrack(with: audioSource, trackId: "ALLINE_audio")
        localAudioTrack = audioTrack
        peerConnection.add(audioTrack, streamIds: [streamId])

        guard isVideo else { return }

        // Video track — local camera.
        let videoSource = WebRTCClient.factory.videoSource()
        let capturer = RTCCameraVideoCapturer(delegate: videoSource)
        videoCapturer = capturer
        let videoTrack = WebRTCClient.factory.videoTrack(with: videoSource, trackId: "ALLINE_video")
        localVideoTrack = videoTrack
        peerConnection.add(videoTrack, streamIds: [streamId])
        startCapture()
    }

    // MARK: - Renderers

    /// Exposed so the SwiftUI call view can bind the local preview.
    var currentLocalVideoTrack: RTCVideoTrack? { localVideoTrack }

    func renderLocalVideo(to renderer: RTCVideoRenderer) {
        localVideoTrack?.add(renderer)
    }

    func renderRemoteVideo(to renderer: RTCVideoRenderer) {
        remoteVideoTrack?.add(renderer)
    }

    // MARK: - Controls

    func setMicEnabled(_ enabled: Bool) { localAudioTrack?.isEnabled = enabled }
    func setCameraEnabled(_ enabled: Bool) {
        localVideoTrack?.isEnabled = enabled
        if enabled { startCapture() } else { videoCapturer?.stopCapture() }
    }
    func setRemoteAudioEnabled(_ enabled: Bool) {
        peerConnection.receivers
            .compactMap { $0.track as? RTCAudioTrack }
            .forEach { $0.isEnabled = enabled }
    }

    /// True while the front (selfie) camera is active — the local preview
    /// should be horizontally mirrored in this case (and only this case).
    var isUsingFrontCamera: Bool { usingFrontCamera }

    @discardableResult
    func switchCamera() -> Bool {
        usingFrontCamera.toggle()
        startCapture()
        return usingFrontCamera
    }

    func close() {
        videoCapturer?.stopCapture()
        peerConnection.close()
    }

    // MARK: - Camera capture

    private func startCapture() {
        guard let capturer = videoCapturer else { return }
        let position: AVCaptureDevice.Position = usingFrontCamera ? .front : .back
        guard let device = RTCCameraVideoCapturer.captureDevices()
            .first(where: { $0.position == position }) else { return }

        // Pick a ~720p format and the highest supported fps for it.
        let formats = RTCCameraVideoCapturer.supportedFormats(for: device)
        let target: Int32 = 720
        let format = formats.min(by: { lhs, rhs in
            let l = CMVideoFormatDescriptionGetDimensions(lhs.formatDescription)
            let r = CMVideoFormatDescriptionGetDimensions(rhs.formatDescription)
            return abs(l.height - target) < abs(r.height - target)
        }) ?? formats.last
        guard let format else { return }
        let fps = format.videoSupportedFrameRateRanges
            .map { $0.maxFrameRate }.max() ?? 30

        capturer.startCapture(with: device, format: format, fps: Int(min(fps, 30)))
    }
}

// MARK: - RTCPeerConnectionDelegate

extension WebRTCClient: RTCPeerConnectionDelegate {
    func peerConnection(_ pc: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        delegate?.webRTC(self, didGenerate: candidate)
    }

    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        delegate?.webRTC(self, didChangeConnectionState: newState)
    }

    func peerConnection(_ pc: RTCPeerConnection, didAdd rtpReceiver: RTCRtpReceiver, streams: [RTCMediaStream]) {
        if let track = rtpReceiver.track as? RTCVideoTrack {
            remoteVideoTrack = track
            delegate?.webRTC(self, didAddRemoteVideoTrack: track)
        }
    }

    // Unused but required by the protocol.
    func peerConnection(_ pc: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    func peerConnection(_ pc: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    func peerConnectionShouldNegotiate(_ pc: RTCPeerConnection) {}
    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCSignalingState) {}
    func peerConnection(_ pc: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    func peerConnection(_ pc: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    func peerConnection(_ pc: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
}
