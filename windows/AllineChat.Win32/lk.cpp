// Alline Chat — Windows: native LiveKit SFU client (group calls) via livekit-ffi.
//
// livekit-ffi is LiveKit's Rust core exposed as a C dynamic library. The C ABI is
// tiny:
//   void      livekit_ffi_initialize(cb, capture_logs, sdk, sdk_version)
//   uint64_t  livekit_ffi_request(data, len, &res_ptr, &res_len)  -> owned handle
//   bool      livekit_ffi_drop_handle(handle)
// All requests/responses/events are *protobuf* (encoded/decoded here by pb.h — no
// generated code). `initialize` registers a C callback that receives serialized
// FfiEvent protobufs on the FFI's worker threads.
//
// Audio is fully automatic: creating a PlatformAudio handle switches the WebRTC
// AudioDeviceModule from the FFI's default dummy device to the real OS devices —
// the mic is captured for the published track and all subscribed remote audio is
// mixed and played to the speakers with zero manual frame plumbing. So a voice
// call is: initialize -> platform audio -> connect -> publish a mic track.
//
// Video (camera + screen share) is Stage 2/3: those need frame capture pumped
// into a VideoSource and remote frames pulled from a VideoStream; stubbed below
// and wired up next. No browser, no WebView — all native.
#include "lk.h"
#include "pb.h"

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <mutex>
#include <map>
#include <cstring>
#include <atomic>
#include <thread>
#include <vector>
#include <mfapi.h>
#include <mfidl.h>
#include <mfreadwrite.h>
#include <mferror.h>
#include <d3d11.h>
#include <dxgi1_2.h>
#pragma comment(lib, "mfplat.lib")
#pragma comment(lib, "mf.lib")
#pragma comment(lib, "mfreadwrite.lib")
#pragma comment(lib, "mfuuid.lib")
#pragma comment(lib, "ole32.lib")
#pragma comment(lib, "d3d11.lib")
#pragma comment(lib, "dxgi.lib")

