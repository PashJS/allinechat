// Alline Chat — Windows: native LiveKit SFU client for GROUP calls.
//
// Wraps livekit-ffi (LiveKit's Rust core exposed over a C ABI / protobuf) so the
// native app can join a LiveKit room, publish mic + camera + screen share, and
// receive remote participants' audio/video — with no browser or WebView. Mirrors
// the shape of the 1:1 rtc:: wrapper: a small, signaling-agnostic surface the UI
// drives, plus events marshalled back to the UI thread.
//
// The FFI runs its own worker threads; the event callback may fire off the UI
// thread, so the app marshals via PostMessage inside it.
#pragma once

#include <string>
#include <vector>
#include <cstdint>
#include <functional>

namespace lk {

// One room/track lifecycle event, delivered to the app's callback.
//   kind: "connected" | "disconnected" | "reconnecting" | "failed"
//         | "participant_added" | "participant_removed"
//         | "track_added" | "track_removed"   (identity + trackSid set; video flag)
struct Event {
  std::string kind;
  std::string identity;    // participant identity (username)
  std::string trackSid;    // track SID (for track_* events)
  bool video = false;      // the track is video (vs audio) for track_* events
  bool screen = false;     // the video track is a screen share
};
using EventCb = std::function<void(const Event&)>;

// True if livekit_ffi.dll loaded and its API resolved.
bool available();

// Register the room-event callback (fires on an FFI thread — marshal to the UI).
void setEventCb(EventCb cb);

// Media preferences from Settings → Calls & Video. Apply BEFORE connect() /
// setCameraEnabled() so the next publish picks them up.
//   audio: microphone DSP (echo cancel / noise suppress / auto gain).
//   video: cap capture height (e.g. 720 HD, 360 low-data) + encoder bitrate
//          ceiling in kbps (0 = let the SFU decide); camera device index.
void setAudioProcessing(bool aec, bool ns, bool agc);
void setVideoQuality(int maxHeight, int maxBitrateKbps);
void setCameraDeviceIndex(int index);

// Connect to `url` (wss://…) with `token`, then publish the mic (and camera if
// camOn). Returns false if the FFI/engine could not start. Async connect result
// arrives as a "connected"/"failed" Event.
bool connect(const std::string& url, const std::string& token, bool micOn, bool camOn);

// Leave the room and release all tracks/engine resources (keeps the DLL loaded).
void leave();

// Local publish toggles (no reconnect).
void setMicEnabled(bool on);
void setCameraEnabled(bool on);
// Toggle screen-share publishing (captures the primary display). Returns the new state.
bool setScreenShareEnabled(bool on);
bool isScreenSharing();

// Copy the latest BGRA frame (tightly packed, w*4 stride) for a participant's
// video track, keyed by identity + source ("camera"/"screen"). No-op returning
// false if the version is unchanged (avoids re-copying identical frames).
bool copyFrame(const std::string& identity, const std::string& source,
               std::vector<uint8_t>& out, int& w, int& h, uint64_t& version, uint64_t haveVersion);

// Monotonic counter bumped whenever ANY new video frame lands (remote or local).
// Lets the renderer skip repaints entirely when no pixel changed.
uint64_t framesTick();

}  // namespace lk
