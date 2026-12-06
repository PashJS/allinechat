// mrwebrtc.dll-backed implementation of the rtc:: wrapper. The DLL exports an
// undecorated C API on x64, so we load it dynamically (LoadLibrary +
// GetProcAddress) — no import lib required, only the DLL at runtime beside the
// exe. The official mrwebrtc headers are included solely for struct/enum/
// callback-typedef definitions; every call goes through our own resolved
// function pointers.
#define MR_SHARING_WIN
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <cstdint>
#include <cstdio>
#include <cstdarg>
#include <cstdlib>
#include <string>
#include <mutex>
#include <vector>
#include <type_traits>

#include "webrtc_mr.h"
#include "third_party/mrwebrtc/interop_api.h"
#include "third_party/mrwebrtc/peer_connection_interop.h"
#include "third_party/mrwebrtc/device_audio_track_source_interop.h"
#include "third_party/mrwebrtc/local_audio_track_interop.h"
#include "third_party/mrwebrtc/device_video_track_source_interop.h"
#include "third_party/mrwebrtc/local_video_track_interop.h"
#include "third_party/mrwebrtc/remote_video_track_interop.h"
#include "third_party/mrwebrtc/transceiver_interop.h"

namespace rtc {
namespace {

// Diagnostic log → OutputDebugString + %LOCALAPPDATA%\AllineChat\rtc.log, so we
// can see device-open results, connection state, and frame arrival on a real call.
void rlog(const char* fmt, ...) {
  char buf[600];
  va_list a; va_start(a, fmt); vsnprintf(buf, sizeof(buf), fmt, a); va_end(a);
  ::OutputDebugStringA("[rtc] "); ::OutputDebugStringA(buf); ::OutputDebugStringA("\n");
  static std::mutex lm; std::lock_guard<std::mutex> lk(lm);
  const char* la = getenv("LOCALAPPDATA");
  if (!la) return;
  std::string p = std::string(la) + "\\AllineChat\\rtc.log";
  FILE* f = fopen(p.c_str(), "a");
  if (f) { fputs(buf, f); fputc('\n', f); fclose(f); }
}

// ── resolved DLL entry points ────────────────────────────────────────────────
typedef mrsResult(MRS_CALL* PFN_PcCreate)(const mrsPeerConnectionConfiguration*, mrsPeerConnectionHandle*);
typedef void(MRS_CALL* PFN_RegConnected)(mrsPeerConnectionHandle, mrsPeerConnectionConnectedCallback, void*);
typedef void(MRS_CALL* PFN_RegLocalSdp)(mrsPeerConnectionHandle, mrsPeerConnectionLocalSdpReadytoSendCallback, void*);
typedef void(MRS_CALL* PFN_RegIceCand)(mrsPeerConnectionHandle, mrsPeerConnectionIceCandidateReadytoSendCallback, void*);
typedef void(MRS_CALL* PFN_RegIceState)(mrsPeerConnectionHandle, mrsPeerConnectionIceStateChangedCallback, void*);
typedef mrsResult(MRS_CALL* PFN_AddTransceiver)(mrsPeerConnectionHandle, const mrsTransceiverInitConfig*, mrsTransceiverHandle*);
typedef mrsResult(MRS_CALL* PFN_DevAudioSrc)(const mrsLocalAudioDeviceInitConfig*, mrsDeviceAudioTrackSourceHandle*);
typedef mrsResult(MRS_CALL* PFN_LocalAudioFromSrc)(const mrsLocalAudioTrackInitSettings*, mrsAudioTrackSourceHandle, mrsLocalAudioTrackHandle*);
typedef mrsResult(MRS_CALL* PFN_TxSetLocalAudio)(mrsTransceiverHandle, mrsLocalAudioTrackHandle);
typedef mrsResult(MRS_CALL* PFN_CreateOffer)(mrsPeerConnectionHandle);
typedef mrsResult(MRS_CALL* PFN_CreateAnswer)(mrsPeerConnectionHandle);
typedef mrsResult(MRS_CALL* PFN_SetRemoteAsync)(mrsPeerConnectionHandle, mrsSdpMessageType, const char*, mrsRemoteDescriptionAppliedCallback, void*);
typedef mrsResult(MRS_CALL* PFN_AddIce)(mrsPeerConnectionHandle, const mrsIceCandidate*);
typedef mrsResult(MRS_CALL* PFN_Close)(mrsPeerConnectionHandle);
typedef mrsResult(MRS_CALL* PFN_AudioSetEnabled)(mrsLocalAudioTrackHandle, mrsBool);
typedef void(MRS_CALL* PFN_RemoveRef)(mrsRefCountedObjectHandle);
// video
typedef mrsResult(MRS_CALL* PFN_DevVideoSrc)(const mrsLocalVideoDeviceInitConfig*, mrsDeviceVideoTrackSourceHandle*);
typedef mrsResult(MRS_CALL* PFN_LocalVideoFromSrc)(const mrsLocalVideoTrackInitSettings*, mrsVideoTrackSourceHandle, mrsLocalVideoTrackHandle*);
typedef mrsResult(MRS_CALL* PFN_TxSetLocalVideo)(mrsTransceiverHandle, mrsLocalVideoTrackHandle);
typedef void(MRS_CALL* PFN_LocalVideoRegArgb)(mrsLocalVideoTrackHandle, mrsArgb32VideoFrameCallback, void*);
typedef void(MRS_CALL* PFN_RemoteVideoRegArgb)(mrsRemoteVideoTrackHandle, mrsArgb32VideoFrameCallback, void*);
typedef void(MRS_CALL* PFN_RegVideoTrackAdded)(mrsPeerConnectionHandle, mrsPeerConnectionVideoTrackAddedCallback, void*);
typedef mrsResult(MRS_CALL* PFN_LocalVideoSetEnabled)(mrsLocalVideoTrackHandle, mrsBool);
typedef mrsResult(MRS_CALL* PFN_SdpForceCodecs)(const char*, SdpFilter, SdpFilter, char*, uint64_t*);

struct Api {
  HMODULE lib = nullptr;
  PFN_PcCreate pcCreate = nullptr;
  PFN_RegConnected regConnected = nullptr;
  PFN_RegLocalSdp regLocalSdp = nullptr;
  PFN_RegIceCand regIceCand = nullptr;
  PFN_RegIceState regIceState = nullptr;
  PFN_AddTransceiver addTransceiver = nullptr;
  PFN_DevAudioSrc devAudioSrc = nullptr;
  PFN_LocalAudioFromSrc localAudioFromSrc = nullptr;
  PFN_TxSetLocalAudio txSetLocalAudio = nullptr;
  PFN_CreateOffer createOffer = nullptr;
  PFN_CreateAnswer createAnswer = nullptr;
  PFN_SetRemoteAsync setRemoteAsync = nullptr;
  PFN_AddIce addIce = nullptr;
  PFN_Close close = nullptr;
  PFN_AudioSetEnabled audioSetEnabled = nullptr;
  PFN_RemoveRef removeRef = nullptr;
  PFN_DevVideoSrc devVideoSrc = nullptr;
  PFN_LocalVideoFromSrc localVideoFromSrc = nullptr;
  PFN_TxSetLocalVideo txSetLocalVideo = nullptr;
  PFN_LocalVideoRegArgb localVideoRegArgb = nullptr;
  PFN_RemoteVideoRegArgb remoteVideoRegArgb = nullptr;
  PFN_RegVideoTrackAdded regVideoTrackAdded = nullptr;
  PFN_LocalVideoSetEnabled localVideoSetEnabled = nullptr;
  PFN_SdpForceCodecs sdpForceCodecs = nullptr;
  bool ok = false;
  bool video = false;   // video entry points resolved
};

// A latest-frame buffer, tightly packed BGRA (w*4), version-stamped.
struct FrameBuf {
  std::mutex mx;
  std::vector<uint8_t> px;
  int w = 0, h = 0;
  uint64_t ver = 0;
};

Api g;
std::mutex g_mx;

// ── live call state (single 1:1 call) ────────────────────────────────────────
mrsPeerConnectionHandle g_pc = nullptr;
mrsDeviceAudioTrackSourceHandle g_src = nullptr;
mrsLocalAudioTrackHandle g_track = nullptr;
mrsTransceiverHandle g_tx = nullptr;
// video
mrsDeviceVideoTrackSourceHandle g_vsrc = nullptr;
mrsLocalVideoTrackHandle g_vtrack = nullptr;
mrsTransceiverHandle g_vtx = nullptr;
mrsRemoteVideoTrackHandle g_remoteVideo = nullptr;
bool g_wantVideo = false;
FrameBuf g_localFrame, g_remoteFrame;
bool g_started = false, g_remoteApplied = false, g_lastRemoteOffer = false;
std::string g_pendRemoteType, g_pendRemoteSdp;   // remote SDP that arrived before start()
struct PendIce { std::string cand, mid; int mline; };
std::vector<PendIce> g_pendIce;                  // ICE that arrived before the remote description
SendSdp g_sendSdp; SendIce g_sendIce; OnState g_onState;

bool succeeded(mrsResult r) { return (uint32_t)r == 0; }  // Result::kSuccess

bool ensureApi() {
  if (g.ok) return true;
  if (!g.lib) g.lib = ::LoadLibraryW(L"mrwebrtc.dll");
  if (!g.lib) return false;
  auto P = [&](auto& fp, const char* name) { fp = reinterpret_cast<std::remove_reference_t<decltype(fp)>>(::GetProcAddress(g.lib, name)); };
  P(g.pcCreate, "mrsPeerConnectionCreate");
  P(g.regConnected, "mrsPeerConnectionRegisterConnectedCallback");
  P(g.regLocalSdp, "mrsPeerConnectionRegisterLocalSdpReadytoSendCallback");
  P(g.regIceCand, "mrsPeerConnectionRegisterIceCandidateReadytoSendCallback");
  P(g.regIceState, "mrsPeerConnectionRegisterIceStateChangedCallback");
  P(g.addTransceiver, "mrsPeerConnectionAddTransceiver");
  P(g.devAudioSrc, "mrsDeviceAudioTrackSourceCreate");
  P(g.localAudioFromSrc, "mrsLocalAudioTrackCreateFromSource");
  P(g.txSetLocalAudio, "mrsTransceiverSetLocalAudioTrack");
  P(g.createOffer, "mrsPeerConnectionCreateOffer");
  P(g.createAnswer, "mrsPeerConnectionCreateAnswer");
  P(g.setRemoteAsync, "mrsPeerConnectionSetRemoteDescriptionAsync");
  P(g.addIce, "mrsPeerConnectionAddIceCandidate");
  P(g.close, "mrsPeerConnectionClose");
  P(g.audioSetEnabled, "mrsLocalAudioTrackSetEnabled");
  P(g.removeRef, "mrsRefCountedObjectRemoveRef");
  P(g.devVideoSrc, "mrsDeviceVideoTrackSourceCreate");
  P(g.localVideoFromSrc, "mrsLocalVideoTrackCreateFromSource");
  P(g.txSetLocalVideo, "mrsTransceiverSetLocalVideoTrack");
  P(g.localVideoRegArgb, "mrsLocalVideoTrackRegisterArgb32FrameCallback");
  P(g.remoteVideoRegArgb, "mrsRemoteVideoTrackRegisterArgb32FrameCallback");
  P(g.regVideoTrackAdded, "mrsPeerConnectionRegisterVideoTrackAddedCallback");
  P(g.localVideoSetEnabled, "mrsLocalVideoTrackSetEnabled");
  P(g.sdpForceCodecs, "mrsSdpForceCodecs");
  g.ok = g.pcCreate && g.regConnected && g.regLocalSdp && g.regIceCand && g.addTransceiver &&
         g.devAudioSrc && g.localAudioFromSrc && g.txSetLocalAudio && g.createOffer &&
         g.createAnswer && g.setRemoteAsync && g.addIce && g.close && g.removeRef;
  g.video = g.devVideoSrc && g.localVideoFromSrc && g.txSetLocalVideo &&
            g.localVideoRegArgb && g.remoteVideoRegArgb && g.regVideoTrackAdded;
  return g.ok;
}

// Copy an ARGB32 engine frame into a FrameBuf (tight BGRA, w*4 stride).
void storeFrame(FrameBuf& fb, const mrsArgb32VideoFrame& f) {
  const int w = (int)f.width_, h = (int)f.height_;
  if (w <= 0 || h <= 0 || !f.argb32_data_) return;
  std::lock_guard<std::mutex> lk(fb.mx);
  fb.px.resize((size_t)w * h * 4);
  const uint8_t* src = (const uint8_t*)f.argb32_data_;
  uint8_t* dst = fb.px.data();
  for (int y = 0; y < h; ++y) { memcpy(dst + (size_t)y * w * 4, src + (size_t)y * f.stride_, (size_t)w * 4); }
  fb.w = w; fb.h = h; ++fb.ver;
}

// Prune the video codecs in an SDP down to VP8 (which mrwebrtc can always encode
// AND decode). Fixes the "remote video track added but no frames" case where a
// browser negotiates H.264 that the mrwebrtc build can't decode. Audio is left
// untouched. Returns the original SDP if the API is missing or filtering fails.
std::string forceVp8(const std::string& sdp) {
  if (!g.sdpForceCodecs || sdp.empty()) return sdp;
  SdpFilter audio{}; audio.codec_name = nullptr; audio.params = nullptr;   // leave audio (Opus) alone
  SdpFilter video{}; video.codec_name = "VP8";   video.params = nullptr;
  std::vector<char> buf(sdp.size() + 2, 0);
  uint64_t sz = (uint64_t)buf.size();
  mrsResult r = g.sdpForceCodecs(sdp.c_str(), audio, video, buf.data(), &sz);
  if ((uint32_t)r != 0) return sdp;
  size_t n = strnlen(buf.data(), buf.size());
  return n ? std::string(buf.data(), n) : sdp;
}

// ── engine callbacks (fire on mrwebrtc threads) ──────────────────────────────
void MRS_CALL OnLocalSdp(void*, mrsSdpMessageType type, const char* sdp) {
  rlog("local SDP ready: %s (%zu bytes)", type == mrsSdpMessageType::kOffer ? "offer" : "answer", sdp ? strlen(sdp) : 0);
  if (g_sendSdp && sdp) g_sendSdp(type == mrsSdpMessageType::kOffer ? "offer" : "answer", forceVp8(sdp));
}
void MRS_CALL OnLocalIce(void*, const mrsIceCandidate* c) {
  if (g_sendIce && c && c->content) g_sendIce(c->content, c->sdp_mid ? c->sdp_mid : "", c->sdp_mline_index);
}
void MRS_CALL OnConnected(void*) { rlog("PC CONNECTED"); if (g_onState) g_onState("connected"); }
void MRS_CALL OnLocalVideo(void*, const mrsArgb32VideoFrame& f) {
  static int n = 0; if (n++ == 0) rlog("first LOCAL video frame %ux%u", f.width_, f.height_);
  storeFrame(g_localFrame, f);
}
void MRS_CALL OnRemoteVideo(void*, const mrsArgb32VideoFrame& f) {
  static int n = 0; if (n++ == 0) rlog("first REMOTE video frame %ux%u", f.width_, f.height_);
  storeFrame(g_remoteFrame, f);
}
// A remote video track appeared → subscribe to its ARGB frames.
void MRS_CALL OnVideoTrackAdded(void*, const mrsRemoteVideoTrackAddedInfo* info) {
  rlog("remote VIDEO track added: %p", info ? (void*)info->track_handle : nullptr);
  if (!info || !info->track_handle) return;
  g_remoteVideo = info->track_handle;
  if (g.remoteVideoRegArgb) g.remoteVideoRegArgb(g_remoteVideo, &OnRemoteVideo, nullptr);
}
void MRS_CALL OnIceState(void*, mrsIceConnectionState st) {
  rlog("ICE state = %d", (int)st);
  if (st == mrsIceConnectionState::kFailed) { if (g_onState) g_onState("failed"); }
  else if (st == mrsIceConnectionState::kClosed) { if (g_onState) g_onState("closed"); }
}
// Completion of setRemoteDescriptionAsync — fires on an mrwebrtc thread. CRITICAL:
// this must NOT hold g_mx while calling back into mrwebrtc (createAnswer/addIce),
// or it deadlocks with the UI thread that holds g_mx across setRemoteAsync. So we
// snapshot state under a short lock, release it, then call the engine.
void MRS_CALL OnRemoteApplied(void*, mrsResult, const char*) {
  bool wasOffer; mrsPeerConnectionHandle pc; std::vector<PendIce> ice;
  {
    std::lock_guard<std::mutex> lk(g_mx);
    g_remoteApplied = true; wasOffer = g_lastRemoteOffer; pc = g_pc; ice.swap(g_pendIce);
  }
  if (!pc) return;
  if (wasOffer && g.createAnswer) g.createAnswer(pc);   // answer their offer
  for (auto& c : ice) {                                  // flush buffered ICE
    mrsIceCandidate ic{}; ic.sdp_mid = c.mid.c_str(); ic.content = c.cand.c_str(); ic.sdp_mline_index = c.mline;
    if (g.addIce) g.addIce(pc, &ic);
  }
}

// Apply a remote description. Snapshots the handle under the lock, then calls
// setRemoteDescriptionAsync WITHOUT holding g_mx (its completion callback needs
// the lock — holding it here would deadlock).
void applyRemote(const std::string& type, const std::string& sdp) {
  mrsPeerConnectionHandle pc;
  {
    std::lock_guard<std::mutex> lk(g_mx);
    g_lastRemoteOffer = (type == "offer"); pc = g_pc;
  }
  if (pc && g.setRemoteAsync) {
    mrsSdpMessageType t = (type == "offer") ? mrsSdpMessageType::kOffer : mrsSdpMessageType::kAnswer;
    std::string filtered = forceVp8(sdp);   // ensure the negotiated video codec is VP8
    rlog("setRemote %s: res=0x%X", type.c_str(), (unsigned)g.setRemoteAsync(pc, t, filtered.c_str(), &OnRemoteApplied, nullptr));
  }
}

}  // namespace

bool available() { std::lock_guard<std::mutex> lk(g_mx); return ensureApi(); }

bool start(bool video, const std::string& iceServers, SendSdp sendSdp, SendIce sendIce, OnState onState) {
  std::string pendType, pendSdp;
  {
  std::lock_guard<std::mutex> lk(g_mx);
  if (!ensureApi()) return false;
  g_sendSdp = std::move(sendSdp); g_sendIce = std::move(sendIce); g_onState = std::move(onState);
  g_remoteApplied = false; g_lastRemoteOffer = false; g_pendIce.clear();
  g_wantVideo = video && g.video;

  mrsPeerConnectionConfiguration cfg{};
  cfg.encoded_ice_servers = iceServers.empty() ? nullptr : iceServers.c_str();
  cfg.ice_transport_type = mrsIceTransportType::kAll;
  cfg.bundle_policy = mrsBundlePolicy::kBalanced;
  cfg.sdp_semantic = mrsSdpSemantic::kUnifiedPlan;
  if (!succeeded(g.pcCreate(&cfg, &g_pc)) || !g_pc) { g_pc = nullptr; return false; }

  g.regLocalSdp(g_pc, &OnLocalSdp, nullptr);
  g.regIceCand(g_pc, &OnLocalIce, nullptr);
  g.regConnected(g_pc, &OnConnected, nullptr);
  if (g.regIceState) g.regIceState(g_pc, &OnIceState, nullptr);
  if (g_wantVideo && g.regVideoTrackAdded) g.regVideoTrackAdded(g_pc, &OnVideoTrackAdded, nullptr);

  rlog("start(video=%d) pc=%p", (int)g_wantVideo, (void*)g_pc);

  // AUDIO — add the send+recv transceiver FIRST so the m-line exists and we can
  // RECEIVE the peer's audio even if our mic fails to open; then attach our mic.
  // The engine's audio device module auto-plays remote audio to the default
  // speaker and captures the default mic — no WASAPI code needed here.
  {
    mrsTransceiverInitConfig atx{}; atx.name = "audio"; atx.media_kind = mrsMediaKind::kAudio;
    atx.desired_direction = mrsTransceiverDirection::kSendRecv;
    mrsResult ar = g.addTransceiver(g_pc, &atx, &g_tx);
    rlog("audio transceiver: res=0x%X tx=%p", (unsigned)ar, (void*)g_tx);
    mrsLocalAudioDeviceInitConfig scfg{};
    mrsResult sr = g.devAudioSrc(&scfg, &g_src);
    rlog("mic source: res=0x%X src=%p", (unsigned)sr, (void*)g_src);
    if (succeeded(sr) && g_src) {
      mrsLocalAudioTrackInitSettings tc{}; tc.track_name = "mic";
      mrsResult tr = g.localAudioFromSrc(&tc, g_src, &g_track);
      rlog("mic track: res=0x%X track=%p", (unsigned)tr, (void*)g_track);
      if (succeeded(tr) && g_track && g_tx) rlog("attach mic: res=0x%X", (unsigned)g.txSetLocalAudio(g_tx, g_track));
    }
  }

  // VIDEO — same pattern: transceiver first, then the camera. Local + remote
  // frames arrive via ARGB32 callbacks for on-screen rendering.
  if (g_wantVideo) {
    mrsTransceiverInitConfig vtx{}; vtx.name = "video"; vtx.media_kind = mrsMediaKind::kVideo;
    vtx.desired_direction = mrsTransceiverDirection::kSendRecv;
    mrsResult vr = g.addTransceiver(g_pc, &vtx, &g_vtx);
    rlog("video transceiver: res=0x%X tx=%p", (unsigned)vr, (void*)g_vtx);
    mrsLocalVideoDeviceInitConfig vcfg{};   // default device, unconstrained format
    mrsResult vsr = g.devVideoSrc(&vcfg, &g_vsrc);
    rlog("camera source: res=0x%X src=%p", (unsigned)vsr, (void*)g_vsrc);
    if (succeeded(vsr) && g_vsrc) {
      mrsLocalVideoTrackInitSettings vt{}; vt.track_name = "camera";
      mrsResult vtr = g.localVideoFromSrc(&vt, g_vsrc, &g_vtrack);
      rlog("camera track: res=0x%X track=%p", (unsigned)vtr, (void*)g_vtrack);
      if (succeeded(vtr) && g_vtrack) {
        g.localVideoRegArgb(g_vtrack, &OnLocalVideo, nullptr);
        if (g_vtx) rlog("attach camera: res=0x%X", (unsigned)g.txSetLocalVideo(g_vtx, g_vtrack));
      }
    }
  }

  g_started = true;
  pendType.swap(g_pendRemoteType); pendSdp.swap(g_pendRemoteSdp);
  }  // release g_mx BEFORE any mrwebrtc call (avoids the callback deadlock)
  // A remote offer may already have arrived (callee opened before us) — apply it.
  if (!pendType.empty()) applyRemote(pendType, pendSdp);
  return true;
}

void negotiate(bool weOffer) {
  mrsPeerConnectionHandle pc;
  { std::lock_guard<std::mutex> lk(g_mx); pc = g_pc; }
  rlog("negotiate(weOffer=%d) pc=%p", (int)weOffer, (void*)pc);
  if (weOffer && pc && g.createOffer) rlog("createOffer: res=0x%X", (unsigned)g.createOffer(pc));   // no lock held
}

void onRemoteSdp(const std::string& type, const std::string& sdp) {
  {
    std::lock_guard<std::mutex> lk(g_mx);
    if (!g_started || !g_pc) { g_pendRemoteType = type; g_pendRemoteSdp = sdp; return; }  // buffer until open
  }
  applyRemote(type, sdp);   // outside the lock (setRemoteAsync's completion needs g_mx)
}

void onRemoteIce(const std::string& candidate, const std::string& sdpMid, int sdpMLineIndex) {
  mrsPeerConnectionHandle pc = nullptr;
  {
    std::lock_guard<std::mutex> lk(g_mx);
    if (!g_pc) return;
    if (!g_remoteApplied) { g_pendIce.push_back({ candidate, sdpMid, sdpMLineIndex }); return; }
    pc = g_pc;
  }
  mrsIceCandidate ic{}; ic.sdp_mid = sdpMid.c_str(); ic.content = candidate.c_str(); ic.sdp_mline_index = sdpMLineIndex;
  if (pc && g.addIce) g.addIce(pc, &ic);
}

void setMuted(bool muted) {
  mrsLocalAudioTrackHandle t;
  { std::lock_guard<std::mutex> lk(g_mx); t = g_track; }
  if (t && g.audioSetEnabled) g.audioSetEnabled(t, muted ? mrsBool::kFalse : mrsBool::kTrue);
}

void setCameraEnabled(bool on) {
  mrsLocalVideoTrackHandle v;
  { std::lock_guard<std::mutex> lk(g_mx); v = g_vtrack; }
  if (v && g.localVideoSetEnabled) g.localVideoSetEnabled(v, on ? mrsBool::kTrue : mrsBool::kFalse);
}

bool copyFrame(FrameBuf& fb, std::vector<uint8_t>& out, int& w, int& h, uint64_t& version, uint64_t haveVersion) {
  std::lock_guard<std::mutex> lk(fb.mx);
  if (fb.ver == 0 || fb.ver == haveVersion) { version = fb.ver; return false; }
  out = fb.px; w = fb.w; h = fb.h; version = fb.ver; return true;
}
bool copyLocalFrame(std::vector<uint8_t>& out, int& w, int& h, uint64_t& version, uint64_t haveVersion) {
  return copyFrame(g_localFrame, out, w, h, version, haveVersion);
}
bool copyRemoteFrame(std::vector<uint8_t>& out, int& w, int& h, uint64_t& version, uint64_t haveVersion) {
  return copyFrame(g_remoteFrame, out, w, h, version, haveVersion);
}

void stop() {
  // Snapshot handles and null the globals under the lock, then Close/RemoveRef
  // WITHOUT holding g_mx (Close can block on engine threads that want g_mx).
  mrsPeerConnectionHandle pc; mrsLocalAudioTrackHandle track; mrsDeviceAudioTrackSourceHandle src;
  mrsLocalVideoTrackHandle vtrack; mrsDeviceVideoTrackSourceHandle vsrc;
  {
    std::lock_guard<std::mutex> lk(g_mx);
    pc = g_pc; track = g_track; src = g_src; vtrack = g_vtrack; vsrc = g_vsrc;
    g_pc = nullptr; g_src = nullptr; g_track = nullptr; g_tx = nullptr;
    g_vsrc = nullptr; g_vtrack = nullptr; g_vtx = nullptr; g_remoteVideo = nullptr; g_wantVideo = false;
    g_started = false; g_remoteApplied = false; g_lastRemoteOffer = false;
    g_pendRemoteType.clear(); g_pendRemoteSdp.clear(); g_pendIce.clear();
    g_sendSdp = nullptr; g_sendIce = nullptr; g_onState = nullptr;
  }
  if (pc && g.close) g.close(pc);
  if (g.removeRef) {
    if (vtrack) g.removeRef(vtrack);
    if (vsrc) g.removeRef(vsrc);
    if (track) g.removeRef(track);
    if (src) g.removeRef(src);
    if (pc) g.removeRef(pc);
  }
  { std::lock_guard<std::mutex> l1(g_localFrame.mx); g_localFrame.px.clear(); g_localFrame.w = g_localFrame.h = 0; g_localFrame.ver = 0; }
  { std::lock_guard<std::mutex> l2(g_remoteFrame.mx); g_remoteFrame.px.clear(); g_remoteFrame.w = g_remoteFrame.h = 0; g_remoteFrame.ver = 0; }
}

}  // namespace rtc