namespace lk {
namespace {

// ---- FfiRequest oneof field numbers (request side) ----
enum ReqField {
  REQ_CONNECT               = 3,
  REQ_DISCONNECT            = 4,
  REQ_PUBLISH_TRACK         = 5,
  REQ_UNPUBLISH_TRACK       = 6,
  REQ_CREATE_VIDEO_TRACK    = 15,
  REQ_CREATE_AUDIO_TRACK    = 16,
  REQ_LOCAL_TRACK_MUTE      = 17,
  REQ_NEW_VIDEO_STREAM      = 20,
  REQ_NEW_VIDEO_SOURCE      = 21,
  REQ_CAPTURE_VIDEO_FRAME   = 22,
  REQ_NEW_AUDIO_SOURCE      = 26,
  REQ_NEW_PLATFORM_AUDIO    = 77,
  REQ_READY_FOR_ROOM_EVENT  = 83,
};
// ---- FfiResponse oneof field numbers (response side; NOT always == request) ----
enum RespField {
  RESP_CONNECT              = 3,
  RESP_CREATE_VIDEO_TRACK   = 15,
  RESP_CREATE_AUDIO_TRACK   = 16,
  RESP_NEW_VIDEO_STREAM     = 20,
  RESP_NEW_VIDEO_SOURCE     = 21,
  RESP_NEW_AUDIO_SOURCE     = 26,
  RESP_NEW_PLATFORM_AUDIO   = 76,
};
// ---- FfiEvent oneof field numbers ----
enum EvField {
  EV_ROOM_EVENT         = 1,
  EV_VIDEO_STREAM_EVENT = 3,
  EV_CONNECT            = 5,
  EV_PUBLISH_TRACK      = 9,
  EV_PANIC              = 20,
};
// ---- RoomEvent oneof field numbers ----
enum RoomEv {
  RE_PARTICIPANT_CONNECTED    = 2,
  RE_PARTICIPANT_DISCONNECTED = 3,
  RE_TRACK_PUBLISHED          = 7,
  RE_TRACK_SUBSCRIBED         = 9,
  RE_TRACK_UNSUBSCRIBED       = 10,
  RE_TRACK_MUTED              = 12,
  RE_TRACK_UNMUTED            = 13,
  RE_ACTIVE_SPEAKERS          = 14,
  RE_CONN_STATE_CHANGED       = 21,
  RE_DISCONNECTED             = 22,
  RE_RECONNECTING             = 23,
  RE_RECONNECTED              = 24,
};
// ---- Enum values we reference ----
enum { AUDIO_SOURCE_PLATFORM = 1 };
enum { TRACK_SOURCE_CAMERA = 1, TRACK_SOURCE_MICROPHONE = 2, TRACK_SOURCE_SCREENSHARE = 3 };
enum { TRACK_KIND_VIDEO = 2 };
enum { CONN_DISCONNECTED = 0, CONN_RECONNECTING = 2 };
enum { VIDEO_STREAM_NATIVE = 0 };   // VideoStreamType
enum { VIDEO_SOURCE_NATIVE = 0 };   // VideoSourceType
enum { VIDEO_BUFFER_BGRA = 3 };     // VideoBufferType (packed 32bpp, what GDI+ wants)

// ---- FFI C ABI ----
using FfiCallbackFn = void (*)(const uint8_t*, size_t);
using ffi_initialize_t = void (*)(FfiCallbackFn, bool, const char*, const char*);
using ffi_request_t    = uint64_t (*)(const uint8_t*, size_t, const uint8_t**, size_t*);
using ffi_drop_t       = bool (*)(uint64_t);

struct FfiApi {
  ffi_initialize_t initialize = nullptr;
  ffi_request_t    request     = nullptr;
  ffi_drop_t       drop        = nullptr;
};

// g_initMx guards DLL load / resolve / initialize. g_mx guards runtime state.
// Rule: NEVER hold g_mx while calling into the FFI or the app callback.
std::mutex g_initMx;
HMODULE    g_dll = nullptr;
FfiApi     g_fn;
bool       g_resolved = false;
bool       g_inited   = false;

std::mutex g_mx;
EventCb    g_cb;
uint64_t   g_room       = 0;   // OwnedRoom handle
uint64_t   g_lp         = 0;   // local participant handle
uint64_t   g_pa         = 0;   // PlatformAudio handle (real ADM)
uint64_t   g_micSource  = 0;   // OwnedAudioSource handle
uint64_t   g_micTrack   = 0;   // OwnedTrack handle (mic)
bool       g_micOn      = true;
bool       g_camOn      = false;
bool       g_connected  = false;
std::string g_identity;        // local participant identity (self-view frame key)

// Bumped on every stored video frame (any participant/source) — cheap "did
// anything change" probe for the renderer.
std::atomic<uint64_t> g_frameCount{ 0 };

// Latest decoded BGRA frame for a remote video, keyed by "identity|source".
struct FrameBuf { std::vector<uint8_t> bgra; int w = 0, h = 0; uint64_t version = 0; };
std::map<std::string, FrameBuf> g_frames;        // "identity|source" -> newest frame
std::map<uint64_t, std::string> g_streamOwner;   // VideoStream handle -> "identity|source"

// Media prefs from Settings → Calls & Video (defaults = today's behaviour).
std::atomic<bool> g_prefAec{ true }, g_prefNs{ true }, g_prefAgc{ true };
std::atomic<int>  g_prefMaxH{ 720 };     // camera capture height cap
std::atomic<int>  g_prefKbps{ 0 };       // publish bitrate ceiling (0 = auto)
std::atomic<int>  g_prefCamIdx{ 0 };     // which webcam

// Local camera capture (Media Foundation) → published VideoSource.
uint64_t          g_camSource = 0;   // OwnedVideoSource handle
uint64_t          g_camTrack  = 0;   // OwnedTrack handle (camera)
std::atomic<bool> g_camRun{ false }; // capture loop keep-running flag
std::thread       g_camThread;       // MF ReadSample pump

// Local screen capture (DXGI Desktop Duplication) → published screencast source.
uint64_t          g_scrSource = 0;
uint64_t          g_scrTrack  = 0;
std::atomic<bool> g_scrRun{ false };
std::thread       g_scrThread;

// Remote track sid → TrackSource (from TrackPublished / initial publications),
// so a subscribed video track can be told apart: camera vs screen share.
std::map<std::string, int> g_sidSource;
// Our own publication sids (from PublishTrackCallback) — needed to unpublish.
std::string g_camPubSid, g_scrPubSid;

void startCamera();
void stopCamera();
void stopScreen();

// --------------------------------------------------------------------------
// Low-level request helper: wrap `body` as FfiRequest{reqField: body}, call the
// FFI, copy out the FfiResponse bytes, drop the response handle. Never touches
// g_mx (safe to call while holding nothing).
std::string sendReq(uint32_t reqField, const pb::Writer& body) {
  if (!g_fn.request) return {};
  pb::Writer req;
  req.message(reqField, body);
  const uint8_t* resPtr = nullptr;
  size_t resLen = 0;
  uint64_t h = g_fn.request((const uint8_t*)req.b.data(), req.b.size(), &resPtr, &resLen);
  std::string out;
  if (resPtr && resLen) out.assign((const char*)resPtr, resLen);
  if (h != 0 && g_fn.drop) g_fn.drop(h);
  return out;
}

// Parse FfiOwnedHandle{ id(1) } bytes -> id.
uint64_t parseHandleId(const uint8_t* d, size_t n) {
  return pb::findVarint(d, n, 1, 0);
}
// Parse OwnedX{ handle(1): FfiOwnedHandle, ... } bytes -> handle id.
uint64_t parseOwnedHandleId(const uint8_t* d, size_t n) {
  const uint8_t* hp; size_t hn;
  if (pb::findField(d, n, 1, hp, hn)) return parseHandleId(hp, hn);
  return 0;
}
// Parse OwnedParticipant{ handle(1), info(2): ParticipantInfo{ identity(3) } } -> identity.
std::string parseParticipantIdentity(const uint8_t* d, size_t n) {
  const uint8_t* ip; size_t in;
  if (pb::findField(d, n, 2, ip, in)) return pb::findString(ip, in, 3);
  return {};
}
// Parse OwnedTrack{ info(2): TrackInfo{ sid(1), kind(3) } } -> isVideo + sid.
void parseTrackInfo(const uint8_t* d, size_t n, bool& isVideo, std::string& sid) {
  const uint8_t* ip; size_t in;
  if (!pb::findField(d, n, 2, ip, in)) return;
  sid = pb::findString(ip, in, 1);
  isVideo = (pb::findVarint(ip, in, 3, 0) == TRACK_KIND_VIDEO);
}
// Parse OwnedTrackPublication{ info(2): TrackPublicationInfo{ sid(1), source(4) } }
// and remember sid -> source (camera / microphone / screenshare).
void notePublicationSource(const uint8_t* d, size_t n) {
  const uint8_t* ip; size_t in;
  if (!pb::findField(d, n, 2, ip, in)) return;
  std::string sid = pb::findString(ip, in, 1);
  int source = (int)pb::findVarint(ip, in, 4, 0);
  if (sid.empty()) return;
  std::lock_guard<std::mutex> lk(g_mx);
  g_sidSource[sid] = source;
}

// Push one tightly-packed BGRA frame into an FFI video source. The pixel data
// only needs to stay valid across this synchronous request.
void pushVideoFrame(uint64_t srcH, const uint8_t* data, int w, int h, int64_t ts) {
  pb::Writer info;
  info.enumv(1, VIDEO_BUFFER_BGRA).varint(2, (uint64_t)w).varint(3, (uint64_t)h)
      .varint(4, (uint64_t)(uintptr_t)data).varint(6, (uint64_t)w * 4);
  pb::Writer body;
  body.varint(1, srcH).message(2, info).i64(3, ts).enumv(4, 0 /*rotation 0*/);
  sendReq(REQ_CAPTURE_VIDEO_FRAME, body);
}

// Unpublish one of our published tracks by sid (stops it remote-side too).
void unpublishSid(const std::string& sid) {
  if (sid.empty()) return;
  uint64_t lp; { std::lock_guard<std::mutex> lk(g_mx); lp = g_lp; }
  if (!lp) return;
  pb::Writer body;
  body.varint(1, lp).string(2, sid).boolean(3, true);   // stop_on_unpublish
  sendReq(REQ_UNPUBLISH_TRACK, body);
}

// Fire an event to the app (copies the callback out from under the lock first).
void emit(const Event& e) {
  EventCb cb;
  { std::lock_guard<std::mutex> lk(g_mx); cb = g_cb; }
  if (cb) cb(e);
}
void emitKind(const char* kind) { Event e; e.kind = kind; emit(e); }
void emitId(const char* kind, const std::string& id) { Event e; e.kind = kind; e.identity = id; emit(e); }

// --------------------------------------------------------------------------
// Publish the local microphone. Creates a PLATFORM audio source (pulls from the
// real ADM mic), wraps it in a track, and publishes it as SOURCE_MICROPHONE.
void publishMic() {
  uint64_t pa, lp;
  { std::lock_guard<std::mutex> lk(g_mx); pa = g_pa; lp = g_lp; }
  if (!pa || !lp) return;

  // new_audio_source { type=PLATFORM, options={aec,ns,agc}, platform_audio_handle=pa }
  uint64_t srcH = 0;
  {
    pb::Writer aopts;
    aopts.boolean(1, g_prefAec.load()).boolean(2, g_prefNs.load()).boolean(3, g_prefAgc.load());
    pb::Writer body;
    body.enumv(1, AUDIO_SOURCE_PLATFORM).message(2, aopts).varint(6, pa);
    std::string resp = sendReq(REQ_NEW_AUDIO_SOURCE, body);
    const uint8_t* rp; size_t rn;
    if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_NEW_AUDIO_SOURCE, rp, rn)) {
      const uint8_t* op; size_t on;
      if (pb::findField(rp, rn, 1, op, on)) srcH = parseOwnedHandleId(op, on);  // source(1)
    }
  }
  if (!srcH) return;

