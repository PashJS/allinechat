// Alline Chat — Windows: 1:1 WebRTC media via the mrwebrtc.dll native engine
// (Microsoft.MixedReality.WebRTC). A thin, signaling-agnostic wrapper: the app
// feeds it remote SDP/ICE (received over the Socket.IO channel) and supplies
// callbacks to send our own SDP/ICE back. Audio capture (default mic) and
// playback (default speaker) are handled inside the engine's audio device
// module, so a voice call works without any WASAPI code here.
//
// One active call at a time (matches the 1:1 call FSM). Engine callbacks fire on
// internal threads — the send/state callbacks below may run off the UI thread,
// so marshal any UI work (PostMessage) inside them.
#pragma once

#include <string>
#include <functional>
#include <vector>
#include <cstdint>

namespace rtc {

// Send our local SDP ("offer"/"answer") to the peer via the app's socket.
using SendSdp = std::function<void(const std::string& type, const std::string& sdp)>;
// Send one of our local ICE candidates to the peer.
using SendIce = std::function<void(const std::string& candidate, const std::string& sdpMid, int sdpMLineIndex)>;
// Connection lifecycle: "connected" | "failed" | "closed".
using OnState = std::function<void(const std::string& state)>;

// True if mrwebrtc.dll is present and its API resolved.
bool available();

// Open the peer connection and local media (mic, and the camera if `video`).
// This starts capture immediately — call it when the call begins (outgoing) or
// on accept — so the camera activates and self-view flows while ringing. It does
// NOT create an SDP offer; call negotiate() once both sides are ready. Returns
// false if the engine or a device could not be initialized.
bool start(bool video, const std::string& iceServers,
           SendSdp sendSdp, SendIce sendIce, OnState onState);

// Kick off SDP negotiation. weOffer = this side creates the offer (glare rule:
// the lexicographically-smaller username offers, matching the web client). Call
// it when the call is answered (both peer connections exist).
void negotiate(bool weOffer);

// Enable/disable the local camera track (no renegotiation).
void setCameraEnabled(bool on);

// Copy the latest local/remote video frame as tightly-packed BGRA (w*4 stride).
// haveVersion is the version the caller last consumed; if unchanged, this is a
// no-op returning false (avoids re-copying identical frames). On a new frame it
// fills `out`/`w`/`h`, sets `version`, and returns true.
bool copyLocalFrame(std::vector<uint8_t>& out, int& w, int& h, uint64_t& version, uint64_t haveVersion);
bool copyRemoteFrame(std::vector<uint8_t>& out, int& w, int& h, uint64_t& version, uint64_t haveVersion);

// Feed a remote description / ICE candidate received from the peer.
void onRemoteSdp(const std::string& type, const std::string& sdp);
void onRemoteIce(const std::string& candidate, const std::string& sdpMid, int sdpMLineIndex);

// Local mic mute (enable/disable the outgoing audio track; no renegotiation).
void setMuted(bool muted);

// End the call and release engine resources (keeps the DLL loaded for reuse).
void stop();

}  // namespace rtc