  // create_audio_track { name, source_handle }
  uint64_t trkH = 0;
  {
    pb::Writer body;
    body.string(1, "microphone").varint(2, srcH);
    std::string resp = sendReq(REQ_CREATE_AUDIO_TRACK, body);
    const uint8_t* rp; size_t rn;
    if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_CREATE_AUDIO_TRACK, rp, rn)) {
      const uint8_t* op; size_t on;
      if (pb::findField(rp, rn, 1, op, on)) trkH = parseOwnedHandleId(op, on);  // track(1)
    }
  }
  if (!trkH) return;

  { std::lock_guard<std::mutex> lk(g_mx); g_micSource = srcH; g_micTrack = trkH; }

  // publish_track { local_participant_handle, track_handle, options{ source=MIC } }
  {
    pb::Writer opts;
    opts.enumv(7, TRACK_SOURCE_MICROPHONE);
    pb::Writer body;
    body.varint(1, lp).varint(2, trkH).message(3, opts);
    sendReq(REQ_PUBLISH_TRACK, body);  // async; PublishTrackCallback confirms
  }

  // Honour the initial mute state.
  bool micOn; { std::lock_guard<std::mutex> lk(g_mx); micOn = g_micOn; }
  if (!micOn) setMicEnabled(false);
}

// Open a native VideoStream on a subscribed remote video track, asking the FFI
// to deliver frames already converted to packed BGRA (normalize_stride => the
// stride equals width*4, so we can memcpy rows straight into a GDI+ bitmap).
void openVideoStream(uint64_t trackH, const std::string& identity, const std::string& source) {
  if (!trackH) return;
  pb::Writer body;
  body.varint(1, trackH)
      .enumv(2, VIDEO_STREAM_NATIVE)      // type
      .enumv(3, VIDEO_BUFFER_BGRA)        // format
      .boolean(4, true);                  // normalize_stride
  std::string resp = sendReq(REQ_NEW_VIDEO_STREAM, body);
  uint64_t streamH = 0;
  const uint8_t* rp; size_t rn;
  if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_NEW_VIDEO_STREAM, rp, rn)) {
    const uint8_t* op; size_t on;
    if (pb::findField(rp, rn, 1, op, on)) streamH = parseOwnedHandleId(op, on);  // stream(1)
  }
  if (!streamH) return;
  std::lock_guard<std::mutex> lk(g_mx);
  g_streamOwner[streamH] = identity + "|" + source;
}

// --------------------------------------------------------------------------
// FfiEvent handlers (run on FFI worker threads).

// A decoded video frame arrived — copy its BGRA pixels into the owner's slot.
void onVideoStreamEvent(const uint8_t* d, size_t n) {
  // VideoStreamEvent { stream_handle(1), oneof { frame_received(2), eos(3) } }
  uint64_t streamH = 0;
  const uint8_t* framePtr = nullptr; size_t frameLen = 0;
  {
    pb::Reader r(d, n); uint32_t f, w;
    while (r.next(f, w)) {
      if (f == 1 && w == 0) streamH = r.getVarint();
      else if (f == 2 && w == 2) r.getBytes(framePtr, frameLen);
      else r.skip(w);
    }
  }
  if (!streamH || !framePtr) return;

  std::string owner;
  { std::lock_guard<std::mutex> lk(g_mx);
    auto it = g_streamOwner.find(streamH);
    if (it != g_streamOwner.end()) owner = it->second; }
  if (owner.empty()) return;

  // VideoFrameReceived { buffer(1): OwnedVideoBuffer { handle(1), info(2): VideoBufferInfo } }
  const uint8_t* bufPtr; size_t bufLen;
  if (!pb::findField(framePtr, frameLen, 1, bufPtr, bufLen)) return;
  uint64_t bufHandle = parseOwnedHandleId(bufPtr, bufLen);
  const uint8_t* infoPtr; size_t infoLen;
  if (pb::findField(bufPtr, bufLen, 2, infoPtr, infoLen)) {
    // VideoBufferInfo { type(1), width(2), height(3), data_ptr(4), stride(6) }
    int w = (int)pb::findVarint(infoPtr, infoLen, 2, 0);
    int h = (int)pb::findVarint(infoPtr, infoLen, 3, 0);
    uint64_t dataPtr = pb::findVarint(infoPtr, infoLen, 4, 0);
    int stride = (int)pb::findVarint(infoPtr, infoLen, 6, (uint64_t)w * 4);
    if (w > 0 && h > 0 && dataPtr) {
      const uint8_t* srcpx = (const uint8_t*)(uintptr_t)dataPtr;
      std::lock_guard<std::mutex> lk(g_mx);
      FrameBuf& fb = g_frames[owner];
      fb.bgra.resize((size_t)w * h * 4);
      for (int y = 0; y < h; ++y)
        memcpy(fb.bgra.data() + (size_t)y * w * 4, srcpx + (size_t)y * stride, (size_t)w * 4);
      fb.w = w; fb.h = h; fb.version++;
      g_frameCount.fetch_add(1, std::memory_order_relaxed);
    }
  }
  // Release the FFI-owned frame buffer now that we've copied it out.
  if (bufHandle && g_fn.drop) g_fn.drop(bufHandle);
}

void onConnectCallback(const uint8_t* d, size_t n) {
  // ConnectCallback { async_id(1), oneof { error(2), result(3): Result } }
  const uint8_t* resultPtr = nullptr; size_t resultLen = 0;
  std::string err;
  {
    pb::Reader r(d, n); uint32_t f, w;
    while (r.next(f, w)) {
      if (f == 2 && w == 2) err = r.getString();
      else if (f == 3 && w == 2) r.getBytes(resultPtr, resultLen);
      else r.skip(w);
    }
  }
  if (!err.empty() || !resultPtr) { emitKind("failed"); return; }

  // Result { room(1): OwnedRoom, local_participant(2): OwnedParticipant,
  //          participants(3): repeated ParticipantWithTracks }
  uint64_t roomH = 0, lpH = 0;
  std::string lpIdentity;
  std::vector<std::string> initial;
  {
    pb::Reader r(resultPtr, resultLen); uint32_t f, w;
    while (r.next(f, w)) {
      if (w != 2) { r.skip(w); continue; }
      const uint8_t* xp; size_t xn; r.getBytes(xp, xn);
      if (f == 1) roomH = parseOwnedHandleId(xp, xn);
      else if (f == 2) { lpH = parseOwnedHandleId(xp, xn); lpIdentity = parseParticipantIdentity(xp, xn); }
      else if (f == 3) {
        // ParticipantWithTracks { participant(1): OwnedParticipant, publications(2) }
        const uint8_t* pp; size_t pn;
        if (pb::findField(xp, xn, 1, pp, pn)) initial.push_back(parseParticipantIdentity(pp, pn));
        // Note every existing publication's sid -> source (screen-share detection).
        pb::Reader pr(xp, xn); uint32_t pf, pw;
        while (pr.next(pf, pw)) {
          if (pf == 2 && pw == 2) { const uint8_t* qp; size_t qn; pr.getBytes(qp, qn); notePublicationSource(qp, qn); }
          else pr.skip(pw);
        }
      }
    }
  }

  { std::lock_guard<std::mutex> lk(g_mx); g_room = roomH; g_lp = lpH; g_identity = lpIdentity; g_connected = true; }

  // Tell the FFI we're ready to receive buffered room events.
  if (roomH) { pb::Writer b; b.varint(1, roomH); sendReq(REQ_READY_FOR_ROOM_EVENT, b); }

  emitKind("connected");
  for (auto& id : initial) if (!id.empty()) emitId("participant_added", id);

  publishMic();
  bool camOn; { std::lock_guard<std::mutex> lk(g_mx); camOn = g_camOn; }
  if (camOn) startCamera();
}

void onRoomEvent(const uint8_t* d, size_t n) {
  pb::Reader r(d, n); uint32_t f, w;
  while (r.next(f, w)) {
    if (f == 1 && w == 0) { r.getVarint(); continue; }  // room_handle
    if (w != 2) { r.skip(w); continue; }
    const uint8_t* sp; size_t sn; r.getBytes(sp, sn);
    switch (f) {
      case RE_PARTICIPANT_CONNECTED: {
        const uint8_t* ip; size_t in;
        if (pb::findField(sp, sn, 1, ip, in))
          emitId("participant_added", parseParticipantIdentity(ip, in));
        break;
      }
      case RE_PARTICIPANT_DISCONNECTED:
        emitId("participant_removed", pb::findString(sp, sn, 1));
        break;
      case RE_TRACK_PUBLISHED: {
        // TrackPublished { participant_identity(1), publication(2) } — remember source.
        const uint8_t* qp; size_t qn;
        if (pb::findField(sp, sn, 2, qp, qn)) notePublicationSource(qp, qn);
        break;
      }
      case RE_TRACK_SUBSCRIBED: {
        Event e; e.kind = "track_added";
        e.identity = pb::findString(sp, sn, 1);
        const uint8_t* tp; size_t tn;
        uint64_t trackH = 0;
        if (pb::findField(sp, sn, 2, tp, tn)) {
          trackH = parseOwnedHandleId(tp, tn);
          parseTrackInfo(tp, tn, e.video, e.trackSid);
        }
        // Camera vs screen share: resolved from the publication's TrackSource.
        {
          std::lock_guard<std::mutex> lk(g_mx);
          auto it = g_sidSource.find(e.trackSid);
          e.screen = (it != g_sidSource.end() && it->second == TRACK_SOURCE_SCREENSHARE);
        }
        // Audio auto-plays via the ADM; video gets a BGRA VideoStream we render.
        if (e.video && trackH) openVideoStream(trackH, e.identity, e.screen ? "screen" : "camera");
        emit(e);
        break;
      }
      case RE_TRACK_UNSUBSCRIBED: {
        Event e; e.kind = "track_removed";
        e.identity = pb::findString(sp, sn, 1);
        e.trackSid = pb::findString(sp, sn, 2);
        // Resolve what kind of track went away from the sid -> source map.
        {
          std::lock_guard<std::mutex> lk(g_mx);
          auto it = g_sidSource.find(e.trackSid);
          if (it != g_sidSource.end()) {
            e.screen = (it->second == TRACK_SOURCE_SCREENSHARE);
            e.video  = (it->second == TRACK_SOURCE_CAMERA || e.screen);
            g_sidSource.erase(it);
          }
        }
        // Tear down the video stream + frame slot this removal refers to (both
        // sources if we couldn't resolve the sid).
        std::string gone = e.video ? (e.identity + (e.screen ? "|screen" : "|camera")) : std::string();
        std::vector<uint64_t> drop;
        {
          std::lock_guard<std::mutex> lk(g_mx);
          for (auto it = g_streamOwner.begin(); it != g_streamOwner.end();) {
            bool match = gone.empty() ? (it->second.rfind(e.identity + "|", 0) == 0) : (it->second == gone);
            if (match) { drop.push_back(it->first); it = g_streamOwner.erase(it); }
            else ++it;
          }
          if (gone.empty()) { g_frames.erase(e.identity + "|camera"); g_frames.erase(e.identity + "|screen"); }
          else g_frames.erase(gone);
        }
        if (g_fn.drop) for (uint64_t s : drop) g_fn.drop(s);
        emit(e);
        break;
      }
      case RE_CONN_STATE_CHANGED: {
        int state = (int)pb::findVarint(sp, sn, 1, 1);
        if (state == CONN_DISCONNECTED) emitKind("disconnected");
        else if (state == CONN_RECONNECTING) emitKind("reconnecting");
        break;
      }
      case RE_DISCONNECTED:  emitKind("disconnected"); break;
      case RE_RECONNECTING:  emitKind("reconnecting"); break;
      case RE_RECONNECTED:   emitKind("connected");    break;
      default: break;
    }
  }
}

// The FFI event callback — receives a serialized FfiEvent. Must be threadsafe and
// non-blocking; handlers only encode/emit (the app marshals to its UI thread).
void ffiCallback(const uint8_t* data, size_t len) {
  pb::Reader r(data, len); uint32_t f, w;
  while (r.next(f, w)) {
    if (w != 2) { r.skip(w); continue; }
    const uint8_t* sp; size_t sn; r.getBytes(sp, sn);
    switch (f) {
      case EV_ROOM_EVENT:         onRoomEvent(sp, sn); break;
      case EV_VIDEO_STREAM_EVENT: onVideoStreamEvent(sp, sn); break;
      case EV_CONNECT:            onConnectCallback(sp, sn); break;
      case EV_PUBLISH_TRACK: {
        // PublishTrackCallback { async_id(1), oneof{ error(2), publication(3) } } —
        // remember OUR publication sids so we can unpublish camera/screen later.
        const uint8_t* qp; size_t qn;
        if (pb::findField(sp, sn, 3, qp, qn)) {
          const uint8_t* ip; size_t in;
          if (pb::findField(qp, qn, 2, ip, in)) {
            std::string sid = pb::findString(ip, in, 1);
            int source = (int)pb::findVarint(ip, in, 4, 0);
            std::lock_guard<std::mutex> lk(g_mx);
            if (source == TRACK_SOURCE_CAMERA)           g_camPubSid = sid;
            else if (source == TRACK_SOURCE_SCREENSHARE) g_scrPubSid = sid;
          }
        }
        break;
      }
      case EV_PANIC:              emitKind("failed"); break;
      default: break;
    }
  }
}

// --------------------------------------------------------------------------
// Load the DLL and resolve the C ABI (no FFI server start yet).
bool resolveDll() {
  std::lock_guard<std::mutex> lk(g_initMx);
  if (g_resolved) return true;
  if (!g_dll) g_dll = ::LoadLibraryW(L"livekit_ffi.dll");
  if (!g_dll) return false;
  g_fn.initialize = (ffi_initialize_t)::GetProcAddress(g_dll, "livekit_ffi_initialize");
  g_fn.request    = (ffi_request_t)   ::GetProcAddress(g_dll, "livekit_ffi_request");
  g_fn.drop       = (ffi_drop_t)      ::GetProcAddress(g_dll, "livekit_ffi_drop_handle");
  g_resolved = g_fn.initialize && g_fn.request && g_fn.drop;
  return g_resolved;
}

// Start the FFI server (registers our event callback). Idempotent.
bool ensureInit() {
  if (!resolveDll()) return false;
  std::lock_guard<std::mutex> lk(g_initMx);
  if (g_inited) return true;
  g_fn.initialize(&ffiCallback, /*capture_logs=*/false, "alline-windows", "1.0.0");
  g_inited = true;
  return true;
}

// Create the PlatformAudio handle (switches WebRTC to the real OS audio devices:
// mic capture for publishing + auto speaker playout for remote audio).
void ensurePlatformAudio() {
  { std::lock_guard<std::mutex> lk(g_mx); if (g_pa) return; }
  pb::Writer empty;
  std::string resp = sendReq(REQ_NEW_PLATFORM_AUDIO, empty);
  uint64_t pa = 0;
  const uint8_t* rp; size_t rn;
  if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_NEW_PLATFORM_AUDIO, rp, rn)) {
    const uint8_t* op; size_t on;
    if (pb::findField(rp, rn, 1, op, on)) pa = parseOwnedHandleId(op, on);  // platform_audio(1)
  }
  { std::lock_guard<std::mutex> lk(g_mx); g_pa = pa; }
}

// Pump camera frames from the MF source reader into the FFI video source, and
// mirror each frame into the local self-view slot ("<me>|camera").
void captureLoop(IMFSourceReader* reader, uint64_t srcH, std::string ident,
                 UINT32 W, UINT32 H, LONG defStride) {
  const int rowBytes = (int)W * 4;
  std::vector<uint8_t> top((size_t)rowBytes * H);   // tightly-packed top-down BGRA
  int64_t ts = 0;
  while (g_camRun.load()) {
    DWORD flags = 0, streamIdx = 0; LONGLONG llTs = 0; IMFSample* sample = nullptr;
    HRESULT hr = reader->ReadSample((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, 0,
                                    &streamIdx, &flags, &llTs, &sample);
    if (FAILED(hr)) break;
    if (flags & MF_SOURCE_READERF_ENDOFSTREAM) { if (sample) sample->Release(); break; }
    if (!sample) continue;   // no frame ready this poll
    IMFMediaBuffer* buf = nullptr;
    if (SUCCEEDED(sample->ConvertToContiguousBuffer(&buf)) && buf) {
      BYTE* data = nullptr; DWORD maxLen = 0, curLen = 0;
      if (SUCCEEDED(buf->Lock(&data, &maxLen, &curLen))) {
        LONG s = defStride ? defStride : rowBytes;
        // Normalise to top-down (RGB32 from a webcam is often bottom-up).
        if (s > 0) {
          for (UINT32 y = 0; y < H; ++y)
            memcpy(top.data() + (size_t)y * rowBytes, data + (size_t)y * s, rowBytes);
        } else {
          LONG as = -s; const BYTE* first = data + (size_t)as * (H - 1);
          for (UINT32 y = 0; y < H; ++y)
            memcpy(top.data() + (size_t)y * rowBytes, first - (size_t)y * as, rowBytes);
        }
        // Real capture timestamp (100ns → µs) keeps the encoder pacing honest.
        int64_t sampleUs = llTs > 0 ? (int64_t)(llTs / 10) : ts;
        if (sampleUs <= ts) sampleUs = ts + 1000;   // must be monotonic
        ts = sampleUs;
        // Push to the FFI — buffer stays valid across this synchronous call.
        pushVideoFrame(srcH, top.data(), (int)W, (int)H, ts);
        // Mirror into the self-view slot for the local grid tile.
        { std::lock_guard<std::mutex> lk(g_mx);
          FrameBuf& fb = g_frames[ident + "|camera"];
          fb.bgra = top; fb.w = (int)W; fb.h = (int)H; fb.version++; }
        g_frameCount.fetch_add(1, std::memory_order_relaxed);
        buf->Unlock();
      }
      buf->Release();
    }
    sample->Release();
  }
}

// Open the default webcam via Media Foundation (RGB32 output), create + publish
// a camera VideoSource, and spawn the capture pump.
void startCamera() {
  if (g_camRun.load()) return;
  uint64_t lp; std::string ident;
  { std::lock_guard<std::mutex> lk(g_mx); lp = g_lp; ident = g_identity; }
  if (!lp) return;

  MFStartup(MF_VERSION, MFSTARTUP_LITE);

  IMFAttributes* devAttr = nullptr;
  MFCreateAttributes(&devAttr, 1);
  devAttr->SetGUID(MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE,
                   MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_GUID);
  IMFActivate** devs = nullptr; UINT32 count = 0;
  MFEnumDeviceSources(devAttr, &devs, &count);
  devAttr->Release();
  if (!count) { if (devs) CoTaskMemFree(devs); MFShutdown(); return; }
  IMFMediaSource* src = nullptr;
  UINT32 pick = (UINT32)g_prefCamIdx.load(); if (pick >= count) pick = 0;  // "Default camera"
  devs[pick]->ActivateObject(IID_PPV_ARGS(&src));
  for (UINT32 i = 0; i < count; ++i) devs[i]->Release();
  CoTaskMemFree(devs);
  if (!src) { MFShutdown(); return; }

  IMFAttributes* rdAttr = nullptr;
  MFCreateAttributes(&rdAttr, 1);
  rdAttr->SetUINT32(MF_SOURCE_READER_ENABLE_ADVANCED_VIDEO_PROCESSING, TRUE);
  IMFSourceReader* reader = nullptr;
  MFCreateSourceReaderFromMediaSource(src, rdAttr, &reader);
  rdAttr->Release(); src->Release();
  if (!reader) { MFShutdown(); return; }

  // Pick the camera's best native mode: highest frame rate first (60 fps when
  // the hardware offers it), then the largest resolution up to ~720p (bigger
  // costs CPU in conversion + protobuf push and adds latency, not quality on a
  // call). The advanced-video-processing reader converts that mode to RGB32.
  UINT32 bestW = 0, bestH = 0, bestFn = 0, bestFd = 1;
  double bestScore = -1.0;
  for (DWORD i = 0;; ++i) {
    IMFMediaType* nt = nullptr;
    if (FAILED(reader->GetNativeMediaType((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, i, &nt))) break;
    UINT32 nw = 0, nh = 0, fn = 0, fd = 1;
    MFGetAttributeSize(nt, MF_MT_FRAME_SIZE, &nw, &nh);
    MFGetAttributeRatio(nt, MF_MT_FRAME_RATE, &fn, &fd);
    nt->Release();
    if (!nw || !nh || !fn || !fd) continue;
    double fps = (double)fn / fd;
    double cappedFps = fps > 60.0 ? 60.0 : fps;          // no credit past 60
    int capH = g_prefMaxH.load(); if (capH < 120) capH = 720;   // HD vs low-data cap
    double area = (double)nw * nh, capArea = (double)(capH * 16 / 9) * capH;
    double areaScore = area <= capArea ? area / capArea : capArea / area;   // penalize over cap
    double score = cappedFps * 1000.0 + areaScore * 100.0;
    if (score > bestScore) { bestScore = score; bestW = nw; bestH = nh; bestFn = fn; bestFd = fd; }
  }
  IMFMediaType* want = nullptr;
  MFCreateMediaType(&want);
  want->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video);
  want->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_RGB32);
  if (bestW) {
    MFSetAttributeSize(want, MF_MT_FRAME_SIZE, bestW, bestH);
    MFSetAttributeRatio(want, MF_MT_FRAME_RATE, bestFn, bestFd);
    want->SetUINT32(MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive);
  }
  HRESULT hr = reader->SetCurrentMediaType((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, nullptr, want);
  if (FAILED(hr) && bestW) {
    // The converter refused size/rate hints — fall back to bare RGB32.
    want->DeleteItem(MF_MT_FRAME_SIZE);
    want->DeleteItem(MF_MT_FRAME_RATE);
    hr = reader->SetCurrentMediaType((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, nullptr, want);
  }
  want->Release();
  if (FAILED(hr)) { reader->Release(); MFShutdown(); return; }

  UINT32 W = 0, H = 0; LONG defStride = 0;
  IMFMediaType* cur = nullptr;
  if (SUCCEEDED(reader->GetCurrentMediaType((DWORD)MF_SOURCE_READER_FIRST_VIDEO_STREAM, &cur)) && cur) {
    MFGetAttributeSize(cur, MF_MT_FRAME_SIZE, &W, &H);
    UINT32 st = 0;
    if (SUCCEEDED(cur->GetUINT32(MF_MT_DEFAULT_STRIDE, &st))) defStride = (LONG)(INT32)st;
    cur->Release();
  }
  if (!W || !H) { reader->Release(); MFShutdown(); return; }

  // FFI: new_video_source -> create_video_track -> publish_track(SOURCE_CAMERA)
  uint64_t srcH = 0, trkH = 0;
  {
    pb::Writer res; res.varint(1, W).varint(2, H);
    pb::Writer body; body.enumv(1, VIDEO_SOURCE_NATIVE).message(2, res).boolean(3, false);
    std::string resp = sendReq(REQ_NEW_VIDEO_SOURCE, body);
    const uint8_t* rp; size_t rn;
    if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_NEW_VIDEO_SOURCE, rp, rn)) {
      const uint8_t* op; size_t on;
      if (pb::findField(rp, rn, 1, op, on)) srcH = parseOwnedHandleId(op, on);
    }
  }
  if (!srcH) { reader->Release(); MFShutdown(); return; }
  {
    pb::Writer body; body.string(1, "camera").varint(2, srcH);
    std::string resp = sendReq(REQ_CREATE_VIDEO_TRACK, body);
    const uint8_t* rp; size_t rn;
    if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_CREATE_VIDEO_TRACK, rp, rn)) {
      const uint8_t* op; size_t on;
      if (pb::findField(rp, rn, 1, op, on)) trkH = parseOwnedHandleId(op, on);
    }
  }
  if (!trkH) { if (g_fn.drop) g_fn.drop(srcH); reader->Release(); MFShutdown(); return; }
  {
    pb::Writer opts;
    int kbps = g_prefKbps.load();
    if (kbps > 0) {   // VideoEncoding{ max_bitrate(1), max_framerate(2) }
      pb::Writer venc; venc.varint(1, (uint64_t)kbps * 1000);
      opts.message(1, venc);
    }
    opts.enumv(7, TRACK_SOURCE_CAMERA);
    pb::Writer body; body.varint(1, lp).varint(2, trkH).message(3, opts);
    sendReq(REQ_PUBLISH_TRACK, body);
  }

  { std::lock_guard<std::mutex> lk(g_mx); g_camSource = srcH; g_camTrack = trkH; }
  g_camRun.store(true);
  g_camThread = std::thread([reader, srcH, ident, W, H, defStride]() {
    captureLoop(reader, srcH, ident, W, H, defStride);
    reader->Release();
    MFShutdown();
  });
}

// Stop camera capture, unpublish the track, and clear the self-view slot.
void stopCamera() {
  g_camRun.store(false);
  if (g_camThread.joinable()) g_camThread.join();
  uint64_t trk, src; std::string ident, sid;
  { std::lock_guard<std::mutex> lk(g_mx);
    trk = g_camTrack; src = g_camSource; ident = g_identity; sid = g_camPubSid;
    g_camTrack = 0; g_camSource = 0; g_camPubSid.clear(); g_frames.erase(ident + "|camera"); }
  unpublishSid(sid);   // remote side sees the camera go away (not a frozen frame)
  if (g_fn.drop) { if (trk) g_fn.drop(trk); if (src) g_fn.drop(src); }
}

// ── Screen share: DXGI Desktop Duplication → screencast VideoSource ─────────
// Duplicate the primary output, pump changed frames (re-pushing the last frame
// on idle so the encoder stays fed), mirror into "<me>|screen" for the local
// spotlight tile.
void screenLoop(ID3D11Device* dev, ID3D11DeviceContext* ctx, IDXGIOutputDuplication* dup,
                ID3D11Texture2D* staging, uint64_t srcH, std::string ident, int W, int H) {
  std::vector<uint8_t> pix((size_t)W * (size_t)H * 4);
  bool have = false;
  int64_t ts = 0;
  while (g_scrRun.load()) {
    DXGI_OUTDUPL_FRAME_INFO fi{};
    IDXGIResource* res = nullptr;
    HRESULT hr = dup->AcquireNextFrame(100, &fi, &res);
    if (hr == DXGI_ERROR_WAIT_TIMEOUT) {
      if (have) { pushVideoFrame(srcH, pix.data(), W, H, ts); ts += 100000; }
      continue;
    }
    if (FAILED(hr)) break;   // ACCESS_LOST (mode switch/secure desktop) → stop sharing
    ID3D11Texture2D* tex = nullptr;
    res->QueryInterface(__uuidof(ID3D11Texture2D), (void**)&tex);
    res->Release();
    if (tex) {
      ctx->CopyResource(staging, tex);
      tex->Release();
      D3D11_MAPPED_SUBRESOURCE m{};
      if (SUCCEEDED(ctx->Map(staging, 0, D3D11_MAP_READ, 0, &m))) {
        for (int y = 0; y < H; ++y)   // desktop is B8G8R8A8 = exactly our BGRA
          memcpy(pix.data() + (size_t)y * W * 4, (const uint8_t*)m.pData + (size_t)y * m.RowPitch, (size_t)W * 4);
        ctx->Unmap(staging, 0);
        have = true;
        pushVideoFrame(srcH, pix.data(), W, H, ts);
        { std::lock_guard<std::mutex> lk(g_mx);
          FrameBuf& fb = g_frames[ident + "|screen"];
          fb.bgra = pix; fb.w = W; fb.h = H; fb.version++; }
        g_frameCount.fetch_add(1, std::memory_order_relaxed);
        ts += 33333;
      }
    }
    dup->ReleaseFrame();
  }
  staging->Release(); dup->Release(); ctx->Release(); dev->Release();
}

// Duplicate the primary display and publish it as a screencast track.
bool startScreen() {
  if (g_scrRun.load()) return true;
  uint64_t lp; std::string ident;
  { std::lock_guard<std::mutex> lk(g_mx); lp = g_lp; ident = g_identity; }
  if (!lp) return false;

  ID3D11Device* dev = nullptr; ID3D11DeviceContext* ctx = nullptr;
  D3D_FEATURE_LEVEL fl{};
  if (FAILED(D3D11CreateDevice(nullptr, D3D_DRIVER_TYPE_HARDWARE, nullptr, 0,
                               nullptr, 0, D3D11_SDK_VERSION, &dev, &fl, &ctx)))
    return false;
  IDXGIDevice* dxgiDev = nullptr; IDXGIAdapter* adapter = nullptr;
  IDXGIOutput* out = nullptr; IDXGIOutput1* out1 = nullptr;
  IDXGIOutputDuplication* dup = nullptr;
  bool ok = SUCCEEDED(dev->QueryInterface(__uuidof(IDXGIDevice), (void**)&dxgiDev)) &&
            SUCCEEDED(dxgiDev->GetAdapter(&adapter)) &&
            SUCCEEDED(adapter->EnumOutputs(0, &out)) &&
            SUCCEEDED(out->QueryInterface(__uuidof(IDXGIOutput1), (void**)&out1)) &&
            SUCCEEDED(out1->DuplicateOutput(dev, &dup));
  int W = 0, H = 0;
  if (ok) {
    DXGI_OUTDUPL_DESC dd{}; dup->GetDesc(&dd);
    W = (int)dd.ModeDesc.Width; H = (int)dd.ModeDesc.Height;
  }
  if (out1)    out1->Release();
  if (out)     out->Release();
  if (adapter) adapter->Release();
  if (dxgiDev) dxgiDev->Release();
  if (!ok || !W || !H) {
    if (dup) dup->Release();
    ctx->Release(); dev->Release();
    return false;
  }
  ID3D11Texture2D* staging = nullptr;
  D3D11_TEXTURE2D_DESC sd{};
  sd.Width = (UINT)W; sd.Height = (UINT)H; sd.MipLevels = 1; sd.ArraySize = 1;
  sd.Format = DXGI_FORMAT_B8G8R8A8_UNORM; sd.SampleDesc.Count = 1;
  sd.Usage = D3D11_USAGE_STAGING; sd.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
  if (FAILED(dev->CreateTexture2D(&sd, nullptr, &staging))) {
    dup->Release(); ctx->Release(); dev->Release();
    return false;
  }

  // FFI: screencast source -> track -> publish as SOURCE_SCREENSHARE.
  uint64_t srcH = 0, trkH = 0;
  {
    pb::Writer res; res.varint(1, (uint64_t)W).varint(2, (uint64_t)H);
    pb::Writer body; body.enumv(1, VIDEO_SOURCE_NATIVE).message(2, res).boolean(3, true);  // is_screencast
    std::string resp = sendReq(REQ_NEW_VIDEO_SOURCE, body);
    const uint8_t* rp; size_t rn;
    if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_NEW_VIDEO_SOURCE, rp, rn)) {
      const uint8_t* op; size_t on;
      if (pb::findField(rp, rn, 1, op, on)) srcH = parseOwnedHandleId(op, on);
    }
  }
  if (srcH) {
    pb::Writer body; body.string(1, "screen").varint(2, srcH);
    std::string resp = sendReq(REQ_CREATE_VIDEO_TRACK, body);
    const uint8_t* rp; size_t rn;
    if (pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_CREATE_VIDEO_TRACK, rp, rn)) {
      const uint8_t* op; size_t on;
      if (pb::findField(rp, rn, 1, op, on)) trkH = parseOwnedHandleId(op, on);
    }
  }
  if (!srcH || !trkH) {
    if (g_fn.drop && srcH) g_fn.drop(srcH);
    staging->Release(); dup->Release(); ctx->Release(); dev->Release();
    return false;
  }
  {
    pb::Writer opts; opts.enumv(7, TRACK_SOURCE_SCREENSHARE);
    pb::Writer body; body.varint(1, lp).varint(2, trkH).message(3, opts);
    sendReq(REQ_PUBLISH_TRACK, body);
  }

  { std::lock_guard<std::mutex> lk(g_mx); g_scrSource = srcH; g_scrTrack = trkH; }
  g_scrRun.store(true);
  g_scrThread = std::thread([dev, ctx, dup, staging, srcH, ident, W, H]() {
    screenLoop(dev, ctx, dup, staging, srcH, ident, W, H);
  });
  return true;
}

// Stop screen capture, unpublish, and clear the local spotlight slot.
void stopScreen() {
  g_scrRun.store(false);
  if (g_scrThread.joinable()) g_scrThread.join();
  uint64_t trk, src; std::string ident, sid;
  { std::lock_guard<std::mutex> lk(g_mx);
    trk = g_scrTrack; src = g_scrSource; ident = g_identity; sid = g_scrPubSid;
    g_scrTrack = 0; g_scrSource = 0; g_scrPubSid.clear(); g_frames.erase(ident + "|screen"); }
  unpublishSid(sid);
  if (g_fn.drop) { if (trk) g_fn.drop(trk); if (src) g_fn.drop(src); }
}

}  // namespace

// ==========================================================================
// Public API.

void setEventCb(EventCb cb) {
  std::lock_guard<std::mutex> lk(g_mx);
  g_cb = std::move(cb);
}

bool available() {
  return resolveDll();
}

bool connect(const std::string& url, const std::string& token, bool micOn, bool camOn) {
  if (!ensureInit()) return false;
  ensurePlatformAudio();
  { std::lock_guard<std::mutex> lk(g_mx); g_micOn = micOn; g_camOn = camOn; g_connected = false; }

  // FfiRequest{ connect: ConnectRequest{ url, token, options: RoomOptions{...} } }
  pb::Writer opts;
  opts.boolean(1, true).boolean(2, true).boolean(3, true);  // auto_subscribe/adaptive/dynacast
  pb::Writer body;
  body.string(1, url).string(2, token).message(3, opts);
  std::string resp = sendReq(REQ_CONNECT, body);

  // Success == the FFI accepted & returned a ConnectResponse (async_id). The
  // real connected/failed result arrives via ConnectCallback.
  const uint8_t* rp; size_t rn;
  return pb::findField((const uint8_t*)resp.data(), resp.size(), RESP_CONNECT, rp, rn);
}

void leave() {
  stopCamera();   // joins the capture threads before we tear down handles
  stopScreen();
  uint64_t room, trk, src, lp, pa;
  {
    std::lock_guard<std::mutex> lk(g_mx);
    room = g_room; trk = g_micTrack; src = g_micSource; lp = g_lp; pa = g_pa;
    g_room = g_lp = g_micTrack = g_micSource = g_pa = 0;
    g_connected = false;
    g_sidSource.clear(); g_camPubSid.clear(); g_scrPubSid.clear();
  }
  // Tear down all remote video streams + frame buffers.
  std::vector<uint64_t> streams;
  {
    std::lock_guard<std::mutex> lk(g_mx);
    for (auto& kv : g_streamOwner) streams.push_back(kv.first);
    g_streamOwner.clear();
    g_frames.clear();
  }
  if (room) { pb::Writer b; b.varint(1, room); sendReq(REQ_DISCONNECT, b); }
  if (g_fn.drop) {
    for (uint64_t s : streams) g_fn.drop(s);
    if (trk)  g_fn.drop(trk);
    if (src)  g_fn.drop(src);
    if (lp)   g_fn.drop(lp);
    if (room) g_fn.drop(room);
    if (pa)   g_fn.drop(pa);   // releases the ADM (mic privacy indicator off)
  }
}

void setMicEnabled(bool on) {
  uint64_t trk;
  { std::lock_guard<std::mutex> lk(g_mx); g_micOn = on; trk = g_micTrack; }
  if (!trk) return;
  pb::Writer body;
  body.varint(1, trk).boolean(2, !on);  // LocalTrackMuteRequest{ track_handle, mute=!on }
  sendReq(REQ_LOCAL_TRACK_MUTE, body);
}

// Copy the newest BGRA frame for (identity, source) if it changed since the
// caller's last version. Empty identity = the local participant (self-view).
// Returns false when there's no new frame (renderer keeps its cached bitmap).
bool copyFrame(const std::string& identity, const std::string& source,
               std::vector<uint8_t>& out, int& w, int& h, uint64_t& version, uint64_t haveVersion) {
  std::lock_guard<std::mutex> lk(g_mx);
  const std::string& id = identity.empty() ? g_identity : identity;
  auto it = g_frames.find(id + "|" + source);
  if (it == g_frames.end()) return false;
  FrameBuf& fb = it->second;
  if (fb.version == 0 || fb.version == haveVersion) return false;
  out = fb.bgra; w = fb.w; h = fb.h; version = fb.version;
  return true;
}

// Toggle the local camera: start MF capture + publish, or stop + unpublish.
void setCameraEnabled(bool on) {
  { std::lock_guard<std::mutex> lk(g_mx); g_camOn = on; }
  if (on) startCamera();
  else    stopCamera();
}

// Toggle screen sharing (captures the primary display via Desktop Duplication).
bool setScreenShareEnabled(bool on) {
  if (on) return startScreen();
  stopScreen();
  return false;
}
bool isScreenSharing() { return g_scrRun.load(); }

uint64_t framesTick() { return g_frameCount.load(std::memory_order_relaxed); }

void setAudioProcessing(bool aec, bool ns, bool agc) {
  g_prefAec.store(aec); g_prefNs.store(ns); g_prefAgc.store(agc);
}
void setVideoQuality(int maxHeight, int maxBitrateKbps) {
  g_prefMaxH.store(maxHeight > 0 ? maxHeight : 720);
  g_prefKbps.store(maxBitrateKbps < 0 ? 0 : maxBitrateKbps);
}
void setCameraDeviceIndex(int index) { g_prefCamIdx.store(index < 0 ? 0 : index); }

}  // namespace lk
