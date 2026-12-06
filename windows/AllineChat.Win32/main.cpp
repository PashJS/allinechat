// Alline Chat — native Windows login window (Win32 + GDI+).
//
// Light theme mirroring the web login: white doodle-tiled background, a very
// rounded white card, the Alline mark, pill inputs + accent button. The text
// fields are fully custom-painted (no native EDIT controls) so there is never
// a selection/highlight artifact — we own every pixel. Wired to the live
// backend through AllineCore (WinHTTP).
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX   // keep windows.h's min/max macros from shadowing std::min/max
#endif
#define _CRT_SECURE_NO_WARNINGS
#include <windows.h>
#include <windowsx.h>
#include <commctrl.h>
#include <unknwn.h>
#include <objidl.h>   // PROPID / IStream — GDI+ needs these (stripped by LEAN_AND_MEAN)
#include <gdiplus.h>
#include <dwmapi.h>
#include <d2d1.h>     // Direct2D + DirectWrite + WIC → color-emoji text rendering
#include <dwrite.h>
#include <dwrite_3.h> // IDWriteFactory5 / font-set builder → load the bundled SF Pro font
#include <wincodec.h>
#include <commdlg.h>  // GetOpenFileName (attachment picker)
#include <shellapi.h> // ShellExecute (open media in the browser)
#include <shlobj.h>   // SHGetFolderPath (Pictures folder → Save to gallery)
#include <mmsystem.h> // PlaySound (call ringtones)
#include <dbghelp.h>  // TEMP: symbolized stack trace on debug assert
#pragma comment(lib, "dbghelp.lib")
#include <spellcheck.h>  // Windows Spell Checking API (spell check + autocorrect)
#include <string>
#include <thread>
#include <atomic>
#include <memory>
#include <vector>
#include <cmath>
#include <cstdint>
#include <tuple>

#pragma comment(lib, "winmm.lib")

#include "alline/api.h"
#include "alline/http.h"
#include "alline/crypto.h"
#include "alline/e2e.h"
#include "alline/e2e3.h"
#include "alline/socket.h"
#include "webrtc_mr.h"
#include "lk.h"          // native LiveKit SFU client (group calls)

#include <algorithm>
#include <cwctype>
#include <map>
#include <set>
#include <cstdio>
#include <fstream>
#include <cstdlib>
#include <ctime>
#include <chrono>
#include <nlohmann/json.hpp>

using json = nlohmann::json;

// Runtime SVG rasterizer (MIT, single-header) — real .svg brand assets natively.
#define NANOSVG_IMPLEMENTATION
#include "third_party/nanosvg/nanosvg.h"
#define NANOSVGRAST_IMPLEMENTATION
#include "third_party/nanosvg/nanosvgrast.h"

#pragma comment(lib, "gdiplus.lib")
#pragma comment(lib, "dwmapi.lib")
#pragma comment(lib, "ole32.lib")
#pragma comment(lib, "d2d1.lib")
#pragma comment(lib, "dwrite.lib")
#pragma comment(lib, "windowscodecs.lib")
#pragma comment(lib, "comdlg32.lib")
#pragma comment(lib, "shell32.lib")

using namespace Gdiplus;

namespace {

constexpr UINT WM_APP_LOGINDONE = WM_APP + 1;
constexpr UINT WM_APP_CHATS     = WM_APP + 2;  // lp = std::vector<Chat>*
constexpr UINT WM_APP_MSGS      = WM_APP + 3;  // lp = MsgLoad*
constexpr UINT WM_APP_SENTDONE  = WM_APP + 4;  // wp = 1 on success
constexpr UINT WM_APP_AVATAR    = WM_APP + 5;  // lp = AvatarLoad*
constexpr UINT WM_APP_PRESENCE  = WM_APP + 6;  // wp = online, lp = chatIndex
constexpr UINT WM_APP_E2E       = WM_APP + 7;  // lp = std::wstring* (status)
constexpr UINT WM_APP_DEVICES   = WM_APP + 8;  // lp = std::vector<MyDevice>*
constexpr UINT WM_APP_DEVACTION = WM_APP + 9;  // wp = ok, refresh devices
constexpr UINT WM_APP_MEDIA     = WM_APP + 10; // lp = AvatarLoad* (image download)
constexpr UINT WM_APP_UPLOADED  = WM_APP + 11; // wp = ok, upload+send finished
constexpr UINT WM_APP_SEARCH    = WM_APP + 12; // lp = SearchDone* (new-conversation lookup)
constexpr UINT WM_APP_USERAV    = WM_APP + 13; // lp = UserAvatar* (authoritative peer avatar by username)
constexpr UINT WM_APP_CALL      = WM_APP + 14; // lp = CallEvt* (realtime call signaling event)
constexpr UINT WM_APP_READ      = WM_APP + 15; // lp = ReadEvt* (peer read my messages)
constexpr UINT WM_APP_VOICE     = WM_APP + 16; // lp = VoiceReady* (downloaded voice file ready to play)
constexpr UINT WM_APP_NEWMSG    = WM_APP + 17; // wp = fromSelf; a peer's message pushed over the socket
constexpr UINT WM_APP_BLOCKED   = WM_APP + 18; // wp = isBlocked, lp = std::string* peer (profile block state)
constexpr UINT WM_APP_GROUPDONE = WM_APP + 19; // wp = ok, lp = GroupDone* (create group/channel finished)
constexpr UINT WM_APP_GRPAVATAR = WM_APP + 20; // wp = ok, lp = std::string* (uploaded group-avatar url)
constexpr UINT WM_APP_GROUPINFO = WM_APP + 21; // wp = ok, lp = GroupDetail* (loaded group detail)
constexpr UINT WM_APP_GRPACTION = WM_APP + 22; // wp = ok, lp = GroupDetail* (member remove / edit result)
constexpr UINT WM_APP_AMSEARCH  = WM_APP + 23; // lp = SearchDone* (add-member username lookup)
constexpr UINT WM_APP_AMDONE    = WM_APP + 24; // wp = ok, lp = GroupDetail* (add-members result)
constexpr UINT WM_APP_EVDONE    = WM_APP + 25; // wp = ok, lp = GroupDetail* (add-event result)
constexpr UINT WM_APP_GROUPSTATS= WM_APP + 26; // lp = GroupStats* (group/channel counters)
constexpr UINT WM_APP_EVBANNER  = WM_APP + 27; // wp = ok, lp = std::string* (uploaded event-banner url)
constexpr UINT WM_APP_GRPLEFT   = WM_APP + 28; // lp = std::pair<chatId,user>* (someone left a group)
constexpr UINT WM_APP_CALLTOKEN = WM_APP + 29; // wp = ok, lp = CallToken* (LiveKit group-call token)
constexpr UINT WM_APP_LKEVENT   = WM_APP + 30; // lp = LkEvt* (native LiveKit room/track event)
constexpr UINT WM_APP_GCADD     = WM_APP + 31; // wp = ok, lp = std::string* (added member to live group call)
constexpr UINT WM_APP_BLOCKEDLS = WM_APP + 32; // lp = std::vector<std::string>* (blocked-contacts list)
constexpr UINT WM_APP_MEDIAFLAGS= WM_APP + 33; // lp = pair<queried[], sensitive[]>* (18+ media flags)
constexpr UINT WM_APP_DEVACTIVITY=WM_APP + 34; // lp = std::wstring* (security alert: another device opened the app)
constexpr UINT WM_APP_DEVBLOCK  = WM_APP + 35; // lp = BlockInfo* (remote screen-block: block this device)
constexpr UINT WM_APP_DEVUNBLOCK= WM_APP + 36; // remote screen-block lifted
constexpr UINT WM_APP_UNBLOCKRES= WM_APP + 37; // wp = ok (our device:unblock password attempt result)
constexpr UINT WM_APP_SIGNEDOUT = WM_APP + 38; // wp: 1 = session revoked remotely (log out now), 0 = saw a 401 (verify via /me first)
constexpr UINT WM_APP_PLUSSTATUS= WM_APP + 39; // lp = alline::PlusStatus* (server-verified Plus entitlement changed / polled)
constexpr UINT WM_APP_SECINFO   = WM_APP + 40; // wp = 1 open the dialog / 0 background check; lp = SecInfo*
constexpr UINT WM_APP_E2E3READY = WM_APP + 41; // E2E3 keys are up — re-render so pending envelopes decrypt

// ── Alline Plus (subscription) ──
// Entitlement mirror — the server decides; we read /billing/v1/subscription
// and the 'plus:status' socket push. Checkout runs in the system browser
// (Paddle hosted page); while it's open we poll until the webhook lands.
alline::PlusStatus g_plus;
bool g_plusCheckoutPending = false;   // browser checkout in flight → poll
int  g_plusPolls = 0;                 // poll counter (stop after ~5 min)
constexpr int PLUS_POLL_TIMER = 31;   // 4s status poll while checkout pending

// Remote screen-block (another of my devices blocked this PC's screen).
struct BlockInfo { long long until; std::wstring by; };
constexpr int BLOCK_TIMER   = 12;      // 1s countdown tick
constexpr int IDC_BLOCK_EDIT = 5001;   // password field
constexpr int IDC_BLOCK_BTN  = 5002;   // unlock button
long long   g_blockUntil = 0;          // epoch-ms; 0 = not blocked
std::wstring g_blockBy;                // label of the device that blocked us
std::wstring g_blockErr;               // last unlock error, shown under the field
HWND g_blockEdit = nullptr;
HWND g_blockBtn  = nullptr;
static long long nowEpochMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::system_clock::now().time_since_epoch()).count();
}
static bool blockActive() { return g_blockUntil > nowEpochMs(); }

// Web palette.
Color kAccent(255, 108, 78, 240);            // #6c4ef0 — Personalization → Accent Color
Color kAccentDim(255, 91, 63, 224);          // #5b3fe0
Color kText(255, 28, 28, 30);                // #1c1c1e — swapped by applyTheme (dark mode)
Color kPlaceholder(255, 158, 158, 168);
bool g_dark = false;                          // Personalization → Dark mode

std::unique_ptr<Bitmap> g_pattern, g_logo, g_mark;
int g_dpi = 96;
std::wstring g_status;
bool g_statusError = false;

// ── app-level screen state ───────────────────────────────────────────────────
enum class Screen { Auth, Home };
Screen g_screen = Screen::Auth;
alline::Api g_api("https://allinechat.com");  // shared client (holds token + me)
std::wstring g_me;                             // my username (display)

std::vector<alline::Chat> g_chats;
int g_selChat = -1;
int g_sideHotRow = -1;   // hovered (not necessarily selected) chat-list row
int g_altHotRow = -1;    // hovered row in the Contacts/Communities list
int g_ncHotRow = -1;     // hovered row in the New Chat contact picker
int g_amHotRow = -1;     // hovered row in the Add Members contact picker
int g_attachHotItem = -1;   // hovered item in the compose attach menu
int g_nmHotItem = -1;        // hovered item in the New Group/Channel chooser
bool g_loadingChats = false;
std::string g_lastNotifTs;                 // newest chat timestamp already notified for
unsigned long long g_lastSentTick = 0;     // when I last sent (suppresses self-notification)
bool g_suppressNextNotif = false;          // set for self/edit pushes so the next refresh is silent

std::vector<alline::Message> g_msgs;
bool g_loadingMsgs = false;
int g_msgScroll = 0;                           // px scrolled up from the bottom (0 = pinned to newest)
int g_msgContentH = 0;                         // last measured content height
int g_msgMaxScroll = 0;                        // last computed max message scroll
int g_msgWindow = 50;                          // how many recent messages are rendered (grows on scroll-up)
int g_sideScroll = 0;                          // conversation-list scroll offset (px from top)
int g_sideMaxScroll = 0;                       // last computed max sidebar scroll

std::wstring g_compose; int g_composeCaret = 0; bool g_composeActive = false;
int g_composeSel = -1;   // selection anchor (-1 = no selection)
bool g_composeDragging = false; int g_composeDragAnchor = 0;   // click-drag text selection
unsigned long long g_composeClickTick = 0; POINT g_composeClickPt{}; int g_composeClicks = 0;  // double/triple click
bool g_sending = false;

// New-conversation panel (pencil button → search users → message → request).
bool g_newChatOpen = false;
std::wstring g_search; int g_searchCaret = 0;
bool g_searchLoading = false, g_searchFound = false;
std::string g_srUser, g_srAvatar; std::wstring g_srName;
std::string g_draftName, g_draftAvatar; std::wstring g_draftDisplay;  // active draft peer (not yet on server)
RECT g_ncBackR{}, g_ncSearchR{}, g_ncResultR{};
std::vector<RECT> g_ncRowR; std::vector<int> g_ncMap;
int g_ncScroll = 0, g_ncMaxScroll = 0, g_ncListTop = 0;  // contact-list scroll (px), max, and label/clip anchor
struct SearchDone { bool found; std::string user, avatar; std::wstring name, query; };

// New group / channel: dropdown (from the people button) + create panel.
bool g_newMenuOpen = false;                // Group/Channel chooser dropdown
RECT g_nmGroupR{}, g_nmChannelR{};         // its two rows
bool g_createOpen = false;                 // the create form (replaces the sidebar)
bool g_createIsChannel = false;            // channel vs group
bool g_createPublic = true;                // visibility (public is the default)
int  g_createField = 0;                    // focused text field: 0 none, 1 name, 2 description
std::wstring g_crName; int g_crNameCaret = 0;
std::wstring g_crDesc; int g_crDescCaret = 0;
std::string g_crAvatarUrl;                 // uploaded /images/... path ("" = none yet)
bool g_crUploading = false;                // avatar upload in flight
bool g_crBusy = false;                     // create request in flight
bool g_crDone = false;                     // created → show the invite-link screen
std::wstring g_crError;                    // error text under the form
std::string g_crInvite;                    // invite code (shown as a shareable link)
std::string g_crNewId;                     // id of the created chat (to select it)
std::string g_selectGroupId;               // after a refresh, select the chat with this id
RECT g_crBackR{}, g_crAvatarR{}, g_crNameR{}, g_crDescR{}, g_crPubR{}, g_crPrivR{}, g_crSubmitR{};
RECT g_crInviteR{}, g_crCopyR{}, g_crOpenR{};
struct GroupDone { bool ok; std::string id, invite, error; };

// ── Group management (info panel member/countdown lists + add-member/add-event panels) ──
alline::GroupDetail g_gd;                   // detail for the currently open group
bool g_gdLoaded = false;                    // g_gd matches g_gdId and is populated
std::string g_gdId;                         // group id g_gd describes
bool g_grpBusy = false;                     // a member/event mutation is in flight
std::vector<RECT> g_pfMemberR, g_pfMemberRmR;   // member rows + per-row remove-✕ (empty rect = none)
std::vector<std::string> g_pfMemberUser;    // parallel usernames
std::vector<RECT> g_pfEventR, g_pfEventRmR; // event rows + remove-✕
std::vector<std::string> g_pfEventId;       // parallel event ids
RECT g_pfAddEventR{};                        // "Add event" row
RECT g_pfLinkCopyR{};                        // invite-link Copy button (channels/public groups)
RECT g_pfSetAdminR{}, g_pfSetApprovalR{};    // creator-only settings toggles
alline::GroupStats g_gstats;                 // counters for the open group
bool g_gstatsLoaded = false; std::string g_gstatsId;

// Group edit mode reuses the create panel machinery.
bool g_createEditMode = false;
std::string g_editGid;

// Add-members picker (replaces the sidebar, like the new-chat panel).
bool g_addMemOpen = false;
std::string g_addMemGid;
std::wstring g_amSearch; int g_amCaret = 0;
bool g_amLoading = false, g_amFound = false, g_amBusy = false;
std::string g_amSrUser, g_amSrAvatar; std::wstring g_amSrName;
std::set<std::string> g_amSel;              // selected usernames (lowercased)
RECT g_amBackR{}, g_amSearchR{}, g_amResultR{}, g_amAddBtnR{};
std::vector<RECT> g_amRowR; std::vector<int> g_amMap;   // contact rows → g_chats index
int g_amScroll = 0, g_amMaxScroll = 0, g_amListTop = 0;

// Add-countdown form (replaces the sidebar).
bool g_addEventOpen = false;
std::string g_evGid;
std::wstring g_evTitle; int g_evTitleCaret = 0;
std::wstring g_evWhen;  int g_evWhenCaret = 0;
int g_evField = 1;                           // 1 title, 2 when
bool g_evBusy = false; std::wstring g_evError;
RECT g_evBackR{}, g_evTitleR{}, g_evWhenR{}, g_evSubmitR{};
std::string g_evBannerUrl;                   // add-event: chosen background ("" = keep group's)
bool g_evBannerUploading = false;
RECT g_evBannerPickR{};                       // add-event background-picker tile

// Small closable reminder pill in the chat (nearest upcoming group event).
RECT g_eventBannerR{}, g_eventBannerCloseR{}; // reminder strip below the header + its close ✕
bool g_eventBannerDismissed = false;          // dismissed for the current chat visit
// Big dramatic countdown banner (with background image) lives in the group info panel.
RECT g_ebCamR{};                              // owner's "change background" button on the panel banner

// ── Calling ── 1:1 uses peer-to-peer WebRTC (mrwebrtc). Group calls use the
// LiveKit SFU: ring members via sfu_call_invite, join a room with a /calls/token
// (media = Phase 2, once the SFU is deployed + livekit-ffi is wired in).
enum class CallState { Idle, Outgoing, Incoming, Active };
CallState g_callState = CallState::Idle;
std::string g_callPeer;          // peer username (routing key)
std::wstring g_callPeerName;     // peer display name (or group name in group mode)
std::string g_callPeerAvatar;    // peer/group avatar URL ("" → resolve by username)
bool g_callGroup = false;        // this is a LiveKit group call (not 1:1)
std::string g_callChatId;        // group id (group mode)
std::string g_callRoom, g_callToken, g_callUrl;   // from /calls/token (group mode)
struct GcParticipant { std::string identity; bool video = false; bool screen = false; };
std::vector<GcParticipant> g_gcParts;   // remote participants in the native group call (grid)
bool g_callVideo = false;        // call kind: video vs voice
bool g_mirrorSelf = true;        // Settings → Calls: mirror my own camera preview
bool g_callWeOffer = false;      // glare: this side creates the SDP offer
bool g_callMuted = false, g_callCamOff = false;
int g_callBtnHot = -1;           // hovered button on the call card (0 Accept..4 Camera, see callBtnIndexHit)
ULONGLONG g_callStartTick = 0;   // GetTickCount64 when the call went Active (for the timer)
std::wstring g_callStatus;       // "Ringing…", "Connecting…", …
RECT g_callAcceptR{}, g_callDeclineR{}, g_callHangupR{}, g_callMuteR{}, g_callCamR{};
RECT g_callCardR{};              // the floating call card
int g_callCardX = -1, g_callCardY = -1;  // card top-left (-1 = not yet placed)
bool g_callDrag = false; POINT g_callDragOff{};   // dragging the card by its body
// Video frame caches (BGRA bytes + GDI+ bitmap referencing them + last version).
std::vector<uint8_t> g_remotePix, g_localPix;
std::unique_ptr<Bitmap> g_remoteVBmp, g_localVBmp;
unsigned long long g_remoteVer = 0, g_localVer = 0;
// ── Group-call stage: full-window Zoom-style surface (grid + controls) ──
bool g_callFull = false;               // stage (full window) vs the minimized card
// Live tile cache. `bmp` wraps the raw frame; `scaled` is that frame pre-scaled
// (cover-cropped) to the tile size ONCE per new frame — paint ticks then blit
// it 1:1, so a 60fps repaint never re-runs the scaler on an unchanged frame.
struct GcTile {
  std::vector<uint8_t> pix; std::unique_ptr<Bitmap> bmp; unsigned long long ver = 0;
  std::unique_ptr<Bitmap> scaled; int sw = 0, sh = 0; unsigned long long scaledVer = 0;
};
std::map<std::string, GcTile> g_gcTiles;   // "identity|source" -> live video bitmap
RECT g_gcStageR{};                     // whole stage (below the caption)
RECT g_gcMinR{};                       // minimize-to-card (top-right of the stage)
RECT g_gcShareR{}, g_gcAddR{}, g_gcMoreR{};   // extra control-bar buttons
RECT g_gcExpandR{};                    // expand-to-stage button on the mini card
bool g_gcMenuOpen = false;             // 3-dot "more actions" menu
RECT g_gcMenuR{}; RECT g_gcMenuItemR[3]{};
bool g_gcAddOpen = false;              // "Add people" picker popup
RECT g_gcAddPanelR{}, g_gcAddCloseR{};
std::vector<RECT> g_gcAddRowR; std::vector<int> g_gcAddMap;   // rows → g_chats index
int g_gcAddScroll = 0, g_gcAddMaxScroll = 0;
// Personalization runtime flags (declared early — read by easeOutCubic / appFamily /
// dwFormat above their definitions). Set by applyPersonalization()/applyTheme().
bool g_reduceMotion = false;       // minimize / skip animations
bool g_reduceTransp = false;       // make translucent surfaces opaque
bool g_increaseContrast = false;   // stronger text / dividers
bool g_largerEmoji = true;         // enlarge emoji-only messages
int  g_fontChoice = 0;             // 0 System 1 Rounded(SF Pro) 2 Serif 3 Mono
// Stage micro-animations (all eased off GetTickCount64; the 60fps video tick
// repaints, so these are pure state — no extra timers).
ULONGLONG g_gcStageTick = 0;           // stage fade/rise-in start
ULONGLONG g_gcMenuTick = 0;            // 3-dot menu grow-in start
ULONGLONG g_gcAddTick = 0;             // add-people popup grow-in start
ULONGLONG g_gcMenuClose = 0;           // 3-dot menu shrink-OUT start (after open=false)
ULONGLONG g_gcAddClose = 0;            // add-people popup shrink-OUT start
std::map<std::string, ULONGLONG> g_gcTileTick;   // per-tile pop-in start ("" = me)
int g_gcHot = -1;                      // hovered stage button (0..5 bar, 6 = minimize)
int g_gcAddHotRow = -1;                // hovered candidate row in the "Add people" popup
int g_gcPress = -1;                    // last pressed stage button (press-bounce anim)
ULONGLONG g_gcPressTick = 0;
// ── Shared animation timing (app-wide; not just group calls) ───────────────
// Both take a GetTickCount64() start tick and a duration in ms, and return a
// 0..1 progress value; both go instant (1.0) when Personalization → Reduce
// motion is on, so every animation in the app respects it for free as long as
// it's driven through one of these instead of hand-rolled tick math.
// Ease-out cubic: fast start, gentle settle. Good for pop-ins/grow-ins.
float easeOutCubic(ULONGLONG since, int durMs) {
  if (!since || g_reduceMotion) return 1.0f;
  float t = (float)(::GetTickCount64() - since) / (float)durMs;
  if (t >= 1.0f) return 1.0f; if (t < 0.0f) t = 0.0f;
  float u = 1.0f - t; return 1.0f - u * u * u;
}
// Ease-in-out cubic: symmetric S-curve. Good for fades/slides/crossfades.
float easeInOutCubic(ULONGLONG since, int durMs) {
  if (!since || g_reduceMotion) return 1.0f;
  float t = (float)(::GetTickCount64() - since) / (float)durMs;
  if (t >= 1.0f) return 1.0f; if (t < 0.0f) t = 0.0f;
  if (t < 0.5f) return 4.0f * t * t * t;
  float u = -2.0f * t + 2.0f; return 1.0f - (u * u * u) / 2.0f;
}
alline::SocketIO g_sock;         // live signaling channel
// Foreground reporting: the server marks this device "Displaying" in Active
// Sessions only while it receives app:foreground. We push our window state
// (active + not minimized) so a live PC shows as displaying, not just online.
std::atomic<bool> g_fgDesired{ true };
std::atomic<int>  g_fgLast{ -1 };   // -1 unknown, 0 background, 1 foreground
static void pushForeground(bool force = false) {
  const int v = g_fgDesired.load() ? 1 : 0;
  if (!g_sock.connected()) { g_fgLast.store(-1); return; }
  if (!force && g_fgLast.load() == v) return;
  g_fgLast.store(v);
  g_sock.emit(v ? "app:foreground" : "app:background", "{}");
}
HWND g_mainHwnd = nullptr;       // for background threads to PostMessage the UI
// One marshalled realtime event: {type, peer, kind-is-video}, plus WebRTC
// negotiation payloads (sdp for offer/answer; cand/mid/mline for ICE).
struct CallEvt { std::string type; std::string peer; bool video = false;
  std::string sdp, cand, mid; int mline = 0;
  bool group = false; std::string chatId; std::wstring groupName; };   // group-call ring events

// Attachments (+ button → menu → file picker → upload → send).
RECT g_attachR{};                 // + button in the compose bar
bool g_attachMenuOpen = false;
RECT g_attachMenuR{}; RECT g_attachItemR[2]{};  // "Photo or Video", "Document"
bool g_uploading = false;
// Ctrl+V pasted image — held above the input bar until the user hits Send.
std::vector<uint8_t> g_pasteBytes;            // PNG bytes of the pasted image
std::unique_ptr<Bitmap> g_pasteThumb;         // preview thumbnail (aspect-fit)
RECT g_pasteBannerR{}, g_pasteCancelR{};
bool hasPasteImg() { return !g_pasteBytes.empty(); }
void clearPasteImg() { g_pasteBytes.clear(); g_pasteThumb.reset(); g_pasteBannerR = g_pasteCancelR = RECT{}; }
std::map<std::string, std::unique_ptr<Bitmap>> g_mediaCache;  // media url -> bitmap (images)
std::set<std::string> g_mediaPending;
std::set<std::string> g_mediaForced;   // images the user tapped to load (auto-download off)
struct MediaHit { RECT r; std::string url; int type = 0; bool covered = false; };   // type: 1 image 2 video 3 file
std::vector<MediaHit> g_mediaHit;   // clickable media bubbles (rebuilt each paint)

// Voice messages — native mic capture (waveIn) → 16 kHz mono 16-bit WAV, exactly
// what the web produces, so it interops. The mic button replaces Send when the
// input is empty.
bool g_recording = false;
HWAVEIN g_waveIn = nullptr;
std::vector<char> g_recPcm;         // capture buffer (also backs the WAVEHDR)
WAVEHDR g_recHdr{};
unsigned long long g_recStartTick = 0;

// Built-in voice-message player (MCI-driven — real play/pause/seek + position).
struct MediaHit;
std::string g_vpUrl;                 // currently loaded voice url ("" = none)
bool g_vpPlaying = false, g_vpLoading = false;
long long g_vpPosMs = 0, g_vpLenMs = 0;
std::string g_vpLoadingUrl;          // url being downloaded
struct VoiceHit { RECT r; std::string url; long long durMs; };
std::vector<VoiceHit> g_voiceHit;    // clickable voice players (rebuilt each paint)
struct VoiceReady { std::string url; std::wstring path; long long durMs; };

bool g_selOnline = false;      // presence of the selected DM peer
bool g_selHasPresence = false;
bool g_railExpanded = false;   // nav rail collapsed (icons) vs expanded (labels)

// ── Custom title bar (borderless window; we draw the caption + controls) ──
int g_capH = 40;                 // title-bar height (px, DPI-scaled in layout)
RECT g_minR{}, g_maxR{}, g_closeR{};  // window-control hit rects (client coords)
bool g_capHover = false;         // cursor over the control cluster → reveal glyphs
int g_capPressed = 0;            // 1=min 2=max 3=close currently pressed (else 0)
void layoutCaption(int cw);
void drawCaption(Graphics& g, HWND hwnd, int cw, bool fillStrip);
bool isMaximized(HWND h);
int captionHit(int x, int y);    // 0=none 1=min 2=max 3=close

// Nav-rail views. Chats is the full experience; the others are minimal for now.
enum class Nav { Chats, Contacts, Communities, Settings, You };
Nav g_navView = Nav::Chats;
std::vector<RECT> g_altRowR;    // list rows for Contacts/Communities/Settings
std::vector<int> g_altMap;      // alt row → g_chats index (-1 for static rows)
RECT g_youLogoutR{};            // Log out button on the You page

// ── E2E device identity ──
alline::crypto::RsaKey g_e2ePriv;   // this device's private key
std::string g_deviceId;             // this device's id (UUID)
std::string g_e2eStatus = "init";   // init | generating | pending | trusted | revoked | error
bool g_e2eReady = false;            // true once trusted (can decrypt)
std::vector<alline::MyDevice> g_myDevices;  // for the Devices list (You page)
bool g_devicesLoading = false;
RECT g_gateBtnR{};                  // Log out / Sign in again on the gate screen
struct DevAction { RECT r; std::string deviceId; int kind; };  // 1=approve 2=revoke
std::vector<DevAction> g_devActions;
std::wstring g_devMsg;              // small status line on the devices/gate UI
int g_youScroll = 0, g_youMaxScroll = 0;  // scroll for the You/devices page

// ── Settings sub-navigation (web-style: main list → detail → option picker) ──
std::string g_setRoute;                  // "" = main list; else route ("chat", "notifications", …)
std::vector<std::string> g_blockedList;  // Privacy → Blocked contacts
bool g_blockedLoading = false;

// ── Privacy: "Notify my devices when opened" (security alert broadcast) ──
std::atomic<bool> g_openBcastSent{ false };  // emit device:opened only once per launch
bool g_notifyOnOpen = true;                  // cached Privacy pref (read on UI thread)
std::string g_devLabelJson;                  // this PC's name, JSON-escaped, for the emit
// ── Privacy: "Clear clipboard after copy" ──
std::wstring g_clipGuardText;                // snapshot of what we last copied (verified before wipe)
std::vector<RECT> g_blockedUnbR;         // per-row Unblock button rects
std::vector<std::string> g_blockedUnbMap;
void loadBlockedList(HWND hwnd);         // defined below
std::wstring g_setOptionTitle;           // non-empty = an option picker sub-page is open (its title)
std::wstring g_setSearch; int g_setSearchCaret = 0; bool g_setSearchActive = false;
int g_setScroll = 0, g_setMaxScroll = 0;
RECT g_setBackR{}, g_setSearchR{};
RECT g_setHotR{};   // currently-hovered settings row (matched against a row's own {x,y,x+colW,y+h} in drawCtl)
// Age-verification modal (gates Media Controlling → Show 18+ content).
bool g_ageVerifyOpen = false;
std::wstring g_ageInput;                  // date of birth being typed (YYYY-MM-DD)
int g_ageCaret = 0;
std::wstring g_ageError;                  // inline validation message
RECT g_agePanelR{}, g_ageFieldR{}, g_ageOkR{}, g_ageCancelR{};
// Server 18+ classification cache: url -> 0 (not sensitive), 1 (sensitive).
// Absent = unknown (fail-safe: covered until the server confirms it's clean).
std::map<std::string, int> g_mediaSensitive;
std::set<std::string> g_mediaFlagReq;     // urls already queried (dedupe)
// Clickable regions rebuilt each settings paint (client coords, scroll applied).
struct SHit { RECT r; int kind; std::string a, b; };
std::vector<SHit> g_shits;
enum { SH_ROUTE = 1, SH_TOGGLE, SH_OPT, SH_ACTION, SH_ACCENT, SH_CHOICE, SH_OPTPICK, SH_WALL, SH_LOGOUT };
// Settings toggle-switch slide animation (knob position + track color), keyed
// by pref key so multiple toggles tapped in quick succession animate
// independently. Timer 9 (16ms) drives it and self-kills once all finish —
// settings has no continuous repaint loop the way the call stage does.
struct ToggleAnim { ULONGLONG start; bool from; };
std::map<std::string, ToggleAnim> g_toggleAnims;
struct SSlider { RECT track; std::string key; double mn, mx; bool isFloat; std::wstring suffix; };
std::vector<SSlider> g_ssliders;
bool g_setSliderDrag = false; SSlider g_setDragSlider{};
std::map<std::string, std::string> g_prefs; bool g_prefsLoaded = false;

// This device is blocked from the app until a trusted device approves it.
bool e2eGated() { return g_e2eStatus == "generating" || g_e2eStatus == "pending" || g_e2eStatus == "revoked" || g_e2eStatus == "init"; }

// Home-screen layout rects (recomputed in layoutHome()). Three columns:
// nav rail | conversation sidebar | chat pane.
RECT g_railR{}, g_sideR{}, g_sideHdrR{}, g_mainR{}, g_chatHdrR{}, g_msgViewR{},
     g_composeR{}, g_sendR{}, g_logoutR{}, g_callR{}, g_videoR{}, g_logoBtnR{},
     g_newChatR{}, g_newGroupR{};
std::vector<RECT> g_chatRowR;
std::vector<RECT> g_railBtnR;  // 5 rail buttons

// Carries a message-load result back to the UI thread, tagged with the chat it
// was requested for so a stale load can't overwrite a newer selection.
struct MsgLoad { int chatIndex; std::vector<alline::Message> msgs; };
struct AvatarLoad { std::string url; std::unique_ptr<Bitmap> bmp; };
struct UserAvatar { std::string userLc; std::string url; };  // resolved peer avatar by username
// Result of a send: carries the envelope + plaintext so our own outgoing E2E
// message can be shown locally (this device may be `pending` and unable to
// decrypt what it just wrapped for the peer's trusted devices).
struct SentInfo { bool ok; int idx; std::string envelope; std::wstring plain; };

// ── Bootstrap Icons (exact paths copied from the web app's index.html) ───────
namespace bi {
const char* chat     = "m2.165 15.803.02-.004c1.83-.363 2.948-.842 3.468-1.105A9 9 0 0 0 8 14.5c4.418 0 8-3.134 8-7s-3.582-7-8-7-8 3.134-8 7c0 1.76.743 3.37 1.97 4.6a10.4 10.4 0 0 1-.524 2.318l-.003.011a11 11 0 0 1-.244.637c-.079.186.074.394.273.362a22 22 0 0 0 .693-.125z";
const char* people   = "M15 14s1 0 1-1-1-4-5-4-5 3-5 4 1 1 1 1zm-7.978-1L7 12.996c.001-.264.167-1.03.76-1.72C8.312 10.629 9.282 10 11 10c1.717 0 2.687.63 3.24 1.276.593.69.758 1.457.76 1.72l-.008.002-.014.002zM11 7a2 2 0 1 0 0-4 2 2 0 0 0 0 4m3-2a3 3 0 1 1-6 0 3 3 0 0 1 6 0M6.936 9.28a6 6 0 0 0-1.23-.247A7 7 0 0 0 5 9c-4 0-5 3-5 4q0 1 1 1h4.216A2.24 2.24 0 0 1 5 13c0-1.01.377-2.042 1.09-2.904.243-.294.526-.569.846-.816M4.92 10A5.5 5.5 0 0 0 4 13H1c0-.26.164-1.03.76-1.724.545-.636 1.492-1.256 3.16-1.275ZM1.5 5.5a3 3 0 1 1 6 0 3 3 0 0 1-6 0m3-2a2 2 0 1 0 0 4 2 2 0 0 0 0-4";
const char* compass  = "M8 16.016a7.5 7.5 0 0 0 1.962-14.74A1 1 0 0 0 9 0H7a1 1 0 0 0-.962 1.276A7.5 7.5 0 0 0 8 16.016m6.5-7.5a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0M6.94 7.44l4.95-2.83-2.83 4.95-4.95 2.83z";
const char* gear     = "M8 4.754a3.246 3.246 0 1 0 0 6.492 3.246 3.246 0 0 0 0-6.492M5.754 8a2.246 2.246 0 1 1 4.492 0 2.246 2.246 0 0 1-4.492 0M9.796 1.343c-.527-1.79-3.065-1.79-3.592 0l-.094.319a.873.873 0 0 1-1.255.52l-.292-.16c-1.64-.892-3.433.902-2.54 2.541l.159.292a.873.873 0 0 1-.52 1.255l-.319.094c-1.79.527-1.79 3.065 0 3.592l.319.094a.873.873 0 0 1 .52 1.255l-.16.292c-.892 1.64.901 3.434 2.541 2.54l.292-.159a.873.873 0 0 1 1.255.52l.094.319c.527 1.79 3.065 1.79 3.592 0l.094-.319a.873.873 0 0 1 1.255-.52l.292.16c1.64.893 3.434-.902 2.54-2.541l-.159-.292a.873.873 0 0 1 .52-1.255l.319-.094c1.79-.527 1.79-3.065 0-3.592l-.319-.094a.873.873 0 0 1-.52-1.255l.16-.292c.893-1.64-.902-3.433-2.541-2.54l-.292.159a.873.873 0 0 1-1.255-.52z";
const char* person   = "M8 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6m2-3a2 2 0 1 1-4 0 2 2 0 0 1 4 0m4 8c0 1-1 1-1 1H3s-1 0-1-1 1-4 6-4 6 3 6 4m-1-.004c-.001-.246-.154-.986-.832-1.664C11.516 10.68 10.289 10 8 10s-3.516.68-4.168 1.332c-.678.678-.83 1.418-.832 1.664z";
const char* pencil   = "M15.502 1.94a.5.5 0 0 1 0 .706L14.459 3.69l-2-2L13.502.646a.5.5 0 0 1 .707 0l1.293 1.293zm-1.75 2.456-2-2L4.939 9.21a.5.5 0 0 0-.121.196l-.805 2.414a.25.25 0 0 0 .316.316l2.414-.805a.5.5 0 0 0 .196-.12l6.813-6.814z";
const char* telephone= "M3.654 1.328a.678.678 0 0 0-1.015-.063L1.605 2.3c-.483.484-.661 1.169-.45 1.77a17.6 17.6 0 0 0 4.168 6.608 17.6 17.6 0 0 0 6.608 4.168c.601.211 1.286.033 1.77-.45l1.034-1.034a.678.678 0 0 0-.063-1.015l-2.307-1.794a.68.68 0 0 0-.58-.122l-2.19.547a1.75 1.75 0 0 1-1.657-.459L5.482 8.062a1.75 1.75 0 0 1-.46-1.657l.548-2.19a.68.68 0 0 0-.122-.58z";
const char* video    = "M0 5a2 2 0 0 1 2-2h7.5a2 2 0 0 1 1.983 1.738l3.11-1.382A1 1 0 0 1 16 4.269v7.462a1 1 0 0 1-1.406.913l-3.111-1.382A2 2 0 0 1 9.5 13H2a2 2 0 0 1-2-2z";
const char* send     = "M15.854.146a.5.5 0 0 1 .11.54l-5.819 14.547a.75.75 0 0 1-1.329.124l-3.178-4.995L.643 7.184a.75.75 0 0 1 .124-1.33L15.314.037a.5.5 0 0 1 .54.11ZM6.636 10.07l2.761 4.338L14.13 2.576zm6.787-8.201L1.591 6.602l4.339 2.76z";
const char* search   = "M11.742 10.344a6.5 6.5 0 1 0-1.397 1.398h-.001q.044.06.098.115l3.85 3.85a1 1 0 0 0 1.415-1.414l-3.85-3.85a1 1 0 0 0-.115-.1zM12 6.5a5.5 5.5 0 1 1-11 0 5.5 5.5 0 0 1 11 0";
const char* back     = "M11.354 1.646a.5.5 0 0 1 0 .708L5.707 8l5.647 5.646a.5.5 0 0 1-.708.708l-6-6a.5.5 0 0 1 0-.708l6-6a.5.5 0 0 1 .708 0";
const char* x_lg     = "M2.146 2.854a.5.5 0 1 1 .708-.708L8 7.293l5.146-5.147a.5.5 0 0 1 .708.708L8.707 8l5.147 5.146a.5.5 0 0 1-.708.708L8 8.707l-5.146 5.147a.5.5 0 0 1-.708-.708L7.293 8z";
// mic-fill (two subpaths of the same fill, concatenated).
const char* mic      = "M5 3a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0z M3.5 6.5A.5.5 0 0 1 4 7v1a4 4 0 0 0 8 0V7a.5.5 0 0 1 1 0v1a5 5 0 0 1-4.5 4.975V15h3a.5.5 0 0 1 0 1h-7a.5.5 0 0 1 0-1h3v-2.025A5 5 0 0 1 3 8V7a.5.5 0 0 1 .5-.5";
// mic-mute-fill (two subpaths concatenated).
const char* mic_mute = "M13 8c0 .564-.094 1.107-.266 1.613l-.814-.814A4 4 0 0 0 12 8V7a.5.5 0 0 1 1 0zm-5 4c.818 0 1.578-.245 2.212-.667l.718.719a5 5 0 0 1-2.43.923V15h3a.5.5 0 0 1 0 1h-7a.5.5 0 0 1 0-1h3v-2.025A5 5 0 0 1 3 8V7a.5.5 0 0 1 1 0v1a4 4 0 0 0 4 4m3-9v4.879l-1-1V3a2 2 0 0 0-3.997-.118l-.845-.845A3.001 3.001 0 0 1 11 3 M9.486 10.607l-5-5C4.181 6.02 4 6.49 4 7v1a4 4 0 0 0 5.486 2.607M1.146.646a.5.5 0 0 1 .708 0l14 14a.5.5 0 0 1-.708.708l-14-14a.5.5 0 0 1 0-.708";
// ── Settings tile icons (exact Bootstrap Icons, copied from the web SET_ICONS) ──
const char* chat_dots = "M16 8c0 3.866-3.582 7-8 7a9 9 0 0 1-2.347-.306c-.584.296-1.925.864-4.181 1.234-.2.032-.352-.176-.273-.362.354-.836.674-1.95.77-2.966C.744 11.37 0 9.76 0 8c0-3.866 3.582-7 8-7s8 3.134 8 7M5 8a1 1 0 1 0-2 0 1 1 0 0 0 2 0m4 0a1 1 0 1 0-2 0 1 1 0 0 0 2 0m3 1a1 1 0 1 0 0-2 1 1 0 0 0 0 2";
const char* bell     = "M8 16a2 2 0 0 0 2-2H6a2 2 0 0 0 2 2m.995-14.901a1 1 0 1 0-1.99 0A5 5 0 0 0 3 6c0 1.098-.5 6-2 7h14c-1.5-1-2-5.902-2-7 0-2.42-1.72-4.44-4.005-4.901";
const char* palette  = "M12.433 10.07C14.133 10.585 16 11.15 16 8a8 8 0 1 0-8 8c1.996 0 1.826-1.504 1.649-3.08-.124-1.101-.252-2.237.351-2.92.465-.527 1.42-.237 2.433.07M8 5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3m4.5 3a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3M5 6.5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0m.5 6.5a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3";
const char* storage  = "M0 10a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v1a2 2 0 0 1-2 2H2a2 2 0 0 1-2-2zm2.5 1a.5.5 0 1 0 0-1 .5.5 0 0 0 0 1m2 0a.5.5 0 1 0 0-1 .5.5 0 0 0 0 1M.91 7.204A3 3 0 0 1 2 7h12c.384 0 .752.072 1.09.204l-1.867-3.422A1.5 1.5 0 0 0 11.906 3H4.094a1.5 1.5 0 0 0-1.317.782z";
const char* play     = "M16 8A8 8 0 1 1 0 8a8 8 0 0 1 16 0M6.79 5.093A.5.5 0 0 0 6 5.5v5a.5.5 0 0 0 .79.407l3.5-2.5a.5.5 0 0 0 0-.814z";
const char* lock     = "M8 1a2 2 0 0 1 2 2v4H6V3a2 2 0 0 1 2-2m3 6V3a3 3 0 0 0-6 0v4a2 2 0 0 0-2 2v5a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2";
const char* shield   = "M5.072.56C6.157.265 7.31 0 8 0s1.843.265 2.928.56c1.11.3 2.229.655 2.887.87a1.54 1.54 0 0 1 1.044 1.262c.596 4.477-.787 7.795-2.465 9.99a11.8 11.8 0 0 1-2.517 2.453 7 7 0 0 1-1.048.625c-.28.132-.581.24-.829.24s-.548-.108-.829-.24a7 7 0 0 1-1.048-.625 11.8 11.8 0 0 1-2.517-2.453C1.928 10.487.545 7.169 1.141 2.692A1.54 1.54 0 0 1 2.185 1.43 63 63 0 0 1 5.072.56";
const char* devices  = "M3 2a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2zm6 11a1 1 0 1 0-2 0 1 1 0 0 0 2 0";
const char* help     = "M16 8A8 8 0 1 1 0 8a8 8 0 0 1 16 0M5.496 6.033h.825c.138 0 .248-.113.266-.25.09-.656.54-1.134 1.342-1.134.686 0 1.314.343 1.314 1.168 0 .635-.374.927-.965 1.371-.673.489-1.206 1.06-1.168 1.987l.003.217a.25.25 0 0 0 .25.246h.811a.25.25 0 0 0 .25-.25v-.105c0-.718.273-.927 1.01-1.486.609-.463 1.244-.977 1.244-2.056 0-1.511-1.276-2.241-2.673-2.241-1.267 0-2.655.59-2.75 2.286a.237.237 0 0 0 .241.247m2.325 6.443c.61 0 1.029-.394 1.029-.927 0-.552-.42-.94-1.029-.94-.584 0-1.009.388-1.009.94 0 .533.425.927 1.01.927z";
const char* feedback = "M8 15c4.418 0 8-3.134 8-7s-3.582-7-8-7-8 3.134-8 7c0 1.76.743 3.37 1.97 4.6-.097 1.016-.417 2.13-.771 2.966-.079.186.074.394.273.362 2.256-.37 3.597-.938 4.18-1.234A9 9 0 0 0 8 15m0-9.007c1.664-1.711 5.825 1.283 0 5.132-5.825-3.85-1.664-6.843 0-5.132";
const char* doc      = "M9.293 0H4a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2V4.707A1 1 0 0 0 13.707 4L10 .293A1 1 0 0 0 9.293 0M9.5 3.5v-2l3 3h-2a1 1 0 0 1-1-1M4.5 9a.5.5 0 0 1 0-1h7a.5.5 0 0 1 0 1zM4 10.5a.5.5 0 0 1 .5-.5h7a.5.5 0 0 1 0 1h-7a.5.5 0 0 1-.5-.5m.5 2.5a.5.5 0 0 1 0-1h4a.5.5 0 0 1 0 1z";
const char* policy   = "M8 0c-.69 0-1.843.265-2.928.56-1.11.3-2.229.655-2.887.87a1.54 1.54 0 0 0-1.044 1.262c-.596 4.477.787 7.795 2.465 9.99a11.8 11.8 0 0 0 2.517 2.453c.386.273.744.482 1.048.625.28.132.581.24.829.24s.548-.108.829-.24a7 7 0 0 0 1.048-.625 11.8 11.8 0 0 0 2.517-2.453c1.678-2.195 3.061-5.513 2.465-9.99a1.54 1.54 0 0 0-1.044-1.263 63 63 0 0 0-2.887-.87C9.843.266 8.69 0 8 0m0 5a1.5 1.5 0 0 1 .5 2.915l.385 1.99a.5.5 0 0 1-.491.595h-.788a.5.5 0 0 1-.49-.595l.384-1.99A1.5 1.5 0 0 1 8 5";
// chevron-right (row disclosure) + check2 (option-picker selection tick).
const char* chevron  = "M4.646 1.646a.5.5 0 0 1 .708 0l6 6a.5.5 0 0 1 0 .708l-6 6a.5.5 0 0 1-.708-.708L10.293 8 4.646 2.354a.5.5 0 0 1 0-.708";
const char* check    = "M13.854 3.646a.5.5 0 0 1 0 .708l-7 7a.5.5 0 0 1-.708 0l-3.5-3.5a.5.5 0 1 1 .708-.708L6.5 10.293l6.646-6.647a.5.5 0 0 1 .708 0";
// Profile-panel action icons (Bootstrap Icons: slash-circle, person-plus, box-arrow-right).
const char* block    = "M8 15A7 7 0 1 1 8 1a7 7 0 0 1 0 14m0 1A8 8 0 1 0 8 0a8 8 0 0 0 0 16 M4.646 4.646a.5.5 0 0 1 .708 0l6 6a.5.5 0 0 1-.708.708l-6-6a.5.5 0 0 1 0-.708";
const char* personadd= "M6 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6m-5 6s-1 0-1-1 1-4 6-4 6 3 6 4-1 1-1 1zm10-7a.5.5 0 0 1 .5.5V8h1.5a.5.5 0 0 1 0 1H12v1.5a.5.5 0 0 1-1 0V9H9.5a.5.5 0 0 1 0-1H11V6.5a.5.5 0 0 1 .5-.5";
const char* leave    = "M10 12.5a.5.5 0 0 1-.5.5h-8a.5.5 0 0 1-.5-.5v-9a.5.5 0 0 1 .5-.5h8a.5.5 0 0 1 .5.5v2a.5.5 0 0 0 1 0v-2A1.5 1.5 0 0 0 9.5 2h-8A1.5 1.5 0 0 0 0 3.5v9A1.5 1.5 0 0 0 1.5 14h8a1.5 1.5 0 0 0 1.5-1.5v-2a.5.5 0 0 0-1 0z M15.854 8.354a.5.5 0 0 0 0-.708l-3-3a.5.5 0 0 0-.708.708L14.293 7.5H5.5a.5.5 0 0 0 0 1h8.793l-2.147 2.146a.5.5 0 0 0 .708.708z";
// Group-call stage icons (Bootstrap Icons: arrows-fullscreen, fullscreen-exit,
// three-dots-vertical, display).
const char* fullscreen = "M5.828 10.172a.5.5 0 0 0-.707 0l-4.096 4.096V11.5a.5.5 0 0 0-1 0v3.975a.5.5 0 0 0 .5.5H4.5a.5.5 0 0 0 0-1H1.732l4.096-4.096a.5.5 0 0 0 0-.707m4.344 0a.5.5 0 0 1 .707 0l4.096 4.096V11.5a.5.5 0 1 1 1 0v3.975a.5.5 0 0 1-.5.5H11.5a.5.5 0 0 1 0-1h2.768l-4.096-4.096a.5.5 0 0 1 0-.707m0-4.344a.5.5 0 0 0 .707 0l4.096-4.096V4.5a.5.5 0 1 0 1 0V.525a.5.5 0 0 0-.5-.5H11.5a.5.5 0 0 0 0 1h2.768l-4.096 4.096a.5.5 0 0 0 0 .707m-4.344 0a.5.5 0 0 1-.707 0L1.025 1.732V4.5a.5.5 0 0 1-1 0V.525a.5.5 0 0 1 .5-.5H4.5a.5.5 0 0 1 0 1H1.732l4.096 4.096a.5.5 0 0 1 0 .707";
const char* fullscreen_exit = "M5.5 0a.5.5 0 0 1 .5.5v4A1.5 1.5 0 0 1 4.5 6h-4a.5.5 0 0 1 0-1h4a.5.5 0 0 0 .5-.5v-4a.5.5 0 0 1 .5-.5m5 0a.5.5 0 0 1 .5.5v4a.5.5 0 0 0 .5.5h4a.5.5 0 0 1 0 1h-4A1.5 1.5 0 0 1 10 4.5v-4a.5.5 0 0 1 .5-.5M0 10.5a.5.5 0 0 1 .5-.5h4A1.5 1.5 0 0 1 6 11.5v4a.5.5 0 0 1-1 0v-4a.5.5 0 0 0-.5-.5h-4a.5.5 0 0 1-.5-.5m10 1a1.5 1.5 0 0 1 1.5-1.5h4a.5.5 0 0 1 0 1h-4a.5.5 0 0 0-.5.5v4a.5.5 0 0 1-1 0z";
const char* three_dots = "M9.5 13a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0m0-5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0m0-5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0";
const char* display  = "M0 4s0-2 2-2h12s2 0 2 2v6s0 2-2 2h-4q0 1 .25 1.5H11a.5.5 0 0 1 0 1H5a.5.5 0 0 1 0-1h.75Q6 13 6 12H2s-2 0-2-2zm1.398-.855a.76.76 0 0 0-.254.302A1.5 1.5 0 0 0 1 4.01V10c0 .325.078.502.145.602q.105.156.302.254a1.5 1.5 0 0 0 .538.143L2.01 11H14c.325 0 .502-.078.602-.145a.76.76 0 0 0 .254-.302 1.5 1.5 0 0 0 .143-.538L15 9.99V4c0-.325-.078-.502-.145-.602a.76.76 0 0 0-.302-.254A1.5 1.5 0 0 0 14.01 3H2c-.325 0-.502.078-.602.145";
}  // namespace bi

std::map<std::string, std::unique_ptr<Bitmap>> g_iconCache;
std::map<std::string, std::unique_ptr<Bitmap>> g_avatarCache;  // url -> circular bitmap
std::map<std::wstring, std::unique_ptr<Bitmap>> g_fallbackCache;  // initial-letter avatars
std::set<std::string> g_avatarPending;
// Authoritative peer avatar URL resolved by username (via /search), for DM peers
// whose /chats row carried no avatar — mirrors web's resolveAvatar so we show the
// real photo instead of an initial-letter fallback. "" = looked up, none set.
std::map<std::string, std::string> g_userAvatarUrl;
std::set<std::string> g_userAvatarPending;

// Cached, already-ellipsized sidebar row text so scrolling never re-measures.
struct RowText { std::wstring title, last, time; };
std::vector<RowText> g_rowText; int g_rowTextW = -1; bool g_rowTextDirty = true;
// Fully pre-rendered row bitmaps — scrolling the list is then just blits.
std::vector<std::unique_ptr<Bitmap>> g_rowBmp; int g_rowBmpW = -1, g_rowBmpH = -1;

// Persistent double-buffer (recreated only on resize) so paints don't allocate
// a full-window DIB every frame.
HDC g_memDC = nullptr; HBITMAP g_memBmp = nullptr, g_memOld = nullptr; int g_memW = 0, g_memH = 0;
// Pre-rendered chat backdrop (doodle baked once, then blitted each frame).
std::unique_ptr<Bitmap> g_bgCache; int g_bgW = 0, g_bgH = 0;
Color g_wallColor(255, 250, 250, 252);   // chat wallpaper base (Chat Settings → Chat wallpaper)
// Spell-check cache: recomputed only when the compose text changes.
std::wstring g_spellText; std::vector<std::pair<int, int>> g_spellRanges;
// Cached message layout so scrolling doesn't re-measure every frame.
struct Laid {
  std::wstring text; bool mine; REAL w, h;
  int mtype = 0;                 // 0=text 1=image 2=video 3=file 4=voice
  int special = 0;               // 0=bubble, 1=center system pill, 2=encrypted intro, 3=date/time separator
  std::string murl; std::wstring mcaption, mname;
  REAL imgW = 0, imgH = 0, capH = 0;
  long long mdur = 0;            // voice duration (ms)
  int textSz = 0;              // override text px size (0 = default); >0 for emoji-only
  int msgIdx = -1;              // index into g_msgs (for right-click actions)
  bool deleted = false; bool edited = false;
  std::wstring replySender, replyText; REAL replyH = 0;   // reply quote
  std::wstring timeStr;        // per-message time label ("Show message timestamps")
};

// Right-click message menu + reply/edit/forward state.
struct MsgHit { RECT r; int msgIdx; };
std::vector<MsgHit> g_msgHitRects;      // message bubble rects (for right-click)
bool g_menuOpen = false; int g_menuMsg = -1;
POINT g_menuAnchor{}; unsigned long long g_menuTick = 0;
struct MenuItem { std::wstring label; int action; bool danger; };  // action: 0 reply 1 copy 2 forward 3 edit 4 delete
std::vector<MenuItem> g_menuItems; std::vector<RECT> g_menuItemR; RECT g_menuR{}; int g_menuHover = -1;
bool g_replyActive = false; std::string g_replyId, g_replySender; std::wstring g_replyText;
bool g_editActive = false; std::string g_editId;
RECT g_replyCancelR{}, g_replyBannerR{};   // reply/edit banner + its ✕
bool g_fwdOpen = false; std::string g_fwdPayload;   // text/payload to forward
std::vector<RECT> g_fwdRowR; std::vector<int> g_fwdMap; RECT g_fwdPanelR{}; int g_fwdHover = -1;
// ── Profile / info panel (tap the chat header) — left-side sidebar overlay ──
bool g_profileOpen = false, g_profileBlocked = false;
int g_pfScroll = 0, g_pfMaxScroll = 0, g_pfHoverTile = -1;
struct SharedMedia { std::string url; bool video; };
std::vector<SharedMedia> g_sharedMedia;
RECT g_pfPanelR{}, g_pfCloseR{}, g_pfTileR[4]{}, g_pfSecR{};
std::vector<RECT> g_pfMediaR;
std::vector<Laid> g_laid; int g_laidW = -1; REAL g_laidTotal = 0; bool g_laidDirty = true;
// Rise-in animation for a freshly-arrived message (not the initial bulk load).
size_t g_lastKnownMsgCount = 0; int g_newMsgAnimIdx = -1; ULONGLONG g_newMsgAnimStart = 0;
bool g_laidStatus = false;  // reserve space under the newest own bubble for a Delivered/Queued/Read label
int g_statusLaidIdx = -1;   // index in g_laid of the bubble that carries the status label
// Ephemeral centered service notices (mute, X left, You added …) for the open chat.
struct LocalNotice { long long ts; std::wstring text; };
std::vector<LocalNotice> g_localNotices;
std::wstring g_pendingAddNotice;   // "You added … to the group", surfaced when the add succeeds
// Delivered/Queued/Read status crossfade.
std::wstring g_statusShown; unsigned long long g_statusTick = 0; RECT g_msgStatusR{};
struct ReadEvt { std::string reader, readAt; };  // marshalled from the messages_read socket event

// Two modes share the same card: Sign In and Create Account. The fields are
// data-driven so the same paint/input code serves both.
enum class Mode { Login, Register };
Mode g_mode = Mode::Login;

struct FieldDef { const wchar_t* label; const wchar_t* placeholder; bool password; };
std::vector<FieldDef> g_fields;   // definitions for the current mode
std::vector<std::wstring> g_vals; // text entered per field
std::vector<RECT> g_fieldR;       // laid-out rects per field
std::vector<int>  g_labelY;       // label baseline per field

int g_active = 0, g_caret = 0;    // active field index (-1 = none)
bool g_caretOn = true;
bool g_btnHot = false, g_btnDown = false, g_busy = false;

RECT g_card{}, g_logoR{}, g_btnR{}, g_createR{};
int g_subY = 0, g_footY = 0;

void buildFields() {
  if (g_mode == Mode::Login) {
    g_fields = {
      { L"Email or username", L"you@example.com", false },
      { L"Password",          L"Password",        true  },
    };
  } else {
    g_fields = {
      { L"Username",         L"yourname",              false },
      { L"Email",            L"you@example.com",       false },
      { L"Phone (optional)", L"+1 555 000 0000",       false },
      { L"Password",         L"At least 6 characters", true  },
    };
  }
  g_vals.assign(g_fields.size(), L"");
  g_active = 0; g_caret = 0;
}

int S(int px) { return ::MulDiv(px, g_dpi, 96); }

// Design-token scales — named semantic sizes on top of S(), for new UI code to
// reach for instead of another ad hoc literal. Not a retrofit of the ~9000
// existing S(N) call sites (churn with no behavior change isn't worth the
// diff); introduced here alongside its first real consumers (the hover-tint
// insets/radii added this pass).
namespace Space { int xs() { return S(2); } int sm() { return S(4); } int md() { return S(8); } int lg() { return S(12); } int xl() { return S(16); } }
namespace Radius { int sm() { return S(8); } int md() { return S(10); } int lg() { return S(14); } int xl() { return S(18); } }

std::wstring exeDir() {
  wchar_t path[MAX_PATH]; ::GetModuleFileNameW(nullptr, path, MAX_PATH);
  std::wstring p(path); return p.substr(0, p.find_last_of(L"\\/"));
}
std::wstring widen(const std::string& s) {
  if (s.empty()) return {};
  int n = ::MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), nullptr, 0);
  std::wstring w(n, L'\0'); ::MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), w.data(), n); return w;
}
std::string narrow(const std::wstring& w) {
  if (w.empty()) return {};
  int n = ::WideCharToMultiByte(CP_UTF8, 0, w.data(), (int)w.size(), nullptr, 0, nullptr, nullptr);
  std::string s(n, '\0'); ::WideCharToMultiByte(CP_UTF8, 0, w.data(), (int)w.size(), s.data(), n, nullptr, nullptr); return s;
}

// ── on-disk cache (%LOCALAPPDATA%\AllineChat) ────────────────────────────────
std::wstring cacheDir() {
  wchar_t* base = _wgetenv(L"LOCALAPPDATA");
  std::wstring d = (base && *base) ? std::wstring(base) : exeDir();
  d += L"\\AllineChat"; ::CreateDirectoryW(d.c_str(), nullptr);
  return d;
}
std::wstring avatarDir() {
  std::wstring d = cacheDir() + L"\\avatars"; ::CreateDirectoryW(d.c_str(), nullptr);
  return d;
}
bool writeFileBytes(const std::wstring& path, const std::string& data) {
  std::ofstream f(path, std::ios::binary | std::ios::trunc);
  if (!f) return false; f.write(data.data(), (std::streamsize)data.size()); return true;
}
std::string readFileBytes(const std::wstring& path) {
  std::ifstream f(path, std::ios::binary);
  if (!f) return {}; return std::string((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}
// Total bytes of a directory's files (one level deep is enough for our caches).
unsigned long long dirSizeBytes(const std::wstring& dir) {
  unsigned long long total = 0;
  WIN32_FIND_DATAW fd; HANDLE h = ::FindFirstFileW((dir + L"\\*").c_str(), &fd);
  if (h == INVALID_HANDLE_VALUE) return 0;
  do {
    if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) continue;
    total += ((unsigned long long)fd.nFileSizeHigh << 32) | fd.nFileSizeLow;
  } while (::FindNextFileW(h, &fd));
  ::FindClose(h);
  return total;
}
void deleteDirFiles(const std::wstring& dir) {
  WIN32_FIND_DATAW fd; HANDLE h = ::FindFirstFileW((dir + L"\\*").c_str(), &fd);
  if (h == INVALID_HANDLE_VALUE) return;
  do {
    if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) continue;
    ::DeleteFileW((dir + L"\\" + fd.cFileName).c_str());
  } while (::FindNextFileW(h, &fd));
  ::FindClose(h);
}
std::wstring humanBytes(unsigned long long b) {
  const wchar_t* u[] = { L"B", L"KB", L"MB", L"GB" };
  double v = (double)b; int i = 0;
  while (v >= 1024.0 && i < 3) { v /= 1024.0; ++i; }
  wchar_t buf[32]; swprintf(buf, 32, i == 0 ? L"%.0f %ls" : L"%.1f %ls", v, u[i]); return buf;
}
// On-disk cache: cached avatars + downloaded voice notes in %TEMP%.
unsigned long long tempVoiceBytes() {
  wchar_t tmp[MAX_PATH]; ::GetTempPathW(MAX_PATH, tmp);
  unsigned long long total = 0;
  WIN32_FIND_DATAW fd; HANDLE h = ::FindFirstFileW((std::wstring(tmp) + L"alline_v_*.wav").c_str(), &fd);
  if (h != INVALID_HANDLE_VALUE) { do { total += ((unsigned long long)fd.nFileSizeHigh << 32) | fd.nFileSizeLow; } while (::FindNextFileW(h, &fd)); ::FindClose(h); }
  return total;
}
unsigned long long cacheSizeBytes() { return dirSizeBytes(avatarDir()) + tempVoiceBytes(); }
// Total bytes of files in a directory matching a wildcard (one level).
unsigned long long globBytes(const std::wstring& dir, const std::wstring& pat) {
  unsigned long long total = 0;
  WIN32_FIND_DATAW fd; HANDLE h = ::FindFirstFileW((dir + L"\\" + pat).c_str(), &fd);
  if (h != INVALID_HANDLE_VALUE) { do { if (!(fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY)) total += ((unsigned long long)fd.nFileSizeHigh << 32) | fd.nFileSizeLow; } while (::FindNextFileW(h, &fd)); ::FindClose(h); }
  return total;
}
// Cached chat list + per-chat message history on disk.
unsigned long long chatDataBytes() {
  std::wstring d = cacheDir();
  return globBytes(d, L"chats.json") + globBytes(d, L"msg_*.json");
}
// Drop every cached image (disk + memory) so chats reload fresh.
void clearAppCache() {
  deleteDirFiles(avatarDir());
  wchar_t tmp[MAX_PATH]; ::GetTempPathW(MAX_PATH, tmp);
  WIN32_FIND_DATAW fd; HANDLE h = ::FindFirstFileW((std::wstring(tmp) + L"alline_v_*.wav").c_str(), &fd);
  if (h != INVALID_HANDLE_VALUE) { do { ::DeleteFileW((std::wstring(tmp) + fd.cFileName).c_str()); } while (::FindNextFileW(h, &fd)); ::FindClose(h); }
  g_avatarCache.clear(); g_mediaCache.clear(); g_rowBmp.clear();
}
// Delete the cached chat list + message history (kept on the server; the app
// re-fetches on next open). Session, settings, and device keys are preserved.
void clearChatCache() {
  std::wstring d = cacheDir();
  ::DeleteFileW((d + L"\\chats.json").c_str());
  WIN32_FIND_DATAW fd; HANDLE h = ::FindFirstFileW((d + L"\\msg_*.json").c_str(), &fd);
  if (h != INVALID_HANDLE_VALUE) { do { ::DeleteFileW((d + L"\\" + fd.cFileName).c_str()); } while (::FindNextFileW(h, &fd)); ::FindClose(h); }
}
// Where Save-to-gallery writes (Pictures\Alline Chat).
std::wstring downloadsDir() {
  wchar_t pics[MAX_PATH];
  if (::SHGetFolderPathW(nullptr, CSIDL_MYPICTURES, nullptr, 0, pics) != S_OK) return cacheDir();
  return std::wstring(pics) + L"\\Alline Chat";
}

// Filesystem-safe key (FNV-1a) for an arbitrary string (avatar URL / chat id).
std::wstring hashKey(const std::string& s) {
  unsigned long long h = 1469598103934665603ULL;
  for (unsigned char c : s) { h ^= c; h *= 1099511628211ULL; }
  wchar_t buf[24]; swprintf(buf, 24, L"%016llx", h); return buf;
}

// ── persistence: session, conversation list, and per-chat message history ────
void saveSession() {
  json j; j["token"] = g_api.token(); j["username"] = narrow(g_me);
  writeFileBytes(cacheDir() + L"\\session.json", j.dump());
}
void clearSession() { ::DeleteFileW((cacheDir() + L"\\session.json").c_str()); }
bool loadSession() {
  std::string s = readFileBytes(cacheDir() + L"\\session.json");
  if (s.empty()) return false;
  json j = json::parse(s, nullptr, false);
  if (!j.is_object()) return false;
  std::string tok = j.value("token", std::string()), un = j.value("username", std::string());
  if (tok.empty() || un.empty()) return false;
  g_api.set_token(tok); g_api.set_username(un); g_me = widen(un);
  return true;
}

void saveChatsCache() {
  json arr = json::array();
  for (const auto& c : g_chats)
    arr.push_back({ {"id", c.id}, {"name", c.name}, {"displayName", c.displayName},
                    {"lastMessage", c.lastMessage}, {"time", c.time}, {"lastTimestamp", c.lastTimestamp},
                    {"avatar", c.avatar}, {"isGroup", c.isGroup}, {"isChannel", c.isChannel}, {"status", c.status} });
  writeFileBytes(cacheDir() + L"\\chats.json", arr.dump());
}
std::vector<alline::Chat> loadChatsCache() {
  std::vector<alline::Chat> out;
  std::string s = readFileBytes(cacheDir() + L"\\chats.json");
  if (s.empty()) return out;
  json j = json::parse(s, nullptr, false);
  if (!j.is_array()) return out;
  for (const auto& c : j) {
    alline::Chat ch;
    ch.id = c.value("id", std::string()); ch.name = c.value("name", std::string());
    ch.displayName = c.value("displayName", std::string()); ch.lastMessage = c.value("lastMessage", std::string());
    ch.time = c.value("time", std::string()); ch.lastTimestamp = c.value("lastTimestamp", std::string());
    ch.avatar = c.value("avatar", std::string()); ch.isGroup = c.value("isGroup", false);
    ch.isChannel = c.value("isChannel", false); ch.status = c.value("status", std::string());
    out.push_back(std::move(ch));
  }
  return out;
}

void saveMsgsCache(const std::string& chatId, const std::vector<alline::Message>& msgs) {
  json arr = json::array();
  for (const auto& m : msgs)
    arr.push_back({ {"id", m.id}, {"sender", m.sender}, {"recipient", m.recipient},
                    {"chatId", m.chatId}, {"text", m.text}, {"timestamp", m.timestamp} });
  writeFileBytes(cacheDir() + L"\\msg_" + hashKey(chatId) + L".json", arr.dump());
}
std::vector<alline::Message> loadMsgsCache(const std::string& chatId) {
  std::vector<alline::Message> out;
  std::string s = readFileBytes(cacheDir() + L"\\msg_" + hashKey(chatId) + L".json");
  if (s.empty()) return out;
  json j = json::parse(s, nullptr, false);
  if (!j.is_array()) return out;
  for (const auto& m : j) {
    alline::Message msg;
    msg.id = m.value("id", std::string()); msg.sender = m.value("sender", std::string());
    msg.recipient = m.value("recipient", std::string()); msg.chatId = m.value("chatId", std::string());
    msg.text = m.value("text", std::string()); msg.timestamp = m.value("timestamp", std::string());
    out.push_back(std::move(msg));
  }
  return out;
}


std::unique_ptr<Bitmap> rasterizeSvg(const std::wstring& file, int targetH) {
  std::string path = narrow(file);
  NSVGimage* img = nsvgParseFromFile(path.c_str(), "px", 96.0f);
  if (!img || img->width < 1.0f || img->height < 1.0f) { if (img) nsvgDelete(img); return nullptr; }
  float scale = (float)targetH / img->height;
  int w = (int)std::ceil(img->width * scale), h = (int)std::ceil(img->height * scale);
  std::vector<unsigned char> px((size_t)w * h * 4, 0);
  NSVGrasterizer* r = nsvgCreateRasterizer();
  nsvgRasterize(r, img, 0, 0, scale, px.data(), w, h, w * 4);
  nsvgDeleteRasterizer(r); nsvgDelete(img);
  auto bmp = std::make_unique<Bitmap>(w, h, PixelFormat32bppARGB);
  Rect rc(0, 0, w, h); BitmapData bd;
  if (bmp->LockBits(&rc, ImageLockModeWrite, PixelFormat32bppARGB, &bd) != Ok) return nullptr;
  for (int y = 0; y < h; ++y) {
    unsigned char* dst = (unsigned char*)bd.Scan0 + (size_t)y * bd.Stride;
    const unsigned char* src = px.data() + (size_t)y * w * 4;
    for (int x = 0; x < w; ++x) {
      dst[x*4+0] = src[x*4+2]; dst[x*4+1] = src[x*4+1]; dst[x*4+2] = src[x*4+0]; dst[x*4+3] = src[x*4+3];
    }
  }
  bmp->UnlockBits(&bd); return bmp;
}

std::unique_ptr<Bitmap> loadBitmapUnlocked(const std::wstring& path) {
  HANDLE f = ::CreateFileW(path.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
  if (f == INVALID_HANDLE_VALUE) return nullptr;
  DWORD sz = ::GetFileSize(f, nullptr);
  HGLOBAL hg = ::GlobalAlloc(GMEM_MOVEABLE, sz);
  if (!hg) { ::CloseHandle(f); return nullptr; }
  void* mem = ::GlobalLock(hg); DWORD rd = 0; ::ReadFile(f, mem, sz, &rd, nullptr); ::GlobalUnlock(hg); ::CloseHandle(f);
  IStream* st = nullptr;
  if (::CreateStreamOnHGlobal(hg, TRUE, &st) != S_OK) { ::GlobalFree(hg); return nullptr; }
  auto bmp = std::make_unique<Bitmap>(st); st->Release();
  if (bmp->GetLastStatus() != Ok) return nullptr;
  return bmp;
}

// Rasterize an in-memory SVG document (used for Bootstrap Icons) to a square
// px×px premultiplied bitmap. nsvgParse mutates its input, so we pass a copy.
std::unique_ptr<Bitmap> rasterizeSvgString(std::string svg, int px) {
  NSVGimage* img = nsvgParse(&svg[0], "px", 96.0f);
  if (!img || img->width < 1.0f) { if (img) nsvgDelete(img); return nullptr; }
  float scale = (float)px / img->width;
  std::vector<unsigned char> buf((size_t)px * px * 4, 0);
  NSVGrasterizer* r = nsvgCreateRasterizer();
  nsvgRasterize(r, img, 0, 0, scale, buf.data(), px, px, px * 4);
  nsvgDeleteRasterizer(r); nsvgDelete(img);
  auto bmp = std::make_unique<Bitmap>(px, px, PixelFormat32bppARGB);
  Rect rc(0, 0, px, px); BitmapData bd;
  if (bmp->LockBits(&rc, ImageLockModeWrite, PixelFormat32bppARGB, &bd) != Ok) return nullptr;
  for (int y = 0; y < px; ++y) {
    unsigned char* dst = (unsigned char*)bd.Scan0 + (size_t)y * bd.Stride;
    const unsigned char* src = buf.data() + (size_t)y * px * 4;
    for (int x = 0; x < px; ++x) {
      dst[x*4+0] = src[x*4+2]; dst[x*4+1] = src[x*4+1]; dst[x*4+2] = src[x*4+0]; dst[x*4+3] = src[x*4+3];
    }
  }
  bmp->UnlockBits(&bd); return bmp;
}

// Cached, colored Bootstrap Icon. Keyed by path+size+color. `evenodd` renders
// with the even-odd fill rule (icons whose counters are inner holes — chat dots,
// the play triangle, question/smile counters — need it, matching the web SVGs).
Bitmap* getIcon(const char* pathD, int px, const Color& c, bool evenodd = false) {
  char col[8]; sprintf(col, "#%02x%02x%02x", c.GetR(), c.GetG(), c.GetB());
  std::string key = std::string(pathD).substr(0, 24) + "|" + std::to_string(px) + col + (evenodd ? "e" : "");
  auto it = g_iconCache.find(key);
  if (it != g_iconCache.end()) return it->second.get();
  std::string svg = "<svg width=\"16\" height=\"16\" viewBox=\"0 0 16 16\"><path ";
  if (evenodd) svg += "fill-rule=\"evenodd\" ";
  svg += "fill=\""; svg += col; svg += "\" d=\""; svg += pathD; svg += "\"/></svg>";
  auto bmp = rasterizeSvgString(svg, px);
  Bitmap* raw = bmp.get();
  g_iconCache[key] = std::move(bmp);
  return raw;
}
void drawIcon(Graphics& g, const char* pathD, RECT box, const Color& c, bool evenodd = false) {
  int side = std::min(box.right - box.left, box.bottom - box.top);
  Bitmap* ic = getIcon(pathD, side, c, evenodd);
  if (!ic) return;
  int x = box.left + (box.right - box.left - side) / 2;
  int y = box.top + (box.bottom - box.top - side) / 2;
  g.DrawImage(ic, x, y, side, side);
}

struct LoginResult { bool success; std::wstring message; };

void addRoundRect(GraphicsPath& p, REAL x, REAL y, REAL w, REAL h, REAL r) {
  if (r * 2 > h) r = h / 2; if (r * 2 > w) r = w / 2;
  REAL d = r * 2;
  p.AddArc(x, y, d, d, 180, 90); p.AddArc(x + w - d, y, d, d, 270, 90);
  p.AddArc(x + w - d, y + h - d, d, d, 0, 90); p.AddArc(x, y + h - d, d, d, 90, 90);
  p.CloseFigure();
}
Color lerpColor(const Color& a, const Color& b, float t) {
  if (t <= 0.0f) return a; if (t >= 1.0f) return b;
  auto l8 = [&](BYTE x, BYTE y) { return (BYTE)(x + (y - x) * t); };
  return Color(l8(a.GetA(), b.GetA()), l8(a.GetR(), b.GetR()), l8(a.GetG(), b.GetG()), l8(a.GetB(), b.GetB()));
}
// App font is SF Pro (bundled san_francisco.ttf, matching the Android app); falls
// back to Segoe UI if the font file is missing. Loaded once into a GDI+ private
// collection.
const FontFamily* appFamily() {
  static bool tried = false;
  static FontFamily seg(L"Segoe UI");
  static FontFamily* sf = nullptr;       // SF Pro (bundled)
  static FontFamily* sfRound = nullptr;  // SF Pro Rounded (bundled)
  static Gdiplus::PrivateFontCollection* pfc = nullptr;
  // System-font families for the non-SF choices (kept alive for the process).
  static FontFamily serif(L"Georgia"), mono(L"Consolas");
  if (!tried) {
    tried = true;
    pfc = new Gdiplus::PrivateFontCollection();
    if (pfc->AddFontFile((exeDir() + L"\\san_francisco.ttf").c_str()) == Ok) {
      auto* fam = new FontFamily(L"SF Pro", pfc);
      if (fam->IsAvailable()) sf = fam; else delete fam;
    }
    if (pfc->AddFontFile((exeDir() + L"\\sf_rounded.ttf").c_str()) == Ok) {
      auto* fam = new FontFamily(L"SF Pro Rounded", pfc);
      if (fam->IsAvailable()) sfRound = fam; else delete fam;
    }
  }
  // Personalization → Font applies app-wide.
  if (g_fontChoice == 0) return &seg;                                   // System
  if (g_fontChoice == 1) return sfRound ? sfRound : (sf ? sf : &seg);  // Rounded (SF Pro Rounded)
  if (g_fontChoice == 2 && serif.IsAvailable()) return &serif;         // Serif
  if (g_fontChoice == 3 && mono.IsAvailable()) return &mono;           // Mono
  return sf ? sf : &seg;                                                // fallback (SF Pro)
}

// Cached by (pt, style, dpi, font-choice) — every text draw in the app builds
// its Font via this call, so reusing one GDI+ Font object per distinct size/
// weight/DPI/family combo (instead of constructing one from scratch each time)
// removes a real per-draw allocation+metrics-lookup cost. Map nodes are stable,
// so the returned reference stays valid even as new keys are inserted later;
// resetFontCaches() (font-choice changes) drops it along with the sibling
// DirectWrite/text-bitmap caches.
std::map<std::tuple<int, int, int, int>, std::unique_ptr<Font>> g_fontObjCache;
const Font& makeFont(int pt, int style) {
  auto key = std::make_tuple(pt, style, g_dpi, g_fontChoice);
  auto it = g_fontObjCache.find(key);
  if (it != g_fontObjCache.end()) return *it->second;
  auto f = std::make_unique<Font>(appFamily(), (REAL)::MulDiv(pt, g_dpi, 96), style, UnitPixel);
  Font& ref = *f;
  g_fontObjCache[key] = std::move(f);
  return ref;
}

void computeLayout(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc);
  g_dpi = (int)::GetDpiForWindow(hwnd);
  int cw = rc.right, ch = rc.bottom;
  layoutCaption(cw);
  int n = (int)g_fields.size();
  int logoH = S(58);
  int perField = S(23) + S(52) + S(14);   // label + field + gap
  int cardW = S(400);
  int cardH = S(34) + logoH + S(10) + S(30) + n * perField + S(6) + S(52) + S(30);
  int cx = (cw - cardW) / 2, cy = (ch - cardH) / 2; if (cy < S(20)) cy = S(20);
  g_card = { cx, cy, cx + cardW, cy + cardH };
  int padX = S(30), ix = cx + padX, iw = cardW - padX * 2;
  int y = cy + S(34);
  double aspect = g_logo ? (double)g_logo->GetWidth() / g_logo->GetHeight() : 2.4;
  int logoW = (int)(logoH * aspect);
  g_logoR = { cx + (cardW - logoW) / 2, y, cx + (cardW - logoW) / 2 + logoW, y + logoH };
  y += logoH + S(10); g_subY = y; y += S(30);

  g_fieldR.assign(n, RECT{}); g_labelY.assign(n, 0);
  for (int i = 0; i < n; ++i) {
    g_labelY[i] = y; y += S(23);
    g_fieldR[i] = { ix, y, ix + iw, y + S(52) };
    y += S(52) + S(14);
  }
  y += S(6);
  g_btnR = { ix, y, ix + iw, y + S(52) };

  // Footer link sits at the bottom of the window.
  g_footY = ch - S(38);
}

// ── custom field text handling ──────────────────────────────────────────────
bool hasActive() { return g_active >= 0 && g_active < (int)g_vals.size(); }
std::wstring shownFor(int idx) {
  return g_fields[idx].password ? std::wstring(g_vals[idx].size(), L'\x2022') : g_vals[idx];
}
void resetCaretBlink(HWND h) { g_caretOn = true; ::InvalidateRect(h, nullptr, FALSE); }

void doSubmit(HWND hwnd);

void onChar(HWND hwnd, wchar_t ch) {
  if (!hasActive()) return;
  if (ch < 32 || ch == 127) return;  // control chars handled in WM_KEYDOWN
  std::wstring& t = g_vals[g_active];
  if (g_caret > (int)t.size()) g_caret = (int)t.size();
  t.insert(t.begin() + g_caret, ch);
  g_caret++;
  resetCaretBlink(hwnd);
}
void onKey(HWND hwnd, WPARAM vk) {
  int n = (int)g_fields.size();
  if (vk == VK_TAB) {
    bool back = (::GetKeyState(VK_SHIFT) & 0x8000) != 0;
    g_active = hasActive() ? (g_active + (back ? n - 1 : 1)) % n : 0;
    g_caret = (int)g_vals[g_active].size(); resetCaretBlink(hwnd); return;
  }
  if (vk == VK_RETURN) { doSubmit(hwnd); return; }
  if (!hasActive()) return;
  std::wstring& t = g_vals[g_active];
  int len = (int)t.size();
  switch (vk) {
    case VK_BACK: if (g_caret > 0) { t.erase(t.begin() + g_caret - 1); g_caret--; } break;
    case VK_DELETE: if (g_caret < len) t.erase(t.begin() + g_caret); break;
    case VK_LEFT: if (g_caret > 0) g_caret--; break;
    case VK_RIGHT: if (g_caret < len) g_caret++; break;
    case VK_HOME: g_caret = 0; break;
    case VK_END: g_caret = len; break;
    default: return;
  }
  resetCaretBlink(hwnd);
}

// ── DirectWrite/Direct2D text → color emoji ─────────────────────────────────
// GDI+ can't render color-font (emoji) glyphs, so all text is drawn through
// DirectWrite: rasterize each string once into a premultiplied bitmap (with
// D2D1_DRAW_TEXT_OPTIONS_ENABLE_COLOR_FONT) via a WIC render target, cache it,
// and blit it with GDI+. Caching means this cost is paid once per unique string.
IDWriteFactory* g_dw = nullptr;
IDWriteFontCollection* g_dwSf = nullptr;     // custom SF Pro collection (null → system font)
IDWriteFontCollection* g_dwRound = nullptr;  // custom SF Pro Rounded collection
ID2D1Factory* g_d2d = nullptr;
IWICImagingFactory* g_wic = nullptr;
std::map<std::pair<int, bool>, IDWriteTextFormat*> g_fmtCache;
std::map<std::wstring, std::unique_ptr<Bitmap>> g_textBmpCache;

// Build a private DirectWrite font collection from the bundled SF Pro file so the
// content text (messages/emoji layout) uses SF Pro too. Emoji still fall back to
// the system color-emoji font via DirectWrite's font fallback.
// Build a private DirectWrite font collection from one bundled TTF; null on failure.
IDWriteFontCollection* buildDwCollection(IDWriteFactory5* f5, const std::wstring& path) {
  IDWriteFontCollection* out = nullptr;
  IDWriteFontSetBuilder1* b = nullptr;
  IDWriteFontFile* file = nullptr;
  if (SUCCEEDED(f5->CreateFontSetBuilder(&b)) && b &&
      SUCCEEDED(f5->CreateFontFileReference(path.c_str(), nullptr, &file)) && file &&
      SUCCEEDED(b->AddFontFile(file))) {
    IDWriteFontSet* set = nullptr;
    if (SUCCEEDED(b->CreateFontSet(&set)) && set) {
      IDWriteFontCollection1* c1 = nullptr;
      if (SUCCEEDED(f5->CreateFontCollectionFromFontSet(set, &c1))) out = c1;
      set->Release();
    }
  }
  if (file) file->Release();
  if (b) b->Release();
  return out;
}
void initSfCollection() {
  if (!g_dw) return;
  IDWriteFactory5* f5 = nullptr;
  if (FAILED(g_dw->QueryInterface(__uuidof(IDWriteFactory5), reinterpret_cast<void**>(&f5))) || !f5) return;
  g_dwSf    = buildDwCollection(f5, exeDir() + L"\\san_francisco.ttf");
  g_dwRound = buildDwCollection(f5, exeDir() + L"\\sf_rounded.ttf");
  f5->Release();
}

void initDirectWrite() {
  ::D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &g_d2d);
  ::DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), reinterpret_cast<IUnknown**>(&g_dw));
  ::CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&g_wic));
  initSfCollection();
}

IDWriteTextFormat* dwFormat(int sizePx, bool bold) {
  auto key = std::make_pair(sizePx, bold);
  auto it = g_fmtCache.find(key);
  if (it != g_fmtCache.end()) return it->second;
  IDWriteTextFormat* fmt = nullptr;
  // Personalization → Font (app-wide). SF Pro comes from the bundled collection;
  // the others are system families (no custom collection).
  const wchar_t* fam = L"SF Pro"; IDWriteFontCollection* coll = g_dwSf;
  if (g_fontChoice == 0)      { fam = L"Segoe UI"; coll = nullptr; }
  else if (g_fontChoice == 1) {                        // Rounded → SF Pro Rounded
    if (g_dwRound) { fam = L"SF Pro Rounded"; coll = g_dwRound; }
    else if (!g_dwSf) { fam = L"Segoe UI"; coll = nullptr; }
  }
  else if (g_fontChoice == 2) { fam = L"Georgia";  coll = nullptr; }
  else if (g_fontChoice == 3) { fam = L"Consolas"; coll = nullptr; }
  else if (!g_dwSf)           { fam = L"Segoe UI"; }   // default, but SF Pro missing
  if (g_dw)
    g_dw->CreateTextFormat(fam, coll,
        bold ? DWRITE_FONT_WEIGHT_BOLD : DWRITE_FONT_WEIGHT_NORMAL,
        DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, (FLOAT)sizePx, L"en-us", &fmt);
  g_fmtCache[key] = fmt;
  return fmt;
}

// Drop cached DirectWrite formats + rendered-text bitmaps + GDI+ font family so a
// font change re-renders everything with the new family.
void resetFontCaches() {
  for (auto& kv : g_fmtCache) if (kv.second) kv.second->Release();
  g_fmtCache.clear();
  g_textBmpCache.clear();
  g_fontObjCache.clear();
  g_rowTextDirty = true; g_laidDirty = true;
}

bool dwMeasure(const std::wstring& s, int sizePx, bool bold, float maxW, bool wrap, float& outW, float& outH) {
  outW = outH = 0;
  IDWriteTextFormat* fmt = dwFormat(sizePx, bold);
  if (!fmt || !g_dw) return false;
  fmt->SetWordWrapping(wrap ? DWRITE_WORD_WRAPPING_WRAP : DWRITE_WORD_WRAPPING_NO_WRAP);
  IDWriteTextLayout* lay = nullptr;
  g_dw->CreateTextLayout(s.c_str(), (UINT32)s.size(), fmt, wrap ? maxW : 100000.0f, 100000.0f, &lay);
  if (!lay) return false;
  DWRITE_TEXT_METRICS tm; lay->GetMetrics(&tm);
  outW = tm.widthIncludingTrailingWhitespace; outH = tm.height;
  lay->Release();
  return true;
}

// Rasterize a DirectWrite text layout (color emoji included) into a premultiplied
// GDI+ bitmap. Not cached — callers decide whether to cache.
std::unique_ptr<Bitmap> renderTextBitmap(const std::wstring& s, int sizePx, const Color& c, bool bold, float maxW, bool wrap) {
  IDWriteTextFormat* fmt = dwFormat(sizePx, bold);
  if (!fmt || !g_dw || !g_d2d || !g_wic) return nullptr;
  fmt->SetWordWrapping(wrap ? DWRITE_WORD_WRAPPING_WRAP : DWRITE_WORD_WRAPPING_NO_WRAP);
  IDWriteTextLayout* lay = nullptr;
  g_dw->CreateTextLayout(s.c_str(), (UINT32)s.size(), fmt, wrap ? maxW : 100000.0f, 100000.0f, &lay);
  if (!lay) return nullptr;
  DWRITE_TEXT_METRICS tm; lay->GetMetrics(&tm);
  int W = std::max(1, (int)ceil(tm.widthIncludingTrailingWhitespace) + 2);
  int H = std::max(1, (int)ceil(tm.height) + 2);
  std::unique_ptr<Bitmap> out;
  IWICBitmap* wb = nullptr;
  g_wic->CreateBitmap((UINT)W, (UINT)H, GUID_WICPixelFormat32bppPBGRA, WICBitmapCacheOnLoad, &wb);
  if (wb) {
    ID2D1RenderTarget* rt = nullptr;
    D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties(
        D2D1_RENDER_TARGET_TYPE_DEFAULT,
        D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED));
    g_d2d->CreateWicBitmapRenderTarget(wb, props, &rt);
    if (rt) {
      rt->BeginDraw();
      rt->Clear(D2D1::ColorF(0, 0, 0, 0));
      ID2D1SolidColorBrush* br = nullptr;
      rt->CreateSolidColorBrush(D2D1::ColorF(c.GetR() / 255.0f, c.GetG() / 255.0f, c.GetB() / 255.0f, c.GetA() / 255.0f), &br);
      if (br) { rt->DrawTextLayout(D2D1::Point2F(0, 0), lay, br, D2D1_DRAW_TEXT_OPTIONS_ENABLE_COLOR_FONT); br->Release(); }
      rt->EndDraw(); rt->Release();
      out = std::make_unique<Bitmap>(W, H, PixelFormat32bppPARGB);
      WICRect wr = { 0, 0, W, H }; IWICBitmapLock* lk = nullptr;
      if (wb->Lock(&wr, WICBitmapLockRead, &lk) == S_OK) {
        UINT cb = 0; BYTE* px = nullptr; UINT stride = 0;
        lk->GetStride(&stride); lk->GetDataPointer(&cb, &px);
        Rect rr(0, 0, W, H); BitmapData bd;
        if (out->LockBits(&rr, ImageLockModeWrite, PixelFormat32bppPARGB, &bd) == Ok) {
          for (int y = 0; y < H; ++y)
            memcpy((BYTE*)bd.Scan0 + (size_t)y * bd.Stride, px + (size_t)y * stride, (size_t)W * 4);
          out->UnlockBits(&bd);
        }
        lk->Release();
      }
    }
    wb->Release();
  }
  lay->Release();
  return out;
}

Bitmap* dwBitmap(const std::wstring& s, int sizePx, const Color& c, bool bold, float maxW, bool wrap) {
  wchar_t kb[80];
  swprintf(kb, 80, L"\x1|%d|%u|%d|%d|%d", sizePx, (unsigned)c.GetValue(), bold ? 1 : 0, wrap ? (int)maxW : 0, wrap ? 1 : 0);
  std::wstring key = s + kb;
  auto it = g_textBmpCache.find(key);
  if (it != g_textBmpCache.end()) return it->second.get();
  auto bmp = renderTextBitmap(s, sizePx, c, bold, maxW, wrap);
  Bitmap* result = bmp.get();
  g_textBmpCache[key] = std::move(bmp);
  return result;
}

void dwDraw(Graphics& g, const std::wstring& s, REAL x, REAL y, int sizePx, bool bold, const Color& c, float maxW, bool wrap) {
  if (s.empty()) return;
  Bitmap* b = dwBitmap(s, sizePx, c, bold, maxW, wrap);
  if (b) g.DrawImage(b, (INT)x, (INT)y);
}
// Uncached — for rapidly-changing text (the compose box) so the cache doesn't
// balloon with one entry per keystroke.
void dwDrawUncached(Graphics& g, const std::wstring& s, REAL x, REAL y, int sizePx, const Color& c, float maxW, bool wrap) {
  if (s.empty()) return;
  auto b = renderTextBitmap(s, sizePx, c, false, maxW, wrap);
  if (b) g.DrawImage(b.get(), (INT)x, (INT)y);
}
// Caret pixel position within a wrapped layout (for the multi-line compose box).
void dwCaretPos(const std::wstring& s, int caret, int sizePx, float maxW, float& outX, float& outY) {
  outX = outY = 0;
  IDWriteTextFormat* fmt = dwFormat(sizePx, false); if (!fmt || !g_dw) return;
  fmt->SetWordWrapping(DWRITE_WORD_WRAPPING_WRAP);
  IDWriteTextLayout* lay = nullptr;
  g_dw->CreateTextLayout(s.c_str(), (UINT32)s.size(), fmt, maxW, 100000.0f, &lay);
  if (!lay) return;
  DWRITE_HIT_TEST_METRICS hm; float x = 0, y = 0;
  lay->HitTestTextPosition((UINT32)caret, FALSE, &x, &y, &hm);
  outX = x; outY = y; lay->Release();
}
// Inverse of dwCaretPos: caret index nearest a point (px,py) in the wrapped layout.
int dwHitTestPos(const std::wstring& s, int sizePx, float maxW, float px, float py) {
  if (s.empty()) return 0;
  IDWriteTextFormat* fmt = dwFormat(sizePx, false); if (!fmt || !g_dw) return (int)s.size();
  fmt->SetWordWrapping(DWRITE_WORD_WRAPPING_WRAP);
  IDWriteTextLayout* lay = nullptr;
  g_dw->CreateTextLayout(s.c_str(), (UINT32)s.size(), fmt, maxW, 100000.0f, &lay);
  if (!lay) return (int)s.size();
  BOOL trailing = FALSE, inside = FALSE; DWRITE_HIT_TEST_METRICS hm{};
  lay->HitTestPoint(px, py, &trailing, &inside, &hm);
  int pos = (int)hm.textPosition + (trailing ? (int)hm.length : 0);
  lay->Release();
  if (pos < 0) pos = 0; if (pos > (int)s.size()) pos = (int)s.size();
  return pos;
}
// Selection rectangles within a wrapped layout.
std::vector<RectF> dwSelRects(const std::wstring& s, int a, int b, int sizePx, float maxW) {
  std::vector<RectF> out;
  IDWriteTextFormat* fmt = dwFormat(sizePx, false); if (!fmt || !g_dw || a >= b) return out;
  fmt->SetWordWrapping(DWRITE_WORD_WRAPPING_WRAP);
  IDWriteTextLayout* lay = nullptr;
  g_dw->CreateTextLayout(s.c_str(), (UINT32)s.size(), fmt, maxW, 100000.0f, &lay);
  if (!lay) return out;
  UINT32 count = 0;
  lay->HitTestTextRange(a, b - a, 0, 0, nullptr, 0, &count);
  if (count) {
    std::vector<DWRITE_HIT_TEST_METRICS> hm(count);
    if (lay->HitTestTextRange(a, b - a, 0, 0, hm.data(), count, &count) == S_OK)
      for (UINT32 i = 0; i < count; ++i) out.push_back(RectF(hm[i].left, hm[i].top, hm[i].width, hm[i].height));
  }
  lay->Release();
  return out;
}

// ── painting ─────────────────────────────────────────────────────────────────
void drawStrAt(Graphics& g, const wchar_t* s, INT n, REAL x, REAL y, const Font& f, const Color& c) {
  std::wstring str = (n < 0) ? std::wstring(s) : std::wstring(s, (size_t)n);
  int sz = (int)(f.GetSize() + 0.5f); bool bold = (f.GetStyle() & FontStyleBold) != 0;
  dwDraw(g, str, x, y, sz, bold, c, 100000.0f, false);
}
REAL measureW(Graphics& g, const wchar_t* s, INT n, const Font& f) {
  if (n == 0) return 0;
  std::wstring str = (n < 0) ? std::wstring(s) : std::wstring(s, (size_t)n);
  int sz = (int)(f.GetSize() + 0.5f); bool bold = (f.GetStyle() & FontStyleBold) != 0;
  float w = 0, h = 0; dwMeasure(str, sz, bold, 100000.0f, false, w, h); return w;
}
void drawCentered(Graphics& g, const wchar_t* s, REAL cx, REAL y, const Font& f, const Color& c) {
  std::wstring str(s);
  int sz = (int)(f.GetSize() + 0.5f); bool bold = (f.GetStyle() & FontStyleBold) != 0;
  float w = 0, h = 0; dwMeasure(str, sz, bold, 100000.0f, false, w, h);
  dwDraw(g, str, cx - w / 2, y, sz, bold, c, 100000.0f, false);
}

void drawField(Graphics& g, const RECT& r, int idx, const wchar_t* placeholder) {
  bool active = (g_active == idx);
  REAL h = (REAL)(r.bottom - r.top);
  // Outline (accent when active). Fill stays white (= card) so no box ever.
  GraphicsPath p; addRoundRect(p, (REAL)r.left + 1, (REAL)r.top + 1, (REAL)(r.right - r.left) - 2, h - 2, (h - 2) / 2);
  Pen pen(active ? kAccent : Color(255, 214, 214, 222), active ? 1.8f : 1.3f);
  g.DrawPath(&pen, &p);

  const Font& f = makeFont(14, FontStyleRegular);
  REAL innerL = (REAL)(r.left + S(20)), innerR = (REAL)(r.right - S(20));
  REAL midY = (REAL)(r.top + r.bottom) / 2.0f;
  RectF fh; g.MeasureString(L"Ag", -1, &f, PointF(0, 0), &fh);
  REAL textY = midY - fh.Height / 2.0f;

  std::wstring shown = shownFor(idx);
  if (shown.empty()) {
    drawStrAt(g, placeholder, -1, innerL, textY, f, kPlaceholder);
    if (active && g_caretOn) {
      Pen cp(kText, 1.4f); g.DrawLine(&cp, innerL, midY - fh.Height / 2, innerL, midY + fh.Height / 2);
    }
    return;
  }
  // Horizontal scroll so the caret stays visible.
  int caret = g_caret; if (caret > (int)shown.size()) caret = (int)shown.size();
  REAL caretPre = measureW(g, shown.c_str(), active ? caret : 0, f);
  REAL innerW = innerR - innerL;
  REAL off = 0;
  if (active && caretPre > innerW) off = caretPre - innerW + S(2);
  Region clip; g.GetClip(&clip);
  g.SetClip(RectF(innerL, (REAL)r.top, innerW, h));
  drawStrAt(g, shown.c_str(), (INT)shown.size(), innerL - off, textY, f, kText);
  if (active && g_caretOn) {
    REAL caretX = innerL - off + caretPre;
    Pen cp(kText, 1.4f); g.DrawLine(&cp, caretX, midY - fh.Height / 2, caretX, midY + fh.Height / 2);
  }
  g.SetClip(&clip);
}

// Reused back-buffer DC, sized to the window. Recreated only when the size
// changes, so a paint is just "draw + blit" with no per-frame allocation.
HDC ensureBackbuffer(HDC hdc, int w, int h) {
  if (g_memDC && g_memW == w && g_memH == h) return g_memDC;
  if (g_memDC) { ::SelectObject(g_memDC, g_memOld); ::DeleteObject(g_memBmp); ::DeleteDC(g_memDC); }
  g_memDC = ::CreateCompatibleDC(hdc);
  g_memBmp = ::CreateCompatibleBitmap(hdc, w, h);
  g_memOld = (HBITMAP)::SelectObject(g_memDC, g_memBmp);
  g_memW = w; g_memH = h;
  return g_memDC;
}
void freeBackbuffer() {
  if (g_memDC) { ::SelectObject(g_memDC, g_memOld); ::DeleteObject(g_memBmp); ::DeleteDC(g_memDC); g_memDC = nullptr; g_memBmp = nullptr; }
}

void onPaint(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc);
  int cw = rc.right, ch = rc.bottom;
  PAINTSTRUCT ps; HDC hdc = ::BeginPaint(hwnd, &ps);
  HDC mem = ensureBackbuffer(hdc, cw, ch);
  Graphics g(mem);
  g.SetSmoothingMode(SmoothingModeAntiAlias);
  g.SetInterpolationMode(InterpolationModeHighQualityBicubic);
  g.SetTextRenderingHint(TextRenderingHintClearTypeGridFit);
  g.SetPixelOffsetMode(PixelOffsetModeHalf);

  { SolidBrush w(Color(255, 255, 255, 255)); g.FillRectangle(&w, 0, 0, cw, ch); }
  if (g_pattern) {
    int tw = S(460), th = (int)((double)g_pattern->GetHeight() * tw / g_pattern->GetWidth());
    int iw = (INT)g_pattern->GetWidth(), ih = (INT)g_pattern->GetHeight();
    for (int py = 0; py < ch; py += th) for (int px = 0; px < cw; px += tw)
      g.DrawImage(g_pattern.get(), Rect(px, py, tw, th), 0, 0, iw, ih, UnitPixel);
  }

  REAL cx = (REAL)g_card.left, cy = (REAL)g_card.top;
  REAL cW = (REAL)(g_card.right - g_card.left), cH = (REAL)(g_card.bottom - g_card.top);
  REAL centerX = cx + cW / 2;
  for (int i = 0; i < 3; ++i) {
    REAL grow = (REAL)S(6 + i * 7);
    GraphicsPath sh; addRoundRect(sh, cx - grow, cy - grow + S(10), cW + grow * 2, cH + grow * 2, (REAL)S(40));
    SolidBrush sb(Color((BYTE)(16 - i * 4), 50, 40, 110)); g.FillPath(&sb, &sh);
  }
  GraphicsPath card; addRoundRect(card, cx, cy, cW, cH, (REAL)S(36));
  SolidBrush cardBg(Color(255, 255, 255, 255)); g.FillPath(&cardBg, &card);

  if (g_logo)
    g.DrawImage(g_logo.get(), Rect(g_logoR.left, g_logoR.top, g_logoR.right - g_logoR.left, g_logoR.bottom - g_logoR.top),
                0, 0, (INT)g_logo->GetWidth(), (INT)g_logo->GetHeight(), UnitPixel);
  bool reg = (g_mode == Mode::Register);
  drawCentered(g, reg ? L"Create your account" : L"Sign in to continue", centerX, (REAL)g_subY, makeFont(11, FontStyleRegular), Color(255, 90, 90, 99));

  const Font& lblF = makeFont(10, FontStyleBold);
  for (int i = 0; i < (int)g_fields.size(); ++i) {
    drawStrAt(g, g_fields[i].label, -1, (REAL)(g_fieldR[i].left + S(4)), (REAL)g_labelY[i], lblF, Color(255, 42, 42, 48));
    drawField(g, g_fieldR[i], i, g_fields[i].placeholder);
  }

  // Button.
  {
    REAL bx = (REAL)g_btnR.left, by = (REAL)g_btnR.top, bw = (REAL)(g_btnR.right - g_btnR.left), bh = (REAL)(g_btnR.bottom - g_btnR.top);
    GraphicsPath bp; addRoundRect(bp, bx, by, bw, bh, bh / 2);
    // g_btnHot was tracked (WM_MOUSEMOVE) but never actually consumed here —
    // the button had no hover feedback at all, just busy/pressed.
    Color hoverShade(255, (BYTE)(kAccent.GetR() * 0.92f), (BYTE)(kAccent.GetG() * 0.92f), (BYTE)(kAccent.GetB() * 0.92f));
    Color base = g_busy ? Color(255, 168, 156, 236) : g_btnDown ? kAccentDim : g_btnHot ? hoverShade : kAccent;
    SolidBrush bb(base); g.FillPath(&bb, &bp);
    const Font& bf = makeFont(12, FontStyleBold);
    StringFormat cf; cf.SetAlignment(StringAlignmentCenter); cf.SetLineAlignment(StringAlignmentCenter);
    SolidBrush wb(Color(255, 255, 255, 255));
    const wchar_t* label = g_busy ? (reg ? L"Creating account..." : L"Signing in...")
                                  : (reg ? L"Create Account" : L"Sign In");
    g.DrawString(label, -1, &bf, RectF(bx, by, bw, bh), &cf, &wb);
  }

  // Footer link, pinned to the bottom of the window.
  {
    const Font& f = makeFont(11, FontStyleRegular), &fb = makeFont(11, FontStyleBold);
    const wchar_t* a = reg ? L"Already have an account? " : L"Don't have an account? ";
    const wchar_t* b = reg ? L"Sign in" : L"Create one!";
    RectF ab, bb2; g.MeasureString(a, -1, &f, PointF(0, 0), &ab); g.MeasureString(b, -1, &fb, PointF(0, 0), &bb2);
    REAL total = ab.Width + bb2.Width, sx = centerX - total / 2;
    drawStrAt(g, a, -1, sx, (REAL)g_footY, f, Color(255, 90, 90, 99));
    drawStrAt(g, b, -1, sx + ab.Width, (REAL)g_footY, fb, kAccent);
    g_createR = { (LONG)(sx + ab.Width), g_footY, (LONG)(sx + total), (LONG)(g_footY + bb2.Height) };
  }

  if (!g_status.empty()) {
    Color sc = g_statusError ? Color(255, 214, 69, 69) : Color(255, 90, 90, 99);
    drawCentered(g, g_status.c_str(), centerX, (REAL)(g_btnR.bottom + S(14)), makeFont(11, FontStyleRegular), sc);
  }

  drawCaption(g, hwnd, cw, false);  // over the doodle (transparent bar)
  ::BitBlt(hdc, 0, 0, cw, ch, mem, 0, 0, SRCCOPY);
  ::EndPaint(hwnd, &ps);
}

void setStatus(const std::wstring& s, bool err) { g_status = s; g_statusError = err; }

std::wstring trimw(std::wstring s) {
  size_t a = s.find_first_not_of(L" \t"); if (a == std::wstring::npos) return L"";
  size_t b = s.find_last_not_of(L" \t"); return s.substr(a, b - a + 1);
}

void doSubmit(HWND hwnd) {
  if (g_busy) return;
  if (g_mode == Mode::Login) {
    std::string email = narrow(trimw(g_vals[0])), pw = narrow(g_vals[1]);
    if (email.empty() || pw.empty()) { setStatus(L"Enter your email or username and password.", true); ::InvalidateRect(hwnd, nullptr, FALSE); return; }
    g_busy = true; setStatus(L"", false); ::InvalidateRect(hwnd, nullptr, FALSE);
    std::thread([hwnd, email, pw]() {
      alline::AuthResult r = g_api.login(email, pw);
      auto* res = new LoginResult{}; res->success = r.success;
      res->message = r.success ? widen(r.user.username) : widen(r.error.empty() ? "Sign-in failed." : r.error);
      ::PostMessageW(hwnd, WM_APP_LOGINDONE, 0, (LPARAM)res);
    }).detach();
    return;
  }
  // Register — mirror the server's validation for fast, local feedback.
  std::wstring uname = trimw(g_vals[0]), email = trimw(g_vals[1]), phone = trimw(g_vals[2]), pw = g_vals[3];
  if (uname.size() < 3) { setStatus(L"Username must be at least 3 characters.", true); ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  if (email.find(L'@') == std::wstring::npos || email.find(L'.') == std::wstring::npos) { setStatus(L"Enter a valid email address.", true); ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  if (pw.size() < 6) { setStatus(L"Password must be at least 6 characters.", true); ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  std::string u = narrow(uname), e = narrow(email), p = narrow(phone), pass = narrow(pw);
  g_busy = true; setStatus(L"", false); ::InvalidateRect(hwnd, nullptr, FALSE);
  std::thread([hwnd, u, e, p, pass]() {
    alline::AuthResult r = g_api.regist(u, e, p, pass);
    auto* res = new LoginResult{}; res->success = r.success;
    res->message = r.success ? widen(r.user.username) : widen(r.error.empty() ? "Account creation failed." : r.error);
    ::PostMessageW(hwnd, WM_APP_LOGINDONE, 0, (LPARAM)res);
  }).detach();
}

// ── Home screen ──────────────────────────────────────────────────────────────
Color kBg(255, 247, 247, 251);
Color kSideBg(255, 255, 255, 255);
Color kBorder(255, 232, 232, 238);
Color kRailBg(255, 250, 250, 252);
Color kIconIdle(255, 138, 138, 150);
Color kBubbleTheirs(255, 233, 233, 235);  // #e9e9eb, matching the web
// Extra theme-aware surfaces (light defaults; applyTheme swaps for dark mode).
Color kField(255, 242, 242, 246);   // input fields
Color kHover(255, 243, 240, 253);   // hover / selection tint
Color kMenuBg(255, 255, 255, 255);  // popovers (menus / notification / call card)
// Personalization runtime state (from prefs; set by applyPersonalization()).
int g_bubbleRadius = 18;            // message-bubble corner radius
bool g_boldText = false;           // bold message text
bool g_compact = false;            // tighter chat-list rows + message spacing
bool g_bubbleTails = true;         // iMessage-style bubble tails
int g_msgGap = 8;                  // vertical gap between message bubbles
float g_bgOpacity = 0.17f;         // chat backdrop doodle opacity

bool looksEncrypted(const std::string& s) { return s.rfind("[E2E", 0) == 0; }

// Count of emoji in a message that contains ONLY emoji (+ whitespace); 0 if the
// message has any ordinary text. Used by Personalization → Larger emoji.
int emojiOnlyCount(const std::wstring& s) {
  int emoji = 0;
  for (size_t i = 0; i < s.size(); ++i) {
    wchar_t c = s[i];
    if (c == L' ' || c == L'\n' || c == L'\r' || c == L'\t') continue;
    if (c >= 0xD800 && c <= 0xDBFF) { ++emoji; if (i + 1 < s.size()) ++i; continue; }   // surrogate pair
    if (c == 0x200D || (c >= 0xFE00 && c <= 0xFE0F)) continue;                            // ZWJ / variation selector
    if ((c >= 0x2600 && c <= 0x27BF) || (c >= 0x2B00 && c <= 0x2BFF) ||
        c == 0x2764 || c == 0x203C || c == 0x2049 || (c >= 0x2190 && c <= 0x21FF)) { ++emoji; continue; }
    return 0;   // an ordinary character → not emoji-only
  }
  return emoji;
}

std::wstring ellipsize(Graphics& g, const std::wstring& s, const Font& f, REAL maxW) {
  if (s.empty()) return s;
  int sz = (int)(f.GetSize() + 0.5f); bool bold = (f.GetStyle() & FontStyleBold) != 0;
  float w = 0, h = 0;
  dwMeasure(s, sz, bold, 0, false, w, h);
  if (w <= maxW) return s;
  std::wstring t = s;
  while (!t.empty()) {
    t.pop_back();
    std::wstring cand = t + L"\x2026";
    dwMeasure(cand, sz, bold, 0, false, w, h);
    if (w <= maxW) return cand;
  }
  return L"\x2026";
}

std::string absUrl(const std::string& u) {
  if (u.empty()) return {};
  if (u.rfind("http", 0) == 0) return u;
  return std::string("https://allinechat.com") + (u[0] == '/' ? "" : "/") + u;
}

// Returns a cached avatar bitmap, kicking a background fetch on first request.
Bitmap* getAvatar(HWND hwnd, const std::string& url) {
  if (url.empty()) return nullptr;
  auto it = g_avatarCache.find(url);
  if (it != g_avatarCache.end()) return it->second.get();
  if (g_avatarPending.count(url)) return nullptr;
  g_avatarPending.insert(url);
  std::string full = absUrl(url);
  std::thread([hwnd, url, full]() {
    // Disk cache first (no network on subsequent launches); fetch + persist on miss.
    std::wstring disk = avatarDir() + L"\\" + hashKey(url);
    std::string bytes = readFileBytes(disk);
    if (bytes.empty()) { bytes = g_api.fetch_bytes(full); if (!bytes.empty()) writeFileBytes(disk, bytes); }
    std::unique_ptr<Bitmap> bmp;
    if (!bytes.empty()) {
      HGLOBAL hg = ::GlobalAlloc(GMEM_MOVEABLE, bytes.size());
      if (hg) {
        void* m = ::GlobalLock(hg); memcpy(m, bytes.data(), bytes.size()); ::GlobalUnlock(hg);
        IStream* st = nullptr;
        if (::CreateStreamOnHGlobal(hg, TRUE, &st) == S_OK) {
          auto b = std::make_unique<Bitmap>(st); st->Release();
          if (b->GetLastStatus() == Ok) bmp = std::move(b);
        } else ::GlobalFree(hg);
      }
    }
    auto* al = new AvatarLoad{ url, std::move(bmp) };
    ::PostMessageW(hwnd, WM_APP_AVATAR, 0, (LPARAM)al);
  }).detach();
  return nullptr;
}

// Avatar for a 1:1 peer. Prefers the URL that came on the chat/search row; when
// that's empty, resolves the peer's *authoritative* avatar by username via
// /search (like web's resolveAvatar) so a real photo shows instead of a letter.
Bitmap* getPeerAvatar(HWND hwnd, const std::string& username, const std::string& storedUrl) {
  if (!storedUrl.empty()) return getAvatar(hwnd, storedUrl);
  if (username.empty()) return nullptr;
  std::string lc = username; for (char& c : lc) c = (char)tolower((unsigned char)c);
  auto it = g_userAvatarUrl.find(lc);
  if (it != g_userAvatarUrl.end()) return it->second.empty() ? nullptr : getAvatar(hwnd, it->second);
  if (g_userAvatarPending.count(lc)) return nullptr;
  g_userAvatarPending.insert(lc);
  std::string uname = username;
  std::thread([hwnd, lc, uname]() {
    auto r = g_api.search_user(uname);
    auto* ua = new UserAvatar{ lc, r.success ? r.user.avatar : std::string() };
    ::PostMessageW(hwnd, WM_APP_USERAV, 0, (LPARAM)ua);
  }).detach();
  return nullptr;
}

// Center-crop `src` to a square and mask it into a circle, once, so paints just
// blit (no per-frame Region/clip).
std::unique_ptr<Bitmap> makeCircular(Bitmap* src, int size) {
  auto out = std::make_unique<Bitmap>(size, size, PixelFormat32bppPARGB);
  Graphics g(out.get());
  g.SetSmoothingMode(SmoothingModeAntiAlias);
  g.SetInterpolationMode(InterpolationModeHighQualityBicubic);
  g.Clear(Color(0, 0, 0, 0));
  GraphicsPath p; p.AddEllipse(0.0f, 0.0f, (REAL)size, (REAL)size);
  Region rg(&p); g.SetClip(&rg);
  int sw = (int)src->GetWidth(), sh = (int)src->GetHeight(), s = std::min(sw, sh);
  g.DrawImage(src, Rect(0, 0, size, size), (sw - s) / 2, (sh - s) / 2, s, s, UnitPixel);
  return out;
}

// Java's String.hashCode over UTF-16 code units — matches web (avatarColor) and
// the apps (Components.kt LiquidAvatar) so the fallback colour is identical.
int32_t javaHashCode(const std::wstring& s) {
  uint32_t h = 0;
  for (wchar_t c : s) h = 31u * h + (uint16_t)c;
  return (int32_t)h;
}
// The shared avatar palette (same order/values as web's AVATAR_PALETTE).
Color avatarPaletteColor(const std::wstring& name) {
  static const Color pal[] = {
    Color(255, 0xFF, 0x2D, 0x55), Color(255, 0x58, 0x56, 0xD6), Color(255, 0x4C, 0xD9, 0x64),
    Color(255, 0xFF, 0x95, 0x00), Color(255, 0x8E, 0x8E, 0x93), Color(255, 0xFF, 0xCC, 0x00),
    Color(255, 0x00, 0x7A, 0xFF), Color(255, 0x5A, 0xC8, 0xFA), Color(255, 0xAF, 0x52, 0xDE),
  };
  int n = (int)(sizeof(pal) / sizeof(pal[0]));
  long long h = (long long)javaHashCode(name);
  if (h < 0) h = -h;
  return pal[(int)(h % n)];
}

// A cached initial-letter circle for chats with no (loaded) avatar. `colorKey`
// (the username) drives the palette colour so it matches web/android; the initial
// comes from the display `name`.
Bitmap* fallbackAvatar(const std::wstring& name, bool group, const std::wstring& colorKey) {
  wchar_t init = name.empty() ? L'?' : (wchar_t)towupper(name[0]);
  const std::wstring& ck = colorKey.empty() ? name : colorKey;
  std::wstring key = ck + L"#" + std::wstring(1, init) + (group ? L"g" : L"u");
  auto it = g_fallbackCache.find(key);
  if (it != g_fallbackCache.end()) return it->second.get();
  int size = 96;
  auto bmp = std::make_unique<Bitmap>(size, size, PixelFormat32bppPARGB);
  Graphics g(bmp.get());
  g.SetSmoothingMode(SmoothingModeAntiAlias);
  g.SetTextRenderingHint(TextRenderingHintAntiAlias);
  g.Clear(Color(0, 0, 0, 0));
  SolidBrush b(avatarPaletteColor(ck));
  g.FillEllipse(&b, 0.0f, 0.0f, (REAL)size, (REAL)size);
  // Glossy top highlight: white 35% → transparent, top to bottom (web's gradient).
  LinearGradientBrush lg(RectF(0.0f, 0.0f, (REAL)size, (REAL)size),
                         Color(89, 255, 255, 255), Color(0, 255, 255, 255), LinearGradientModeVertical);
  g.FillEllipse(&lg, 0.0f, 0.0f, (REAL)size, (REAL)size);
  Font f(appFamily(), size * 0.42f, FontStyleBold, UnitPixel);
  SolidBrush w(Color(255, 255, 255, 255));
  StringFormat cf; cf.SetAlignment(StringAlignmentCenter); cf.SetLineAlignment(StringAlignmentCenter);
  std::wstring s(1, init);
  g.DrawString(s.c_str(), 1, &f, RectF(0, 0, (REAL)size, (REAL)size), &cf, &w);
  Bitmap* raw = bmp.get(); g_fallbackCache[key] = std::move(bmp); return raw;
}

// Blit an avatar (real circular image if loaded, else cached letter circle).
// `colorKey` (username) picks the fallback palette colour; defaults to `name`.
void drawAvatar(Graphics& g, RECT r, const std::wstring& name, bool group, Bitmap* img,
                const std::wstring& colorKey = std::wstring()) {
  int d = r.bottom - r.top;
  Bitmap* b = img ? img : fallbackAvatar(name, group, colorKey);
  g.DrawImage(b, Rect(r.left, r.top, d, d), 0, 0, (INT)b->GetWidth(), (INT)b->GetHeight(), UnitPixel);
}

// Render one conversation row (avatar + text, transparent bg) into a cached
// bitmap; scrolling the list is then just blitting these. Rebuilt when the
// list, width, or a row's avatar changes.
Bitmap* rowBitmap(HWND hwnd, int i, int w, int h) {
  if ((int)g_rowBmp.size() != (int)g_chats.size() || g_rowBmpW != w || g_rowBmpH != h) {
    g_rowBmp.clear(); g_rowBmp.resize(g_chats.size()); g_rowBmpW = w; g_rowBmpH = h;
  }
  if (i < 0 || i >= (int)g_rowBmp.size()) return nullptr;
  if (g_rowBmp[i]) return g_rowBmp[i].get();
  if (i >= (int)g_rowText.size()) return nullptr;
  const alline::Chat& c = g_chats[i]; const RowText& rt = g_rowText[i];
  auto bmp = std::make_unique<Bitmap>(w, h, PixelFormat32bppPARGB);
  Graphics g(bmp.get());
  g.SetSmoothingMode(SmoothingModeAntiAlias);
  g.SetInterpolationMode(InterpolationModeHighQualityBicubic);
  g.SetTextRenderingHint(TextRenderingHintAntiAlias);
  g.Clear(Color(0, 0, 0, 0));
  int av = g_compact ? S(40) : S(48); RECT ar = { S(14), (h - av) / 2, S(14) + av, (h - av) / 2 + av };
  drawAvatar(g, ar, rt.title, c.isGroup, c.isGroup ? getAvatar(hwnd, c.avatar) : getPeerAvatar(hwnd, c.name, c.avatar), widen(c.name));
  REAL tx = (REAL)(S(14) + av + S(12));
  const Font& nameF = makeFont(12, FontStyleBold), &subF = makeFont(10, FontStyleRegular), &timeF = makeFont(9, FontStyleRegular);
  REAL nameY = (REAL)(h / 2 - S(19)), subY = (REAL)(h / 2 + S(4));   // centred so compact rows read well
  drawStrAt(g, rt.title.c_str(), -1, tx, nameY, nameF, kText);
  drawStrAt(g, rt.last.c_str(), -1, tx, subY, subF, Color(255, 130, 130, 140));
  if (!rt.time.empty())
    drawStrAt(g, rt.time.c_str(), -1, (REAL)(w - S(54)), nameY, timeF, Color(255, 150, 150, 160));
  Bitmap* raw = bmp.get(); g_rowBmp[i] = std::move(bmp); return raw;
}

// ── E2E device init + message decryption ────────────────────────────────────
std::map<std::string, std::wstring> g_decCache;  // envelope → plaintext (or lock note)

std::wstring decryptedText(const std::string& text) {
  if (!alline::e2e::isEncrypted(text)) return widen(text);
  auto it = g_decCache.find(text);
  if (it != g_decCache.end()) return it->second;
  // E2E3: the ratchet keeps its own keys. A failure is NOT cached — it's
  // usually "keys still coming up" or "sender's device not seen yet", and the
  // next render retries.
  if (alline::e2e3::isRatchetEnvelope(text)) {
    std::string pt;
    if (alline::e2e3::Manager::instance().decrypt(text, pt)) return g_decCache[text] = widen(pt);
    return L"\U0001F512 Encrypted message";
  }
  std::wstring out = L"\U0001F512 Encrypted message";
  if (text.rfind("[E2E2]", 0) == 0 && g_e2ePriv && !g_deviceId.empty()) {
    auto d = alline::e2e::decryptE2E2(text, g_deviceId, g_e2ePriv);
    if (d.ok) out = widen(d.text);
  }
  g_decCache[text] = out;
  return out;
}

// Current UTC time as an ISO-8601 string (for optimistic message timestamps).
std::string nowIso() {
  time_t t = time(nullptr); struct tm gt{}; gmtime_s(&gt, &t);
  char buf[40]; strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%S.000Z", &gt);
  return buf;
}

// Parse an ISO-8601 UTC timestamp ("2026-07-03T11:15:09.019Z") to epoch ms (0 on failure).
long long parseIsoMs(const std::string& iso) {
  int Y, M, D, h, mi, s = 0;
  if (sscanf(iso.c_str(), "%d-%d-%dT%d:%d:%d", &Y, &M, &D, &h, &mi, &s) < 5) return 0;
  struct tm t{}; t.tm_year = Y - 1900; t.tm_mon = M - 1; t.tm_mday = D; t.tm_hour = h; t.tm_min = mi; t.tm_sec = s;
  time_t e = _mkgmtime(&t);
  return e < 0 ? 0 : (long long)e * 1000;
}

// "Read • Just now" / "Read • 18:33" from the peer's read time (local clock).
std::wstring relReadTime(const std::string& iso) {
  long long ms = parseIsoMs(iso);
  if (ms <= 0) return L"Read";
  long long now = (long long)time(nullptr) * 1000;
  if (now - ms < 60000) return L"Read \x2022 Just now";
  time_t t = (time_t)(ms / 1000); struct tm lt{};
  if (localtime_s(&lt, &t) != 0) return L"Read";
  wchar_t buf[16]; wcsftime(buf, 16, L"%H:%M", &lt);
  return std::wstring(L"Read \x2022 ") + buf;
}

// The Sending → Queued → Delivered → Read status for the newest own message.
std::wstring computeMsgStatus() {
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return {};
  if (g_msgs.empty()) return {};
  const alline::Message& m = g_msgs.back();
  if (_wcsicmp(widen(m.sender).c_str(), g_me.c_str()) != 0) return {};   // newest isn't mine
  if (!m.readAt.empty()) return relReadTime(m.readAt);                   // 1:1 read receipt
  if (m.id.rfind("local-", 0) == 0) {                                    // optimistic, not yet acked
    unsigned long long tick = _strtoui64(m.id.c_str() + 6, nullptr, 10);
    return (::GetTickCount64() - tick >= 5000ULL) ? std::wstring(L"Queued") : std::wstring();
  }
  return L"Delivered";
}

// ── Centered service-notice helpers (date/time separators, system pills) ──
bool sameDayMs(long long a, long long b) {
  time_t ta = (time_t)(a / 1000), tb = (time_t)(b / 1000); struct tm la{}, lb{};
  if (localtime_s(&la, &ta) || localtime_s(&lb, &tb)) return false;
  return la.tm_year == lb.tm_year && la.tm_yday == lb.tm_yday;
}
std::wstring dayLabel(long long ms) {
  time_t t = (time_t)(ms / 1000); struct tm lt{}; if (localtime_s(&lt, &t)) return L"";
  time_t nowt = time(nullptr); struct tm nt{}; localtime_s(&nt, &nowt);
  if (lt.tm_year == nt.tm_year && lt.tm_yday == nt.tm_yday) return L"Today";
  time_t yt = nowt - 86400; struct tm yl{}; localtime_s(&yl, &yt);
  if (lt.tm_year == yl.tm_year && lt.tm_yday == yl.tm_yday) return L"Yesterday";
  wchar_t buf[64]; wcsftime(buf, 64, lt.tm_year == nt.tm_year ? L"%A, %d %b" : L"%d %b %Y", &lt);
  return buf;
}
std::wstring clockLabel(long long ms, bool h24) {
  time_t t = (time_t)(ms / 1000); struct tm lt{}; if (localtime_s(&lt, &t)) return L"";
  wchar_t buf[16]; wcsftime(buf, 16, h24 ? L"%H:%M" : L"%I:%M %p", &lt);
  std::wstring s = buf; if (!h24 && s.size() > 1 && s[0] == L'0') s.erase(0, 1);   // "08:05 PM" → "8:05 PM"
  return s;
}
// The server saves call events as ordinary (plaintext) messages; detect them by text.
bool isCallSystemText(const std::wstring& t) {
  static const wchar_t* kSet[] = { L"Missed video call", L"Missed voice call", L"Missed call",
                                   L"Video call ended", L"Voice call ended", L"Call ended", L"Call declined" };
  for (auto s : kSet) if (t == s) return true;
  return false;
}

void initE2E(HWND hwnd) {
  std::thread([hwnd]() {
    std::wstring path = cacheDir() + L"\\device_" + g_me + L".json";
    bool have = false;
    std::string s = readFileBytes(path);
    if (!s.empty()) {
      json j = json::parse(s, nullptr, false);
      if (j.is_object()) {
        std::string priv = j.value("priv", std::string()), did = j.value("deviceId", std::string());
        if (!priv.empty() && !did.empty() && alline::crypto::rsaImportPrivateB64(priv, g_e2ePriv)) {
          g_deviceId = did; have = true;
        }
      }
    }
    if (!have) {
      if (!alline::crypto::rsaGenerate(g_e2ePriv)) { ::PostMessageW(hwnd, WM_APP_E2E, 0, (LPARAM)new std::string("error")); return; }
      std::string r = alline::crypto::randomBytes(16);
      auto* b = (const unsigned char*)r.data();
      char id[40];
      snprintf(id, sizeof(id), "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x",
               b[0],b[1],b[2],b[3],b[4],b[5],b[6],b[7],b[8],b[9],b[10],b[11],b[12],b[13],b[14],b[15]);
      g_deviceId = id;
      json j; j["deviceId"] = g_deviceId; j["priv"] = alline::crypto::rsaExportPrivateB64(g_e2ePriv);
      writeFileBytes(path, j.dump());
    }
    // Register (challenge → sign the raw nonce → register).
    std::string spki = alline::crypto::rsaExportSpkiB64(g_e2ePriv);
    auto ch = g_api.devices_challenge();
    if (!ch.ok) { ::PostMessageW(hwnd, WM_APP_E2E, 0, (LPARAM)new std::string("error")); return; }
    std::string sig = alline::crypto::rsaSignPkcs1Sha256(g_e2ePriv, alline::crypto::b64decode(ch.nonce));
    auto reg = g_api.devices_register(g_deviceId, spki, "Windows \xC2\xB7 Desktop", ch.nonce, alline::crypto::b64encode(sig));
    std::string status = reg.ok ? (reg.status.empty() ? "pending" : reg.status) : "error";
    ::PostMessageW(hwnd, WM_APP_E2E, 0, (LPARAM)new std::string(status));
    // E2E3 (forward-secret ratchet) comes up once this device is trusted —
    // publishing its keys needs the device proof. Failure leaves E2E2 in use.
    if (status == "trusted" && alline::e2e3::Manager::instance().start(g_api, narrow(g_me), g_deviceId, g_e2ePriv))
      ::PostMessageW(hwnd, WM_APP_E2E3READY, 0, 0);
  }).detach();
}

// Approved later from another device → bring E2E3 up now.
void startE2E3Async(HWND hwnd) {
  std::string me = narrow(g_me), did = g_deviceId;
  alline::crypto::RsaKey priv = g_e2ePriv;
  if (me.empty() || did.empty() || !priv) return;
  std::thread([hwnd, me, did, priv]() {
    if (alline::e2e3::Manager::instance().start(g_api, me, did, priv)) ::PostMessageW(hwnd, WM_APP_E2E3READY, 0, 0);
  }).detach();
}

// Encrypt a 1:1 body: E2E3 when every device on both sides can take it (and
// the sessions can be set up), otherwise E2E2 exactly as before. Runs on a
// worker thread — it may fetch prekey bundles.
std::string encryptDm(const std::string& peer, const std::string& me, const std::string& payload) {
  auto theirs = g_api.devices_of(peer);
  auto own = g_api.devices_of(me);
  if (theirs.empty() && own.empty()) return {};
  auto& e3 = alline::e2e3::Manager::instance();
  // When every device holds E2E3 identity keys (which the key log commits to),
  // it is E2E3 or nothing: E2E2 is only for reaching a device that genuinely
  // can't take E2E3 — never a fallback because ours is still starting or a
  // session failed. (Decided by the keys, not the e2e flag a server could flip.)
  bool allCapable = false;
  {
    bool any = false, ok = true;
    for (const auto* list : { &theirs, &own })
      for (const auto& d : *list) {
        if (d.deviceId == g_deviceId) continue;
        any = true;
        if (d.ikDh.empty() || d.ikSign.empty()) ok = false;
      }
    allCapable = any && ok;
  }
  if (allCapable) {
    for (int i = 0; i < 40 && !e3.ready(); ++i) ::Sleep(250);   // keys may still be coming up
    if (!e3.ready()) return {};
  }
  if (e3.ready()) {
    e3.noteDevices(peer, theirs);
    e3.noteDevices(me, own);
    std::vector<std::pair<std::string, std::string>> pairs;
    std::vector<std::string> ids;
    for (const auto& d : theirs) { pairs.push_back({ peer, d.deviceId }); ids.push_back(d.deviceId); }
    for (const auto& d : own) { pairs.push_back({ me, d.deviceId }); ids.push_back(d.deviceId); }
    e3.prepare(g_api, pairs);
    std::string env = e3.tryEncrypt(ids, payload);
    if (!env.empty() || allCapable) return env;   // "" here = refused, never downgraded
  }
  theirs.insert(theirs.end(), own.begin(), own.end());
  return alline::e2e::encryptForDevices(payload, theirs);   // "" if it can't — never plaintext
}

// A group message. Public groups and channels are readable by design (the
// server serves them to anyone); a PRIVATE group is end-to-end encrypted to
// every member's devices, exactly as the other apps do — it used to go out in
// the clear from here. Returns "" when it can't be encrypted: the caller
// refuses to send rather than fall back.
std::string lcstr(std::string s);   // fwd (defined near the profile panel)
std::string encryptGroup(const std::string& groupId, const std::string& me, const std::string& payload) {
  alline::GroupDetail gd = g_api.group_detail(groupId);
  if (!gd.ok) return {};
  if (gd.isChannel || gd.visibility == "public") return payload;
  std::vector<alline::e2e::Device> all = g_api.devices_of(me);
  for (const auto& m : gd.members) {
    if (lcstr(m.username) == lcstr(me)) continue;
    auto ds = g_api.devices_of(m.username);
    all.insert(all.end(), ds.begin(), ds.end());
  }
  return alline::e2e::encryptForDevices(payload, all);
}

// ── Security code (account level; see securityCode in e2e3.ts) ──────────────
// Verification is stored against the CONTACT's device fingerprint only, so
// cleaning up your own devices doesn't undo it.
std::string lcstr(std::string s);   // fwd (defined near the profile panel)
struct SecInfo { std::string peer, code, peerFp; bool ok = false; };
std::map<std::string, std::string> g_secPeerFp;   // peer (lc) → latest fingerprint seen

std::wstring safetyPath() { return cacheDir() + L"\\safety_" + g_me + L".json"; }
json safetyAll() {
  json j = json::parse(readFileBytes(safetyPath()), nullptr, false);
  return j.is_object() ? j : json::object();
}
void safetySave(const json& j) { writeFileBytes(safetyPath(), j.dump()); }

// "verified" / "changed" / "unverified"
std::string safetyStatus(const std::string& peer, const std::string& fp) {
  json all = safetyAll();
  std::string k = lcstr(peer);
  if (!all.contains(k) || !all[k].contains("v")) return "unverified";
  return all[k]["v"].get<std::string>() == fp ? "verified" : "changed";
}
// First sighting silent; a later change leaves a notice until acknowledged.
// Returns true if a notice is pending (and whether it undid a verification).
bool safetyObserve(const std::string& peer, const std::string& fp, bool& wasVerified) {
  json all = safetyAll();
  std::string k = lcstr(peer);
  json r = all.contains(k) ? all[k] : json::object();
  std::string seen = r.value("s", std::string());
  if (!seen.empty() && seen != fp) { r["c"] = true; r["wv"] = r.contains("v"); }
  r["s"] = fp;
  all[k] = r;
  safetySave(all);
  wasVerified = r.value("wv", false);
  return r.value("c", false);
}
void safetyAck(const std::string& peer) {
  json all = safetyAll(); std::string k = lcstr(peer);
  if (all.contains(k)) { all[k].erase("c"); all[k].erase("wv"); safetySave(all); }
}
void safetyMark(const std::string& peer, const std::string& fp, bool verified) {
  json all = safetyAll(); std::string k = lcstr(peer);
  json r = all.contains(k) ? all[k] : json::object();
  if (verified) { r["v"] = fp; r["s"] = fp; r.erase("c"); r.erase("wv"); } else r.erase("v");
  all[k] = r; safetySave(all);
}
std::wstring securityLabel(const std::string& peer) {
  auto it = g_secPeerFp.find(lcstr(peer));
  if (it == g_secPeerFp.end()) return L"Verify";
  std::string st = safetyStatus(peer, it->second);
  return st == "verified" ? L"Verified" : st == "changed" ? L"Changed \u2014 verify again" : L"Not verified";
}

// Fetch both device lists (fresh) off the UI thread. Also feeds E2E3's device
// registry and sets up sessions, so this chat's E2E3 messages can decrypt.
void loadSecurityInfo(HWND hwnd, const std::string& peer, bool openDialog) {
  std::string me = narrow(g_me);
  std::thread([hwnd, peer, me, openDialog]() {
    auto* si = new SecInfo{ peer };
    auto& e3 = alline::e2e3::Manager::instance();
    si->ok = e3.securityInfo(g_api, me, peer, si->code, si->peerFp);
    if (si->ok && e3.ready()) {
      std::vector<std::pair<std::string, std::string>> pairs;
      for (const auto& d : g_api.devices_of(peer)) pairs.push_back({ peer, d.deviceId });
      e3.prepare(g_api, pairs);
    }
    ::PostMessageW(hwnd, WM_APP_SECINFO, openDialog ? 1 : 0, (LPARAM)si);
  }).detach();
}

// A plain MessageBox: the app runs on Common Controls v5 (no v6 manifest), so
// TaskDialog isn't available — importing it stops the exe from loading at all.
void showSecurityDialog(HWND hwnd, const SecInfo& si) {
  std::string st = safetyStatus(si.peer, si.peerFp);
  std::wstring c = widen(si.code), who = L"@" + widen(lcstr(si.peer));
  std::wstring digits = c.substr(0, 5) + L"  " + c.substr(5, 5) + L"  " + c.substr(10, 5) + L"\n" +
                        c.substr(15, 5) + L"  " + c.substr(20, 5) + L"  " + c.substr(25, 5);
  std::wstring body = L"Security code with " + who + L"\n\n" + digits + L"\n\nIf " + who +
      L" sees the same numbers, nobody — Alline's servers included — has added a device to this conversation. "
      L"Compare them in person or on a call.\n\nStatus: " +
      (st == "verified" ? L"Verified" : st == "changed" ? L"Changed since you verified" : L"Not verified") +
      (st == "verified" ? L"\n\nClear the verification?" : L"\n\nDo the numbers match? Yes marks them verified.");
  int r = ::MessageBoxW(hwnd, body.c_str(), L"Security code", MB_YESNO | MB_ICONINFORMATION | (st == "verified" ? MB_DEFBUTTON2 : 0));
  if (r == IDYES) safetyMark(si.peer, si.peerFp, st != "verified");
  safetyAck(si.peer);
}

// Fetch this account's devices (for gate polling + the Devices list).
void pollDevices(HWND hwnd) {
  if (g_devicesLoading) return;
  g_devicesLoading = true;
  std::thread([hwnd]() {
    auto* v = new std::vector<alline::MyDevice>(g_api.devices_me());
    ::PostMessageW(hwnd, WM_APP_DEVICES, 0, (LPARAM)v);
  }).detach();
}
void loadBlockedList(HWND hwnd) {
  g_blockedLoading = true; g_blockedList.clear();
  std::thread([hwnd]() {
    auto* v = new std::vector<std::string>(g_api.blocked_users());
    ::PostMessageW(hwnd, WM_APP_BLOCKEDLS, 0, (LPARAM)v);
  }).detach();
}
void unblockUser(HWND hwnd, const std::string& user) {
  std::thread([hwnd, user]() {
    g_api.set_blocked(user, false);
    ::PostMessageW(hwnd, WM_APP_BLOCKEDLS, 1, (LPARAM) new std::vector<std::string>(g_api.blocked_users()));
  }).detach();
}
// Ask the server which of `urls` are 18+; result posted back via WM_APP_MEDIAFLAGS.
void queryMediaFlags(HWND hwnd, std::vector<std::string> urls) {
  if (urls.empty()) return;
  std::thread([hwnd, urls]() {
    std::vector<std::string> sens = g_api.media_flags(urls);
    auto* p = new std::pair<std::vector<std::string>, std::vector<std::string>>(urls, sens);
    ::PostMessageW(hwnd, WM_APP_MEDIAFLAGS, 0, (LPARAM)p);
  }).detach();
}
void deviceAction(HWND hwnd, const std::string& deviceId, int kind, const std::string& password) {
  std::string me = narrow(g_me);
  alline::crypto::RsaKey priv = g_e2ePriv;
  std::thread([hwnd, deviceId, kind, password, me, priv]() {
    // Key transparency: sign WHAT is being approved (this device id + its keys).
    std::string ktSig;
    if (kind == 1 && priv) {
      for (const auto& d : g_api.devices_me())
        if (d.deviceId == deviceId && !d.publicKey.empty())
          ktSig = alline::e2e3::approvalSignature(priv, me, deviceId, d.publicKey, d.ikSign, d.ikDh, d.pq);
    }
    alline::DeviceActionResult r = (kind == 1) ? g_api.device_approve(deviceId, password, ktSig)
                                               : g_api.device_revoke(deviceId, password);
    ::PostMessageW(hwnd, WM_APP_DEVACTION, r.ok ? 1 : 0, 0);
  }).detach();
}

void doSearch(HWND hwnd) {
  std::wstring q = trimw(g_search);
  if (q.empty()) { g_searchFound = false; g_searchLoading = false; return; }
  g_searchLoading = true;
  std::string qn = narrow(q); std::wstring qw = q;
  std::thread([hwnd, qn, qw]() {
    auto r = g_api.search_user(qn);
    auto* d = new SearchDone{ r.success, r.user.username, r.user.avatar, widen(r.user.username), qw };
    ::PostMessageW(hwnd, WM_APP_SEARCH, 0, (LPARAM)d);
  }).detach();
}

void loadChats(HWND hwnd) {
  if (g_loadingChats) return;
  g_loadingChats = true;
  std::thread([hwnd]() {
    auto* v = new std::vector<alline::Chat>(g_api.chats());
    ::PostMessageW(hwnd, WM_APP_CHATS, 0, (LPARAM)v);
  }).detach();
}

void loadMessages(HWND hwnd, int chatIndex) {
  if (chatIndex < 0 || chatIndex >= (int)g_chats.size()) return;
  g_loadingMsgs = true;
  alline::Chat c = g_chats[chatIndex];
  std::thread([hwnd, chatIndex, c]() {
    auto* ld = new MsgLoad{};
    ld->chatIndex = chatIndex;
    ld->msgs = c.isGroup ? g_api.messages_group(c.id) : g_api.messages_with(c.name);
    ::PostMessageW(hwnd, WM_APP_MSGS, 0, (LPARAM)ld);
  }).detach();
}

void loadPresence(HWND hwnd, int idx) {
  if (idx < 0 || idx >= (int)g_chats.size()) return;
  alline::Chat c = g_chats[idx];
  if (c.isGroup) return;
  std::string peer = c.name;
  std::thread([hwnd, idx, peer]() {
    alline::Presence p = g_api.presence(peer);
    ::PostMessageW(hwnd, WM_APP_PRESENCE, p.online ? 1 : 0, (LPARAM)idx);
  }).detach();
}

// ── compose editor: selection, clipboard, auto-growing multi-line box ────────
bool composeHasSel() { return g_composeSel >= 0 && g_composeSel != g_composeCaret; }
int composeSelMin() { return std::min(g_composeSel, g_composeCaret); }
int composeSelMax() { return std::max(g_composeSel, g_composeCaret); }
// Word (or same-class run) around `idx` — for double-click select.
void composeWordBounds(const std::wstring& s, int idx, int& outA, int& outB) {
  int n = (int)s.size();
  if (n == 0) { outA = outB = 0; return; }
  if (idx >= n) idx = n - 1; if (idx < 0) idx = 0;
  auto isWord = [](wchar_t c) { return iswalnum((wint_t)c) != 0 || c == L'_' || c == L'\''; };
  int a = idx, b = idx + 1;
  if (isWord(s[idx])) { while (a > 0 && isWord(s[a - 1])) a--; while (b < n && isWord(s[b])) b++; }
  else { bool sp = iswspace((wint_t)s[idx]) != 0;
    while (a > 0 && !isWord(s[a - 1]) && (iswspace((wint_t)s[a - 1]) != 0) == sp) a--;
    while (b < n && !isWord(s[b]) && (iswspace((wint_t)s[b]) != 0) == sp) b++; }
  outA = a; outB = b;
}
void composeDeleteSel() {
  int a = composeSelMin(), b = composeSelMax();
  g_compose.erase((size_t)a, (size_t)(b - a)); g_composeCaret = a; g_composeSel = -1;
}
namespace set { bool prefBool(const std::string& k, bool d); }
void clipSet(HWND hwnd, const std::wstring& s) {
  if (s.empty() || !::OpenClipboard(hwnd)) return;
  ::EmptyClipboard();
  size_t bytes = (s.size() + 1) * sizeof(wchar_t);
  HGLOBAL h = ::GlobalAlloc(GMEM_MOVEABLE, bytes);
  if (h) { void* p = ::GlobalLock(h); if (p) { memcpy(p, s.c_str(), bytes); ::GlobalUnlock(h); ::SetClipboardData(CF_UNICODETEXT, h); } }
  ::CloseClipboard();
  // Privacy → "Clear clipboard after copy": remember what we put and schedule a
  // wipe. The timer only empties the clipboard if it STILL holds this exact text
  // (so a later copy of something else is never destroyed).
  if (set::prefBool("privacy::Clear clipboard after copy", false)) {
    g_clipGuardText = s;
    ::SetTimer(hwnd, 8, 60000, nullptr);   // one-shot, 60s
  }
}
std::wstring clipGet(HWND hwnd) {
  std::wstring out;
  if (!::IsClipboardFormatAvailable(CF_UNICODETEXT) || !::OpenClipboard(hwnd)) return out;
  HANDLE h = ::GetClipboardData(CF_UNICODETEXT);
  if (h) { wchar_t* p = (wchar_t*)::GlobalLock(h); if (p) out = p; ::GlobalUnlock(h); }
  ::CloseClipboard();
  std::wstring r; for (wchar_t ch : out) if (ch != L'\r') r += ch;  // normalize newlines
  return r;
}

namespace set { double prefNum(const std::string& k, double d); }   // defined later

// Recompute the compose box height from its text (1..6 lines) and reflow the
// message view above it. Called on every text change + on resize.
void layoutCompose(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc); int cw = rc.right, ch = rc.bottom;
  int railW = g_railExpanded ? S(214) : S(72), sideW = S(342), pad = S(14);
  int mainLeft = railW + sideW;
  // Match the compose font to the message text size so the box height is right.
  double txtSz = set::prefNum("chat::Message text size", set::prefNum("personalization::Text size", 16));
  int msgPt = (int)(11.0 * txtSz / 16.0 + 0.5); if (msgPt < 8) msgPt = 8; if (msgPt > 20) msgPt = 20;
  int msgSz = (int)(makeFont(msgPt, FontStyleRegular).GetSize() + 0.5f);
  float lineH = 0, th = 0, tmp = 0;
  dwMeasure(L"Ag", msgSz, false, 0, false, tmp, lineH);
  if (lineH < 1) lineH = (float)S(18);
  // Measure the wrap height against a nominal button slot; the real + / mic
  // buttons then track the resulting bar height (never taller than the input).
  int slot = S(46);
  int measL = mainLeft + pad + slot + S(8), measR = cw - pad - slot - S(10);
  int measW = (measR - measL) - S(18) * 2; if (measW < S(40)) measW = S(40);
  if (!g_compose.empty()) dwMeasure(g_compose, msgSz, false, (float)measW, true, tmp, th); else th = lineH;
  int oneLine = (int)ceil(lineH), maxH = oneLine * 6;
  int textH = (int)ceil(th); if (textH < oneLine) textH = oneLine; if (textH > maxH) textH = maxH;
  int vpad = S(11), composeH = textH + 2 * vpad, composeBottom = ch - S(14);
  int btnD = composeH;   // + and mic buttons are exactly as tall as the input bar
  int leftX = mainLeft + pad + btnD + S(8), rightX = cw - pad - btnD - S(10);
  g_attachR = { mainLeft + pad, composeBottom - btnD, mainLeft + pad + btnD, composeBottom };
  g_composeR = { leftX, composeBottom - composeH, rightX, composeBottom };
  g_sendR = { g_composeR.right + S(10), composeBottom - btnD, g_composeR.right + S(10) + btnD, composeBottom };
  // Preview banners sit above the input in their own reserved strip. A pasted
  // image (if any) sits directly above the field; the reply/edit banner stacks
  // above that.
  int bannerGap = S(14);
  int cur = g_composeR.top;
  if (hasPasteImg()) {
    int ph = S(72);
    g_pasteBannerR = { g_attachR.left, cur - bannerGap - ph, g_sendR.right, cur - bannerGap };
    cur = g_pasteBannerR.top;
  } else g_pasteBannerR = RECT{};
  int bannerH = (g_replyActive || g_editActive) ? S(44) : 0;
  if (bannerH) {
    int gap = hasPasteImg() ? S(8) : bannerGap;
    g_replyBannerR = { g_attachR.left, cur - gap - bannerH, g_sendR.right, cur - gap };
    cur = g_replyBannerR.top;
  } else g_replyBannerR = RECT{};
  g_msgViewR.left = mainLeft; g_msgViewR.right = cw;
  g_msgViewR.bottom = cur - S(8);
}

// Send a raw payload (plain text, or an [IMAGE]/[VIDEO]/[FILE] media payload) to
// chat `idx` — E2E-encrypted for a DM, plaintext for a group/channel. Optional
// reply context quotes an earlier message.
void sendRaw(HWND hwnd, int idx, const std::string& payload,
             const std::string& replyId = "", const std::string& replySender = "") {
  if (idx < 0 || idx >= (int)g_chats.size()) return;
  g_lastSentTick = ::GetTickCount64();   // suppress notifying for my own outgoing echo
  alline::Chat c = g_chats[idx];
  std::wstring plainW = widen(payload);   // local echo (renders media/text)
  // Optimistic bubble: appears instantly and drives the Queued→Delivered→Read
  // label until the real server message replaces it (reconciled in WM_APP_MSGS).
  if (idx == g_selChat) {
    alline::Message om;
    om.id = "local-" + std::to_string(::GetTickCount64());
    om.sender = narrow(g_me);
    om.recipient = c.isGroup ? std::string() : c.name;
    om.chatId = c.isGroup ? c.id : std::string();
    om.text = payload;                    // plaintext → renders directly
    om.timestamp = nowIso();
    om.replyToId = replyId; om.replyToSender = replySender;
    g_msgs.push_back(std::move(om));
    g_laidDirty = true; g_msgScroll = 0;
    ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
  }
  if (c.isGroup) {
    std::string cid = c.id;
    std::string me = narrow(g_me);
    std::thread([hwnd, cid, payload, idx, plainW, replyId, replySender, me]() {
      std::string wire = encryptGroup(cid, me, payload);
      bool ok = !wire.empty() && g_api.send_group_message(cid, wire, replyId, replySender);
      std::string key = alline::e2e::isEncrypted(wire) ? wire : std::string();
      ::PostMessageW(hwnd, WM_APP_SENTDONE, 0, (LPARAM)new SentInfo{ ok, idx, key, plainW });
    }).detach();
  } else {
    std::string peer = c.name, me = narrow(g_me);
    std::thread([hwnd, peer, me, payload, idx, plainW, replyId, replySender]() {
      std::string envelope = encryptDm(peer, me, payload);
      // Can't encrypt → not sent. Never plaintext.
      bool ok = !envelope.empty() && g_api.send_dm(peer, envelope, replyId, replySender);
      std::string key = alline::e2e::isEncrypted(envelope) ? envelope : std::string();
      ::PostMessageW(hwnd, WM_APP_SENTDONE, 0, (LPARAM)new SentInfo{ ok, idx, key, plainW });
    }).detach();
  }
}

// True when the selected 1:1 chat is an outgoing message request still awaiting
// the recipient's approval. On our own /chats a pending DM is always one we sent
// (the server only shows pending chats to their sender), so the composer stays
// locked to a single message until they accept.
bool selChatAwaitingApproval() {
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return false;
  const alline::Chat& c = g_chats[g_selChat];
  return !c.isGroup && c.status == "pending";
}

// Settings helpers used here are defined later in `namespace set`.
namespace set { bool prefBool(const std::string& k, bool d); std::wstring applyEmoticons(std::wstring s); }

void sendCompose(HWND hwnd) {
  if (g_sending || g_uploading || g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  if (selChatAwaitingApproval()) return;              // request pending — locked to one message
  std::wstring wtext = trimw(g_compose);
  if (wtext.empty()) return;
  if (set::prefBool("chat::Replace emoticons", false)) wtext = set::applyEmoticons(wtext);  // Chat Settings
  int idx = g_selChat;
  std::string text = narrow(wtext);

  // ── Editing an existing message ──
  if (g_editActive && !g_editId.empty()) {
    std::string eid = g_editId; bool grp = g_chats[idx].isGroup; std::string gid = g_chats[idx].id;
    std::string peer = g_chats[idx].name, me = narrow(g_me);
    g_editActive = false; g_editId.clear();
    g_compose.clear(); g_composeCaret = 0; g_composeSel = -1; g_status.clear();
    // Optimistic: reflect the new text + "edited" mark right away.
    for (auto& mm : g_msgs) if (mm.id == eid) { mm.isEdited = true; if (grp) mm.text = text; }
    g_laidDirty = true;
    std::thread([hwnd, eid, text, grp, peer, me, idx, gid]() {
      std::string toSend = text;
      std::wstring plainW = widen(text);
      toSend = grp ? encryptGroup(gid, me, text) : encryptDm(peer, me, text);
      if (!toSend.empty()) g_api.edit_message(eid, toSend);   // never plaintext
      // Cache the new envelope's plaintext + refresh so the edit renders.
      std::string key = alline::e2e::isEncrypted(toSend) ? toSend : std::string();
      ::PostMessageW(hwnd, WM_APP_SENTDONE, 0, (LPARAM)new SentInfo{ true, idx, key, plainW });
    }).detach();
    layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
    return;
  }

  // ── Reply context (cleared after this send) ──
  std::string rid, rs;
  if (g_replyActive) { rid = g_replyId; rs = g_replySender; g_replyActive = false; g_replyId.clear(); g_replySender.clear(); g_replyText.clear(); }

  g_sending = true; g_compose.clear(); g_composeCaret = 0; g_composeSel = -1; g_status.clear();
  // A brand-new 1:1 (no server chat yet) becomes a pending request on this first
  // message — lock the composer immediately so no second message can be sent
  // before the /chats refresh confirms the pending state.
  alline::Chat& c = g_chats[idx];
  if (!c.isGroup && c.status.empty()) { c.status = "pending"; g_composeActive = false; }
  layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
  sendRaw(hwnd, idx, text, rid, rs);
}

// ── Voice message recording (waveIn → WAV → upload → [VOICE] payload) ──
constexpr int kRecSr = 16000;          // 16 kHz mono 16-bit (matches web)
constexpr int kMaxRecSec = 120;

std::wstring fmtDur(long long ms) {
  long long s = ms / 1000; wchar_t b[16]; swprintf(b, 16, L"%lld:%02lld", s / 60, s % 60); return b;
}

// Wrap raw PCM in a 44-byte WAV header.
std::vector<BYTE> makeWav(const char* pcm, uint32_t bytes, int sr) {
  uint32_t byteRate = (uint32_t)sr * 2, riff = 36 + bytes;
  std::vector<BYTE> w; w.reserve(44 + bytes);
  auto put4 = [&](const char* s) { w.insert(w.end(), s, s + 4); };
  auto put32 = [&](uint32_t v) { for (int i = 0; i < 4; ++i) w.push_back((BYTE)(v >> (8 * i))); };
  auto put16 = [&](uint16_t v) { w.push_back((BYTE)v); w.push_back((BYTE)(v >> 8)); };
  put4("RIFF"); put32(riff); put4("WAVE"); put4("fmt "); put32(16);
  put16(1); put16(1); put32((uint32_t)sr); put32(byteRate); put16(2); put16(16);
  put4("data"); put32(bytes);
  w.insert(w.end(), (const BYTE*)pcm, (const BYTE*)pcm + bytes);
  return w;
}

void startVoiceRecord(HWND hwnd) {
  if (g_recording || g_sending || g_uploading || g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  WAVEFORMATEX fmt{}; fmt.wFormatTag = WAVE_FORMAT_PCM; fmt.nChannels = 1;
  fmt.nSamplesPerSec = kRecSr; fmt.wBitsPerSample = 16; fmt.nBlockAlign = 2; fmt.nAvgBytesPerSec = kRecSr * 2;
  if (::waveInOpen(&g_waveIn, WAVE_MAPPER, &fmt, 0, 0, CALLBACK_NULL) != MMSYSERR_NOERROR) {
    g_waveIn = nullptr; g_status = L"Microphone unavailable"; g_statusError = true; ::InvalidateRect(hwnd, nullptr, FALSE); return;
  }
  g_recPcm.assign((size_t)kMaxRecSec * kRecSr * 2, 0);
  g_recHdr = {}; g_recHdr.lpData = g_recPcm.data(); g_recHdr.dwBufferLength = (DWORD)g_recPcm.size();
  ::waveInPrepareHeader(g_waveIn, &g_recHdr, sizeof(g_recHdr));
  ::waveInAddBuffer(g_waveIn, &g_recHdr, sizeof(g_recHdr));
  ::waveInStart(g_waveIn);
  g_recording = true; g_recStartTick = ::GetTickCount64(); g_composeActive = false;
  ::SetTimer(hwnd, 4, 200, nullptr);   // refresh the elapsed display + enforce the cap
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Stop recording. send=true uploads + sends as a [VOICE] message; false discards.
void finishVoiceRecord(HWND hwnd, bool send) {
  if (!g_recording) return;
  g_recording = false; ::KillTimer(hwnd, 4);
  long long durMs = (long long)(::GetTickCount64() - g_recStartTick);
  DWORD bytes = 0;
  if (g_waveIn) {
    ::waveInStop(g_waveIn); ::waveInReset(g_waveIn);
    bytes = g_recHdr.dwBytesRecorded;
    ::waveInUnprepareHeader(g_waveIn, &g_recHdr, sizeof(g_recHdr));
    ::waveInClose(g_waveIn); g_waveIn = nullptr;
  }
  int idx = g_selChat;
  if (send && bytes > 0 && durMs >= 600 && idx >= 0 && idx < (int)g_chats.size()) {
    std::vector<BYTE> wav = makeWav(g_recPcm.data(), bytes, kRecSr);
    g_recPcm.clear();
    g_uploading = true; g_status.clear();
    std::thread([hwnd, wav, durMs, idx]() {
      std::string body(wav.begin(), wav.end());
      std::string url = g_api.upload_media("/upload/file?ext=wav", body, "audio/wav");
      std::string payload = url.empty() ? std::string() : ("[VOICE]" + url + "|" + std::to_string(durMs));
      ::PostMessageW(hwnd, WM_APP_UPLOADED, url.empty() ? 0 : 1, (LPARAM)new SentInfo{ !url.empty(), idx, payload, std::wstring() });
    }).detach();
  } else {
    g_recPcm.clear();
    if (send && durMs < 600) { g_status = L"Hold longer to record"; g_statusError = false; }
  }
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

// ── Built-in voice-message player (MCI: real play / pause / seek / position) ──
bool fileExists(const std::wstring& p) { return ::GetFileAttributesW(p.c_str()) != INVALID_FILE_ATTRIBUTES; }
std::wstring voiceTempPath(const std::string& url) {
  wchar_t tmp[MAX_PATH]; ::GetTempPathW(MAX_PATH, tmp);
  return std::wstring(tmp) + L"alline_v_" + hashKey(url) + L".wav";
}
void voiceStop() {
  ::mciSendStringW(L"close allinevoice", nullptr, 0, nullptr);
  g_vpPlaying = false; g_vpUrl.clear(); g_vpPosMs = 0; g_vpLenMs = 0;
}
// Open a downloaded WAV in MCI and start playing (called on the UI thread once
// the file is on disk).
void voiceStartMci(HWND hwnd, const std::wstring& path, const std::string& url, long long durMs) {
  ::mciSendStringW(L"close allinevoice", nullptr, 0, nullptr);
  std::wstring open = L"open \"" + path + L"\" type waveaudio alias allinevoice";
  if (::mciSendStringW(open.c_str(), nullptr, 0, nullptr) != 0) {
    g_vpLoading = false; g_status = L"Couldn't play voice message"; g_statusError = true; ::InvalidateRect(hwnd, nullptr, FALSE); return;
  }
  ::mciSendStringW(L"set allinevoice time format milliseconds", nullptr, 0, nullptr);
  wchar_t buf[64] = {0}; ::mciSendStringW(L"status allinevoice length", buf, 64, nullptr);
  g_vpLenMs = _wtoi64(buf); if (g_vpLenMs <= 0) g_vpLenMs = durMs;
  // Media Controlling → Playback speed (0.5x–2x). MCI speed is per-mille.
  int spd = (int)(set::prefNum("media::Playback speed", 1.0) * 1000 + 0.5);
  if (spd < 500) spd = 500; if (spd > 2000) spd = 2000;
  wchar_t sc[48]; swprintf(sc, 48, L"set allinevoice speed %d", spd);
  ::mciSendStringW(sc, nullptr, 0, nullptr);
  // Media Controlling → Playback volume (0–100% → MCI 0–1000).
  int vol = (int)(set::prefNum("media::Playback volume", 100) * 10 + 0.5);
  if (vol < 0) vol = 0; if (vol > 1000) vol = 1000;
  wchar_t vc[48]; swprintf(vc, 48, L"setaudio allinevoice volume to %d", vol);
  ::mciSendStringW(vc, nullptr, 0, nullptr);
  ::mciSendStringW(L"play allinevoice from 0", nullptr, 0, nullptr);
  g_vpUrl = url; g_vpPlaying = true; g_vpPosMs = 0; g_vpLoading = false;
  ::SetTimer(hwnd, 5, 100, nullptr);
  ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
}
// Play / pause a voice message. New url → download (cached to temp) then play.
void voiceToggle(HWND hwnd, const std::string& url, long long durMs) {
  if (g_vpUrl == url) {   // same clip → pause / resume
    if (g_vpPlaying) { ::mciSendStringW(L"pause allinevoice", nullptr, 0, nullptr); g_vpPlaying = false; ::KillTimer(hwnd, 5); }
    else { ::mciSendStringW(L"resume allinevoice", nullptr, 0, nullptr); g_vpPlaying = true; ::SetTimer(hwnd, 5, 100, nullptr); }
    ::InvalidateRect(hwnd, &g_msgViewR, FALSE); return;
  }
  voiceStop();
  g_vpLoading = true; g_vpLoadingUrl = url; g_vpLenMs = durMs;
  std::wstring path = voiceTempPath(url); std::string full = absUrl(url);
  ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
  std::thread([hwnd, url, path, full, durMs]() {
    std::wstring outPath = path;
    if (!fileExists(path)) {                       // not cached → download the WAV
      std::string bytes = g_api.fetch_bytes(full);
      if (!bytes.empty()) writeFileBytes(path, bytes); else outPath.clear();
    }
    ::PostMessageW(hwnd, WM_APP_VOICE, 0, (LPARAM)new VoiceReady{ url, outPath, durMs });
  }).detach();
}

std::string lowerExt(const std::wstring& path) {
  size_t dot = path.find_last_of(L'.');
  std::wstring e = (dot == std::wstring::npos) ? L"" : path.substr(dot + 1);
  std::string s; for (wchar_t c : e) s += (char)towlower(c);
  return s;
}
// Find a GDI+ image encoder CLSID by MIME type.
bool getEncoderClsid(const WCHAR* mime, CLSID* clsid) {
  UINT num = 0, size = 0;
  Gdiplus::GetImageEncodersSize(&num, &size);
  if (!size) return false;
  std::vector<BYTE> buf(size);
  auto* codecs = (Gdiplus::ImageCodecInfo*)buf.data();
  Gdiplus::GetImageEncoders(num, size, codecs);
  for (UINT i = 0; i < num; ++i)
    if (wcscmp(codecs[i].MimeType, mime) == 0) { *clsid = codecs[i].Clsid; return true; }
  return false;
}
// Grab an image from the clipboard (CF_DIB / CF_BITMAP) and encode it as PNG.
// Returns false if the clipboard holds no image.
bool clipGetImagePng(HWND hwnd, std::vector<uint8_t>& out, int& w, int& h) {
  bool hasDib = ::IsClipboardFormatAvailable(CF_DIB) != 0;
  bool hasBmp = ::IsClipboardFormatAvailable(CF_BITMAP) != 0;
  if (!hasDib && !hasBmp) return false;
  if (!::OpenClipboard(hwnd)) return false;
  std::unique_ptr<Bitmap> src;
  if (hasDib) {
    HANDLE hData = ::GetClipboardData(CF_DIB);
    if (hData) {
      void* p = ::GlobalLock(hData);
      if (p) {
        BITMAPINFO* bi = (BITMAPINFO*)p;
        int clr = bi->bmiHeader.biClrUsed;
        if (clr == 0 && bi->bmiHeader.biBitCount <= 8) clr = 1 << bi->bmiHeader.biBitCount;
        BYTE* bits = (BYTE*)p + bi->bmiHeader.biSize + clr * sizeof(RGBQUAD);
        if (bi->bmiHeader.biCompression == BI_BITFIELDS) bits += 3 * sizeof(DWORD);
        auto* b = new Bitmap(bi, bits);
        if (b->GetLastStatus() == Ok) src.reset(b); else delete b;
        ::GlobalUnlock(hData);
      }
    }
  }
  if (!src && hasBmp) {
    HBITMAP hb = (HBITMAP)::GetClipboardData(CF_BITMAP);
    if (hb) { auto* b = Bitmap::FromHBITMAP(hb, nullptr); if (b && b->GetLastStatus() == Ok) src.reset(b); else delete b; }
  }
  ::CloseClipboard();
  if (!src) return false;
  w = (int)src->GetWidth(); h = (int)src->GetHeight();
  if (w <= 0 || h <= 0) return false;
  // Flatten to opaque 24bpp — clipboard DIBs often carry a bogus/zero alpha
  // channel that would otherwise encode as fully transparent.
  std::unique_ptr<Bitmap> flat(src->Clone(0, 0, w, h, PixelFormat24bppRGB));
  Bitmap* enc = (flat && flat->GetLastStatus() == Ok) ? flat.get() : src.get();
  CLSID png; if (!getEncoderClsid(L"image/png", &png)) return false;
  IStream* st = nullptr;
  if (::CreateStreamOnHGlobal(nullptr, TRUE, &st) != S_OK || !st) return false;
  bool ok = enc->Save(st, &png, nullptr) == Ok;
  if (ok) {
    HGLOBAL hg = nullptr; ::GetHGlobalFromStream(st, &hg);
    if (hg) { SIZE_T sz = ::GlobalSize(hg); void* pp = ::GlobalLock(hg); if (pp && sz) out.assign((BYTE*)pp, (BYTE*)pp + sz); ::GlobalUnlock(hg); }
  }
  st->Release();
  return ok && !out.empty();
}
// Read a pasted image into the pending attachment + build a preview thumbnail.
bool setPasteImageFromClipboard(HWND hwnd) {
  std::vector<uint8_t> bytes; int w = 0, h = 0;
  if (!clipGetImagePng(hwnd, bytes, w, h)) return false;
  g_pasteBytes = std::move(bytes);
  // Decode the PNG we just made for the preview thumbnail.
  HGLOBAL hg = ::GlobalAlloc(GMEM_MOVEABLE, g_pasteBytes.size());
  if (hg) {
    void* p = ::GlobalLock(hg); memcpy(p, g_pasteBytes.data(), g_pasteBytes.size()); ::GlobalUnlock(hg);
    IStream* st = nullptr;
    if (::CreateStreamOnHGlobal(hg, TRUE, &st) == S_OK) { auto b = std::make_unique<Bitmap>(st); st->Release(); if (b->GetLastStatus() == Ok) g_pasteThumb = std::move(b); }
    else ::GlobalFree(hg);
  }
  return true;
}
// Chat Settings → HD photo upload (off): decode, downscale to ≤maxDim, re-encode
// JPEG (q≈82). Returns the original bytes if already small or on any failure.
std::string downscaleToJpeg(const std::string& bytes, int maxDim) {
  HGLOBAL hIn = ::GlobalAlloc(GMEM_MOVEABLE, bytes.size());
  if (!hIn) return bytes;
  { void* p = ::GlobalLock(hIn); memcpy(p, bytes.data(), bytes.size()); ::GlobalUnlock(hIn); }
  IStream* in = nullptr;
  if (::CreateStreamOnHGlobal(hIn, TRUE, &in) != S_OK || !in) { ::GlobalFree(hIn); return bytes; }
  Bitmap* src = Bitmap::FromStream(in); in->Release();
  if (!src || src->GetLastStatus() != Ok) { delete src; return bytes; }
  int w = (int)src->GetWidth(), h = (int)src->GetHeight(), mx = std::max(w, h);
  if (mx <= maxDim || mx <= 0) { delete src; return bytes; }
  double s = (double)maxDim / mx; int nw = std::max(1, (int)(w * s)), nh = std::max(1, (int)(h * s));
  Bitmap dst(nw, nh, PixelFormat24bppRGB);
  { Graphics g(&dst); g.SetInterpolationMode(InterpolationModeHighQualityBicubic); g.DrawImage(src, 0, 0, nw, nh); }
  delete src;
  CLSID jpg; if (!getEncoderClsid(L"image/jpeg", &jpg)) return bytes;
  IStream* out = nullptr; if (::CreateStreamOnHGlobal(nullptr, TRUE, &out) != S_OK || !out) return bytes;
  ULONG q = 82; Gdiplus::EncoderParameters ep; ep.Count = 1;
  ep.Parameter[0].Guid = Gdiplus::EncoderQuality; ep.Parameter[0].Type = Gdiplus::EncoderParameterValueTypeLong;
  ep.Parameter[0].NumberOfValues = 1; ep.Parameter[0].Value = &q;
  std::string result = bytes;
  if (dst.Save(out, &jpg, &ep) == Ok) {
    HGLOBAL hg = nullptr; ::GetHGlobalFromStream(out, &hg);
    if (hg) { SIZE_T sz = ::GlobalSize(hg); void* p = ::GlobalLock(hg); if (p && sz) result.assign((const char*)p, sz); ::GlobalUnlock(hg); }
  }
  out->Release();
  return result;
}

// Read a file, upload it, build the media payload, then send it.
void sendAttachment(HWND hwnd, const std::wstring& path, int kind) {  // kind 0=image 1=video 2=file
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  int idx = g_selChat;
  std::string cap = narrow(trimw(g_compose));
  std::string fname = narrow(path.substr(path.find_last_of(L"\\/") + 1));
  std::string ext = lowerExt(path);
  g_compose.clear(); g_composeCaret = 0; g_composeSel = -1; g_uploading = true; g_status.clear();
  layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
  std::wstring wpath = path;
  std::thread([hwnd, wpath, kind, cap, fname, ext, idx]() {
    std::string bytes = readFileBytes(wpath);
    std::string url, payload;
    if (!bytes.empty()) {
      if (kind == 0) {
        std::string ct = ext == "png" ? "image/png" : ext == "gif" ? "image/gif" : ext == "webp" ? "image/webp" : "image/jpeg";
        // HD photo upload off (and not an animated GIF) → downscale + JPEG-recompress.
        if (!set::prefBool("chat::HD photo upload", false) && ext != "gif") {
          std::string scaled = downscaleToJpeg(bytes, 1600);
          if (scaled.size() < bytes.size()) { bytes = scaled; ct = "image/jpeg"; }
        }
        url = g_api.upload_media("/upload/image", bytes, ct);
        payload = "[IMAGE]" + url + "||" + cap;
      } else if (kind == 1) {
        url = g_api.upload_media("/upload/video", bytes, "video/mp4");
        payload = "[VIDEO]" + url + "|||" + cap;
      } else {
        url = g_api.upload_media("/upload/file?ext=" + (ext.empty() ? "bin" : ext), bytes, "application/octet-stream");
        payload = "[FILE]" + url + "|" + fname + "|" + std::to_string(bytes.size()) + "||" + cap;
      }
    }
    ::PostMessageW(hwnd, WM_APP_UPLOADED, url.empty() ? 0 : 1, (LPARAM)new SentInfo{ !url.empty(), idx, payload, std::wstring() });
  }).detach();
}

// Upload + send the pending Ctrl+V pasted image (with the compose text as its
// caption), then clear the pending attachment.
void sendPastedImage(HWND hwnd) {
  if (g_sending || g_uploading || g_selChat < 0 || g_selChat >= (int)g_chats.size() || !hasPasteImg()) return;
  if (selChatAwaitingApproval()) return;
  int idx = g_selChat;
  std::string cap = narrow(trimw(g_compose));
  std::string bytes((const char*)g_pasteBytes.data(), g_pasteBytes.size());
  clearPasteImg();
  g_compose.clear(); g_composeCaret = 0; g_composeSel = -1; g_uploading = true; g_status.clear();
  layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
  std::thread([hwnd, bytes, cap, idx]() mutable {
    std::string ct = "image/png";
    if (!set::prefBool("chat::HD photo upload", false)) {   // downscale big pastes
      std::string scaled = downscaleToJpeg(bytes, 1600);
      if (!scaled.empty() && scaled.size() < bytes.size()) { bytes = scaled; ct = "image/jpeg"; }
    }
    std::string url = g_api.upload_media("/upload/image", bytes, ct);
    std::string payload = url.empty() ? std::string() : ("[IMAGE]" + url + "||" + cap);
    ::PostMessageW(hwnd, WM_APP_UPLOADED, url.empty() ? 0 : 1, (LPARAM)new SentInfo{ !url.empty(), idx, payload, std::wstring() });
  }).detach();
}
// Route a send action: a pending pasted image takes priority, else send text.
void composeSend(HWND hwnd) {
  if (hasPasteImg()) sendPastedImage(hwnd);
  else sendCompose(hwnd);
}

// Parse a decrypted message into a media descriptor. type: 0=text 1=image 2=video 3=file.
struct Media { int type = 0; std::string url; std::wstring caption, name; long long size = 0; };
std::vector<std::wstring> wsplit(const std::wstring& s, wchar_t sep) {
  std::vector<std::wstring> o; size_t st = 0;
  for (size_t i = 0; i <= s.size(); ++i) if (i == s.size() || s[i] == sep) { o.push_back(s.substr(st, i - st)); st = i + 1; }
  return o;
}
Media parseMedia(const std::wstring& t) {
  Media m;
  int prefix = 0;
  if (t.rfind(L"[IMAGE]", 0) == 0) { m.type = 1; prefix = 7; }
  else if (t.rfind(L"[VIDEO]", 0) == 0) { m.type = 2; prefix = 7; }
  else if (t.rfind(L"[FILE]", 0) == 0) { m.type = 3; prefix = 6; }
  else if (t.rfind(L"[VOICE]", 0) == 0 || t.rfind(L"[AUDIO]", 0) == 0) { m.type = 4; prefix = 7; }
  else return m;
  auto p = wsplit(t.substr(prefix), L'|');
  auto join = [&](size_t from) { std::wstring r; for (size_t i = from; i < p.size(); ++i) { if (i > from) r += L'|'; r += p[i]; } return r; };
  if (m.type == 1) { m.url = narrow(p.size() > 0 ? p[0] : L""); m.caption = join(2); }
  else if (m.type == 2) { m.url = narrow(p.size() > 0 ? p[0] : L""); m.caption = join(3); }
  else if (m.type == 4) { m.url = narrow(p.size() > 0 ? p[0] : L""); if (p.size() > 1) m.size = _wtoi64(p[1].c_str()); }  // size = durationMs
  else { m.url = narrow(p.size() > 0 ? p[0] : L""); m.name = p.size() > 1 ? p[1] : L"file"; if (p.size() > 2) m.size = _wtoi64(p[2].c_str()); m.caption = join(4); }
  return m;
}

// Chat Settings → Save to gallery: write a received image into Pictures\Alline
// Chat once (deduped by URL hash), off the UI thread.
void saveGalleryImage(const std::string& url, const std::string& bytes) {
  wchar_t pics[MAX_PATH];
  if (::SHGetFolderPathW(nullptr, CSIDL_MYPICTURES, nullptr, 0, pics) != S_OK) return;
  std::wstring dir = std::wstring(pics) + L"\\Alline Chat"; ::CreateDirectoryW(dir.c_str(), nullptr);
  std::string ext = "jpg";
  size_t q = url.find('?'); std::string clean = q == std::string::npos ? url : url.substr(0, q);
  size_t dot = clean.find_last_of('.');
  if (dot != std::string::npos && clean.size() - dot <= 5) { ext = clean.substr(dot + 1); for (char& c : ext) c = (char)tolower(c); }
  std::wstring path = dir + L"\\alline_" + hashKey(url) + L"." + widen(ext);
  if (::GetFileAttributesW(path.c_str()) != INVALID_FILE_ATTRIBUTES) return;   // already saved
  writeFileBytes(path, bytes);
}

// Lower-case extension from a URL (query stripped); "" if none / too long.
std::string urlExt(const std::string& url) {
  size_t q = url.find('?'); std::string c = q == std::string::npos ? url : url.substr(0, q);
  size_t d = c.find_last_of('.'); std::string e = (d == std::string::npos) ? "" : c.substr(d + 1);
  for (char& ch : e) ch = (char)tolower((unsigned char)ch);
  return e.size() <= 5 ? e : std::string();
}
// Media Controlling → Open videos with = "Default player": fetch the video to
// %TEMP% (cached) then open it in the system's default video app.
void downloadVideoAndOpen(HWND hwnd, const std::string& url) {
  std::string full = absUrl(url), ext = urlExt(url); if (ext.empty()) ext = "mp4";
  wchar_t tmp[MAX_PATH]; ::GetTempPathW(MAX_PATH, tmp);
  std::wstring path = std::wstring(tmp) + L"alline_vid_" + hashKey(url) + L"." + widen(ext);
  g_status = L"Opening video\x2026"; g_statusError = false; ::InvalidateRect(hwnd, nullptr, FALSE);
  std::thread([hwnd, full, path]() {
    if (::GetFileAttributesW(path.c_str()) == INVALID_FILE_ATTRIBUTES) {
      std::string b = g_api.fetch_bytes(full);
      if (!b.empty()) writeFileBytes(path, b);
    }
    if (::GetFileAttributesW(path.c_str()) != INVALID_FILE_ATTRIBUTES)
      ::ShellExecuteW(hwnd, L"open", path.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
    else
      ::ShellExecuteW(hwnd, L"open", widen(full).c_str(), nullptr, nullptr, SW_SHOWNORMAL);  // fallback → browser
  }).detach();
}

// Download + cache a media image (non-circular, unlike avatars). When Chat
// Settings → Auto-download media is off, only fetch images the user tapped
// (force=true or previously forced); otherwise return null (tap-to-load).
Bitmap* getMedia(HWND hwnd, const std::string& url, bool force = false) {
  if (url.empty()) return nullptr;
  auto it = g_mediaCache.find(url);
  if (it != g_mediaCache.end()) return it->second.get();
  if (g_mediaPending.count(url)) return nullptr;
  if (force) g_mediaForced.insert(url);
  if (!g_mediaForced.count(url) && !set::prefBool("chat::Auto-download media", true)) return nullptr;
  g_mediaPending.insert(url);
  std::string full = absUrl(url);
  std::thread([hwnd, url, full]() {
    std::string bytes = g_api.fetch_bytes(full);
    if (!bytes.empty() && set::prefBool("chat::Save to gallery", false)) saveGalleryImage(url, bytes);
    std::unique_ptr<Bitmap> bmp;
    if (!bytes.empty()) {
      HGLOBAL hg = ::GlobalAlloc(GMEM_MOVEABLE, bytes.size());
      if (hg) { void* m = ::GlobalLock(hg); memcpy(m, bytes.data(), bytes.size()); ::GlobalUnlock(hg);
        IStream* st = nullptr;
        if (::CreateStreamOnHGlobal(hg, TRUE, &st) == S_OK) { auto b = std::make_unique<Bitmap>(st); st->Release(); if (b->GetLastStatus() == Ok) bmp = std::move(b); }
        else ::GlobalFree(hg); }
    }
    ::PostMessageW(hwnd, WM_APP_MEDIA, 0, (LPARAM)new AvatarLoad{ url, std::move(bmp) });
  }).detach();
  return nullptr;
}

std::wstring pickFile(HWND hwnd, const wchar_t* filter) {
  wchar_t buf[2048] = { 0 };
  OPENFILENAMEW ofn{ sizeof(ofn) };
  ofn.hwndOwner = hwnd; ofn.lpstrFilter = filter; ofn.lpstrFile = buf; ofn.nMaxFile = 2048;
  ofn.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST | OFN_EXPLORER | OFN_NOCHANGEDIR;
  return ::GetOpenFileNameW(&ofn) ? std::wstring(buf) : std::wstring();
}
bool isImageExt(const std::string& e) { return e == "jpg" || e == "jpeg" || e == "png" || e == "gif" || e == "webp" || e == "bmp"; }
bool isVideoExt(const std::string& e) { return e == "mp4" || e == "mov" || e == "webm" || e == "mkv" || e == "avi" || e == "m4v"; }

void openAttachMenu(HWND hwnd) {
  g_attachMenuOpen = true;
  int mw = S(210), ih = S(44), mh = ih * 2 + S(12);
  int mx = g_attachR.left, my = g_attachR.top - mh - S(8);
  g_attachMenuR = { mx, my, mx + mw, my + mh };
  g_attachItemR[0] = { mx + S(6), my + S(6), mx + mw - S(6), my + S(6) + ih };
  g_attachItemR[1] = { mx + S(6), my + S(6) + ih, mx + mw - S(6), my + S(6) + ih * 2 };
  ::InvalidateRect(hwnd, nullptr, FALSE);
}
void chooseAttachment(HWND hwnd, int item) {   // 0 = Photo/Video, 1 = Document
  g_attachMenuOpen = false; ::InvalidateRect(hwnd, nullptr, FALSE);
  if (item == 0) {
    std::wstring path = pickFile(hwnd, L"Images and Videos\0*.jpg;*.jpeg;*.png;*.gif;*.webp;*.bmp;*.mp4;*.mov;*.webm;*.mkv;*.m4v\0All Files\0*.*\0\0");
    if (path.empty()) return;
    std::string ext = lowerExt(path);
    sendAttachment(hwnd, path, isVideoExt(ext) ? 1 : isImageExt(ext) ? 0 : 2);
  } else {
    std::wstring path = pickFile(hwnd, L"All Files\0*.*\0\0");
    if (!path.empty()) sendAttachment(hwnd, path, 2);
  }
}

std::string lcstr(std::string s);                    // fwd (defined near the profile panel)
const alline::GroupEvent* nearestUpcomingEvent();    // fwd (defined near countdown helpers)

void layoutHome(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc);
  g_dpi = (int)::GetDpiForWindow(hwnd);
  int cw = rc.right, ch = rc.bottom;
  layoutCaption(cw);
  int t = g_capH;   // content starts below the custom title bar
  int railW = g_railExpanded ? S(214) : S(72);
  int sideW = S(342), hdrH = S(64), searchH = S(56), compH = S(74), pad = S(14), sendD = S(46);
  g_railR = { 0, t, railW, ch };
  g_sideR = { railW, t, railW + sideW, ch };
  g_sideHdrR = { railW, t, railW + sideW, t + hdrH };
  g_mainR = { railW + sideW, t, cw, ch };
  g_chatHdrR = { g_mainR.left, t, cw, t + hdrH };
  g_msgViewR = { g_mainR.left, t + hdrH, cw, ch - compH };
  // Chat-header action buttons (accent circles): video is rightmost, call left of it.
  int ab = S(38);
  g_videoR = { cw - S(18) - ab, t + (hdrH - ab) / 2, cw - S(18), t + (hdrH - ab) / 2 + ab };
  g_callR  = { g_videoR.left - S(10) - ab, g_videoR.top, g_videoR.left - S(10), g_videoR.bottom };
  layoutCompose(hwnd);   // compose box + send button + message-view bottom (auto-grows with text)
  // Small closable countdown reminder — a thin pill below the header for the
  // nearest upcoming group event; the big banner lives in group settings.
  g_eventBannerR = RECT{}; g_eventBannerCloseR = RECT{};
  if (g_selChat >= 0 && g_selChat < (int)g_chats.size() && g_chats[g_selChat].isGroup
      && g_gdLoaded && g_gdId == g_chats[g_selChat].id && !g_eventBannerDismissed && nearestUpcomingEvent()) {
    int bh = S(40), bx = g_mainR.left + S(14), by = t + hdrH + S(8), bw = cw - S(14) - bx;
    if (bw > S(140)) {
      g_eventBannerR = { bx, by, bx + bw, by + bh };
      g_msgViewR.top = g_eventBannerR.bottom + S(8);
      int cd = S(24), cy = by + (bh - cd) / 2;
      g_eventBannerCloseR = { g_eventBannerR.right - S(8) - cd, cy, g_eventBannerR.right - S(8), cy + cd };
    }
  }
  // Sidebar-title action buttons (accent circles).
  { int bb = S(36);
    g_newGroupR = { g_sideHdrR.right - S(14) - bb, t + (hdrH - bb) / 2, g_sideHdrR.right - S(14), t + (hdrH - bb) / 2 + bb };
    g_newChatR  = { g_newGroupR.left - S(10) - bb, g_newGroupR.top, g_newGroupR.left - S(10), g_newGroupR.bottom }; }
  // Rail no longer shows a logo (the title bar carries the brand now).
  g_logoBtnR = { 0, 0, 0, 0 };
  // Nav-rail buttons (chats active). Last one doubles as Log out.
  int bs = g_railExpanded ? (railW - S(16)) : S(46);
  int bx = g_railExpanded ? S(8) : (railW - bs) / 2, by = t + S(20);
  g_railBtnR.assign(5, RECT{});
  for (int i = 0; i < 4; ++i) { g_railBtnR[i] = { bx, by, bx + bs, by + S(46) }; by += S(54); }
  g_railBtnR[4] = { bx, ch - S(58), bx + bs, ch - S(58) + S(46) };  // bottom = You/Log out
  g_logoutR = g_railBtnR[4];
  // Alt-view (Contacts / Communities / Settings) list rows.
  g_altRowR.clear(); g_altMap.clear();
  {
    int ay = t + hdrH + S(8);
    if (g_navView == Nav::Contacts || g_navView == Nav::Communities) {
      bool wantGroup = (g_navView == Nav::Communities);
      for (int i = 0; i < (int)g_chats.size(); ++i)
        if (g_chats[i].isGroup == wantGroup) {
          g_altRowR.push_back({ railW, ay, railW + sideW, ay + S(64) }); g_altMap.push_back(i); ay += S(64);
        }
    }
    // Settings renders as a centered column in the main pane (no sidebar rows).
  }

  int rowH = (g_compact ? S(60) : S(72)), rowsTop = t + hdrH + searchH;
  int visibleH = ch - rowsTop, contentH = (int)g_chats.size() * rowH;
  g_sideMaxScroll = std::max(0, contentH - visibleH);
  if (g_sideScroll > g_sideMaxScroll) g_sideScroll = g_sideMaxScroll;
  if (g_sideScroll < 0) g_sideScroll = 0;
  int y = rowsTop - g_sideScroll;
  g_chatRowR.assign(g_chats.size(), RECT{});
  for (size_t i = 0; i < g_chats.size(); ++i) { g_chatRowR[i] = { railW, y, railW + sideW, y + rowH }; y += rowH; }

  // New-conversation panel (replaces the sidebar list when open).
  if (g_newChatOpen) {
    int bb = S(28);   // small circular back button
    int by = t + (hdrH - bb) / 2;
    g_ncBackR = { railW + S(12), by, railW + S(12) + bb, by + bb };
    g_ncSearchR = { railW + S(14), t + hdrH + S(6), railW + sideW - S(14), t + hdrH + S(6) + S(42) };
    int ny = g_ncSearchR.bottom + S(12);
    g_ncResultR = g_searchFound ? RECT{ railW, ny, railW + sideW, ny + S(64) } : RECT{};
    if (g_searchFound) ny += S(64) + S(6);
    ny += S(28);   // "Contacts" label
    g_ncListTop = ny;
    int rowH = S(60), nRows = 0;
    for (int i = 0; i < (int)g_chats.size(); ++i) if (!g_chats[i].isGroup) ++nRows;
    int visibleH = ch - g_ncListTop;
    g_ncMaxScroll = std::max(0, nRows * rowH - visibleH);
    if (g_ncScroll > g_ncMaxScroll) g_ncScroll = g_ncMaxScroll;
    if (g_ncScroll < 0) g_ncScroll = 0;
    ny = g_ncListTop - g_ncScroll;
    g_ncRowR.clear(); g_ncMap.clear();
    for (int i = 0; i < (int)g_chats.size(); ++i)
      if (!g_chats[i].isGroup) { g_ncRowR.push_back({ railW, ny, railW + sideW, ny + rowH }); g_ncMap.push_back(i); ny += rowH; }
  }

  // Group/Channel chooser dropdown (anchored under the people button).
  if (g_newMenuOpen) {
    int mw = S(232), rowH = S(54);
    int mr = g_newGroupR.right, ml = mr - mw;
    if (ml < g_sideR.left + S(8)) ml = g_sideR.left + S(8);
    int mt = g_newGroupR.bottom + S(10);
    g_nmGroupR   = { ml, mt,        mr, mt + rowH };
    g_nmChannelR = { ml, mt + rowH, mr, mt + rowH * 2 };
  }
  // Create group/channel panel (replaces the sidebar list when open).
  if (g_createOpen) {
    int bb = S(28), cby = t + (hdrH - bb) / 2;
    g_crBackR = { railW + S(12), cby, railW + S(12) + bb, cby + bb };
    int fx = railW + S(20), fw = sideW - S(40);
    int cy = t + hdrH + S(16);
    int av = S(84);
    g_crAvatarR = { railW + sideW / 2 - av / 2, cy, railW + sideW / 2 + av / 2, cy + av };
    cy += av + S(28);
    g_crNameR = { fx, cy, fx + fw, cy + S(44) }; cy += S(44) + S(12);
    g_crDescR = { fx, cy, fx + fw, cy + S(72) }; cy += S(72) + S(18);
    int segH = S(36), half = (fw - S(8)) / 2;
    g_crPubR  = { fx, cy, fx + half, cy + segH };
    g_crPrivR = { fx + half + S(8), cy, fx + fw, cy + segH };
    cy += segH + S(8) + S(36);   // + two-line visibility hint
    g_crSubmitR = { fx, cy, fx + fw, cy + S(48) };
    // "Created" screen (invite link) rects.
    int iy = t + hdrH + S(150);
    g_crInviteR = { fx, iy, fx + fw - S(76), iy + S(44) };
    g_crCopyR   = { fx + fw - S(68), iy, fx + fw, iy + S(44) };
    g_crOpenR   = { fx, iy + S(66), fx + fw, iy + S(66) + S(48) };
  }
  // Add-members picker (replaces the sidebar list when open).
  if (g_addMemOpen) {
    int bb = S(28), by = t + (hdrH - bb) / 2;
    g_amBackR = { railW + S(12), by, railW + S(12) + bb, by + bb };
    g_amSearchR = { railW + S(14), t + hdrH + S(6), railW + sideW - S(14), t + hdrH + S(6) + S(42) };
    int ny = g_amSearchR.bottom + S(12);
    g_amResultR = g_amFound ? RECT{ railW, ny, railW + sideW, ny + S(64) } : RECT{};
    if (g_amFound) ny += S(64) + S(6);
    ny += S(28);   // "Contacts" label
    g_amListTop = ny;
    g_amAddBtnR = { railW + S(16), ch - S(62), railW + sideW - S(16), ch - S(62) + S(48) };
    // Build contact rows: 1:1 peers not already in the group.
    std::set<std::string> existing;
    if (g_gdLoaded && g_gdId == g_addMemGid) for (auto& m : g_gd.members) existing.insert(lcstr(m.username));
    int rowH = S(60), nRows = 0;
    for (int i = 0; i < (int)g_chats.size(); ++i) if (!g_chats[i].isGroup && !existing.count(lcstr(g_chats[i].name))) ++nRows;
    int visibleH = (g_amAddBtnR.top - S(8)) - g_amListTop;
    g_amMaxScroll = std::max(0, nRows * rowH - visibleH);
    if (g_amScroll > g_amMaxScroll) g_amScroll = g_amMaxScroll;
    if (g_amScroll < 0) g_amScroll = 0;
    ny = g_amListTop - g_amScroll;
    g_amRowR.clear(); g_amMap.clear();
    for (int i = 0; i < (int)g_chats.size(); ++i)
      if (!g_chats[i].isGroup && !existing.count(lcstr(g_chats[i].name))) {
        g_amRowR.push_back({ railW, ny, railW + sideW, ny + rowH }); g_amMap.push_back(i); ny += rowH;
      }
  }
  // Add-event form (replaces the sidebar list when open).
  if (g_addEventOpen) {
    int bb = S(28), by = t + (hdrH - bb) / 2;
    g_evBackR = { railW + S(12), by, railW + S(12) + bb, by + bb };
    int fx = railW + S(20), fw = sideW - S(40), cy = t + hdrH + S(18);
    int ph = (int)(fw / 2.4);   // banner background picker (~2.4:1, matches the chat banner)
    g_evBannerPickR = { fx, cy, fx + fw, cy + ph }; cy += ph + S(14);
    g_evTitleR = { fx, cy, fx + fw, cy + S(44) }; cy += S(44) + S(12);
    g_evWhenR  = { fx, cy, fx + fw, cy + S(44) }; cy += S(44) + S(30);
    g_evSubmitR = { fx, cy, fx + fw, cy + S(48) };
  }
}

REAL Sf(float px) { return px * g_dpi / 96.0f; }

// Bake the faint doodle backdrop into a bitmap once per size; blitting it each
// frame is far cheaper than re-tiling with an alpha ColorMatrix every paint.
void ensureBgCache(int w, int h) {
  if (w <= 0 || h <= 0) return;
  if (g_bgCache && g_bgW == w && g_bgH == h) return;
  g_bgW = w; g_bgH = h;
  g_bgCache = std::make_unique<Bitmap>(w, h, PixelFormat32bppPARGB);
  Graphics gg(g_bgCache.get());
  gg.SetInterpolationMode(InterpolationModeHighQualityBicubic);
  gg.Clear(g_wallColor);
  if (g_pattern) {
    // Light: draw the doodle as-is at low alpha. Dark: recolor the (opaque, dark-
    // on-light) doodle to PURE WHITE, with its alpha driven by stroke darkness
    // (1 − luminance) so only the strokes show — white lines on the dark chat bg.
    float o = g_bgOpacity;
    float od = std::min(1.0f, o * 3.4f);   // white strokes need extra punch on the dark bg
    ColorMatrix cm = g_dark
      ? ColorMatrix{ 0,0,0,-od*0.30f,0,  0,0,0,-od*0.59f,0,  0,0,0,-od*0.11f,0,  0,0,0,0,0,  1,1,1,od,1 }
      : ColorMatrix{ 1,0,0,0,0, 0,1,0,0,0, 0,0,1,0,0, 0,0,0,o,0, 0,0,0,0,0 };
    ImageAttributes ia; ia.SetColorMatrix(&cm);
    int tw = S(360), th = (int)((double)g_pattern->GetHeight() * tw / g_pattern->GetWidth());
    for (int py = 0; py < h; py += th)
      for (int px = 0; px < w; px += tw)
        gg.DrawImage(g_pattern.get(), Rect(px, py, tw, th), 0, 0, (INT)g_pattern->GetWidth(), (INT)g_pattern->GetHeight(), UnitPixel, &ia);
  }
}

// ── Spell check + autocorrect (Windows Spell Checking API, en-US) ────────────
ISpellChecker* speller() {
  static ISpellChecker* sc = nullptr; static bool tried = false;
  if (tried) return sc; tried = true;
  ISpellCheckerFactory* fac = nullptr;
  if (SUCCEEDED(::CoCreateInstance(__uuidof(SpellCheckerFactory), nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&fac))) && fac) {
    BOOL ok = FALSE;
    if (SUCCEEDED(fac->IsSupported(L"en-US", &ok)) && ok) fac->CreateSpellChecker(L"en-US", &sc);
    fac->Release();
  }
  return sc;
}
// Misspelled ranges (start, length in UTF-16 units) within `s`.
std::vector<std::pair<int, int>> spellErrors(const std::wstring& s) {
  std::vector<std::pair<int, int>> out;
  ISpellChecker* sc = speller(); if (!sc || s.empty()) return out;
  IEnumSpellingError* errs = nullptr;
  if (FAILED(sc->Check(s.c_str(), &errs)) || !errs) return out;
  for (;;) {
    ISpellingError* e = nullptr;
    if (errs->Next(&e) != S_OK || !e) break;
    ULONG st = 0, ln = 0; e->get_StartIndex(&st); e->get_Length(&ln);
    if (ln > 0) out.push_back({ (int)st, (int)ln });
    e->Release();
  }
  errs->Release();
  return out;
}
// Top spelling suggestion for a single word ("" if none / already correct).
std::wstring spellSuggest(const std::wstring& word) {
  ISpellChecker* sc = speller(); if (!sc || word.empty()) return {};
  IEnumString* en = nullptr;
  if (FAILED(sc->Suggest(word.c_str(), &en)) || !en) return {};
  std::wstring best; LPOLESTR str = nullptr; ULONG f = 0;
  if (en->Next(1, &str, &f) == S_OK && f == 1 && str) { best = str; ::CoTaskMemFree(str); }
  en->Release();
  return best;
}
// Red wavy underline from x0→x1 at baseline y.
void drawSquiggle(Graphics& g, REAL x0, REAL x1, REAL y, const Color& c) {
  if (x1 - x0 < 2) return;
  std::vector<PointF> pts; REAL amp = Sf(1.4f), step = Sf(2.2f); bool up = true;
  for (REAL xx = x0; xx <= x1; xx += step) { pts.push_back(PointF(xx, y + (up ? -amp : amp))); up = !up; }
  if (pts.size() < 2) return;
  Pen p(c, Sf(1.1f)); p.SetStartCap(LineCapRound); p.SetEndCap(LineCapRound);
  g.DrawLines(&p, pts.data(), (int)pts.size());
}
// Autocorrect the just-completed word (the char at caret-1 is the boundary that
// triggered this). Conservative: only all-lowercase words of length ≥ 3.
void maybeAutocorrect() {
  int wend = g_composeCaret - 1;   // boundary char position
  if (wend < 3) return;
  int wstart = wend;
  while (wstart > 0 && iswalpha(g_compose[wstart - 1])) wstart--;
  int wlen = wend - wstart;
  if (wlen < 3) return;
  std::wstring word = g_compose.substr(wstart, wlen);
  for (wchar_t ch : word) if (ch < L'a' || ch > L'z') return;   // lowercase-only
  if (spellErrors(word).empty()) return;                        // already correct
  std::wstring sug = spellSuggest(word);
  if (sug.empty() || sug == word) return;
  g_compose = g_compose.substr(0, wstart) + sug + g_compose.substr(wend);
  g_composeCaret = wstart + (int)sug.size() + (g_composeCaret - wend);
}

// The web's iMessage-style tail: an 16×18 shape (viewBox 20×20, path
// "M20 0 L20 11 C20 15 14 17 5 17 C10 15 13 12 13 0 Z"), offset 10.2px past the
// bubble's outer edge and drawn *behind* the bubble. Mirrored for "mine".
void drawTail(Graphics& g, REAL bx, REAL by, REAL bw, REAL bh, bool mine, const Color& c) {
  REAL W = Sf(16), H = Sf(18), off = Sf(10.2f);
  REAL boxLeft = mine ? (bx + bw + off - W) : (bx - off);
  REAL boxTop  = by + bh + Sf(1.5f) - H;
  auto P = [&](REAL vx, REAL vy) {
    REAL lx = vx * W / 20.0f, ly = vy * H / 20.0f;
    if (mine) lx = W - lx;
    return PointF(boxLeft + lx, boxTop + ly);
  };
  GraphicsPath p; p.StartFigure();
  p.AddLine(P(20, 0), P(20, 11));
  p.AddBezier(P(20, 11), P(20, 15), P(14, 17), P(5, 17));
  p.AddBezier(P(5, 17), P(10, 15), P(13, 12), P(13, 0));
  p.CloseFigure();
  SolidBrush b(c); g.FillPath(&b, &p);
}
// Cached bubble-body fill (the rounded rect only — the tail stays live above,
// it's small/cheap and its own bounding box overflows the bubble rect on one
// side, which would need extra padding math to cache safely). Keyed by
// (msgIdx, size, color, radius) so a resize, theme change, or deleted-state
// color change all naturally produce a fresh entry — stale ones are just
// never looked up again. Cleared wholesale alongside the other message-pane
// caches whenever the layout is invalidated (selectChat, resize, theme, etc).
struct BubbleKey {
  int msgIdx, w, h, radius; unsigned argb;
  bool operator<(const BubbleKey& o) const {
    return std::tie(msgIdx, w, h, radius, argb) < std::tie(o.msgIdx, o.w, o.h, o.radius, o.argb);
  }
};
std::map<BubbleKey, std::unique_ptr<Bitmap>> g_bubbleFillCache;
void clearBubbleFillCache() { g_bubbleFillCache.clear(); }
Bitmap* bubbleFillBitmap(int msgIdx, REAL w, REAL h, const Color& c) {
  int bw = std::max(1, (int)ceil(w)), bh = std::max(1, (int)ceil(h));
  BubbleKey key{ msgIdx, bw, bh, g_bubbleRadius, c.GetValue() };
  auto it = g_bubbleFillCache.find(key);
  if (it != g_bubbleFillCache.end()) return it->second.get();
  auto bmp = std::make_unique<Bitmap>(bw, bh, PixelFormat32bppPARGB);
  { Graphics bg(bmp.get()); bg.SetSmoothingMode(SmoothingModeAntiAlias); bg.Clear(Color(0, 0, 0, 0));
    GraphicsPath bp; addRoundRect(bp, 0, 0, (REAL)bw, (REAL)bh, (REAL)S(g_bubbleRadius));
    SolidBrush b(c); bg.FillPath(&b, &bp); }
  Bitmap* raw = bmp.get(); g_bubbleFillCache[key] = std::move(bmp); return raw;
}
void drawBubble(Graphics& g, REAL x, REAL y, REAL w, REAL h, bool mine, const Color& c, int msgIdx = -1) {
  if (g_bubbleTails) drawTail(g, x, y, w, h, mine, c);   // behind the bubble — stays live
  if (msgIdx >= 0) {
    if (Bitmap* fill = bubbleFillBitmap(msgIdx, w, h, c)) { g.DrawImage(fill, (INT)x, (INT)y); return; }
  }
  GraphicsPath bp; addRoundRect(bp, x, y, w, h, (REAL)S(g_bubbleRadius));
  SolidBrush b(c); g.FillPath(&b, &bp);
}

// Small accent-filled circular icon button (call, video, new chat, new group).
void drawCircleBtn(Graphics& g, RECT r, const char* icon, bool hot = false) {
  REAL d = (REAL)std::min(r.right - r.left, r.bottom - r.top);
  SolidBrush b(hot ? kAccentDim : kAccent);
  g.FillEllipse(&b, (REAL)r.left, (REAL)r.top, d, d);
  int inset = S(11);
  RECT ib = { r.left + inset, r.top + inset, r.left + (int)d - inset, r.top + (int)d - inset };
  drawIcon(g, icon, ib, Color(255, 255, 255, 255));
}

bool isMaximized(HWND h) { WINDOWPLACEMENT wp{ sizeof(wp) }; return ::GetWindowPlacement(h, &wp) && wp.showCmd == SW_SHOWMAXIMIZED; }

void layoutCaption(int cw) {
  g_capH = S(40);
  int bw = S(30), gap = S(6), m = S(14), cx = cw - m;
  g_closeR = { cx - bw, 0, cx, g_capH };
  g_maxR   = { g_closeR.left - gap - bw, 0, g_closeR.left - gap, g_capH };
  g_minR   = { g_maxR.left - gap - bw, 0, g_maxR.left - gap, g_capH };
}
int captionHit(int x, int y) {
  POINT p{ x, y };
  if (::PtInRect(&g_minR, p)) return 1;
  if (::PtInRect(&g_maxR, p)) return 2;
  if (::PtInRect(&g_closeR, p)) return 3;
  return 0;
}

// The signature move: three Alline-gradient "traffic lights" (blue/purple/pink)
// that stay as clean colored dots until you hover the cluster, when each reveals
// its glyph. `fillStrip` paints the opaque bar (Home); Auth lets the doodle show.
void drawCaption(Graphics& g, HWND hwnd, int cw, bool fillStrip) {
  if (fillStrip) {
    SolidBrush b(kRailBg); g.FillRectangle(&b, 0.0f, 0.0f, (REAL)cw, (REAL)g_capH);   // same chrome as the rail
  }
  if (g_logo) {  // Alline wordmark, left
    int lh = S(24); double asp = (double)g_logo->GetWidth() / g_logo->GetHeight();
    int lw = (int)(lh * asp);
    g.DrawImage(g_logo.get(), Rect(S(16), (g_capH - lh) / 2, lw, lh), 0, 0, (INT)g_logo->GetWidth(), (INT)g_logo->GetHeight(), UnitPixel);
  }
  bool maxd = isMaximized(hwnd);
  struct Dot { RECT r; Color c; int kind; };  // kind: 1=min 2=max 3=close
  Dot dots[3] = {
    { g_minR,   Color(255,   0,  98, 255), 1 },   // #0062FF
    { g_maxR,   Color(255, 108,  78, 240), 2 },   // #6C4EF0 accent
    { g_closeR, Color(255, 240,  70, 110), 3 },   // pink-red
  };
  REAL d = (REAL)S(13);
  for (int i = 0; i < 3; ++i) {
    Dot& dt = dots[i];
    REAL cxp = (REAL)((dt.r.left + dt.r.right) / 2), cyp = (REAL)((dt.r.top + dt.r.bottom) / 2);
    bool press = (g_capPressed == dt.kind);
    Color col = dt.c;
    if (press) col = Color(255, (BYTE)(col.GetR() * 3 / 4), (BYTE)(col.GetG() * 3 / 4), (BYTE)(col.GetB() * 3 / 4));
    else if (!g_capHover) col = Color(230, col.GetR(), col.GetG(), col.GetB());
    SolidBrush b(col); g.FillEllipse(&b, cxp - d / 2, cyp - d / 2, d, d);
    if (g_capHover) {
      Pen gp(Color(255, 255, 255, 255), Sf(1.3f)); gp.SetStartCap(LineCapRound); gp.SetEndCap(LineCapRound);
      REAL k = d * 0.26f;
      if (dt.kind == 1) {                    // minus
        g.DrawLine(&gp, cxp - k, cyp, cxp + k, cyp);
      } else if (dt.kind == 2) {             // maximize / restore
        if (maxd) { REAL s = k * 1.15f, o = k * 0.5f;
          g.DrawRectangle(&gp, cxp - s / 2 + o, cyp - s / 2 - o, s, s);
          SolidBrush cover(col); g.FillRectangle(&cover, cxp - s / 2 - o + Sf(0.5f), cyp - s / 2 + o + Sf(0.5f), s - Sf(1), s - Sf(1));
          g.DrawRectangle(&gp, cxp - s / 2 - o, cyp - s / 2 + o, s, s);
        } else { REAL s = k * 1.6f; g.DrawRectangle(&gp, cxp - s / 2, cyp - s / 2, s, s); }
      } else {                               // close ×
        g.DrawLine(&gp, cxp - k, cyp - k, cxp + k, cyp + k);
        g.DrawLine(&gp, cxp - k, cyp + k, cxp + k, cyp - k);
      }
    }
  }
}

// ═══════════════════════════════════════════════════════════════════════════
// Settings — a faithful native port of the web app's Settings (home.js). A
// grouped list of colored-tile rows opens detail sub-pages of section cards
// holding iOS toggles / value rows / sliders / pickers, with a live search
// filter; toggles & sliders persist (cosmetically) to settings.json. Rendered
// as a centered column in the main pane (the sidebar shows just the title).
// ═══════════════════════════════════════════════════════════════════════════
void pillG(Graphics& g, RECT r, const Color& c, REAL rad);   // defined later — shared filled-rounded-rect primitive
namespace set {
Color CardBg(255, 246, 245, 251);          // #f6f5fb — swapped for dark mode
Color Divider(255, 236, 236, 242);         // #ececf2
Color Sub(255, 138, 138, 148);             // #8a8a94 (subtitle / value)
Color GroupLbl(255, 154, 154, 165);        // #9a9aa5
Color SubDim(255, 107, 107, 118);          // #6b6b76
Color SwitchOff(255, 210, 210, 220);       // #d2d2dc
const Color SwitchOn(255, 35, 201, 101);   // #23c965
const Color Warn(255, 229, 72, 77);        // #e5484d
Color Chevron(255, 200, 200, 208);         // #c8c8d0

// ── preference store (cosmetic, persisted to %LOCALAPPDATA%\AllineChat\settings.json) ──
void loadPrefs() {
  if (g_prefsLoaded) return; g_prefsLoaded = true;
  std::string s = readFileBytes(cacheDir() + L"\\settings.json");
  if (s.empty()) return;
  try { json j = json::parse(s); for (auto it = j.begin(); it != j.end(); ++it)
          if (it->is_string()) g_prefs[it.key()] = it->get<std::string>(); } catch (...) {}
}
void savePrefs() {
  json j = json::object(); for (auto& kv : g_prefs) j[kv.first] = kv.second;
  writeFileBytes(cacheDir() + L"\\settings.json", j.dump());
}
std::string prefGet(const std::string& k, const std::string& d) { auto it = g_prefs.find(k); return it == g_prefs.end() ? d : it->second; }
void prefSetMem(const std::string& k, const std::string& v) { g_prefs[k] = v; }  // no disk write (slider drag)
void prefSet(const std::string& k, const std::string& v) { g_prefs[k] = v; savePrefs(); }
bool prefBool(const std::string& k, bool d) { auto it = g_prefs.find(k); return it == g_prefs.end() ? d : (it->second == "1"); }
double prefNum(const std::string& k, double d) { auto it = g_prefs.find(k); if (it == g_prefs.end()) return d; try { return std::stod(it->second); } catch (...) { return d; } }
// Some Privacy rows drive the same pref as their Chat-Settings twin.
std::string prefKeyFor(const std::string& route, const std::wstring& title) {
  std::string k = route + "::" + narrow(title);
  if (k == "privacy::Read receipts") return "chat::Read receipts";
  // Auto-download media + Save to gallery appear on more than one page — one pref.
  if (k == "storage::Auto-download media" || k == "media::Auto-download media") return "chat::Auto-download media";
  if (k == "storage::Save to gallery"     || k == "media::Save to gallery")     return "chat::Save to gallery";
  return k;
}

// ── data model (mirrors home.js SET_PAGES / SET_GROUPS / SETTING_OPTIONS) ──
enum SCtl { SC_Toggle, SC_Nav, SC_Slider, SC_Info, SC_Para };
struct SetCtl {
  SCtl type; std::wstring title, subtitle, value, body, suffix;
  bool def = false, warn = false; double smin = 0, smax = 0, sdef = 0; bool sfloat = false;
};
struct SetSection { std::wstring header; std::vector<SetCtl> controls; };
struct SetPage { std::wstring title; std::vector<SetSection> sections; };
SetCtl T(const wchar_t* t, const wchar_t* sub, bool def, bool warn = false) { SetCtl c; c.type = SC_Toggle; c.title = t; if (sub) c.subtitle = sub; c.def = def; c.warn = warn; return c; }
SetCtl N(const wchar_t* t, const wchar_t* sub, const wchar_t* val) { SetCtl c; c.type = SC_Nav; c.title = t; if (sub) c.subtitle = sub; if (val) c.value = val; return c; }
SetCtl Sl(const wchar_t* t, double def, double mn, double mx, const wchar_t* sfx) { SetCtl c; c.type = SC_Slider; c.title = t; c.sdef = def; c.smin = mn; c.smax = mx; c.suffix = sfx; c.sfloat = (std::wstring(sfx) == L"x"); return c; }
SetCtl Inf(const wchar_t* t, const wchar_t* val) { SetCtl c; c.type = SC_Info; c.title = t; c.value = val; return c; }
SetCtl Par(const wchar_t* t, const wchar_t* body) { SetCtl c; c.type = SC_Para; c.title = t; c.body = body; return c; }
SetSection Sec(const wchar_t* h, std::vector<SetCtl> ctls) { SetSection s; if (h) s.header = h; s.controls = std::move(ctls); return s; }

const std::map<std::string, SetPage>& pages() {
  static std::map<std::string, SetPage> m;
  if (!m.empty()) return m;
  m["chat"] = { L"Chat Settings", {
    Sec(L"MESSAGING", { T(L"Enter is send", L"Send messages with the Enter key", true), T(L"Spell check", L"Check spelling as you type", true),
      T(L"Autocorrect", L"Suggest spelling fixes as you type (offline)", true), T(L"Replace emoticons", L"Turn :) into \U0001F642 when you send", false),
      T(L"24-hour time", L"Show times like 14:30 instead of 2:30 PM", false), T(L"Read receipts", L"Let others see when you've read", true) }),
    Sec(L"MEDIA", { T(L"Auto-download media", L"Load photos and videos automatically", true), T(L"HD photo upload", L"Send photos at full resolution", false) }),
    Sec(L"APPEARANCE", { Sl(L"Message text size", 16, 12, 24, L"sp"), N(L"Chat wallpaper", nullptr, L"Default"), T(L"Show message timestamps", L"Show the time under each message", false) }),
  }};
  m["notifications"] = { L"Notifications", {
    Sec(nullptr, { T(L"Allow Notifications", L"Master switch for all alerts", true) }),
    Sec(L"MESSAGES", { T(L"Message notifications", L"Alert me about new messages", true), N(L"Show Previews", nullptr, L"When Unlocked") }),
    Sec(L"SOUND", { T(L"Play sound", L"Play a sound for new messages", true), N(L"Notification sound", nullptr, L"Chime"), N(L"Ringtone", nullptr, L"Classic") }),
    Sec(L"BADGES", { T(L"App icon badge", L"Flag the taskbar icon when messages arrive", true) }),
    Sec(L"SCHEDULE", { T(L"Quiet hours", L"Silence notifications on a schedule", false), N(L"Quiet hours schedule", nullptr, L"10 PM – 7 AM") }),
  }};
  m["personalization"] = { L"Personalization", {
    Sec(L"THEME", { T(L"Dark mode", L"Use a dark color scheme", false), N(L"Accent Color", nullptr, L"Purple") }),
    Sec(L"CHAT", { N(L"Chat Wallpaper", nullptr, L"Default"), Sl(L"Background opacity", 17, 0, 50, L"%"),
      T(L"Bubble tails", L"iMessage-style speech-bubble tails", true), N(L"Font", nullptr, L"System") }),
    Sec(L"TEXT", { Sl(L"Text size", 16, 12, 24, L"sp"), T(L"Bold text", L"Use a heavier weight for messages", false), T(L"Larger emoji", L"Show standalone emoji bigger", true) }),
    Sec(L"MOTION & EFFECTS", { T(L"Reduce motion", L"Minimize animations", false), T(L"Reduce transparency", L"Make blurred surfaces more solid", false), T(L"Increase contrast", nullptr, false) }),
    Sec(L"LAYOUT", { T(L"Compact mode", L"Tighter spacing for messages and the chat list", false), Sl(L"Message spacing", 8, 2, 18, L"px") }),
    Sec(L"SHAPE", { Sl(L"Corner radius", 18, 0, 28, L"px") }),
  }};
  m["calls"] = { L"Calls & Video", {
    Sec(L"AUDIO", { T(L"Noise suppression", L"Filter out background noise", true), T(L"Echo cancellation", nullptr, true), T(L"Auto gain control", L"Normalize microphone volume", true) }),
    Sec(L"VIDEO", { T(L"HD video", L"Send video at higher quality", true), T(L"Mirror front camera", nullptr, true), T(L"Start calls with video off", nullptr, false), N(L"Default camera", nullptr, L"Front") }),
    Sec(L"DATA", { T(L"Low-data mode", L"Use less bandwidth on calls", false), N(L"Video quality", nullptr, L"Auto") }),
  }};
  m["storage"] = { L"Data & Storage", {
    Sec(L"STORAGE USED", { Inf(L"Photos & media", L"\x2014"), Inf(L"Voice messages", L"\x2014"),
      Inf(L"Chats & app data", L"\x2014"), Inf(L"Total", L"\x2014") }),
    Sec(L"DOWNLOADS", { T(L"Auto-download media", L"Load photos automatically in chats", true),
      T(L"Save to gallery", L"Copy received photos to your Pictures folder", false),
      N(L"Save location", L"Pictures \x203A Alline Chat", nullptr) }),
    Sec(L"MANAGE STORAGE", { N(L"Clear media cache", L"Remove cached photos + voice notes", nullptr),
      N(L"Clear chat cache", L"Messages reload from the server next time", nullptr),
      T(L"Clear cache on exit", L"Empty the media cache when you close the app", false) }),
    Sec(L"ADVANCED", { N(L"Open data folder", L"Show app data in File Explorer", nullptr) }),
  }};
  m["media"] = { L"Media Controlling", {
    Sec(L"VOICE MESSAGES", {
      Sl(L"Playback speed", 1, 0.5, 2, L"x"),
      Sl(L"Playback volume", 100, 0, 100, L"%"),
      T(L"Continuous playback", L"Play the next voice message automatically", true) }),
    Sec(L"PHOTOS", {
      T(L"Auto-download media", L"Load photos automatically in chats", true),
      T(L"Save to gallery", L"Copy received photos to your Pictures folder", false),
      Sl(L"Preview size", 42, 30, 55, L"%") }),
    Sec(L"VIDEOS & FILES", {
      N(L"Open videos with", nullptr, L"Browser"),
      T(L"Confirm before opening files", L"Ask before launching downloaded files", true) }),
    Sec(L"SENSITIVE CONTENT", {
      T(L"Show 18+ content", L"Reveal media marked sensitive \x2014 age verification required", false) }),
  }};
  m["privacy"] = { L"Privacy", {
    Sec(L"MESSAGING", { N(L"Blocked contacts", L"People you've blocked", nullptr), T(L"Read receipts", L"Let others see when you've read", true) }),
    Sec(L"SECURITY ALERTS", {
      T(L"Notify my devices when opened", L"Alert your other devices whenever Alline Chat is opened here", true),
    }),
    Sec(L"THIS DEVICE", {
      T(L"Prevent screen capture", L"Hide app content from screenshots and screen recording", false),
      T(L"Clear clipboard after copy", L"Wipe copied message text from the clipboard after a minute", false),
    }),
  }};
  m["security"] = { L"Security", {
    Sec(L"ENCRYPTION", { Inf(L"Encryption", L"End-to-end"), N(L"Encryption keys", L"View and manage this device's keys", nullptr) }),
    Sec(L"SESSIONS", { N(L"Linked devices", L"Manage apps and browsers signed in", nullptr) }),
  }};
  m["help"] = { L"Help", {
    Sec(L"GET HELP", { N(L"FAQ", L"Answers to common questions", nullptr), N(L"Contact support", nullptr, nullptr), N(L"Report a problem", nullptr, nullptr), N(L"User guide", nullptr, nullptr) }),
    Sec(L"ABOUT", { Inf(L"App version", L"2.0.16"), N(L"What's new", nullptr, nullptr) }),
  }};
  m["faq"] = { L"FAQ", {
    Sec(nullptr, {
      Par(L"Are my messages private?", L"Yes. Direct messages are end-to-end encrypted \x2014 only you and the person you're chatting with can read them. Not even Alline can. Group messages in private groups are encrypted the same way."),
      Par(L"Why does a new device need approval?", L"Encryption keys live only on your trusted devices. When you sign in somewhere new, an existing trusted device must approve it before it can read past chats. Approve devices under Settings \x2192 Devices."),
      Par(L"How do group calls work?", L"Group voice and video run over Alline's own media server. Tap the call button in a group to start one; everyone in the group is rung and can join. You can share your screen and add people mid-call."),
      Par(L"Where are my downloads and cache stored?", L"Cached photos and voice notes live on this PC and can be cleared any time under Settings \x2192 Data & Storage \x2192 Clear cache. Clearing never deletes your actual messages."),
    }),
  }};
  m["guide"] = { L"User Guide", {
    Sec(L"BASICS", {
      Par(L"Starting a chat", L"Open the Chats tab and tap the compose button, or pick someone from Contacts. Type in the bar at the bottom and press Enter to send (you can turn Enter-to-send off in Chat Settings)."),
      Par(L"Sending media & voice", L"Use the + button to attach a photo, video, or file. Press and hold the microphone to record a voice message; slide to cancel. Photos can be sent in full resolution via Chat Settings \x2192 HD photo upload."),
    }),
    Sec(L"CALLS", {
      Par(L"Voice & video calls", L"Tap the phone or camera icon in any chat header. In group calls you get a full-screen stage with a video grid, screen share, and an add-people button. Tune microphone processing and video quality under Settings \x2192 Calls & Video."),
    }),
    Sec(L"PERSONALIZING", {
      Par(L"Make it yours", L"Settings \x2192 Personalization changes the accent color, dark mode, chat wallpaper, message text size, corner radius, and spacing. Motion and contrast options are there too for a calmer or clearer look."),
    }),
  }};
  m["whatsnew"] = { L"What's New", {
    Sec(L"VERSION 2.0.16", {
      Par(L"Native group calls", L"Group voice and video now run fully natively \x2014 no browser. A new full-screen call stage brings a live video grid, one-tap screen sharing, add-people mid-call, and 60fps rendering with smooth animations."),
      Par(L"Calls & Video settings", L"Noise suppression, echo cancellation, auto gain, HD/low-data video, default camera, and mirror-my-camera now all take effect in real calls."),
      Par(L"Faster media", L"Camera capture picks your webcam's best frame rate, and video tiles render only when a frame actually changes \x2014 smoother video, less CPU."),
      Par(L"Settings that work", L"Every settings page is now wired to real behavior: voice playback speed, cache management, notification previews, personalization, and more."),
    }),
  }};
  m["feedback"] = { L"Feedback", {
    Sec(L"SHARE YOUR THOUGHTS", { N(L"Rate Alline Chat", nullptr, nullptr), N(L"Suggest a feature", nullptr, nullptr), N(L"Report a bug", nullptr, nullptr) }),
    Sec(L"DIAGNOSTICS", { T(L"Share usage analytics", L"Help improve the app", true), T(L"Crash reports", nullptr, true) }),
  }};
  m["terms"] = { L"Terms of Service", {
    Sec(nullptr, {
      Par(L"Acceptance of Terms", L"By using Alline Chat you agree to these Terms of Service. If you do not agree, do not use the app. We may update these terms from time to time and will notify you of material changes."),
      Par(L"Your Account", L"You are responsible for safeguarding your account and for any activity that happens under it. Keep your credentials private and notify us of any unauthorized use."),
      Par(L"Acceptable Use", L"Don't use Alline Chat to break the law, harass others, distribute malware, or infringe anyone's rights. We may suspend accounts that violate these rules."),
      Par(L"Content", L"You retain ownership of the content you send. Messages are end-to-end encrypted; we cannot read them and do not sell your data."),
    }),
  }};
  m["policy"] = { L"Privacy Policy", {
    Sec(nullptr, {
      Par(L"What We Collect", L"We collect the minimum needed to run the service: your account identifier, device tokens for notifications, and basic diagnostics. Message content is end-to-end encrypted and never readable by us."),
      Par(L"How We Use It", L"Data is used to deliver messages and calls, secure your account, and improve reliability. We do not sell personal data or use message content for advertising."),
      Par(L"Encryption", L"Conversations are protected with end-to-end encryption. Keys live only on your trusted devices. Approving a new device is required before it can read your chats."),
      Par(L"Your Rights", L"You can request export or deletion of your account data at any time from within the app. Deleting your account removes your data from our servers."),
    }),
  }};
  return m;
}

// Main-list groups (icon path, title, tile color, route).
struct Tile { const char* icon; const wchar_t* title; Color color; const char* route; bool evenodd; };
struct GroupDef { const wchar_t* label; std::vector<Tile> items; };
const std::vector<GroupDef>& groups() {
  static std::vector<GroupDef> g;
  if (!g.empty()) return g;
  g = {
    { L"PREFERENCES", {
      { bi::chat_dots, L"Chat Settings", Color(255,52,199,89),  "chat", true },
      { bi::bell,      L"Notifications", Color(255,255,59,48),  "notifications", false },
      { bi::palette,   L"Personalization", Color(255,175,82,222), "personalization", false },
      { bi::video,     L"Calls & Video", Color(255,48,176,199), "calls", true } } },
    { L"DATA & DEVICE", {
      { bi::storage,   L"Data & Storage", Color(255,88,86,214), "storage", false },
      { bi::play,      L"Media Controlling", Color(255,255,149,0), "media", true } } },
    { L"PRIVACY & SECURITY", {
      { bi::lock,      L"Privacy", Color(255,0,122,255), "privacy", false },
      { bi::shield,    L"Security", Color(255,52,199,89), "security", false },
      { bi::devices,   L"Devices", Color(255,88,86,214), "devices", false } } },
    { L"ABOUT & SUPPORT", {
      { bi::help,      L"Help", Color(255,0,122,255), "help", false },
      { bi::feedback,  L"Feedback", Color(255,175,82,222), "feedback", true },
      { bi::doc,       L"Terms of Service", Color(255,142,142,147), "terms", false },
      { bi::policy,    L"Privacy Policy", Color(255,142,142,147), "policy", true } } },
  };
  return g;
}

// Chevron/option nav rows that open a picker sub-page.
struct OptSpec { std::vector<std::wstring> options; std::wstring def; };
const std::map<std::string, OptSpec>& optionSpecs() {
  static std::map<std::string, OptSpec> m;
  if (!m.empty()) return m;
  m["notifications::Show Previews"]        = { { L"Always", L"When Unlocked", L"Never" }, L"When Unlocked" };
  m["notifications::Notification sound"]   = { { L"Chime", L"Note", L"Beacon", L"None" }, L"Chime" };
  m["notifications::Ringtone"]             = { { L"Classic", L"Chime", L"Note", L"Beacon", L"None" }, L"Classic" };
  m["notifications::Quiet hours schedule"] = { { L"10 PM – 7 AM", L"11 PM – 8 AM", L"12 AM – 6 AM", L"9 PM – 9 AM" }, L"10 PM – 7 AM" };
  return m;
}
const OptSpec* optSpecFor(const std::string& route, const std::wstring& title) {
  auto& m = optionSpecs(); auto it = m.find(route + "::" + narrow(title)); return it == m.end() ? nullptr : &it->second;
}

// Support / rating rows open the Alline Chat website (support lives on the web +
// mobile Alline Advice inbox, which the desktop app doesn't host locally).
std::string navUrlFor(const std::string& key) {
  static const std::map<std::string, std::string> m = {
    { "help::Contact support",       "https://allinechat.com" },
    { "help::Report a problem",      "https://allinechat.com" },
    { "feedback::Rate Alline Chat",  "https://allinechat.com" },
    { "feedback::Suggest a feature", "https://allinechat.com" },
    { "feedback::Report a bug",      "https://allinechat.com" },
  };
  auto it = m.find(key); return it == m.end() ? std::string() : it->second;
}
// FAQ / User guide / What's new open in-app content sub-pages (routes below).
std::string contentRouteFor(const std::string& key) {
  if (key == "help::FAQ")        return "faq";
  if (key == "help::User guide") return "guide";
  if (key == "help::What's new") return "whatsnew";
  return std::string();
}

struct AccentDef { const wchar_t* name; Color col; };
const AccentDef kAccents[] = { { L"Purple", Color(255,108,78,240) }, { L"Indigo", Color(255,88,86,214) },
  { L"Blue", Color(255,0,122,255) }, { L"Cyan", Color(255,50,173,230) }, { L"Teal", Color(255,48,176,199) },
  { L"Mint", Color(255,0,199,190) }, { L"Green", Color(255,35,201,101) }, { L"Orange", Color(255,255,149,0) },
  { L"Amber", Color(255,255,190,50) }, { L"Pink", Color(255,255,45,120) }, { L"Rose", Color(255,255,55,95) },
  { L"Red", Color(255,255,59,48) } };
struct WallDef { const wchar_t* name; Color col; bool hair; };
const WallDef kWalls[] = { { L"Default", Color(255,246,245,251), true }, { L"Sky", Color(255,199,226,255), false },
  { L"Mint", Color(255,200,238,214), false }, { L"Peach", Color(255,255,222,199), false },
  { L"Rose", Color(255,255,209,227), false }, { L"Graphite", Color(255,58,58,64), false } };
const wchar_t* kFonts[] = { L"System", L"Rounded", L"Serif", L"Mono" };

std::wstring lc(std::wstring s) { for (auto& c : s) c = (wchar_t)towlower(c); return s; }

// Chat Settings → "Replace emoticons": turn :) into 🙂 (etc.) on send.
std::wstring applyEmoticons(std::wstring s) {
  struct E { const wchar_t* from; const wchar_t* to; };
  static const E map[] = {
    { L":-)", L"\U0001F642" }, { L":)", L"\U0001F642" }, { L":-(", L"\U0001F641" }, { L":(", L"\U0001F641" },
    { L":-D", L"\U0001F600" }, { L":D", L"\U0001F600" }, { L";-)", L"\U0001F609" }, { L";)", L"\U0001F609" },
    { L":-P", L"\U0001F61B" }, { L":P", L"\U0001F61B" }, { L":p", L"\U0001F61B" }, { L":'(", L"\U0001F622" },
    { L":O", L"\U0001F62E" }, { L":o", L"\U0001F62E" }, { L":|", L"\U0001F610" }, { L":/", L"\U0001F615" },
    { L"<3", L"❤️" },
  };
  for (auto& e : map) {
    std::wstring from = e.from, to = e.to; size_t pos = 0;
    while ((pos = s.find(from, pos)) != std::wstring::npos) { s.replace(pos, from.size(), to); pos += to.size(); }
  }
  return s;
}

// Chat Settings → per-message time label (honours "24-hour time"). ISO is UTC.
std::wstring fmtMsgTime(const std::string& iso, bool h24) {
  int Y = 0, M = 0, D = 0, h = 0, mi = 0;
  if (sscanf(iso.c_str(), "%d-%d-%dT%d:%d", &Y, &M, &D, &h, &mi) != 5) return {};
  struct tm t{}; t.tm_year = Y - 1900; t.tm_mon = M - 1; t.tm_mday = D; t.tm_hour = h; t.tm_min = mi; t.tm_isdst = -1;
  time_t utc = _mkgmtime(&t); struct tm lt{};
  if (utc == (time_t)-1 || localtime_s(&lt, &utc) != 0) { lt.tm_hour = h; lt.tm_min = mi; }
  wchar_t buf[24];
  if (h24) swprintf(buf, 24, L"%02d:%02d", lt.tm_hour, lt.tm_min);
  else { int hr = lt.tm_hour % 12; if (hr == 0) hr = 12; swprintf(buf, 24, L"%d:%02d %ls", hr, lt.tm_min, lt.tm_hour < 12 ? L"AM" : L"PM"); }
  return buf;
}

// Settings whose change forces the message pane to re-lay-out / repaint.
bool affectsMessages(const std::string& key) {
  return key == "chat::Message text size" || key == "personalization::Text size" ||
         key == "chat::Show message timestamps" || key == "chat::24-hour time" ||
         key == "media::Preview size";
}
// Personalization settings that re-read runtime state + relayout the whole app.
bool affectsAppearance(const std::string& key) {
  return key == "personalization::Corner radius" || key == "personalization::Bold text" ||
         key == "personalization::Compact mode" || key == "personalization::Bubble tails" ||
         key == "personalization::Message spacing" || key == "personalization::Background opacity" ||
         key == "personalization::Reduce motion" || key == "personalization::Reduce transparency" ||
         key == "personalization::Larger emoji";
}

std::wstring fmtSlider(double v, const std::wstring& sfx) {
  if (sfx == L"x") { wchar_t b[16]; swprintf(b, 16, L"%.1fx", v); return b; }
  wchar_t b[16]; swprintf(b, 16, L"%d%ls", (int)(v + 0.5), sfx.c_str()); return b;
}

// Is this control one of the web-special pickers (accent / font / wallpaper / choice)?
bool isAccent(const std::string& r, const std::wstring& t)  { return r == "personalization" && t == L"Accent Color"; }
bool isFont(const std::string& r, const std::wstring& t)    { return r == "personalization" && t == L"Font"; }
bool isWall(const std::string& r, const std::wstring& t)    { return t == L"Chat wallpaper" || t == L"Chat Wallpaper"; }
bool isCamera(const std::string& r, const std::wstring& t)  { return r == "calls" && t == L"Default camera"; }
bool isVQual(const std::string& r, const std::wstring& t)   { return r == "calls" && t == L"Video quality"; }
bool isOpenVid(const std::string& r, const std::wstring& t) { return r == "media" && t == L"Open videos with"; }
bool isChoicePicker(const std::string& r, const std::wstring& t) { return isFont(r, t) || isCamera(r, t) || isVQual(r, t) || isOpenVid(r, t); }
void choiceInfo(const std::string& r, const std::wstring& t, std::vector<std::wstring>& opts, std::string& key, std::wstring& def) {
  if (isFont(r, t))   { opts = { L"System", L"Rounded", L"Serif", L"Mono" }; key = "font"; def = L"System"; }
  else if (isCamera(r, t)) { opts = { L"Front", L"Back" }; key = "calls::Default camera"; def = L"Front"; }
  else if (isVQual(r, t))  { opts = { L"Auto", L"High", L"Low" }; key = "calls::Video quality"; def = L"Auto"; }
  else if (isOpenVid(r, t)){ opts = { L"Browser", L"Default player" }; key = "media::Open videos with"; def = L"Browser"; }
}

// ── measurement + drawing of a single control row ──
// Width available to a wrapped subtitle (leaves room for the trailing switch /
// chevron so text never runs under it in the narrow sidebar column).
int subWrapW(SCtl t, int colW) { return t == SC_Toggle ? (colW - S(76)) : (colW - S(52)); }
int ctlHeight(const std::string& route, const SetCtl& c, int colW) {
  if (isAccent(route, c.title)) {   // swatches wrap → variable height
    int sw = S(28), gap = S(11), n = (int)(sizeof(kAccents) / sizeof(kAccents[0]));
    int perRow = std::max(1, (colW - S(28) + gap) / (sw + gap));
    int rows = (n + perRow - 1) / perRow;
    return S(12) + S(20) + S(9) + rows * (sw + gap) - gap + S(12);
  }
  if (isWall(route, c.title) || isChoicePicker(route, c.title)) return S(84);
  switch (c.type) {
    case SC_Slider: return S(64);
    case SC_Para: { float w = 0, h = 0; dwMeasure(c.body, S(13), false, (float)(colW - S(28)), true, w, h);
                    return S(13) + S(20) + S(5) + (int)(h + 0.5f) + S(13); }
    case SC_Info: return S(46);
    default:
      if (c.subtitle.empty()) return S(46);
      float w = 0, h = 0; dwMeasure(c.subtitle, S(11), false, (float)subWrapW(c.type, colW), true, w, h);
      return std::max(S(46), S(12) + S(19) + S(2) + (int)(h + 0.5f) + S(12));
  }
}

// Round pill helper — thin alias so settings code can keep calling fillPill()
// unqualified; the one real implementation is the top-level pillG() (this used
// to be a byte-for-byte duplicate of it, kept separate only because pillG
// wasn't reachable from in here).
void fillPill(Graphics& g, RECT r, const Color& c, REAL rad) { pillG(g, r, c, rad); }
void drawChevron(Graphics& g, int cx, int cy) {
  RECT ic = { cx - S(6), cy - S(7), cx + S(6), cy + S(7) }; drawIcon(g, bi::chevron, ic, Chevron);
}

// Shared row-hover tint: an inset, softly-rounded highlight behind a settings
// row IFF its rect matches the currently-hovered one (g_setHotR, tracked by
// the settings mouse-move handler). Safe to call unconditionally — rows whose
// g_shits entry isn't the full row rect (swatch/choice pickers, sliders) just
// never match, so it's a no-op for those without any special-casing. Used by
// drawCtl (all 15 detail pages), the main tile grid, and the option picker.
void drawRowHover(Graphics& g, int x, int y, int colW, int h) {
  if (h <= 0) return;
  RECT rowR{ x, y, x + colW, y + h };
  if (!::EqualRect(&rowR, &g_setHotR)) return;
  int inset = Space::xs();
  GraphicsPath hp; addRoundRect(hp, (REAL)(x + inset), (REAL)(y + inset), (REAL)(colW - inset * 2), (REAL)(h - inset * 2), (REAL)Radius::sm());
  SolidBrush hb(kHover); g.FillPath(&hb, &hp);
}

// Draws one control at (x,y,colW,h); pushes hit regions; returns the height used.
int drawCtl(Graphics& g, HWND hwnd, const std::string& route, const SetCtl& c, int x, int y, int colW) {
  int h = ctlHeight(route, c, colW);
  drawRowHover(g, x, y, colW, h);
  int padX = S(14), midY = y + h / 2;
  const Font& titleF = makeFont(14, FontStyleRegular), &subF = makeFont(11, FontStyleRegular);

  // Accent-color swatch picker.
  if (isAccent(route, c.title)) {
    drawStrAt(g, L"Accent Color", -1, (REAL)(x + padX), (REAL)(y + S(12)), makeFont(14, FontStyleRegular), kText);
    std::string cur = prefGet("accent", "Purple");
    int sw = S(28), gap = S(11), sx0 = x + padX, sy = y + S(12) + S(20) + S(9), sx = sx0, col = 0;
    int perRow = std::max(1, (colW - S(28) + gap) / (sw + gap));
    for (auto& a : kAccents) {
      RECT r = { sx, sy, sx + sw, sy + sw };
      SolidBrush b(a.col); g.FillEllipse(&b, (REAL)sx, (REAL)sy, (REAL)sw, (REAL)sw);
      if (narrow(a.name) == cur) { Pen ring(Color(255,255,255,255), (REAL)S(2)); g.DrawEllipse(&ring, (REAL)(sx + S(2)), (REAL)(sy + S(2)), (REAL)(sw - S(4)), (REAL)(sw - S(4)));
        Pen ring2(Color(46,0,0,0), 1.5f); g.DrawEllipse(&ring2, (REAL)sx, (REAL)sy, (REAL)sw, (REAL)sw); }
      g_shits.push_back({ r, SH_ACCENT, "accent", narrow(a.name) });
      if (++col >= perRow) { col = 0; sx = sx0; sy += sw + gap; } else sx += sw + gap;
    }
    return h;
  }
  // Wallpaper swatch picker.
  if (isWall(route, c.title)) {
    drawStrAt(g, L"Chat wallpaper", -1, (REAL)(x + padX), (REAL)(y + S(12)), makeFont(14, FontStyleRegular), kText);
    std::string cur = prefGet("wallpaper", "Default");
    int sw = S(38), sh = S(30), gap = S(11), sx = x + padX, sy = y + S(12) + S(20) + S(8);
    for (auto& w : kWalls) {
      RECT r = { sx, sy, sx + sw, sy + sh };
      fillPill(g, r, w.col, (REAL)S(8));
      if (w.hair) { GraphicsPath p; addRoundRect(p, (REAL)sx, (REAL)sy, (REAL)sw, (REAL)sh, (REAL)S(8)); Pen hp(Color(255,227,227,234), 1.0f); g.DrawPath(&hp, &p); }
      if (narrow(w.name) == cur) { GraphicsPath p; addRoundRect(p, (REAL)(sx - S(2)), (REAL)(sy - S(2)), (REAL)(sw + S(4)), (REAL)(sh + S(4)), (REAL)S(10)); Pen ring(kAccent, (REAL)S(2)); g.DrawPath(&ring, &p); }
      g_shits.push_back({ r, SH_WALL, "wallpaper", narrow(w.name) });
      sx += sw + gap;
    }
    return h;
  }
  // Segmented choice chips (Font / Default camera / Video quality).
  if (isChoicePicker(route, c.title)) {
    std::vector<std::wstring> opts; std::string key; std::wstring def;
    choiceInfo(route, c.title, opts, key, def);
    drawStrAt(g, c.title.c_str(), -1, (REAL)(x + padX), (REAL)(y + S(12)), makeFont(14, FontStyleRegular), kText);
    std::wstring cur = widen(prefGet(key, narrow(def)));
    int cx = x + padX, cy = y + S(12) + S(20) + S(8), chh = S(30);
    const Font& chf = makeFont(12, FontStyleBold);
    for (auto& o : opts) {
      REAL tw = measureW(g, o.c_str(), -1, chf); int cwid = (int)tw + S(26);
      RECT r = { cx, cy, cx + cwid, cy + chh };
      bool sel = (o == cur);
      GraphicsPath p; addRoundRect(p, (REAL)cx, (REAL)cy, (REAL)cwid, (REAL)chh, (REAL)(chh / 2));
      if (sel) { SolidBrush b(kAccent); g.FillPath(&b, &p); } else { SolidBrush b(Color(255,255,255,255)); g.FillPath(&b, &p); Pen bd(Color(255,227,227,234), 1.0f); g.DrawPath(&bd, &p); }
      StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
      SolidBrush tb(sel ? Color(255,255,255,255) : Color(255,58,58,64));
      g.DrawString(o.c_str(), -1, &chf, RectF((REAL)cx, (REAL)cy, (REAL)cwid, (REAL)chh), &sf, &tb);
      g_shits.push_back({ r, SH_CHOICE, key, narrow(o) });
      cx += cwid + S(8);
    }
    return h;
  }

  if (c.type == SC_Para) {
    drawStrAt(g, c.title.c_str(), -1, (REAL)(x + padX), (REAL)(y + S(13)), makeFont(14, FontStyleBold), kText);
    dwDrawUncached(g, c.body, (REAL)(x + padX), (REAL)(y + S(13) + S(20) + S(4)), S(13), SubDim, (REAL)(colW - S(28)), true);
    return h;
  }
  if (c.type == SC_Slider) {
    std::string key = route + "::" + narrow(c.title);
    double v = prefNum(key, c.sdef);
    drawStrAt(g, c.title.c_str(), -1, (REAL)(x + padX), (REAL)(y + S(12)), titleF, kText);
    std::wstring vs = fmtSlider(v, c.suffix); REAL vw = measureW(g, vs.c_str(), -1, subF);
    drawStrAt(g, vs.c_str(), -1, (REAL)(x + colW - padX - vw), (REAL)(y + S(12)), subF, Sub);
    int tx = x + padX, tw = colW - padX * 2, ty = y + S(12) + S(24);
    RECT track = { tx, ty - S(8), tx + tw, ty + S(12) };  // fat hit area
    SolidBrush tb(Color(255,216,216,224)); GraphicsPath tp; addRoundRect(tp, (REAL)tx, (REAL)(ty - 2), (REAL)tw, (REAL)S(4), (REAL)S(2)); g.FillPath(&tb, &tp);
    double frac = (c.smax > c.smin) ? (v - c.smin) / (c.smax - c.smin) : 0; if (frac < 0) frac = 0; if (frac > 1) frac = 1;
    int kx = tx + (int)(frac * tw), kr = S(10);
    SolidBrush kb(Color(255,255,255,255)); g.FillEllipse(&kb, (REAL)(kx - kr), (REAL)(ty - kr), (REAL)(kr * 2), (REAL)(kr * 2));
    Pen kp(Color(255,210,210,220), 1.0f); g.DrawEllipse(&kp, (REAL)(kx - kr), (REAL)(ty - kr), (REAL)(kr * 2), (REAL)(kr * 2));
    g_ssliders.push_back({ track, key, c.smin, c.smax, c.sfloat, c.suffix });
    return h;
  }
  // Toggle / Nav / Info share the two-line body layout (subtitle wraps).
  int tx = x + padX;
  if (!c.subtitle.empty()) {
    drawStrAt(g, c.title.c_str(), -1, (REAL)tx, (REAL)(y + S(12)), titleF, kText);
    dwDrawUncached(g, c.subtitle, (REAL)tx, (REAL)(y + S(33)), S(11), c.warn ? Warn : Sub, (REAL)subWrapW(c.type, colW), true);
  } else {
    drawStrAt(g, c.title.c_str(), -1, (REAL)tx, (REAL)(midY - S(9)), titleF, kText);
  }
  if (c.type == SC_Toggle) {
    std::string key = prefKeyFor(route, c.title);
    bool on = prefBool(key, c.def);
    // Slide the knob + crossfade the track when this toggle was just tapped
    // (g_toggleAnims, driven by timer 9) instead of snapping instantly.
    float t = 1.0f; bool from = on;
    auto ait = g_toggleAnims.find(key);
    if (ait != g_toggleAnims.end()) { t = easeOutCubic(ait->second.start, 160); from = ait->second.from; }
    int sw = S(40), sh = S(24), swx = x + colW - padX - sw, swy = midY - sh / 2;
    Color trackC = lerpColor(from ? SwitchOn : SwitchOff, on ? SwitchOn : SwitchOff, t);
    fillPill(g, { swx, swy, swx + sw, swy + sh }, trackC, (REAL)(sh / 2));
    int kd = S(20), kxOn = swx + sw - S(2) - kd, kxOff = swx + S(2);
    int kxFrom = from ? kxOn : kxOff, kxTo = on ? kxOn : kxOff;
    int kx = kxFrom + (int)((kxTo - kxFrom) * t), ky = swy + S(2);
    SolidBrush kb(Color(255,255,255,255)); g.FillEllipse(&kb, (REAL)kx, (REAL)ky, (REAL)kd, (REAL)kd);
    g_shits.push_back({ { x, y, x + colW, y + h }, SH_TOGGLE, key, on ? "1" : "0" });
    return h;
  }
  if (c.type == SC_Info) {
    std::wstring val = c.value;
    if (route == "storage") {
      if (c.title == L"Photos & media")        val = humanBytes(dirSizeBytes(avatarDir()));
      else if (c.title == L"Voice messages")   val = humanBytes(tempVoiceBytes());
      else if (c.title == L"Chats & app data") val = humanBytes(chatDataBytes());
      else if (c.title == L"Total")            val = humanBytes(dirSizeBytes(avatarDir()) + tempVoiceBytes() + chatDataBytes());
      else if (c.title == L"Cached media")     val = humanBytes(cacheSizeBytes());
    }
    REAL vw = measureW(g, val.c_str(), -1, subF);
    drawStrAt(g, val.c_str(), -1, (REAL)(x + colW - padX - S(4) - vw), (REAL)(midY - S(8)), subF, Sub);
    return h;
  }
  // SC_Nav: value + chevron; opens an option page or an action.
  const OptSpec* spec = optSpecFor(route, c.title);
  std::wstring val = spec ? widen(prefGet(route + "::" + narrow(c.title), narrow(spec->def))) : c.value;
  int chevX = x + colW - padX - S(4);
  if (!val.empty()) { REAL vw = measureW(g, val.c_str(), -1, subF); drawStrAt(g, val.c_str(), -1, (REAL)(chevX - S(16) - vw), (REAL)(midY - S(8)), subF, Sub); }
  drawChevron(g, chevX, midY);
  if (spec) g_shits.push_back({ { x, y, x + colW, y + h }, SH_OPT, route, narrow(c.title) });
  else {
    std::string k = route + "::" + narrow(c.title);
    RECT rr = { x, y, x + colW, y + h };
    std::string croute = contentRouteFor(k), url = navUrlFor(k);
    if (k == "security::Encryption keys" || k == "security::Linked devices")
      g_shits.push_back({ rr, SH_ACTION, "devices", "" });
    else if (k == "storage::Clear media cache") g_shits.push_back({ rr, SH_ACTION, "clearcache", "" });
    else if (k == "storage::Clear chat cache")  g_shits.push_back({ rr, SH_ACTION, "clearchats", "" });
    else if (k == "storage::Save location")     g_shits.push_back({ rr, SH_ACTION, "opendownloads", "" });
    else if (k == "storage::Open data folder")  g_shits.push_back({ rr, SH_ACTION, "opendata", "" });
    else if (k == "privacy::Blocked contacts")  g_shits.push_back({ rr, SH_ACTION, "blocked", "" });
    else if (!croute.empty())                  g_shits.push_back({ rr, SH_ROUTE, croute, "" });
    else if (!url.empty())                     g_shits.push_back({ rr, SH_ACTION, "url:" + url, "" });
  }
  return h;
}

// Draws a labelled card of controls; returns next y.
int drawSection(Graphics& g, HWND hwnd, const std::string& route, const SetSection& sec, int x, int y, int colW) {
  if (!sec.header.empty()) { drawStrAt(g, sec.header.c_str(), -1, (REAL)(x + S(8)), (REAL)(y + S(2)), makeFont(11, FontStyleBold), GroupLbl); y += S(22); }
  int total = 0; for (auto& c : sec.controls) total += ctlHeight(route, c, colW);
  GraphicsPath cp; addRoundRect(cp, (REAL)x, (REAL)y, (REAL)colW, (REAL)total, (REAL)S(16)); SolidBrush cb(CardBg); g.FillPath(&cb, &cp);
  int cy = y;
  for (size_t i = 0; i < sec.controls.size(); ++i) {
    if (i > 0) { Pen dv(Divider, 1.0f); g.DrawLine(&dv, (REAL)x, (REAL)cy, (REAL)(x + colW), (REAL)cy); }
    cy += drawCtl(g, hwnd, route, sec.controls[i], x, cy, colW);
  }
  return y + total + S(22);
}

// Detail sub-page header: back button (accent-less circle) + title. Returns y below.
int drawDetailHeader(Graphics& g, const std::wstring& title, int x, int y, int colW) {
  int bs = S(38);
  g_setBackR = { x, y, x + bs, y + bs };
  SolidBrush bb(Color(255,240,240,245)); g.FillEllipse(&bb, (REAL)x, (REAL)y, (REAL)bs, (REAL)bs);
  RECT ib = { x + S(11), y + S(11), x + bs - S(11), y + bs - S(11) }; drawIcon(g, bi::back, ib, Color(255,90,90,99));
  drawStrAt(g, title.c_str(), -1, (REAL)(x + bs + S(12)), (REAL)(y + S(6)), makeFont(20, FontStyleBold), kText);
  return y + bs + S(14);
}
}  // namespace set

// Centered icon + label for an empty list (chat list / contacts / communities)
// — was left-aligned text only. `top` is where the icon starts; centers on
// the sidebar's own width.
void drawEmptyState(Graphics& g, int top, const char* icon, const std::wstring& text) {
  int cx = (g_sideR.left + g_sideR.right) / 2, iconSize = S(40);
  RECT ib = { cx - iconSize / 2, top, cx + iconSize / 2, top + iconSize };
  drawIcon(g, icon, ib, kPlaceholder);
  drawCentered(g, text.c_str(), (REAL)cx, (REAL)(top + iconSize + Space::lg()), makeFont(12, FontStyleRegular), kPlaceholder);
}

// Chat Settings → Chat wallpaper: pick the backdrop base colour and force the
// doodle cache to re-bake over it.
void applyWallpaper() {
  std::string name = set::prefGet("wallpaper", "Default");
  if (g_dark) {
    // Dark mode: neutral wallpapers go near-black to match the deep theme; a
    // colored wallpaper (Sky/Mint/…) keeps the hue the user picked.
    Color c(255, 9, 9, 12);
    if (name != "Default" && name != "Graphite")
      for (auto& w : set::kWalls) if (narrow(w.name) == name) { c = w.col; break; }
    g_wallColor = c;
  } else {
    Color c(255, 250, 250, 252);
    for (auto& w : set::kWalls) if (narrow(w.name) == name) { c = w.col; break; }
    g_wallColor = c;
  }
  g_bgW = -1;   // invalidate ensureBgCache
}

// Personalization → Accent Color: recolor the whole app (accent + hover shade).
void applyAccent() {
  std::string name = set::prefGet("accent", "Purple");
  Color c = set::kAccents[0].col;
  for (auto& a : set::kAccents) if (narrow(a.name) == name) { c = a.col; break; }
  kAccent = c;
  kAccentDim = Color(255, (BYTE)(c.GetR() * 0.84f), (BYTE)(c.GetG() * 0.84f), (BYTE)(c.GetB() * 0.84f));
}
// Personalization → bubble radius / bold / density / tails / spacing / backdrop.
void applyPersonalization() {
  int r = (int)set::prefNum("personalization::Corner radius", 18); g_bubbleRadius = r < 0 ? 0 : (r > 28 ? 28 : r);
  g_boldText = set::prefBool("personalization::Bold text", false);
  g_compact = set::prefBool("personalization::Compact mode", false);
  g_bubbleTails = set::prefBool("personalization::Bubble tails", true);
  int gp = (int)set::prefNum("personalization::Message spacing", 8); g_msgGap = gp < 2 ? 2 : (gp > 18 ? 18 : gp);
  double bo = set::prefNum("personalization::Background opacity", 17); if (bo < 0) bo = 0; if (bo > 60) bo = 60;
  g_bgOpacity = (float)(bo / 100.0);
  g_reduceMotion = set::prefBool("personalization::Reduce motion", false);
  g_reduceTransp = set::prefBool("personalization::Reduce transparency", false);
  g_largerEmoji = set::prefBool("personalization::Larger emoji", true);
  std::wstring fc = widen(set::prefGet("font", "System"));
  int newFont = fc == L"Rounded" ? 1 : fc == L"Serif" ? 2 : fc == L"Mono" ? 3 : 0;
  if (newFont != g_fontChoice) { g_fontChoice = newFont; resetFontCaches(); }
  g_bgW = -1; g_laidDirty = true; g_rowTextDirty = true; g_rowBmp.clear();
}

// Personalization → Dark mode: swap the whole palette and re-bake the caches.
void applyTheme() {
  g_dark = set::prefBool("personalization::Dark mode", false);
  if (g_dark) {
    kBg = Color(255, 9, 9, 12);           kSideBg = Color(255, 17, 17, 22);
    kBorder = Color(255, 38, 38, 46);     kRailBg = Color(255, 12, 12, 16);
    kIconIdle = Color(255, 138, 138, 150); kText = Color(255, 237, 237, 243);
    kPlaceholder = Color(255, 110, 110, 123); kBubbleTheirs = Color(255, 36, 36, 44);
    kField = Color(255, 31, 31, 39);      kHover = Color(255, 40, 37, 54);
    kMenuBg = Color(255, 26, 26, 33);
    set::CardBg = Color(255, 24, 24, 31); set::Divider = Color(255, 40, 40, 48);
    set::Sub = Color(255, 150, 150, 162); set::GroupLbl = Color(255, 124, 124, 136);
    set::SubDim = Color(255, 166, 166, 176); set::SwitchOff = Color(255, 58, 58, 68);
    set::Chevron = Color(255, 90, 90, 102);
  } else {
    kBg = Color(255, 247, 247, 251);      kSideBg = Color(255, 255, 255, 255);
    kBorder = Color(255, 232, 232, 238);  kRailBg = Color(255, 250, 250, 252);
    kIconIdle = Color(255, 138, 138, 150); kText = Color(255, 28, 28, 30);
    kPlaceholder = Color(255, 158, 158, 168); kBubbleTheirs = Color(255, 233, 233, 235);
    kField = Color(255, 242, 242, 246);   kHover = Color(255, 243, 240, 253);
    kMenuBg = Color(255, 255, 255, 255);
    set::CardBg = Color(255, 246, 245, 251); set::Divider = Color(255, 236, 236, 242);
    set::Sub = Color(255, 138, 138, 148); set::GroupLbl = Color(255, 154, 154, 165);
    set::SubDim = Color(255, 107, 107, 118); set::SwitchOff = Color(255, 210, 210, 220);
    set::Chevron = Color(255, 200, 200, 208);
  }
  // Personalization → Increase contrast: push primary text to pure black/white
  // and darken/lighten the secondary + divider tones for legibility.
  g_increaseContrast = set::prefBool("personalization::Increase contrast", false);
  if (g_increaseContrast) {
    if (g_dark) {
      kText = Color(255, 255, 255, 255); kPlaceholder = Color(255, 150, 150, 165);
      set::Sub = Color(255, 200, 200, 212); set::SubDim = Color(255, 210, 210, 220);
      set::Divider = Color(255, 70, 70, 82); kBorder = Color(255, 72, 72, 86);
    } else {
      kText = Color(255, 0, 0, 0); kPlaceholder = Color(255, 110, 110, 122);
      set::Sub = Color(255, 82, 82, 92); set::SubDim = Color(255, 66, 66, 76);
      set::Divider = Color(255, 200, 200, 210); kBorder = Color(255, 190, 190, 200);
    }
  }
  applyAccent();                             // Accent Color
  applyPersonalization();                    // radius / bold / compact / tails / spacing / backdrop
  applyWallpaper();                          // Default chat backdrop follows the theme
  g_rowTextDirty = true; g_rowBmp.clear();   // re-render sidebar rows in the new colours
  if (g_mainHwnd) { BOOL d = g_dark; ::DwmSetWindowAttribute(g_mainHwnd, 20, &d, sizeof(d)); }
}

// ── Age verification (Media Controlling → Show 18+ content) ──────────────────
// Whole years between a YYYY-MM-DD date of birth and today; -1 if unparseable.
int ageFromDob(const std::wstring& s) {
  int y = 0, m = 0, d = 0;
  if (swscanf(s.c_str(), L"%d-%d-%d", &y, &m, &d) != 3) return -1;
  if (y < 1900 || m < 1 || m > 12 || d < 1 || d > 31) return -1;
  SYSTEMTIME now; ::GetLocalTime(&now);
  int age = (int)now.wYear - y;
  if (now.wMonth < m || (now.wMonth == m && now.wDay < d)) age--;   // birthday not reached this year
  return (age < 0 || age > 130) ? -1 : age;
}
bool isAgeVerified() {
  std::string d = set::prefGet("age_verified_dob", "");
  return !d.empty() && ageFromDob(widen(d)) >= 18;
}
bool show18Enabled() { return isAgeVerified() && set::prefBool("media::Show 18+ content", false); }
void openAgeVerify(HWND hwnd) {
  g_ageVerifyOpen = true; g_ageInput.clear(); g_ageCaret = 0; g_ageError.clear();
  resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
void closeAgeVerify(HWND hwnd) { g_ageVerifyOpen = false; ::InvalidateRect(hwnd, nullptr, FALSE); }
void submitAgeVerify(HWND hwnd) {
  int age = ageFromDob(g_ageInput);
  if (age < 0)  { g_ageError = L"Enter your date of birth as YYYY-MM-DD."; ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  if (age < 18) { g_ageError = L"You must be 18 or older to enable this."; ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  set::prefSet("age_verified_dob", narrow(g_ageInput));
  set::prefSet("media::Show 18+ content", "1");
  g_ageVerifyOpen = false;
  g_laidDirty = true; g_rowBmp.clear();          // media covers now lift
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Caret index for a client-space point over the compose field (matches exactly
// how the compose text is drawn: same origin, wrap width, and scaled font size).
int composeCaretFromPoint(POINT pt) {
  if (g_compose.empty()) return 0;
  double txtSize = set::prefNum("chat::Message text size", set::prefNum("personalization::Text size", 16));
  int msgPt = (int)(11.0 * txtSize / 16.0 + 0.5); if (msgPt < 8) msgPt = 8; if (msgPt > 20) msgPt = 20;
  int msgSz = (int)(makeFont(msgPt, FontStyleRegular).GetSize() + 0.5f);
  REAL tx = (REAL)(g_composeR.left + S(18)), ty = (REAL)(g_composeR.top + S(11));
  float innerW = (float)((g_composeR.right - g_composeR.left) - S(18) - S(16));
  float px = (float)pt.x - tx, py = (float)pt.y - ty; if (py < 0) py = 0;
  return dwHitTestPos(g_compose, msgSz, innerW, px, py);
}

void paintSettings(Graphics& g, HWND hwnd, int cw, int ch) {
  using namespace set;
  loadPrefs();
  g_shits.clear(); g_ssliders.clear(); g_setBackR = RECT{}; g_setSearchR = RECT{};
  // Rendered inside the sidebar (like the web app's settings panel); the main
  // pane keeps showing the open chat.
  int sideW = g_sideR.right - g_sideR.left;
  int colW = sideW - S(28);
  int colX = g_sideR.left + S(14);
  int startY = g_capH + S(16);
  int y = startY - g_setScroll;
  Region clip; g.GetClip(&clip);
  g.SetClip(RectF((REAL)g_sideR.left, (REAL)g_capH, (REAL)sideW, (REAL)(ch - g_capH)));

  if (g_setRoute.empty()) {
    // ── main list: account card + grouped tiles ──
    int cardH = S(78);
    RECT acc = { colX, y, colX + colW, y + cardH };
    fillPill(g, acc, CardBg, (REAL)S(20));
    int av = S(54), ax = colX + S(14), ay = y + (cardH - av) / 2;
    drawAvatar(g, { ax, ay, ax + av, ay + av }, g_me, false, getPeerAvatar(hwnd, narrow(g_me), std::string()));
    drawStrAt(g, g_me.c_str(), -1, (REAL)(ax + av + S(14)), (REAL)(y + S(18)), makeFont(17, FontStyleBold), kText);
    drawStrAt(g, L"Account, profile & sign-out", -1, (REAL)(ax + av + S(14)), (REAL)(y + S(42)), makeFont(12, FontStyleRegular), SubDim);
    drawChevron(g, colX + colW - S(18), y + cardH / 2);
    g_shits.push_back({ acc, SH_ROUTE, "account", "" });
    y += cardH + S(20);
    for (auto& grp : groups()) {
      drawStrAt(g, grp.label, -1, (REAL)(colX + S(8)), (REAL)(y + S(2)), makeFont(11, FontStyleBold), GroupLbl); y += S(22);
      int total = (int)grp.items.size() * S(50);
      GraphicsPath cp; addRoundRect(cp, (REAL)colX, (REAL)y, (REAL)colW, (REAL)total, (REAL)S(16)); SolidBrush cb(CardBg); g.FillPath(&cb, &cp);
      int cy = y;
      for (size_t i = 0; i < grp.items.size(); ++i) {
        const Tile& it = grp.items[i];
        if (i > 0) { Pen dv(Divider, 1.0f); g.DrawLine(&dv, (REAL)colX, (REAL)cy, (REAL)(colX + colW), (REAL)cy); }
        int rh = S(50), tileSz = S(30), tx = colX + S(14), ty = cy + (rh - tileSz) / 2;
        drawRowHover(g, colX, cy, colW, rh);
        GraphicsPath tp; addRoundRect(tp, (REAL)tx, (REAL)ty, (REAL)tileSz, (REAL)tileSz, (REAL)S(8)); SolidBrush tb(it.color); g.FillPath(&tb, &tp);
        RECT ib = { tx + S(7), ty + S(7), tx + tileSz - S(7), ty + tileSz - S(7) }; drawIcon(g, it.icon, ib, Color(255,255,255,255), it.evenodd);
        drawStrAt(g, it.title, -1, (REAL)(tx + tileSz + S(13)), (REAL)(cy + rh / 2 - S(9)), makeFont(14, FontStyleRegular), kText);
        drawChevron(g, colX + colW - S(16), cy + rh / 2);
        g_shits.push_back({ { colX, cy, colX + colW, cy + rh }, SH_ROUTE, it.route, "" });
        cy += rh;
      }
      y += total + S(22);
    }
  } else if (!g_setOptionTitle.empty()) {
    // ── option picker sub-page ──
    y = drawDetailHeader(g, g_setOptionTitle, colX, y, colW);
    const OptSpec* spec = optSpecFor(g_setRoute, g_setOptionTitle);
    if (spec) {
      std::string key = g_setRoute + "::" + narrow(g_setOptionTitle);
      std::wstring cur = widen(prefGet(key, narrow(spec->def)));
      int total = (int)spec->options.size() * S(48);
      GraphicsPath cp; addRoundRect(cp, (REAL)colX, (REAL)y, (REAL)colW, (REAL)total, (REAL)S(16)); SolidBrush cb(CardBg); g.FillPath(&cb, &cp);
      int cy = y;
      for (size_t i = 0; i < spec->options.size(); ++i) {
        const std::wstring& o = spec->options[i];
        if (i > 0) { Pen dv(Divider, 1.0f); g.DrawLine(&dv, (REAL)colX, (REAL)cy, (REAL)(colX + colW), (REAL)cy); }
        int rh = S(48);
        drawRowHover(g, colX, cy, colW, rh);
        drawStrAt(g, o.c_str(), -1, (REAL)(colX + S(16)), (REAL)(cy + rh / 2 - S(9)), makeFont(14, FontStyleRegular), kText);
        if (o == cur) { RECT ic = { colX + colW - S(38), cy + rh / 2 - S(8), colX + colW - S(38) + S(16), cy + rh / 2 + S(8) }; drawIcon(g, bi::check, ic, kAccent); }
        g_shits.push_back({ { colX, cy, colX + colW, cy + rh }, SH_OPTPICK, key, narrow(o) });
        cy += rh;
      }
      y += total + S(22);
    }
  } else if (g_setRoute == "account") {
    // ── account sub-page: identity + info + logout ──
    y = drawDetailHeader(g, L"Account", colX, y, colW);
    int idH = S(90); RECT idc = { colX, y, colX + colW, y + idH };
    int av = S(60), ax = colX + S(14), ay = y + (idH - av) / 2;
    drawAvatar(g, { ax, ay, ax + av, ay + av }, g_me, false, getPeerAvatar(hwnd, narrow(g_me), std::string()));
    drawStrAt(g, g_me.c_str(), -1, (REAL)(ax + av + S(14)), (REAL)(y + S(22)), makeFont(18, FontStyleBold), kText);
    drawStrAt(g, (L"@" + g_me).c_str(), -1, (REAL)(ax + av + S(14)), (REAL)(y + S(48)), makeFont(12, FontStyleRegular), SubDim);
    y += idH + S(10);
    SetSection acctSec = Sec(L"ACCOUNT INFO", { Inf(L"Username", g_me.c_str()),
      Inf(L"Encryption", g_e2eReady ? L"Active" : (g_e2eStatus == "pending" ? L"Pending approval" : L"Setting up")) });
    y = drawSection(g, hwnd, "account", acctSec, colX, y, colW);

    // ── Alline Plus (subscription) card: status + Subscribe/Manage + Restore ──
    {
      drawStrAt(g, L"ALLINE PLUS", -1, (REAL)(colX + S(14)), (REAL)y, makeFont(11, FontStyleBold), SubDim);
      y += S(22);
      int ch = S(96); GraphicsPath cp; addRoundRect(cp, (REAL)colX, (REAL)y, (REAL)colW, (REAL)ch, (REAL)S(16));
      SolidBrush cb(CardBg); g.FillPath(&cb, &cp);
      std::wstring title, sub;
      if (g_plus.plus) {
        title = L"✦ Alline Plus — active";
        SYSTEMTIME st{}; FILETIME ft{}; ULARGE_INTEGER ul; ul.QuadPart = (ULONGLONG)(g_plus.until / 1000 + 11644473600LL) * 10000000ULL;
        ft.dwLowDateTime = ul.LowPart; ft.dwHighDateTime = ul.HighPart; ::FileTimeToSystemTime(&ft, &st);
        wchar_t dbuf[64]; swprintf(dbuf, 64, L"%02d.%02d.%04d", st.wDay, st.wMonth, st.wYear);
        sub = (g_plus.willRenew ? L"Renews " : L"Ends ") + std::wstring(dbuf) + L" · " +
              (g_plus.provider == "paddle" ? L"card" : widen(g_plus.provider));
        if (g_plus.state == "grace") sub = L"Payment issue — update your card · grace until " + std::wstring(dbuf);
      } else if (g_plusCheckoutPending) {
        title = L"Alline Plus"; sub = L"Waiting for payment confirmation…";
      } else {
        title = L"Alline Plus"; sub = L"1 TB storage, HD calls & exclusive perks · $6.99/mo";
      }
      drawStrAt(g, title.c_str(), -1, (REAL)(colX + S(14)), (REAL)(y + S(12)), makeFont(14, FontStyleBold), kText);
      drawStrAt(g, sub.c_str(), -1, (REAL)(colX + S(14)), (REAL)(y + S(34)), makeFont(11, FontStyleRegular), Sub);
      // Action pill: Subscribe (opens Paddle checkout in the browser) or Manage.
      int bw2 = S(150), bh2 = S(30), bx2 = colX + S(14), by2 = y + ch - bh2 - S(12);
      RECT pb = { bx2, by2, bx2 + bw2, by2 + bh2 };
      fillPill(g, pb, kAccent, (REAL)S(12));
      { const Font& bf = makeFont(11, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
        SolidBrush tb(Color(255, 255, 255, 255));
        g.DrawString(g_plus.plus ? L"Manage" : L"Subscribe · $6.99/mo", -1, &bf, RectF((REAL)pb.left, (REAL)pb.top, (REAL)bw2, (REAL)bh2), &sf, &tb); }
      g_shits.push_back({ pb, SH_ACTION, g_plus.plus ? "plus_manage" : "plus_subscribe", "" });
      // Restore purchases (small text button, right side).
      int rw = S(150), rx = colX + colW - rw - S(14);
      RECT rr2 = { rx, by2, rx + rw, by2 + bh2 };
      { const Font& bf = makeFont(11, FontStyleRegular); StringFormat sf; sf.SetAlignment(StringAlignmentFar); sf.SetLineAlignment(StringAlignmentCenter);
        SolidBrush tb(Sub); g.DrawString(L"Restore purchases", -1, &bf, RectF((REAL)rr2.left, (REAL)rr2.top, (REAL)rw, (REAL)bh2), &sf, &tb); }
      g_shits.push_back({ rr2, SH_ACTION, "plus_restore", "" });
      y += ch + S(14);
    }
    // Log out button.
    int bw = colW, bh = S(46), bx = colX, by = y + S(4);
    RECT lo = { bx, by, bx + bw, by + bh };
    bool loHot = ::EqualRect(&lo, &g_setHotR);
    fillPill(g, lo, loHot ? Color(255,248,220,220) : Color(255,253,236,236), (REAL)S(14));
    { const Font& bf = makeFont(14, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
      SolidBrush tb(Color(255,229,72,77)); g.DrawString(L"Log out", -1, &bf, RectF((REAL)bx, (REAL)by, (REAL)bw, (REAL)bh), &sf, &tb); }
    g_shits.push_back({ lo, SH_LOGOUT, "", "" });
    y = by + bh + S(20);
  } else if (g_setRoute == "blocked") {
    // ── Blocked contacts: live list with per-row Unblock ──
    y = drawDetailHeader(g, L"Blocked Contacts", colX, y, colW);
    g_blockedUnbR.clear(); g_blockedUnbMap.clear();
    if (g_blockedLoading) {
      drawStrAt(g, L"Loading\x2026", -1, (REAL)(colX + S(4)), (REAL)(y + S(4)), makeFont(13, FontStyleRegular), Sub);
    } else if (g_blockedList.empty()) {
      int ch2 = S(120); GraphicsPath cp; addRoundRect(cp, (REAL)colX, (REAL)y, (REAL)colW, (REAL)ch2, (REAL)S(16));
      SolidBrush cb(CardBg); g.FillPath(&cb, &cp);
      const Font& f = makeFont(13, FontStyleRegular); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
      SolidBrush tb(Sub); g.DrawString(L"You haven't blocked anyone.", -1, &f, RectF((REAL)colX, (REAL)y, (REAL)colW, (REAL)ch2), &sf, &tb);
      y += ch2 + S(20);
    } else {
      int rh = S(58), total = (int)g_blockedList.size() * rh;
      GraphicsPath cp; addRoundRect(cp, (REAL)colX, (REAL)y, (REAL)colW, (REAL)total, (REAL)S(16)); SolidBrush cb(CardBg); g.FillPath(&cb, &cp);
      int cy = y;
      for (size_t i = 0; i < g_blockedList.size(); ++i) {
        if (i > 0) { Pen dv(Divider, 1.0f); g.DrawLine(&dv, (REAL)colX, (REAL)cy, (REAL)(colX + colW), (REAL)cy); }
        std::wstring nm = widen(g_blockedList[i]);
        int av = S(36), ax = colX + S(12), ay = cy + (rh - av) / 2;
        drawAvatar(g, { ax, ay, ax + av, ay + av }, nm, false, getPeerAvatar(hwnd, g_blockedList[i], std::string()), nm);
        drawStrAt(g, nm.c_str(), -1, (REAL)(ax + av + S(12)), (REAL)(cy + rh / 2 - S(9)), makeFont(14, FontStyleRegular), kText);
        int ubw = S(78), ubh = S(30), ubx = colX + colW - ubw - S(12), uby = cy + (rh - ubh) / 2;
        RECT ub = { ubx, uby, ubx + ubw, uby + ubh };
        fillPill(g, ub, Color(255,253,236,236), (REAL)S(12));
        { const Font& bf = makeFont(11, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
          SolidBrush tb(Color(255,229,72,77)); g.DrawString(L"Unblock", -1, &bf, RectF((REAL)ubx, (REAL)uby, (REAL)ubw, (REAL)ubh), &sf, &tb); }
        g_blockedUnbR.push_back(ub); g_blockedUnbMap.push_back(g_blockedList[i]);
        cy += rh;
      }
      y += total + S(20);
    }
  } else {
    // ── detail sub-page: back + title + search + sections ──
    auto& pgs = pages(); auto pit = pgs.find(g_setRoute);
    y = drawDetailHeader(g, pit != pgs.end() ? pit->second.title : widen(g_setRoute), colX, y, colW);
    // Search field.
    int shh = S(42); RECT sr = { colX, y, colX + colW, y + shh }; g_setSearchR = sr;
    GraphicsPath sp; addRoundRect(sp, (REAL)sr.left, (REAL)sr.top, (REAL)colW, (REAL)shh, (REAL)(shh / 2));
    SolidBrush sbg(g_setSearchActive ? Color(255,255,255,255) : Color(255,243,243,247)); g.FillPath(&sbg, &sp);
    Pen sbd(g_setSearchActive ? kAccent : Color(255,231,231,238), g_setSearchActive ? 1.6f : 1.0f); g.DrawPath(&sbd, &sp);
    { RECT ic = { sr.left + S(15), sr.top + shh / 2 - S(8), sr.left + S(15) + S(16), sr.top + shh / 2 + S(8) }; drawIcon(g, bi::search, ic, Sub); }
    REAL stx = (REAL)(sr.left + S(40)), sty = (REAL)(sr.top + shh / 2 - S(9));
    if (g_setSearch.empty() && !g_setSearchActive)
      drawStrAt(g, (L"Search " + (pit != pgs.end() ? pit->second.title : L"")).c_str(), -1, stx, sty, makeFont(13, FontStyleRegular), kPlaceholder);
    else {
      dwDrawUncached(g, g_setSearch, stx, sty, S(13), kText, (REAL)(colW - S(56)), false);
      if (g_setSearchActive && g_caretOn) { float ccx = 0, ccy = 0; dwCaretPos(g_setSearch, g_setSearchCaret, S(13), 100000.0f, ccx, ccy);
        Pen cp(kText, 1.0f); g.DrawLine(&cp, stx + ccx, sty + 1, stx + ccx, sty + S(16)); }
    }
    y += shh + S(14);
    // Sections (filtered by search).
    std::wstring q = lc(trimw(g_setSearch));
    int shown = 0;
    if (pit != pgs.end()) for (auto& sec : pit->second.sections) {
      SetSection fsec; fsec.header = sec.header;
      for (auto& c : sec.controls) {
        if (q.empty() || lc(c.title).find(q) != std::wstring::npos || (c.type == SC_Para && lc(c.body).find(q) != std::wstring::npos)) fsec.controls.push_back(c);
      }
      if (fsec.controls.empty()) continue;
      y = drawSection(g, hwnd, g_setRoute, fsec, colX, y, colW); shown++;
    }
    if (!q.empty() && shown == 0)
      drawCentered(g, (L"No settings match “" + trimw(g_setSearch) + L"”").c_str(), (REAL)(colX + colW / 2), (REAL)(y + S(20)), makeFont(13, FontStyleRegular), GroupLbl), y += S(60);
  }

  int contentBottom = y + g_setScroll;   // absolute bottom if scroll were 0
  g_setMaxScroll = std::max(0, contentBottom + S(24) - ch);
  if (g_setScroll > g_setMaxScroll) { g_setScroll = g_setMaxScroll; ::InvalidateRect(hwnd, &g_sideR, FALSE); }
  g.SetClip(&clip);
  Pen sbd(kBorder, 1.0f); g.DrawLine(&sbd, (REAL)g_sideR.right, (REAL)g_capH, (REAL)g_sideR.right, (REAL)ch);
}

// Live-update the dragged slider's value from the cursor x (writes memory only;
// the file is flushed once on mouse-up).
void setSliderFromX(HWND hwnd, int x) {
  const SSlider& sl = g_setDragSlider;
  int tx = sl.track.left, tw = sl.track.right - sl.track.left; if (tw <= 0) return;
  double frac = (double)(x - tx) / tw; if (frac < 0) frac = 0; if (frac > 1) frac = 1;
  double v = sl.mn + frac * (sl.mx - sl.mn);
  if (sl.isFloat) { v = std::round(v * 10.0) / 10.0; char b[32]; snprintf(b, sizeof b, "%.1f", v); set::prefSetMem(sl.key, b); }
  else { v = std::round(v); set::prefSetMem(sl.key, std::to_string((long long)v)); }
  ::InvalidateRect(hwnd, &g_sideR, FALSE);
  if (set::affectsAppearance(sl.key)) { applyPersonalization(); ::InvalidateRect(hwnd, &g_mainR, FALSE); }
  else if (set::affectsMessages(sl.key)) { g_laidDirty = true; ::InvalidateRect(hwnd, &g_mainR, FALSE); }
}

// Minimal Contacts / Communities / Settings / You pages. Sidebar bg + rail are
// already painted by the caller; this fills the sidebar list + main pane.
void paintAltView(Graphics& g, HWND hwnd, int cw, int ch) {
  const wchar_t* kTitle[] = { L"Chats", L"Contacts", L"Communities", L"Settings", L"You" };
  drawStrAt(g, kTitle[(int)g_navView], -1, (REAL)(g_sideR.left + S(18)), (REAL)(g_capH + S(19)), makeFont(17, FontStyleBold), kText);
  REAL mainCx = (REAL)((g_mainR.left + g_mainR.right) / 2), mainCy = (REAL)((g_mainR.top + g_mainR.bottom) / 2);

  if (g_navView == Nav::You) {
    g_devActions.clear();
    int colW = std::min(S(460), (int)(g_mainR.right - g_mainR.left) - S(40));
    int colX = g_mainR.left + (g_mainR.right - g_mainR.left - colW) / 2;
    REAL colCx = (REAL)(colX + colW / 2);
    // Content height (avatar + name + status + header + device rows + logout) →
    // clamp the scroll offset, then draw everything shifted up by it, clipped.
    int contentH = S(34) + S(84) + S(14) + S(40) + S(70) + S(30)
                 + (int)g_myDevices.size() * (S(60) + S(8)) + (g_myDevices.empty() ? S(24) : 0)
                 + (g_devMsg.empty() ? 0 : S(22)) + S(12) + S(44) + S(30);
    g_youMaxScroll = std::max(0, contentH - (ch - g_capH));
    if (g_youScroll > g_youMaxScroll) g_youScroll = g_youMaxScroll;
    if (g_youScroll < 0) g_youScroll = 0;
    Region youClip; g.GetClip(&youClip);
    g.SetClip(RectF((REAL)g_mainR.left, (REAL)g_capH, (REAL)(cw - g_mainR.left), (REAL)(ch - g_capH)));
    int av = S(84), ax = colX + (colW - av) / 2, ay = g_capH + S(34) - g_youScroll;
    drawAvatar(g, { ax, ay, ax + av, ay + av }, g_me, false, getPeerAvatar(hwnd, narrow(g_me), std::string()));
    drawCentered(g, (L"@" + g_me).c_str(), colCx, (REAL)(ay + av + S(14)), makeFont(15, FontStyleBold), kText);
    std::wstring dev = g_e2eReady ? L"End-to-end encryption active \x2713" :
                       (g_e2eStatus == "pending" ? L"This device is pending approval" : L"Setting up encryption\x2026");
    drawCentered(g, dev.c_str(), colCx, (REAL)(ay + av + S(40)), makeFont(10, FontStyleRegular),
                 g_e2eReady ? Color(255, 40, 170, 90) : Color(255, 150, 150, 160));

    int y = ay + av + S(70);
    drawStrAt(g, L"Your devices", -1, (REAL)colX, (REAL)y, makeFont(12, FontStyleBold), kText); y += S(30);
    const Font& nameF = makeFont(11, FontStyleBold), &subF = makeFont(9, FontStyleRegular);
    for (auto& d : g_myDevices) {
      int rh = S(60); RECT row = { colX, y, colX + colW, y + rh };
      GraphicsPath bp; addRoundRect(bp, (REAL)row.left, (REAL)row.top, (REAL)colW, (REAL)rh, (REAL)S(14));
      SolidBrush bg(set::CardBg); g.FillPath(&bg, &bp);
      Pen bd(kBorder, 1.0f); g.DrawPath(&bd, &bp);
      int di = S(34), dx = row.left + S(14), dy = row.top + (rh - di) / 2;
      { SolidBrush b(kAccent); g.FillEllipse(&b, (REAL)dx, (REAL)dy, (REAL)di, (REAL)di);
        RECT ib = { dx + S(9), dy + S(9), dx + di - S(9), dy + di - S(9) }; drawIcon(g, bi::person, ib, Color(255, 255, 255, 255)); }
      REAL tx = (REAL)(dx + di + S(12));
      std::wstring label = widen(d.label.empty() ? "Device" : d.label);
      if (d.isThisDevice) label += L"  (this device)";
      drawStrAt(g, label.c_str(), -1, tx, (REAL)(row.top + S(12)), nameF, kText);
      Color stc = d.status == "trusted" ? Color(255, 40, 170, 90) : (d.status == "revoked" ? Color(255, 214, 69, 69) : Color(255, 210, 150, 40));
      std::wstring st = widen(d.status) + (d.fingerprint.empty() ? L"" : (L"  \x2022  " + widen(d.fingerprint)));
      drawStrAt(g, st.c_str(), -1, tx, (REAL)(row.top + S(33)), subF, stc);
      // Action button (Approve for pending, Revoke for trusted; not for this device).
      if (!d.isThisDevice && (d.status == "pending" || d.status == "trusted")) {
        bool approve = (d.status == "pending");
        int abw = S(84), abh = S(30), abx = row.right - S(12) - abw, aby = row.top + (rh - abh) / 2;
        RECT ar = { abx, aby, abx + abw, aby + abh };
        GraphicsPath ap; addRoundRect(ap, (REAL)abx, (REAL)aby, (REAL)abw, (REAL)abh, (REAL)(abh / 2));
        SolidBrush ab(approve ? kAccent : kField); g.FillPath(&ab, &ap);
        const Font& af = makeFont(10, FontStyleBold); StringFormat cf; cf.SetAlignment(StringAlignmentCenter); cf.SetLineAlignment(StringAlignmentCenter);
        SolidBrush at(approve ? Color(255, 255, 255, 255) : Color(255, 214, 69, 69));
        g.DrawString(approve ? L"Approve" : L"Revoke", -1, &af, RectF((REAL)abx, (REAL)aby, (REAL)abw, (REAL)abh), &cf, &at);
        g_devActions.push_back({ ar, d.deviceId, approve ? 1 : 2 });
      }
      y += rh + S(8);
    }
    if (g_myDevices.empty())
      drawStrAt(g, L"Loading devices\x2026", -1, (REAL)colX, (REAL)y, subF, kPlaceholder), y += S(24);
    if (!g_devMsg.empty()) { drawStrAt(g, g_devMsg.c_str(), -1, (REAL)colX, (REAL)y, subF, Color(255, 130, 130, 140)); y += S(22); }

    int bw = S(160), bh = S(44), bx = colX + (colW - bw) / 2, by = y + S(12);
    g_youLogoutR = { bx, by, bx + bw, by + bh };
    GraphicsPath lp; addRoundRect(lp, (REAL)bx, (REAL)by, (REAL)bw, (REAL)bh, (REAL)(bh / 2));
    SolidBrush b(Color(255, 235, 76, 92)); g.FillPath(&b, &lp);
    const Font& bf = makeFont(12, FontStyleBold); StringFormat cf; cf.SetAlignment(StringAlignmentCenter); cf.SetLineAlignment(StringAlignmentCenter);
    SolidBrush w(Color(255, 255, 255, 255));
    g.DrawString(L"Log out", -1, &bf, RectF((REAL)bx, (REAL)by, (REAL)bw, (REAL)bh), &cf, &w);
    g.SetClip(&youClip);
    return;
  }

  if (g_navView == Nav::Settings) {
    paintSettings(g, hwnd, cw, ch);
    return;
  }

  // Contacts / Communities → a tappable list of peers / groups.
  if (g_altRowR.empty())
    drawEmptyState(g, g_sideHdrR.bottom + S(40), g_navView == Nav::Contacts ? bi::people : bi::compass,
                   g_navView == Nav::Contacts ? L"No contacts yet." : L"No communities yet.");
  const Font& nameF = makeFont(12, FontStyleBold);
  for (size_t i = 0; i < g_altRowR.size(); ++i) {
    const RECT& r = g_altRowR[i]; if (r.top >= ch) break;
    if ((int)i == g_altHotRow) {
      SolidBrush hl(Color(90, kHover.GetR(), kHover.GetG(), kHover.GetB()));
      g.FillRectangle(&hl, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top));
    }
    const alline::Chat& c = g_chats[g_altMap[i]];
    int av = S(44); RECT ar = { r.left + S(16), r.top + (r.bottom - r.top - av) / 2, r.left + S(16) + av, r.top + (r.bottom - r.top - av) / 2 + av };
    std::wstring title = widen(c.isGroup ? c.name : (c.displayName.empty() ? c.name : c.displayName));
    drawAvatar(g, ar, title, c.isGroup, c.isGroup ? getAvatar(hwnd, c.avatar) : getPeerAvatar(hwnd, c.name, c.avatar), widen(c.name));
    drawStrAt(g, title.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(r.top + (r.bottom - r.top) / 2 - S(9)), nameF, kText);
  }
  drawCentered(g, g_navView == Nav::Contacts ? L"Select a contact" : L"Select a community",
               mainCx, mainCy - S(8), makeFont(13, FontStyleRegular), kPlaceholder);
}

std::wstring fmtEpochMs(long long ms) {
  if (ms <= 0) return {};
  time_t t = (time_t)(ms / 1000); struct tm tmv{};
  if (localtime_s(&tmv, &t) != 0) return {};
  wchar_t buf[64]; wcsftime(buf, 64, L"%b %d, %Y at %H:%M", &tmv);
  return buf;
}

// Filled rounded rect (the settings' fillPill lives in namespace set, out of reach here).
void pillG(Graphics& g, RECT r, const Color& c, REAL rad) {
  GraphicsPath p; addRoundRect(p, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top), rad);
  SolidBrush b(c); g.FillPath(&b, &p);
}

// Owner-drawn rounded text field: bg + accent border when active, placeholder,
// text via dwDrawUncached, and a blinking caret. Shared by the create/edit and
// add-countdown panels.
void drawInputField(Graphics& g, RECT r, const std::wstring& text, int caret, bool active,
                    const wchar_t* placeholder, bool multiline, int sz) {
  GraphicsPath fp; addRoundRect(fp, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top), (REAL)S(12));
  SolidBrush fb(active ? kMenuBg : kField); g.FillPath(&fb, &fp);
  Pen pen(active ? kAccent : kBorder, active ? 1.6f : 1.0f); g.DrawPath(&pen, &fp);
  REAL wrapW = (REAL)(r.right - r.left - S(28));
  REAL tx = (REAL)(r.left + S(14)), ty = (REAL)(r.top + (multiline ? S(12) : (r.bottom - r.top) / 2 - S(9)));
  Region cs; g.GetClip(&cs); g.SetClip(RectF((REAL)(r.left + S(6)), (REAL)r.top, (REAL)(r.right - r.left - S(12)), (REAL)(r.bottom - r.top)));
  if (text.empty() && !active)
    drawStrAt(g, placeholder, -1, tx, (REAL)(r.top + (multiline ? S(12) : (r.bottom - r.top) / 2 - S(9))), makeFont(12, FontStyleRegular), kPlaceholder);
  else
    dwDrawUncached(g, text, tx, ty, sz, kText, multiline ? wrapW : 100000.0f, multiline);
  if (active && g_caretOn) { float ccx = 0, ccy = 0; dwCaretPos(text, caret, sz, multiline ? wrapW : 100000.0f, ccx, ccy);
    Pen cp(kText, 1.4f); g.DrawLine(&cp, tx + ccx, ty + ccy, tx + ccx, ty + ccy + (REAL)S(18)); }
  g.SetClip(&cs);
}

// Group/Channel chooser dropdown (from the people button in the Chats header).
void paintNewMenu(Graphics& g) {
  RECT box = { g_nmGroupR.left, g_nmGroupR.top - S(6), g_nmGroupR.right, g_nmChannelR.bottom + S(6) };
  GraphicsPath bp; addRoundRect(bp, (REAL)box.left, (REAL)box.top, (REAL)(box.right - box.left), (REAL)(box.bottom - box.top), (REAL)S(14));
  SolidBrush b(kMenuBg); g.FillPath(&b, &bp);
  Pen pen(kBorder, 1.0f); g.DrawPath(&pen, &bp);
  struct { RECT r; const char* icon; const wchar_t* title; const wchar_t* sub; } rows[2] = {
    { g_nmGroupR,   bi::people, L"New Group",   L"Public or private" },
    { g_nmChannelR, bi::bell,   L"New Channel", L"Broadcast to subscribers" },
  };
  for (int ri = 0; ri < 2; ++ri) {
    auto& it = rows[ri];
    if (ri == g_nmHotItem) { GraphicsPath hp; addRoundRect(hp, (REAL)it.r.left, (REAL)it.r.top, (REAL)(it.r.right - it.r.left), (REAL)(it.r.bottom - it.r.top), (REAL)Radius::md()); SolidBrush hb(kHover); g.FillPath(&hb, &hp); }
    int av = S(34);
    RECT ic = { it.r.left + S(14), it.r.top + (it.r.bottom - it.r.top - av) / 2, it.r.left + S(14) + av, it.r.top + (it.r.bottom - it.r.top - av) / 2 + av };
    SolidBrush cb(kField); g.FillEllipse(&cb, (REAL)ic.left, (REAL)ic.top, (REAL)av, (REAL)av);
    int ins = S(9); RECT ir = { ic.left + ins, ic.top + ins, ic.right - ins, ic.bottom - ins }; drawIcon(g, it.icon, ir, kAccent);
    drawStrAt(g, it.title, -1, (REAL)(ic.right + S(12)), (REAL)(it.r.top + S(9)), makeFont(12, FontStyleBold), kText);
    drawStrAt(g, it.sub, -1, (REAL)(ic.right + S(12)), (REAL)(it.r.top + S(29)), makeFont(9, FontStyleRegular), kPlaceholder);
  }
}

// Create group / channel panel — draws over the sidebar (avatar, name, description,
// visibility, Create), then swaps to an invite-link screen once created.
void paintCreate(Graphics& g, HWND hwnd, int cw, int ch) {
  int sz = (int)(makeFont(12, FontStyleRegular).GetSize() + 0.5f);
  bool chan = g_createIsChannel;
  int cx = (g_sideR.left + g_sideR.right) / 2;
  // Back button + title.
  { RECT b = g_crBackR; SolidBrush circ(kAccent);
    g.FillEllipse(&circ, (REAL)b.left, (REAL)b.top, (REAL)(b.right - b.left), (REAL)(b.bottom - b.top));
    int ins = S(7); RECT ir = { b.left + ins, b.top + ins, b.right - ins, b.bottom - ins };
    drawIcon(g, bi::back, ir, Color(255, 255, 255, 255)); }
  const wchar_t* crTitle = g_createEditMode ? (chan ? L"Edit Channel" : L"Edit Group")
                                            : (chan ? L"New Channel" : L"New Group");
  drawStrAt(g, crTitle, -1, (REAL)(g_crBackR.right + S(10)),
            (REAL)(g_crBackR.top + (g_crBackR.bottom - g_crBackR.top) / 2 - S(9)), makeFont(15, FontStyleBold), kText);

  // ── Post-create: invite link ──
  if (g_crDone) {
    drawCentered(g, chan ? L"Channel created" : L"Group created", (REAL)cx, (REAL)(g_crBackR.bottom + S(28)), makeFont(16, FontStyleBold), kText);
    drawCentered(g, L"Share this link so people can join.", (REAL)cx, (REAL)(g_crBackR.bottom + S(56)), makeFont(11, FontStyleRegular), kPlaceholder);
    { RECT r = g_crInviteR; pillG(g, r, kField, (REAL)S(10));
      std::wstring link = L"u.allinechat.com/join/" + widen(g_crInvite);
      Region cs; g.GetClip(&cs); g.SetClip(RectF((REAL)(r.left + S(12)), (REAL)r.top, (REAL)(r.right - r.left - S(20)), (REAL)(r.bottom - r.top)));
      dwDrawUncached(g, link, (REAL)(r.left + S(12)), (REAL)(r.top + (r.bottom - r.top) / 2 - S(9)), sz, kText, 100000.0f, false);
      g.SetClip(&cs); }
    { RECT r = g_crCopyR; pillG(g, r, kAccent, (REAL)S(10));
      const Font& f = makeFont(11, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
      SolidBrush tb(Color(255, 255, 255, 255)); g.DrawString(L"Copy", -1, &f, RectF((REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top)), &sf, &tb); }
    { RECT r = g_crOpenR; pillG(g, r, kAccent, (REAL)S(14));
      const Font& f = makeFont(14, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
      SolidBrush tb(Color(255, 255, 255, 255)); g.DrawString(L"Open", -1, &f, RectF((REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top)), &sf, &tb); }
    return;
  }

  // ── Avatar picker ──
  { RECT r = g_crAvatarR; int d = r.right - r.left;
    Bitmap* img = g_crAvatarUrl.empty() ? nullptr : getAvatar(hwnd, g_crAvatarUrl);
    if (img) {
      GraphicsPath cp; cp.AddEllipse((REAL)r.left, (REAL)r.top, (REAL)d, (REAL)d);
      Region rg(&cp); Region save; g.GetClip(&save); g.SetClip(&rg);
      g.DrawImage(img, Rect(r.left, r.top, d, d), 0, 0, (INT)img->GetWidth(), (INT)img->GetHeight(), UnitPixel);
      g.SetClip(&save);
    } else {
      SolidBrush b(kField); g.FillEllipse(&b, (REAL)r.left, (REAL)r.top, (REAL)d, (REAL)d);
      int ins = S(26); RECT ir = { r.left + ins, r.top + ins, r.right - ins, r.bottom - ins };
      drawIcon(g, chan ? bi::bell : bi::people, ir, kPlaceholder);
    }
    Pen ring(kAccent, 1.5f); g.DrawEllipse(&ring, (REAL)r.left, (REAL)r.top, (REAL)d, (REAL)d); }
  drawCentered(g, g_crUploading ? L"Uploading\x2026" : (g_crAvatarUrl.empty() ? L"Add photo" : L"Change photo"),
               (REAL)cx, (REAL)(g_crAvatarR.bottom + S(6)), makeFont(10, FontStyleBold), kAccent);

  // ── Text fields (name / description) ──
  auto drawField = [&](RECT r, const std::wstring& text, int caret, bool active, const wchar_t* ph, bool multiline) {
    GraphicsPath fp; addRoundRect(fp, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top), (REAL)S(12));
    SolidBrush fb(active ? kMenuBg : kField); g.FillPath(&fb, &fp);
    Pen pen(active ? kAccent : kBorder, active ? 1.6f : 1.0f); g.DrawPath(&pen, &fp);
    REAL wrapW = (REAL)(r.right - r.left - S(28));
    REAL tx = (REAL)(r.left + S(14)), ty = (REAL)(r.top + (multiline ? S(12) : (r.bottom - r.top) / 2 - S(9)));
    Region cs; g.GetClip(&cs); g.SetClip(RectF((REAL)(r.left + S(6)), (REAL)r.top, (REAL)(r.right - r.left - S(12)), (REAL)(r.bottom - r.top)));
    if (text.empty() && !active)
      drawStrAt(g, ph, -1, tx, (REAL)(r.top + (multiline ? S(12) : (r.bottom - r.top) / 2 - S(9))), makeFont(12, FontStyleRegular), kPlaceholder);
    else
      dwDrawUncached(g, text, tx, ty, sz, kText, multiline ? wrapW : 100000.0f, multiline);
    if (active && g_caretOn) { float ccx = 0, ccy = 0; dwCaretPos(text, caret, sz, multiline ? wrapW : 100000.0f, ccx, ccy);
      Pen cp(kText, 1.4f); g.DrawLine(&cp, tx + ccx, ty + ccy, tx + ccx, ty + ccy + (REAL)S(18)); }
    g.SetClip(&cs);
  };
  drawField(g_crNameR, g_crName, g_crNameCaret, g_createField == 1, chan ? L"Channel name" : L"Group name", false);
  drawField(g_crDescR, g_crDesc, g_crDescCaret, g_createField == 2, L"Description (optional)", true);

  // ── Visibility segmented (Public / Private) ──
  auto drawSeg = [&](RECT r, const wchar_t* label, bool sel) {
    GraphicsPath p; addRoundRect(p, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top), (REAL)((r.bottom - r.top) / 2));
    if (sel) { SolidBrush b(kAccent); g.FillPath(&b, &p); } else { SolidBrush b(kField); g.FillPath(&b, &p); Pen bd(kBorder, 1.0f); g.DrawPath(&bd, &p); }
    const Font& f = makeFont(12, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
    SolidBrush tb(sel ? Color(255, 255, 255, 255) : kText);
    g.DrawString(label, -1, &f, RectF((REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top)), &sf, &tb);
  };
  // Visibility is fixed at creation — the segment only shows when creating.
  if (!g_createEditMode) {
    drawSeg(g_crPubR, L"Public", g_createPublic);
    drawSeg(g_crPrivR, L"Private", !g_createPublic);
    const wchar_t* hint = g_createPublic
      ? (chan ? L"Anyone with the link can find and join. Only you can post."
              : L"Anyone with the link can join and post.")
      : (chan ? L"Invite-only \x2014 only people with the link can join."
              : L"Invite-only group.");
    dwDrawUncached(g, hint, (REAL)g_crPubR.left, (REAL)(g_crPubR.bottom + S(8)), S(11), kPlaceholder, (REAL)(g_crPrivR.right - g_crPubR.left), true);
  }

  // ── Create / Save button ──
  { RECT r = g_crSubmitR; bool enabled = !trimw(g_crName).empty() && !g_crBusy;
    pillG(g, r, enabled ? kAccent : kAccentDim, (REAL)S(14));
    const Font& f = makeFont(14, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
    SolidBrush tb(Color(255, 255, 255, 255));
    const wchar_t* lbl = g_createEditMode ? (g_crBusy ? L"Saving\x2026" : L"Save") : (g_crBusy ? L"Creating\x2026" : L"Create");
    g.DrawString(lbl, -1, &f, RectF((REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top)), &sf, &tb); }
  if (!g_crError.empty())
    drawCentered(g, g_crError.c_str(), (REAL)cx, (REAL)(g_crSubmitR.bottom + S(14)), makeFont(11, FontStyleRegular), Color(255, 229, 72, 77));
}

// Add-members picker — draws over the sidebar: search + multi-select contact list.
void paintAddMembers(Graphics& g, HWND hwnd, int cw, int ch) {
  int sz = (int)(makeFont(12, FontStyleRegular).GetSize() + 0.5f);
  std::set<std::string> existing;
  if (g_gdLoaded && g_gdId == g_addMemGid) for (auto& m : g_gd.members) existing.insert(lcstr(m.username));
  auto checkCircle = [&](int cxp, int cyp, bool sel) {
    int d = S(24); RECT cc = { cxp - d / 2, cyp - d / 2, cxp + d / 2, cyp + d / 2 };
    if (sel) { SolidBrush b(kAccent); g.FillEllipse(&b, (REAL)cc.left, (REAL)cc.top, (REAL)d, (REAL)d);
      RECT ic = { cc.left + S(5), cc.top + S(5), cc.right - S(5), cc.bottom - S(5) }; drawIcon(g, bi::check, ic, Color(255, 255, 255, 255)); }
    else { Pen p(kBorder, 1.5f); g.DrawEllipse(&p, (REAL)cc.left, (REAL)cc.top, (REAL)d, (REAL)d); }
  };
  // Back + title.
  { RECT b = g_amBackR; SolidBrush circ(kAccent);
    g.FillEllipse(&circ, (REAL)b.left, (REAL)b.top, (REAL)(b.right - b.left), (REAL)(b.bottom - b.top));
    int ins = S(7); RECT ir = { b.left + ins, b.top + ins, b.right - ins, b.bottom - ins }; drawIcon(g, bi::back, ir, Color(255, 255, 255, 255)); }
  drawStrAt(g, L"Add members", -1, (REAL)(g_amBackR.right + S(10)), (REAL)(g_amBackR.top + (g_amBackR.bottom - g_amBackR.top) / 2 - S(9)), makeFont(15, FontStyleBold), kText);
  // Search field.
  { RECT r = g_amSearchR; REAL h = (REAL)(r.bottom - r.top);
    GraphicsPath bp; addRoundRect(bp, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), h, h / 2);
    SolidBrush b(kField); g.FillPath(&b, &bp); Pen pen(kAccent, 1.5f); g.DrawPath(&pen, &bp);
    RECT si = { r.left + S(13), r.top + S(13), r.left + S(33), r.top + S(33) }; drawIcon(g, bi::search, si, kPlaceholder);
    REAL tx = (REAL)(r.left + S(40)), ty = (REAL)(r.top + h / 2 - S(9));
    if (g_amSearch.empty()) drawStrAt(g, L"Add by username", -1, tx, ty, makeFont(11, FontStyleRegular), kPlaceholder);
    else dwDrawUncached(g, g_amSearch, tx, ty, sz, kText, (REAL)(r.right - r.left - S(52)), false);
    if (g_caretOn) { float ccx = 0, ccy = 0; dwCaretPos(g_amSearch, g_amCaret, sz, 100000.0f, ccx, ccy);
      Pen cp(kText, 1.4f); g.DrawLine(&cp, tx + ccx, ty, tx + ccx, ty + (REAL)S(16)); } }
  const Font& nameF = makeFont(12, FontStyleBold), &subF = makeFont(9, FontStyleRegular);
  std::wstring q = trimw(g_amSearch);
  // Searched-user result card (only if not already a member).
  if (g_amFound && !existing.count(lcstr(g_amSrUser))) {
    RECT r = g_amResultR; int avd = S(44);
    RECT ar = { r.left + S(14), r.top + (r.bottom - r.top - avd) / 2, r.left + S(14) + avd, r.top + (r.bottom - r.top - avd) / 2 + avd };
    drawAvatar(g, ar, g_amSrName, false, getPeerAvatar(hwnd, g_amSrUser, g_amSrAvatar), g_amSrName);
    drawStrAt(g, g_amSrName.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(r.top + (r.bottom - r.top) / 2 - S(9)), nameF, kText);
    checkCircle(r.right - S(26), (r.top + r.bottom) / 2, g_amSel.count(lcstr(g_amSrUser)) != 0);
  } else if (!q.empty() && !g_amFound) {
    drawStrAt(g, g_amLoading ? L"Searching\x2026" : L"No user found", -1, (REAL)(g_sideR.left + S(18)), (REAL)(g_amSearchR.bottom + S(16)), subF, kPlaceholder);
  }
  drawStrAt(g, L"Contacts", -1, (REAL)(g_sideR.left + S(18)), (REAL)(g_amListTop - S(24)), makeFont(10, FontStyleBold), Color(255, 130, 130, 140));
  Region cs; g.GetClip(&cs);
  int listBottom = g_amAddBtnR.top - S(8);
  g.SetClip(RectF((REAL)g_sideR.left, (REAL)g_amListTop, (REAL)(g_sideR.right - g_sideR.left), (REAL)(listBottom - g_amListTop)));
  for (size_t i = 0; i < g_amRowR.size(); ++i) {
    const RECT& r = g_amRowR[i]; if (r.top >= listBottom) break; if (r.bottom <= g_amListTop) continue;
    if ((int)i == g_amHotRow) {
      SolidBrush hl(Color(90, kHover.GetR(), kHover.GetG(), kHover.GetB()));
      g.FillRectangle(&hl, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top));
    }
    const alline::Chat& c = g_chats[g_amMap[i]]; int avd = S(42);
    RECT ar = { r.left + S(16), r.top + (r.bottom - r.top - avd) / 2, r.left + S(16) + avd, r.top + (r.bottom - r.top - avd) / 2 + avd };
    std::wstring title = widen(c.displayName.empty() ? c.name : c.displayName);
    drawAvatar(g, ar, title, false, getPeerAvatar(hwnd, c.name, c.avatar), widen(c.name));
    drawStrAt(g, title.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(r.top + (r.bottom - r.top) / 2 - S(9)), nameF, kText);
    checkCircle(r.right - S(28), (r.top + r.bottom) / 2, g_amSel.count(lcstr(c.name)) != 0);
  }
  g.SetClip(&cs);
  // Add (n) button pinned at the bottom.
  { RECT r = g_amAddBtnR; bool en = !g_amSel.empty() && !g_amBusy;
    pillG(g, r, en ? kAccent : kAccentDim, (REAL)S(14));
    std::wstring lbl = g_amBusy ? L"Adding\x2026"
                     : (g_amSel.empty() ? L"Add members"
                        : (L"Add " + std::to_wstring(g_amSel.size()) + (g_amSel.size() == 1 ? L" member" : L" members")));
    const Font& f = makeFont(14, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
    SolidBrush tb(Color(255, 255, 255, 255)); g.DrawString(lbl.c_str(), -1, &f, RectF((REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top)), &sf, &tb); }
}

// Add-countdown form — draws over the sidebar: title + when + Add.
void paintAddEvent(Graphics& g, HWND hwnd, int cw, int ch) {
  int sz = (int)(makeFont(12, FontStyleRegular).GetSize() + 0.5f);
  { RECT b = g_evBackR; SolidBrush circ(kAccent);
    g.FillEllipse(&circ, (REAL)b.left, (REAL)b.top, (REAL)(b.right - b.left), (REAL)(b.bottom - b.top));
    int ins = S(7); RECT ir = { b.left + ins, b.top + ins, b.right - ins, b.bottom - ins }; drawIcon(g, bi::back, ir, Color(255, 255, 255, 255)); }
  drawStrAt(g, L"New event", -1, (REAL)(g_evBackR.right + S(10)), (REAL)(g_evBackR.top + (g_evBackR.bottom - g_evBackR.top) / 2 - S(9)), makeFont(15, FontStyleBold), kText);
  // Background-image picker (the group-level countdown banner) — previews chosen/current image.
  { RECT r = g_evBannerPickR; int bw = r.right - r.left, bh = r.bottom - r.top;
    GraphicsPath bp; addRoundRect(bp, (REAL)r.left, (REAL)r.top, (REAL)bw, (REAL)bh, (REAL)S(16));
    std::string burl = !g_evBannerUrl.empty() ? g_evBannerUrl : ((g_gdLoaded && g_gdId == g_evGid) ? g_gd.eventBanner : std::string());
    Bitmap* img = burl.empty() ? nullptr : getAvatar(hwnd, burl);
    Region save; g.GetClip(&save); Region clip(&bp); g.SetClip(&clip, CombineModeIntersect);
    if (img && img->GetWidth() > 0) {
      int iw = img->GetWidth(), ih = img->GetHeight(); double ta = (double)bw / bh, ia = (double)iw / ih; int sx, sy, sw, sh;
      if (ia > ta) { sh = ih; sw = (int)(ih * ta); sx = (iw - sw) / 2; sy = 0; } else { sw = iw; sh = (int)(iw / ta); sx = 0; sy = (ih - sh) / 2; }
      g.DrawImage(img, Rect(r.left, r.top, bw, bh), sx, sy, sw, sh, UnitPixel);
      LinearGradientBrush ov(Point(r.left, r.top), Point(r.left, r.bottom), Color(50, 0, 0, 0), Color(120, 0, 0, 0)); g.FillRectangle(&ov, r.left, r.top, bw, bh);
    } else { SolidBrush b(kField); g.FillPath(&b, &bp); Pen bd(kBorder, 1.2f); g.DrawPath(&bd, &bp); }
    g.SetClip(&save);
    const wchar_t* lbl = g_evBannerUploading ? L"Uploading\x2026" : (burl.empty() ? L"\x2795  Add background image" : L"Change background");
    drawCentered(g, lbl, (REAL)((r.left + r.right) / 2), (REAL)((r.top + r.bottom) / 2 - S(8)), makeFont(11, FontStyleBold), img ? Color(235, 255, 255, 255) : kAccent); }
  drawInputField(g, g_evTitleR, g_evTitle, g_evTitleCaret, g_evField == 1, L"Title (e.g. Launch day)", false, sz);
  drawInputField(g, g_evWhenR, g_evWhen, g_evWhenCaret, g_evField == 2, L"When \x2014 2026-12-31 18:00", false, sz);
  drawStrAt(g, L"Date and time in your local timezone.", -1, (REAL)g_evTitleR.left, (REAL)(g_evWhenR.bottom + S(9)), makeFont(10, FontStyleRegular), kPlaceholder);
  { RECT r = g_evSubmitR; bool en = !trimw(g_evTitle).empty() && !g_evBusy;
    pillG(g, r, en ? kAccent : kAccentDim, (REAL)S(14));
    const Font& f = makeFont(14, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
    SolidBrush tb(Color(255, 255, 255, 255)); g.DrawString(g_evBusy ? L"Adding\x2026" : L"Add event", -1, &f, RectF((REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top)), &sf, &tb); }
  if (!g_evError.empty())
    drawCentered(g, g_evError.c_str(), (REAL)((g_sideR.left + g_sideR.right) / 2), (REAL)(g_evSubmitR.bottom + S(14)), makeFont(11, FontStyleRegular), Color(255, 229, 72, 77));
}

// New-conversation panel — draws over the sidebar: search field + result + contacts.
void paintNewChat(Graphics& g, HWND hwnd, int cw, int ch) {
  int sz11 = (int)(makeFont(11, FontStyleRegular).GetSize() + 0.5f);
  { RECT b = g_ncBackR; SolidBrush circ(kAccent);
    g.FillEllipse(&circ, (REAL)b.left, (REAL)b.top, (REAL)(b.right - b.left), (REAL)(b.bottom - b.top));
    int ins = S(7); RECT ir = { b.left + ins, b.top + ins, b.right - ins, b.bottom - ins };
    drawIcon(g, bi::back, ir, Color(255, 255, 255, 255)); }
  drawStrAt(g, L"New Message", -1, (REAL)(g_ncBackR.right + S(10)),
            (REAL)(g_ncBackR.top + (g_ncBackR.bottom - g_ncBackR.top) / 2 - S(9)), makeFont(15, FontStyleBold), kText);
  { RECT r = g_ncSearchR; REAL h = (REAL)(r.bottom - r.top);
    GraphicsPath bp; addRoundRect(bp, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), h, h / 2);
    SolidBrush b(Color(255, 242, 242, 246)); g.FillPath(&b, &bp);
    Pen pen(kAccent, 1.5f); g.DrawPath(&pen, &bp);
    RECT si = { r.left + S(13), r.top + S(13), r.left + S(33), r.top + S(33) };
    drawIcon(g, bi::search, si, kPlaceholder);
    REAL tx = (REAL)(r.left + S(40)), ty = (REAL)(r.top + h / 2 - S(9));
    if (g_search.empty()) drawStrAt(g, L"Search by username", -1, tx, ty, makeFont(11, FontStyleRegular), kPlaceholder);
    else dwDrawUncached(g, g_search, tx, ty, sz11, kText, (REAL)(r.right - r.left - S(52)), false);
    if (g_caretOn) { float cx = 0, cy = 0; dwCaretPos(g_search, g_searchCaret, sz11, 100000.0f, cx, cy);
      Pen cp(kText, 1.4f); g.DrawLine(&cp, tx + cx, ty, tx + cx, ty + (REAL)S(16)); } }
  const Font& nameF = makeFont(12, FontStyleBold), &subF = makeFont(9, FontStyleRegular);
  std::wstring q = trimw(g_search);
  if (g_searchFound) {
    RECT r = g_ncResultR; int av = S(44);
    RECT ar = { r.left + S(14), r.top + (r.bottom - r.top - av) / 2, r.left + S(14) + av, r.top + (r.bottom - r.top - av) / 2 + av };
    drawAvatar(g, ar, g_srName, false, getPeerAvatar(hwnd, g_srUser, g_srAvatar));
    drawStrAt(g, g_srName.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(r.top + S(12)), nameF, kText);
    drawStrAt(g, L"Tap to send a message", -1, (REAL)(ar.right + S(12)), (REAL)(r.top + S(33)), subF, kAccent);
  } else if (!q.empty()) {
    drawStrAt(g, g_searchLoading ? L"Searching\x2026" : L"No user found", -1, (REAL)(g_sideR.left + S(18)), (REAL)(g_ncSearchR.bottom + S(16)), subF, kPlaceholder);
  }
  int labelY = g_ncListTop - S(24);
  drawStrAt(g, L"Contacts", -1, (REAL)(g_sideR.left + S(18)), (REAL)labelY, makeFont(10, FontStyleBold), Color(255, 130, 130, 140));
  Region cs; g.GetClip(&cs);
  g.SetClip(RectF((REAL)g_sideR.left, (REAL)g_ncListTop, (REAL)(g_sideR.right - g_sideR.left), (REAL)(ch - g_ncListTop)));
  for (size_t i = 0; i < g_ncRowR.size(); ++i) {
    const RECT& r = g_ncRowR[i]; if (r.top >= ch) break; if (r.bottom <= g_ncListTop) continue;
    if ((int)i == g_ncHotRow) {
      SolidBrush hl(Color(90, kHover.GetR(), kHover.GetG(), kHover.GetB()));
      g.FillRectangle(&hl, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top));
    }
    const alline::Chat& c = g_chats[g_ncMap[i]]; int av = S(42);
    RECT ar = { r.left + S(16), r.top + (r.bottom - r.top - av) / 2, r.left + S(16) + av, r.top + (r.bottom - r.top - av) / 2 + av };
    std::wstring title = widen(c.displayName.empty() ? c.name : c.displayName);
    drawAvatar(g, ar, title, false, getPeerAvatar(hwnd, c.name, c.avatar), widen(c.name));
    drawStrAt(g, title.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(r.top + (r.bottom - r.top) / 2 - S(9)), nameF, kText);
  }
  g.SetClip(&cs);
}

// Full-window gate shown until this device is approved (pending) or after it's
// been removed (revoked). Blocks all app access.
void paintGate(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc);
  int cw = rc.right, ch = rc.bottom;
  PAINTSTRUCT ps; HDC hdc = ::BeginPaint(hwnd, &ps);
  HDC mem = ensureBackbuffer(hdc, cw, ch);
  Graphics g(mem);
  g.SetSmoothingMode(SmoothingModeAntiAlias);
  g.SetInterpolationMode(InterpolationModeHighQualityBicubic);
  g.SetTextRenderingHint(TextRenderingHintClearTypeGridFit);

  { SolidBrush w(Color(255, 255, 255, 255)); g.FillRectangle(&w, 0, 0, cw, ch); }
  if (g_pattern) {
    int tw = S(460), th = (int)((double)g_pattern->GetHeight() * tw / g_pattern->GetWidth());
    ColorMatrix cm = { 1,0,0,0,0, 0,1,0,0,0, 0,0,1,0,0, 0,0,0,0.5f,0, 0,0,0,0,0 };
    ImageAttributes ia; ia.SetColorMatrix(&cm);
    for (int py = 0; py < ch; py += th) for (int px = 0; px < cw; px += tw)
      g.DrawImage(g_pattern.get(), Rect(px, py, tw, th), 0, 0, (INT)g_pattern->GetWidth(), (INT)g_pattern->GetHeight(), UnitPixel, &ia);
  }

  bool revoked = (g_e2eStatus == "revoked");
  int cardW = S(440), cardH = S(360), cx = (cw - cardW) / 2, cy = (ch - cardH) / 2; if (cy < g_capH + S(20)) cy = g_capH + S(20);
  REAL centerX = (REAL)(cx + cardW / 2);
  { for (int i = 0; i < 3; ++i) { REAL grow = (REAL)S(6 + i * 7);
      GraphicsPath sh; addRoundRect(sh, (REAL)cx - grow, (REAL)cy - grow + S(10), (REAL)cardW + grow * 2, (REAL)cardH + grow * 2, (REAL)S(40));
      SolidBrush sb(Color((BYTE)(16 - i * 4), 50, 40, 110)); g.FillPath(&sb, &sh); }
    GraphicsPath card; addRoundRect(card, (REAL)cx, (REAL)cy, (REAL)cardW, (REAL)cardH, (REAL)S(30));
    SolidBrush cardBg(Color(255, 255, 255, 255)); g.FillPath(&cardBg, &card); }

  int iconD = S(64), ix = cx + (cardW - iconD) / 2, iy = cy + S(34);
  { SolidBrush b(revoked ? Color(255, 235, 76, 92) : kAccent); g.FillEllipse(&b, (REAL)ix, (REAL)iy, (REAL)iconD, (REAL)iconD);
    RECT ib = { ix + S(17), iy + S(17), ix + iconD - S(17), iy + iconD - S(17) };
    drawIcon(g, revoked ? bi::block : bi::devices, ib, Color(255, 255, 255, 255)); }   // was bi::person both ways

  int y = iy + iconD + S(20);
  drawCentered(g, revoked ? L"This device was removed" : L"Approve this device", centerX, (REAL)y, makeFont(16, FontStyleBold), kText);
  y += S(34);
  std::wstring fp, revBy, revLoc; long long revAt = 0;
  for (auto& d : g_myDevices) if (d.isThisDevice) { fp = widen(d.fingerprint); revBy = widen(d.revokedBy); revLoc = widen(d.revokedLocation); revAt = d.revokedAt; }

  std::wstring sub = revoked
      ? L"Another one of your devices signed this device out. You'll need to sign in again to reconnect."
      : L"Open Alline on a device you already trust and approve this device to start chatting securely.";
  { RectF box(cx + S(30), (REAL)y, cardW - S(60), S(60)); StringFormat cf; cf.SetAlignment(StringAlignmentCenter);
    SolidBrush b(Color(255, 110, 110, 120)); const Font& f = makeFont(11, FontStyleRegular);
    g.DrawString(sub.c_str(), -1, &f, box, &cf, &b); }
  y += S(58);

  if (revoked) {
    // Who / when / where the revoke came from.
    if (!revBy.empty()) { drawCentered(g, (L"Removed by " + revBy).c_str(), centerX, (REAL)y, makeFont(11, FontStyleBold), Color(255, 214, 69, 69)); y += S(24); }
    std::wstring when = fmtEpochMs(revAt);
    if (!when.empty()) { drawCentered(g, when.c_str(), centerX, (REAL)y, makeFont(10, FontStyleRegular), Color(255, 140, 140, 150)); y += S(20); }
    if (!revLoc.empty()) drawCentered(g, revLoc.c_str(), centerX, (REAL)y, makeFont(10, FontStyleRegular), Color(255, 140, 140, 150));
  } else {
    std::wstring chip = L"Windows \x00B7 Desktop" + (fp.empty() ? L"" : (L"   \x2022   " + fp));
    drawCentered(g, chip.c_str(), centerX, (REAL)y, makeFont(11, FontStyleBold), kAccent);
    y += S(30);
    drawCentered(g, g_devMsg.empty() ? L"Waiting for approval\x2026" : g_devMsg.c_str(), centerX, (REAL)y, makeFont(10, FontStyleRegular), Color(255, 150, 150, 160));
  }

  // Button (Log out / Sign in again).
  int bw = S(180), bh = S(46), bx = cx + (cardW - bw) / 2, by = cy + cardH - bh - S(28);
  g_gateBtnR = { bx, by, bx + bw, by + bh };
  { GraphicsPath bp; addRoundRect(bp, (REAL)bx, (REAL)by, (REAL)bw, (REAL)bh, (REAL)(bh / 2));
    SolidBrush b(revoked ? kAccent : kField); g.FillPath(&b, &bp);
    const Font& bf = makeFont(12, FontStyleBold); StringFormat cf; cf.SetAlignment(StringAlignmentCenter); cf.SetLineAlignment(StringAlignmentCenter);
    SolidBrush tb(revoked ? Color(255, 255, 255, 255) : Color(255, 90, 90, 105));
    g.DrawString(revoked ? L"Sign in again" : L"Log out", -1, &bf, RectF((REAL)bx, (REAL)by, (REAL)bw, (REAL)bh), &cf, &tb); }

  drawCaption(g, hwnd, cw, false);
  ::BitBlt(hdc, 0, 0, cw, ch, mem, 0, 0, SRCCOPY);
  ::EndPaint(hwnd, &ps);
}

// ─── Calling (Phase 1: realtime signaling + call UI) ─────────────────────────
// Minimal string extractor for the flat JSON payloads call events carry
// ({"sender":"bob","kind":"audio"}) — values are usernames/kinds, no escapes.
std::string jField(const std::string& j, const char* key) {
  std::string pat = std::string("\"") + key + "\"";
  size_t k = j.find(pat); if (k == std::string::npos) return {};
  size_t c = j.find(':', k + pat.size()); if (c == std::string::npos) return {};
  size_t q1 = j.find('"', c); if (q1 == std::string::npos) return {};
  size_t q2 = j.find('"', q1 + 1); if (q2 == std::string::npos) return {};
  return j.substr(q1 + 1, q2 - q1 - 1);
}

// Extract a JSON *string* value and un-escape it (\n \r \t \" \\ \/ \uXXXX). SDP
// and ICE payloads contain newlines/escapes, so the naive jField won't do.
std::string jStr(const std::string& j, const char* key) {
  std::string pat = std::string("\"") + key + "\"";
  size_t k = j.find(pat); if (k == std::string::npos) return {};
  size_t i = j.find(':', k + pat.size()); if (i == std::string::npos) return {};
  ++i; while (i < j.size() && (j[i] == ' ' || j[i] == '\t')) ++i;
  if (i >= j.size() || j[i] != '"') return {};
  ++i; std::string out;
  while (i < j.size()) {
    char ch = j[i++];
    if (ch == '"') break;
    if (ch != '\\') { out += ch; continue; }
    if (i >= j.size()) break;
    char e = j[i++];
    switch (e) {
      case 'n': out += '\n'; break; case 'r': out += '\r'; break; case 't': out += '\t'; break;
      case 'b': out += '\b'; break; case 'f': out += '\f'; break;
      case '"': out += '"'; break; case '\\': out += '\\'; break; case '/': out += '/'; break;
      case 'u': {
        if (i + 4 <= j.size()) { int v = (int)strtol(j.substr(i, 4).c_str(), nullptr, 16); i += 4;
          if (v < 0x80) out += (char)v;
          else if (v < 0x800) { out += (char)(0xC0 | (v >> 6)); out += (char)(0x80 | (v & 0x3F)); }
          else { out += (char)(0xE0 | (v >> 12)); out += (char)(0x80 | ((v >> 6) & 0x3F)); out += (char)(0x80 | (v & 0x3F)); } }
        break; }
      default: out += e;
    }
  }
  return out;
}

// Read a numeric JSON field (e.g. sdpMLineIndex).
int jNum(const std::string& j, const char* key) {
  std::string pat = std::string("\"") + key + "\"";
  size_t k = j.find(pat); if (k == std::string::npos) return 0;
  size_t i = j.find(':', k + pat.size()); if (i == std::string::npos) return 0;
  ++i; while (i < j.size() && (j[i] == ' ' || j[i] == '\t')) ++i;
  return atoi(j.c_str() + i);
}

// Escape a string for embedding as a JSON string value.
std::string jsonEsc(const std::string& s) {
  std::string o; o.reserve(s.size() + 16);
  for (unsigned char c : s) {
    switch (c) {
      case '"': o += "\\\""; break; case '\\': o += "\\\\"; break;
      case '\n': o += "\\n"; break; case '\r': o += "\\r"; break; case '\t': o += "\\t"; break;
      default: if (c < 0x20) { char b[8]; sprintf(b, "\\u%04x", c); o += b; } else o += (char)c;
    }
  }
  return o;
}

// The mrwebrtc-encoded ICE server list (same servers as the web client).
const char* kIceServers =
  "stun:stun.l.google.com:19302\n\n"
  "stun:stun1.l.google.com:19302\n\n"
  "turn:openrelay.metered.ca:80\nusername:openrelayproject\npassword:openrelayproject\n\n"
  "turn:openrelay.metered.ca:443\nusername:openrelayproject\npassword:openrelayproject";

// ── Call ringtones (synthesized WAV, looped via PlaySound — no asset files) ──
std::vector<BYTE> g_ringBuf;   // must outlive the async SND_MEMORY playback

// Build a mono 16-bit PCM WAV of one ring cadence (tone burst + silence) so
// SND_LOOP repeats the classic ring…pause…ring pattern.
std::vector<BYTE> makeRingWav(bool incoming) {
  const int sr = 8000;
  const double PI = 3.141592653589793;
  double onSec, offSec, f1, f2;
  if (incoming) { onSec = 1.0; offSec = 2.0; f1 = 480; f2 = 620; }   // callee ringtone (busier)
  else          { onSec = 2.0; offSec = 4.0; f1 = 440; f2 = 480; }   // caller ringback (US tone)
  int onN = (int)(sr * onSec), offN = (int)(sr * offSec), n = onN + offN;
  std::vector<int16_t> pcm(n, 0);
  for (int i = 0; i < onN; ++i) {
    double t = (double)i / sr;
    double env = 1.0;                                   // 5ms fade in/out to avoid clicks
    if (i < sr * 0.005) env = i / (sr * 0.005);
    else if (i > onN - sr * 0.005) env = (onN - i) / (sr * 0.005);
    double v = 0.28 * env * (sin(2 * PI * f1 * t) + sin(2 * PI * f2 * t)) / 2.0;
    pcm[i] = (int16_t)(v * 32767);
  }
  uint32_t dataLen = (uint32_t)(pcm.size() * 2), riff = 36 + dataLen, byteRate = sr * 2;
  std::vector<BYTE> w; w.reserve(44 + dataLen);
  auto put4 = [&](const char* s) { w.insert(w.end(), s, s + 4); };
  auto put32 = [&](uint32_t v) { for (int i = 0; i < 4; ++i) w.push_back((BYTE)(v >> (8 * i))); };
  auto put16 = [&](uint16_t v) { w.push_back((BYTE)v); w.push_back((BYTE)(v >> 8)); };
  put4("RIFF"); put32(riff); put4("WAVE"); put4("fmt "); put32(16);
  put16(1); put16(1); put32(sr); put32(byteRate); put16(2); put16(16);
  put4("data"); put32(dataLen);
  const BYTE* pb = (const BYTE*)pcm.data(); w.insert(w.end(), pb, pb + dataLen);
  return w;
}
void startRing(bool incoming) {
  g_ringBuf = makeRingWav(incoming);
  ::PlaySoundW((LPCWSTR)g_ringBuf.data(), nullptr, SND_MEMORY | SND_ASYNC | SND_LOOP | SND_NODEFAULT);
}
void stopRing() { ::PlaySoundW(nullptr, nullptr, 0); g_ringBuf.clear(); }

// ── Notification / ringtone sounds (bundled WAVs in sounds\, driven by the
//    Notifications settings) ──────────────────────────────────────────────────
std::wstring soundBase(const std::wstring& label) {
  if (label == L"Chime")   return L"notification_1";
  if (label == L"Note")    return L"notification_2";
  if (label == L"Beacon")  return L"notification_3";
  if (label == L"Classic") return L"ringtone";
  if (label == L"None")    return L"";
  return L"notification_1";
}
// Rewrite a WAV as a canonical RIFF/WAVE/fmt/data blob — many of our source
// files carry a LIST/INFO metadata chunk (from ffmpeg) that PlaySound won't skip,
// so it plays nothing. Keeping only fmt+data fixes playback.
std::vector<BYTE> canonicalizeWav(const std::string& raw) {
  auto asis = [&] { return std::vector<BYTE>(raw.begin(), raw.end()); };
  if (raw.size() < 44 || raw.compare(0, 4, "RIFF") != 0 || raw.compare(8, 4, "WAVE") != 0) return asis();
  const unsigned char* p = (const unsigned char*)raw.data(); size_t n = raw.size(), pos = 12;
  const unsigned char* fmt = nullptr; uint32_t fmtLen = 0; const unsigned char* data = nullptr; uint32_t dataLen = 0;
  while (pos + 8 <= n) {
    uint32_t len = p[pos + 4] | (p[pos + 5] << 8) | (p[pos + 6] << 16) | ((uint32_t)p[pos + 7] << 24);
    size_t body = pos + 8; if (body + len > n) len = (uint32_t)(n - body);
    if (!memcmp(p + pos, "fmt ", 4)) { fmt = p + body; fmtLen = len; }
    else if (!memcmp(p + pos, "data", 4)) { data = p + body; dataLen = len; }
    pos = body + len + (len & 1);
  }
  if (!fmt || !data) return asis();
  uint32_t fl = fmtLen >= 16 ? 16 : fmtLen;   // canonical PCM fmt is 16 bytes
  std::vector<BYTE> w; w.reserve(44 + dataLen);
  auto p4 = [&](const char* s) { w.insert(w.end(), s, s + 4); };
  auto p32 = [&](uint32_t v) { for (int i = 0; i < 4; ++i) w.push_back((BYTE)(v >> (8 * i))); };
  p4("RIFF"); p32(4 + 8 + fl + 8 + dataLen); p4("WAVE");
  p4("fmt "); p32(fl); w.insert(w.end(), fmt, fmt + fl);
  p4("data"); p32(dataLen); w.insert(w.end(), data, data + dataLen);
  return w;
}
std::map<std::string, std::vector<BYTE>> g_wavCache;   // canonical bytes per file
std::vector<BYTE> g_notifSoundBuf;                     // outlives async one-shot playback
void playSoundFile(const std::wstring& base, bool loop) {
  if (base.empty()) return;
  std::string key = narrow(base);
  auto it = g_wavCache.find(key);
  if (it == g_wavCache.end()) {
    std::string raw = readFileBytes(exeDir() + L"\\sounds\\" + base + L".wav");
    if (raw.empty()) return;
    it = g_wavCache.emplace(key, canonicalizeWav(raw)).first;
  }
  if (it->second.empty()) return;
  if (loop) { g_ringBuf = it->second; ::PlaySoundW((LPCWSTR)g_ringBuf.data(), nullptr, SND_MEMORY | SND_ASYNC | SND_LOOP | SND_NODEFAULT); }
  else { g_notifSoundBuf = it->second; ::PlaySoundW((LPCWSTR)g_notifSoundBuf.data(), nullptr, SND_MEMORY | SND_ASYNC | SND_NODEFAULT); }
}
// Notifications → Quiet hours (local clock; substring match is dash-agnostic).
bool inQuietHours() {
  if (!set::prefBool("notifications::Quiet hours", false)) return false;
  std::string s = set::prefGet("notifications::Quiet hours schedule", "10 PM");
  int start = 22, end = 7;
  if (s.find("11 PM") != std::string::npos) { start = 23; end = 8; }
  else if (s.find("12 AM") != std::string::npos) { start = 0; end = 6; }
  else if (s.find("9 PM") != std::string::npos) { start = 21; end = 9; }
  SYSTEMTIME st; ::GetLocalTime(&st); int h = st.wHour;
  return start <= end ? (h >= start && h < end) : (h >= start || h < end);
}
void playNotifSound() {
  playSoundFile(soundBase(widen(set::prefGet("notifications::Notification sound", "Chime"))), false);
}
// Incoming call — loop the chosen ringtone until answered / declined.
void startRingtone() {
  std::wstring base = soundBase(widen(set::prefGet("notifications::Ringtone", "Classic")));
  if (base.empty()) { stopRing(); return; }   // "None"
  playSoundFile(base, true);
}
void showNotification(HWND mainHwnd, int idx);   // defined below (custom popup)

// Emit a 1:1 call signaling event. The server infers the sender from the socket
// auth, so we send only the recipient (+ any extra JSON fields).
void callEmit(const std::string& event, const std::string& extra = "") {
  std::string body = "{\"recipient\":\"" + g_callPeer + "\"";
  if (!extra.empty()) body += "," + extra;
  body += "}";
  g_sock.emit(event, body);
}

// Resolve the peer's display name/avatar from the chat list (falls back to handle).
void fillCallPeer(const std::string& user) {
  g_callPeer = user; g_callPeerName = widen(user); g_callPeerAvatar.clear();
  for (auto& c : g_chats)
    if (!c.isGroup && _stricmp(c.name.c_str(), user.c_str()) == 0) {
      g_callPeerName = widen(c.displayName.empty() ? c.name : c.displayName);
      g_callPeerAvatar = c.avatar; break;
    }
}

// Lay out the floating call card + its action buttons for the current state.
// The card is a small draggable panel (not a full-screen takeover).
void layoutCall(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc);
  int cw = rc.right, ch = rc.bottom;
  int W = g_callVideo ? S(300) : S(248), H = g_callVideo ? S(400) : S(300);
  if (g_callCardX < 0) {   // first placement: incoming rings center-top; active/outgoing top-right
    if (g_callState == CallState::Incoming) { g_callCardX = (cw - W) / 2; g_callCardY = g_capH + S(40); }
    else { g_callCardX = cw - W - S(28); g_callCardY = g_capH + S(28); }
  }
  // Keep the card fully on-screen after resizes/moves.
  g_callCardX = std::max(S(8), std::min(g_callCardX, cw - W - S(8)));
  g_callCardY = std::max(g_capH + S(8), std::min(g_callCardY, ch - H - S(8)));
  int x0 = g_callCardX, y0 = g_callCardY;
  g_callCardR = { x0, y0, x0 + W, y0 + H };
  int d = S(56), gap = S(22), by = y0 + H - S(28) - d, cx = x0 + W / 2;
  if (g_callState == CallState::Incoming) {
    g_callDeclineR = { cx - d - gap / 2, by, cx - gap / 2, by + d };
    g_callAcceptR  = { cx + gap / 2, by, cx + gap / 2 + d, by + d };
    g_callHangupR = g_callMuteR = g_callCamR = RECT{};
  } else {
    int n = g_callVideo ? 3 : 2, total = n * d + (n - 1) * gap, x = cx - total / 2;
    g_callMuteR = { x, by, x + d, by + d }; x += d + gap;
    g_callHangupR = { x, by, x + d, by + d }; x += d + gap;
    g_callCamR = g_callVideo ? RECT{ x, by, x + d, by + d } : RECT{};
    g_callAcceptR = g_callDeclineR = RECT{};
  }
}

void drawCallBtn(Graphics& g, RECT r, const char* icon, Color fill) {
  if (r.right <= r.left) return;
  REAL d = (REAL)(r.right - r.left);
  SolidBrush b(fill); g.FillEllipse(&b, (REAL)r.left, (REAL)r.top, d, d);
  int inset = (int)(d * 0.30f);
  RECT ib = { r.left + inset, r.top + inset, r.right - inset, r.bottom - inset };
  drawIcon(g, icon, ib, Color(255, 255, 255, 255));
}

std::wstring callElapsed() {
  if (g_callStartTick == 0) return {};
  unsigned long long s = (::GetTickCount64() - g_callStartTick) / 1000;
  wchar_t buf[16]; swprintf(buf, 16, L"%llu:%02llu", s / 60, s % 60);
  return buf;
}

// Refresh a cached GDI+ bitmap from the latest engine video frame. The bitmap
// references the persistent pixel vector, so both are kept together.
void refreshVideoBmp(bool remote) {
  std::vector<uint8_t>& pix = remote ? g_remotePix : g_localPix;
  std::unique_ptr<Bitmap>& bmp = remote ? g_remoteVBmp : g_localVBmp;
  unsigned long long& ver = remote ? g_remoteVer : g_localVer;
  int w = 0, h = 0; unsigned long long nv = ver;
  bool got = remote ? rtc::copyRemoteFrame(pix, w, h, nv, ver) : rtc::copyLocalFrame(pix, w, h, nv, ver);
  if (got && w > 0 && h > 0) {
    ver = nv;
    // 32bppRGB → alpha byte ignored, always opaque (webcam frames have no useful alpha).
    bmp = std::make_unique<Bitmap>(w, h, w * 4, PixelFormat32bppRGB, (BYTE*)pix.data());
  }
}

// Draw `b` to cover `dst` (fill, center-crop, preserve aspect). Used for live
// video frames — force the cheap bilinear scaler; bicubic is ~4× slower and
// visually identical on moving video.
void drawCover(Graphics& g, Bitmap* b, RECT dst) {
  int bw = (int)b->GetWidth(), bh = (int)b->GetHeight(); if (bw <= 0 || bh <= 0) return;
  int dw = dst.right - dst.left, dh = dst.bottom - dst.top;
  double s = std::max((double)dw / bw, (double)dh / bh);
  int nw = (int)(bw * s + 0.5), nh = (int)(bh * s + 0.5);
  InterpolationMode save = g.GetInterpolationMode();
  g.SetInterpolationMode(InterpolationModeBilinear);
  g.SetPixelOffsetMode(PixelOffsetModeHalf);
  g.DrawImage(b, dst.left + (dw - nw) / 2, dst.top + (dh - nh) / 2, nw, nh);
  g.SetInterpolationMode(save);
}

// ── Group-call stage (full-window, Zoom-style) ──────────────────────────────
// Fetch the newest frame for a tile and return it pre-scaled (cover-cropped) to
// dw×dh. The expensive filtered scale runs once per NEW frame (or size change);
// every other paint tick reuses the cached scaled bitmap and blits 1:1.
Bitmap* gcScaledFrame(const std::string& identity, const std::string& source, int dw, int dh) {
  if (dw < 8 || dh < 8) return nullptr;
  GcTile& t = g_gcTiles[(identity.empty() ? "me" : identity) + "|" + source];
  int w = 0, h = 0;
  uint64_t nv = 0;
  if (lk::copyFrame(identity, source, t.pix, w, h, nv, t.ver) && w > 0 && h > 0) {
    t.ver = nv;
    t.bmp = std::make_unique<Bitmap>(w, h, w * 4, PixelFormat32bppRGB, (BYTE*)t.pix.data());
  }
  if (!t.bmp) return nullptr;
  if (t.scaledVer != t.ver || t.sw != dw || t.sh != dh || !t.scaled) {
    t.scaled = std::make_unique<Bitmap>(dw, dh, PixelFormat32bppRGB);
    Graphics gt(t.scaled.get());
    gt.SetInterpolationMode(InterpolationModeBilinear);
    gt.SetPixelOffsetMode(PixelOffsetModeHalf);
    int bw = (int)t.bmp->GetWidth(), bh = (int)t.bmp->GetHeight();
    double s = std::max((double)dw / bw, (double)dh / bh);
    int nw = (int)(bw * s + 0.5), nh = (int)(bh * s + 0.5);
    gt.DrawImage(t.bmp.get(), (dw - nw) / 2, (dh - nh) / 2, nw, nh);
    t.scaledVer = t.ver; t.sw = dw; t.sh = dh;
  }
  return t.scaled.get();
}

// One grid tile: live video (cover) or avatar + name, plus a name chip.
// New tiles pop in (scale up from ~92%) over ~240ms.
void drawGcTile(Graphics& g, HWND hwnd, RECT r, const std::string& identity, bool isMe,
                bool hasVideo, const char* source) {
  auto tk = g_gcTileTick.find(isMe ? std::string() : identity);
  float pop = easeOutCubic(tk != g_gcTileTick.end() ? tk->second : 0, 240);
  if (pop < 1.0f) {
    int ins = (int)((1.0f - pop) * S(14));
    ::InflateRect(&r, -ins, -ins);
  }
  REAL W = (REAL)(r.right - r.left), H = (REAL)(r.bottom - r.top);
  if (W <= 8 || H <= 8) return;
  GraphicsPath tp; addRoundRect(tp, (REAL)r.left, (REAL)r.top, W, H, (REAL)S(12));
  SolidBrush bg(Color(255, 24, 22, 40)); g.FillPath(&bg, &tp);
  std::wstring nm = isMe ? L"You" : widen(identity);
  Bitmap* frame = hasVideo
      ? gcScaledFrame(isMe ? std::string() : identity, source, (int)W, (int)H)
      : nullptr;
  Region save; g.GetClip(&save);
  g.SetClip(&tp);
  if (frame) {
    // Pre-scaled to exactly this tile — a straight 1:1 blit, no filtering work.
    // My own camera is mirrored (front-camera convention) unless disabled.
    if (isMe && g_mirrorSelf && (std::string(source) == "camera")) {
      GraphicsState fs = g.Save();
      g.TranslateTransform((REAL)(r.left + r.right), 0.0f); g.ScaleTransform(-1.0f, 1.0f);
      g.DrawImage(frame, Rect(r.left, r.top, (INT)W, (INT)H));
      g.Restore(fs);
    } else {
      g.DrawImage(frame, Rect(r.left, r.top, (INT)W, (INT)H));
    }
  } else {
    int av = std::min(S(84), (int)H - S(44)); if (av < S(28)) av = S(28);
    int cx = (r.left + r.right) / 2, cy = (r.top + r.bottom) / 2 - S(6);
    RECT ar = { cx - av / 2, cy - av / 2, cx + av / 2, cy + av / 2 };
    drawAvatar(g, ar, nm, false, getPeerAvatar(hwnd, isMe ? narrow(g_me) : identity, ""), widen(identity));
  }
  // Name chip (bottom-left) for legibility over video.
  {
    const Font& f = makeFont(9, FontStyleBold);
    RECT chip = { r.left + S(8), r.bottom - S(26), r.left + S(8) + S(14) + (int)(nm.size() * S(7)), r.bottom - S(8) };
    if (chip.right > r.right - S(8)) chip.right = r.right - S(8);
    pillG(g, chip, Color(150, 0, 0, 0), (REAL)S(9));
    drawStrAt(g, nm.c_str(), -1, (REAL)(chip.left + S(7)), (REAL)(chip.top + S(2)), f, Color(255, 255, 255, 255));
  }
  g.SetClip(&save);
  Pen edge(Color(36, 255, 255, 255), 1.0f); g.DrawPath(&edge, &tp);
}

// The full-window group-call surface: top bar (name/timer/count + minimize),
// participant grid (screen-share spotlight when someone shares), bottom control
// bar (mic / camera / share / add / more / hang up), 3-dot menu, add-people picker.
void paintGroupStage(Graphics& g, HWND hwnd, int cw, int ch) {
  RECT st = { 0, g_capH, cw, ch }; g_gcStageR = st;
  SolidBrush bg(Color(255, 15, 14, 26));
  g.FillRectangle(&bg, (REAL)st.left, (REAL)st.top, (REAL)(st.right - st.left), (REAL)(st.bottom - st.top));
  // Open animation: content rises ~18px and fades in over ~200ms.
  float stageE = easeOutCubic(g_gcStageTick, 200);
  if (stageE < 1.0f) g.TranslateTransform(0.0f, (1.0f - stageE) * (REAL)S(18));

  int topH = S(54), botH = S(96);
  // ── Top bar: group name + status/elapsed + participant count; minimize btn.
  std::wstring status = g_callStatus;
  if (g_callState == CallState::Active && g_callStartTick) status = callElapsed();
  int nAll = 1 + (int)g_gcParts.size();
  wchar_t cnt[48]; swprintf(cnt, 48, L"%d in call", nAll);
  drawStrAt(g, g_callPeerName.c_str(), -1, (REAL)S(20), (REAL)(st.top + S(10)), makeFont(13, FontStyleBold), Color(255, 255, 255, 255));
  std::wstring sub = status.empty() ? cnt : (status + L"  \x2022  " + cnt);
  drawStrAt(g, sub.c_str(), -1, (REAL)S(20), (REAL)(st.top + S(30)), makeFont(9, FontStyleRegular), Color(210, 200, 205, 225));
  {
    int b = S(34);
    g_gcMinR = { cw - b - S(14), st.top + (topH - b) / 2, cw - S(14), st.top + (topH - b) / 2 + b };
    RECT br2 = g_gcMinR; if (g_gcHot == 6) ::InflateRect(&br2, S(2), S(2));
    SolidBrush cb(g_gcHot == 6 ? Color(255, 62, 60, 92) : Color(255, 44, 42, 66));
    g.FillEllipse(&cb, (REAL)br2.left, (REAL)br2.top, (REAL)(br2.right - br2.left), (REAL)(br2.bottom - br2.top));
    RECT ib = { g_gcMinR.left + S(9), g_gcMinR.top + S(9), g_gcMinR.right - S(9), g_gcMinR.bottom - S(9) };
    drawIcon(g, bi::fullscreen_exit, ib, Color(255, 235, 235, 245));
  }

  // ── Participant grid.
  RECT grid = { S(14), st.top + topH, cw - S(14), ch - botH - S(6) };
  bool meShare = lk::isScreenSharing();
  std::string shareId; bool anyShare = meShare;
  if (!meShare) for (auto& p : g_gcParts) if (p.screen) { shareId = p.identity; anyShare = true; break; }

  // Camera-tile list: me + every remote participant.
  struct TileRef { std::string identity; bool isMe; bool hasVideo; };
  std::vector<TileRef> cams;
  cams.push_back({ "", true, g_callVideo && !g_callCamOff });
  for (auto& p : g_gcParts) cams.push_back({ p.identity, false, p.video });

  if (anyShare) {
    // Spotlight the shared screen; camera tiles stack in a right-hand strip.
    int stripW = std::min(S(210), (int)(grid.right - grid.left) / 4);
    RECT spot = { grid.left, grid.top, grid.right - stripW - S(10), grid.bottom };
    drawGcTile(g, hwnd, spot, meShare ? std::string() : shareId, meShare, true, "screen");
    int n = (int)cams.size();
    int tileH = std::min(S(140), (int)((grid.bottom - grid.top) - (n - 1) * S(8)) / std::max(1, n));
    int y = grid.top;
    for (auto& c : cams) {
      if (y + tileH > grid.bottom) break;
      RECT tr = { grid.right - stripW, y, grid.right, y + tileH };
      drawGcTile(g, hwnd, tr, c.identity, c.isMe, c.hasVideo, "camera");
      y += tileH + S(8);
    }
  } else {
    // Even grid: cols = ceil(sqrt(n)).
    int n = (int)cams.size();
    int cols = 1; while (cols * cols < n) ++cols;
    int rows = (n + cols - 1) / cols;
    int gap = S(10);
    int tw = ((grid.right - grid.left) - (cols - 1) * gap) / cols;
    int th = ((grid.bottom - grid.top) - (rows - 1) * gap) / rows;
    for (int i = 0; i < n; ++i) {
      int cx = i % cols, cy = i / cols;
      int rowCount = (cy == rows - 1) ? (n - cy * cols) : cols;   // center a short last row
      int xOff = grid.left + ((grid.right - grid.left) - (rowCount * tw + (rowCount - 1) * gap)) / 2;
      RECT tr = { xOff + cx * (tw + gap), grid.top + cy * (th + gap),
                  xOff + cx * (tw + gap) + tw, grid.top + cy * (th + gap) + th };
      drawGcTile(g, hwnd, tr, cams[i].identity, cams[i].isMe, cams[i].hasVideo, "camera");
    }
  }

  // ── Status line (feedback while the stage hides the normal toast).
  if (!g_status.empty())
    drawCentered(g, g_status.c_str(), (REAL)(cw / 2), (REAL)(ch - botH - S(2)), makeFont(9, FontStyleRegular),
                 g_statusError ? Color(255, 245, 120, 130) : Color(230, 210, 215, 235));

  // ── Bottom control bar: mic / camera / share / add people / more / hang up.
  // Hovered buttons (g_gcHot, set in WM_MOUSEMOVE) grow a touch and brighten.
  Color red(255, 235, 64, 74), grey(255, 54, 52, 78), greyOn(255, 140, 142, 165), green(255, 52, 199, 89);
  Color redHot(255, 246, 96, 106), greyHot(255, 74, 72, 102), greyOnHot(255, 158, 160, 182), greenHot(255, 74, 216, 110);
  int d = S(52), gap2 = S(16), nBtn = 6;
  int total = nBtn * d + (nBtn - 1) * gap2, x = (cw - total) / 2, by = ch - botH + (botH - d) / 2 - S(4);
  g_callMuteR   = { x, by, x + d, by + d }; x += d + gap2;
  g_callCamR    = { x, by, x + d, by + d }; x += d + gap2;
  g_gcShareR    = { x, by, x + d, by + d }; x += d + gap2;
  g_gcAddR      = { x, by, x + d, by + d }; x += d + gap2;
  g_gcMoreR     = { x, by, x + d, by + d }; x += d + gap2;
  g_callHangupR = { x, by, x + d, by + d };
  // Hover grows a button; a press dips it down and springs back (200ms bounce).
  auto btnR = [](RECT r2, int idx) {
    if (g_gcHot == idx) ::InflateRect(&r2, S(3), S(3));
    if (g_gcPress == idx) {
      float pe = easeOutCubic(g_gcPressTick, 200);
      float dip = (pe < 0.5f) ? (pe / 0.5f) : (1.0f - (pe - 0.5f) / 0.5f);   // 0→1→0
      int ins = (int)(dip * S(5));
      if (pe < 1.0f) ::InflateRect(&r2, -ins, -ins);
    }
    return r2;
  };
  drawCallBtn(g, btnR(g_callMuteR, 0), g_callMuted ? bi::mic_mute : bi::mic,
              g_callMuted ? (g_gcHot == 0 ? greyOnHot : greyOn) : (g_gcHot == 0 ? greyHot : grey));
  drawCallBtn(g, btnR(g_callCamR, 1), bi::video,
              g_callCamOff ? (g_gcHot == 1 ? greyHot : grey) : (g_gcHot == 1 ? greyOnHot : greyOn));
  drawCallBtn(g, btnR(g_gcShareR, 2), bi::display, meShare ? (g_gcHot == 2 ? greenHot : green) : (g_gcHot == 2 ? greyHot : grey));
  drawCallBtn(g, btnR(g_gcAddR, 3), bi::personadd, g_gcHot == 3 ? greyHot : grey);
  drawCallBtn(g, btnR(g_gcMoreR, 4), bi::three_dots, g_gcHot == 4 ? greyHot : grey);
  drawCallBtn(g, btnR(g_callHangupR, 5), bi::x_lg, g_gcHot == 5 ? redHot : red);
  Color lbl(200, 215, 217, 232);
  const Font& lf = makeFont(8, FontStyleRegular);
  const wchar_t* names[6] = { g_callMuted ? L"Unmute" : L"Mute", g_callCamOff ? L"Camera" : L"Camera",
                              meShare ? L"Stop share" : L"Share", L"Add", L"More", L"Leave" };
  RECT* rects[6] = { &g_callMuteR, &g_callCamR, &g_gcShareR, &g_gcAddR, &g_gcMoreR, &g_callHangupR };
  for (int i = 0; i < 6; ++i)
    drawCentered(g, names[i], (REAL)((rects[i]->left + rects[i]->right) / 2), (REAL)(rects[i]->bottom + S(6)), lf, lbl);

  // ── 3-dot "more actions" menu: grows in from its button, shrinks back out.
  bool menuClosing = !g_gcMenuOpen && g_gcMenuClose && (::GetTickCount64() - g_gcMenuClose) < 150;
  if (g_gcMenuOpen || menuClosing) {
    const wchar_t* items[3] = { L"Add people", L"Minimize", L"Leave call" };
    int iw = S(190), ih = S(40), mh = 3 * ih + S(12);
    int mx = std::min((int)g_gcMoreR.left, cw - iw - S(12)), myy = (int)g_gcMoreR.top - mh - S(10);
    g_gcMenuR = g_gcMenuOpen ? RECT{ mx, myy, mx + iw, myy + mh } : RECT{};
    float me3 = g_gcMenuOpen ? easeOutCubic(g_gcMenuTick, 160) : (1.0f - easeOutCubic(g_gcMenuClose, 150));
    GraphicsState gs = g.Save();
    if (me3 < 1.0f) {   // scale around the button it springs from (bottom-center)
      REAL s = 0.85f + 0.15f * me3, ax = (REAL)(mx + iw / 2), ay = (REAL)(myy + mh);
      g.TranslateTransform(ax, ay); g.ScaleTransform(s, s); g.TranslateTransform(-ax, -ay);
    }
    GraphicsPath mp; addRoundRect(mp, (REAL)mx, (REAL)myy, (REAL)iw, (REAL)mh, (REAL)S(12));
    BYTE mA = g_reduceTransp ? 255 : (BYTE)(140 + 115 * me3);
    SolidBrush mb(Color(mA, 34, 32, 52)); g.FillPath(&mb, &mp);
    Pen me2(Color((BYTE)(50 * me3), 255, 255, 255), 1.0f); g.DrawPath(&me2, &mp);
    Color itemA((BYTE)(255 * (0.35f + 0.65f * me3)), 235, 235, 245);
    Color leaveA((BYTE)(255 * (0.35f + 0.65f * me3)), 245, 110, 120);
    for (int i = 0; i < 3; ++i) {
      RECT ir = { mx + S(6), myy + S(6) + i * ih, mx + iw - S(6), myy + S(6) + (i + 1) * ih };
      g_gcMenuItemR[i] = g_gcMenuOpen ? ir : RECT{};   // no hits while closing
      drawStrAt(g, items[i], -1, (REAL)(ir.left + S(12)), (REAL)(ir.top + S(10)),
                makeFont(10, FontStyleRegular), i == 2 ? leaveA : itemA);
    }
    g.Restore(gs);
  } else { g_gcMenuR = RECT{}; for (auto& r2 : g_gcMenuItemR) r2 = RECT{}; }

  // ── "Add people" picker (centered popup; contacts not already in the call).
  bool addClosing = !g_gcAddOpen && g_gcAddClose && (::GetTickCount64() - g_gcAddClose) < 170;
  if (g_gcAddOpen || addClosing) {
    float ae = g_gcAddOpen ? easeOutCubic(g_gcAddTick, 180) : (1.0f - easeOutCubic(g_gcAddClose, 170));
    // Dim the stage behind the popup for focus (fades with the panel).
    { SolidBrush scrim(Color((BYTE)((g_reduceTransp ? 220 : 120) * ae), 0, 0, 0));
      g.FillRectangle(&scrim, (REAL)st.left, (REAL)st.top, (REAL)(st.right - st.left), (REAL)(st.bottom - st.top)); }
    int pw = S(340), phh = std::min(S(430), (int)(st.bottom - st.top) - S(80));
    int px = (cw - pw) / 2, py = st.top + ((st.bottom - st.top) - phh) / 2;
    g_gcAddPanelR = g_gcAddOpen ? RECT{ px, py, px + pw, py + phh } : RECT{};
    GraphicsState gs2 = g.Save();
    if (ae < 1.0f) {   // grow/shrink around the panel center
      REAL s = 0.92f + 0.08f * ae, ax = (REAL)(px + pw / 2), ay = (REAL)(py + phh / 2);
      g.TranslateTransform(ax, ay); g.ScaleTransform(s, s); g.TranslateTransform(-ax, -ay);
    }
    GraphicsPath pp; addRoundRect(pp, (REAL)px, (REAL)py, (REAL)pw, (REAL)phh, (REAL)S(14));
    SolidBrush pb(Color(255, 32, 30, 50)); g.FillPath(&pb, &pp);
    Pen pe(Color(50, 255, 255, 255), 1.0f); g.DrawPath(&pe, &pp);
    drawStrAt(g, L"Add people", -1, (REAL)(px + S(16)), (REAL)(py + S(14)), makeFont(12, FontStyleBold), Color(255, 255, 255, 255));
    { int b = S(26); RECT cr = { px + pw - b - S(12), py + S(12), px + pw - S(12), py + S(12) + b };
      g_gcAddCloseR = g_gcAddOpen ? cr : RECT{};   // no hits while closing
      RECT ib = { cr.left + S(6), cr.top + S(6), cr.right - S(6), cr.bottom - S(6) };
      drawIcon(g, bi::x_lg, ib, Color(255, 200, 200, 215)); }
    // Candidate rows: 1:1 contacts not already in the call (and not me).
    g_gcAddRowR.clear(); g_gcAddMap.clear();
    int rowH = S(56), listTop = py + S(50), listBottom = py + phh - S(10);
    std::string meLc = narrow(g_me); for (char& c : meLc) c = (char)tolower((unsigned char)c);
    int totalRows = 0;
    int yy = listTop - g_gcAddScroll;
    Region save2; g.GetClip(&save2);
    RECT listR = { px, listTop, px + pw, listBottom };
    Rect lr(listR.left, listR.top, listR.right - listR.left, listR.bottom - listR.top);
    g.SetClip(lr);
    for (int i = 0; i < (int)g_chats.size(); ++i) {
      const alline::Chat& c = g_chats[i];
      if (c.isGroup) continue;
      std::string lc = c.name; for (char& ch2 : lc) ch2 = (char)tolower((unsigned char)ch2);
      if (lc == meLc) continue;
      bool inCall = false;
      for (auto& p : g_gcParts) { std::string plc = p.identity; for (char& ch2 : plc) ch2 = (char)tolower((unsigned char)ch2); if (plc == lc) { inCall = true; break; } }
      if (inCall) continue;
      ++totalRows;
      RECT rr = { px + S(8), yy, px + pw - S(8), yy + rowH };
      if (rr.bottom > listTop && rr.top < listBottom) {
        // g_gcAddRowR.size() here is exactly the index rr is about to be pushed
        // at, so this lines up with the hover index computed the same way in
        // WM_MOUSEMOVE. White wash (not kHover) — this popup is a dark surface.
        if (g_gcAddOpen && (int)g_gcAddRowR.size() == g_gcAddHotRow) {
          GraphicsPath hp; addRoundRect(hp, (REAL)rr.left, (REAL)rr.top, (REAL)(rr.right - rr.left), (REAL)(rr.bottom - rr.top), (REAL)S(10));
          SolidBrush hb(Color(35, 255, 255, 255)); g.FillPath(&hb, &hp);
        }
        int av = S(38);
        RECT ar = { rr.left + S(8), rr.top + (rowH - av) / 2, rr.left + S(8) + av, rr.top + (rowH - av) / 2 + av };
        std::wstring dn = widen(c.displayName.empty() ? c.name : c.displayName);
        drawAvatar(g, ar, dn, false, getPeerAvatar(hwnd, c.name, c.avatar), widen(c.name));
        drawStrAt(g, dn.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(rr.top + (rowH - S(18)) / 2), makeFont(10, FontStyleRegular), Color(255, 235, 235, 245));
        RECT ib = { rr.right - S(34), rr.top + (rowH - S(20)) / 2, rr.right - S(14), rr.top + (rowH - S(20)) / 2 + S(20) };
        drawIcon(g, bi::personadd, ib, Color(255, 150, 152, 175));
        if (g_gcAddOpen) { g_gcAddRowR.push_back(rr); g_gcAddMap.push_back(i); }   // no hits while closing
      }
      yy += rowH;
    }
    if (!totalRows)
      drawCentered(g, L"Everyone you chat with is already here.", (REAL)(px + pw / 2), (REAL)(listTop + S(28)), makeFont(9, FontStyleRegular), Color(220, 190, 195, 215));
    g.SetClip(&save2);
    g_gcAddMaxScroll = std::max(0, totalRows * rowH - (listBottom - listTop));
    g.Restore(gs2);
  } else { g_gcAddPanelR = RECT{}; g_gcAddCloseR = RECT{}; g_gcAddRowR.clear(); g_gcAddMap.clear(); }

  // Close the open animation: fade the whole stage in from the background
  // colour, then drop the rise transform.
  if (stageE < 1.0f) {
    g.ResetTransform();
    SolidBrush fade(Color((BYTE)((1.0f - stageE) * 255), 15, 14, 26));
    g.FillRectangle(&fade, (REAL)st.left, (REAL)st.top, (REAL)(st.right - st.left), (REAL)(st.bottom - st.top));
  }

  // Neutralize card-only hit rects while the stage owns the screen.
  g_callAcceptR = g_callDeclineR = g_gcExpandR = RECT{};
}

// Small floating call card (draggable), drawn over Home under the caption bar.
void paintCallOverlay(Graphics& g, HWND hwnd, int cw, int ch) {
  if (g_callState == CallState::Idle) return;
  // Active group calls get the full Zoom-style stage (unless minimized to the card).
  if (g_callGroup && g_callFull && g_callState == CallState::Active) { paintGroupStage(g, hwnd, cw, ch); return; }
  g_gcMinR = g_gcShareR = g_gcAddR = g_gcMoreR = RECT{};   // stage rects are inert in card mode
  layoutCall(hwnd);
  const RECT& r = g_callCardR; REAL W = (REAL)(r.right - r.left), H = (REAL)(r.bottom - r.top), rad = (REAL)S(20);
  // Soft drop shadow.
  for (int i = 6; i >= 1; --i) { REAL grow = (REAL)S(i); GraphicsPath sp;
    addRoundRect(sp, (REAL)r.left - grow, (REAL)r.top - grow + S(3), W + grow * 2, H + grow * 2, rad + grow);
    SolidBrush sb(Color((BYTE)(10 - i), 20, 18, 40)); g.FillPath(&sb, &sp); }
  // Card body.
  GraphicsPath bp; addRoundRect(bp, (REAL)r.left, (REAL)r.top, W, H, rad);
  SolidBrush body(Color(255, 30, 27, 48)); g.FillPath(&body, &bp);
  Pen edge(Color(60, 255, 255, 255), 1.0f); g.DrawPath(&edge, &bp);
  int cx = (r.left + r.right) / 2;
  REAL midx = (REAL)cx;
  std::wstring status = g_callStatus;
  if (g_callState == CallState::Active) { std::wstring e = callElapsed(); status = e.empty() ? L"Connecting\x2026" : e; }

  bool showVideo = g_callVideo && (g_callState == CallState::Active || g_callState == CallState::Outgoing);
  if (showVideo) { refreshVideoBmp(true); refreshVideoBmp(false); }

  if (showVideo) {
    Region save; g.GetClip(&save);
    g.SetClip(&bp);
    // Main window = the OTHER user's camera (remote); avatar placeholder until it arrives.
    if (g_remoteVBmp) {
      drawCover(g, g_remoteVBmp.get(), r);
    } else {
      SolidBrush dk(Color(255, 24, 22, 40)); g.FillRectangle(&dk, (REAL)r.left, (REAL)r.top, W, H);
      int av = S(72), ay = r.top + S(46);
      RECT ar = { cx - av / 2, ay, cx + av / 2, ay + av };
      drawAvatar(g, ar, g_callPeerName, g_callGroup, g_callGroup ? getAvatar(hwnd, g_callPeerAvatar) : getPeerAvatar(hwnd, g_callPeer, g_callPeerAvatar), widen(g_callPeer));
    }
    // Inset window (inside the call window) = MY camera (local self-view), always shown.
    if (g_localVBmp && !g_callCamOff) {
      int pw = S(88), ph = S(118); RECT lp = { r.right - pw - S(12), r.bottom - ph - S(90), r.right - S(12), r.bottom - S(90) };
      GraphicsPath lpp; addRoundRect(lpp, (REAL)lp.left, (REAL)lp.top, (REAL)pw, (REAL)ph, (REAL)S(9));
      Region s2; g.GetClip(&s2); g.SetClip(&lpp); drawCover(g, g_localVBmp.get(), lp); g.SetClip(&s2);
      Pen pe(Color(190, 255, 255, 255), 1.2f); g.DrawPath(&pe, &lpp);
    }
    // Legibility gradients top (name) and bottom (buttons).
    { LinearGradientBrush tg(RectF((REAL)r.left, (REAL)r.top, W, (REAL)S(56)), Color(150, 0, 0, 0), Color(0, 0, 0, 0), LinearGradientModeVertical);
      g.FillRectangle(&tg, (REAL)r.left, (REAL)r.top, W, (REAL)S(56));
      LinearGradientBrush bg(RectF((REAL)r.left, (REAL)(r.bottom - S(96)), W, (REAL)S(96)), Color(0, 0, 0, 0), Color(170, 0, 0, 0), LinearGradientModeVertical);
      g.FillRectangle(&bg, (REAL)r.left, (REAL)(r.bottom - S(96)), W, (REAL)S(96)); }
    g.SetClip(&save);
    drawStrAt(g, g_callPeerName.c_str(), -1, (REAL)(r.left + S(16)), (REAL)(r.top + S(12)), makeFont(13, FontStyleBold), Color(255, 255, 255, 255));
    drawStrAt(g, status.c_str(), -1, (REAL)(r.left + S(16)), (REAL)(r.top + S(31)), makeFont(9, FontStyleRegular), Color(220, 235, 235, 245));
  } else {
    // Voice call (or video still connecting) → avatar + name + status.
    int av = S(88), ay = r.top + S(24);
    RECT ar = { cx - av / 2, ay, cx + av / 2, ay + av };
    drawAvatar(g, ar, g_callPeerName, g_callGroup, g_callGroup ? getAvatar(hwnd, g_callPeerAvatar) : getPeerAvatar(hwnd, g_callPeer, g_callPeerAvatar), widen(g_callPeer));
    drawCentered(g, g_callPeerName.c_str(), midx, (REAL)(ay + av + S(22)), makeFont(14, FontStyleBold), Color(255, 255, 255, 255));
    drawCentered(g, status.c_str(), midx, (REAL)(ay + av + S(44)), makeFont(10, FontStyleRegular), Color(200, 210, 212, 230));
  }
  Color red(255, 235, 64, 74), green(255, 52, 199, 89), grey(255, 70, 72, 92), greyOn(255, 140, 142, 165);
  // Hot-hover variants + a slight grow, matching the group-call stage's buttons
  // (g_callBtnHot, set in WM_MOUSEMOVE) — this card had no hover feedback at all.
  Color redHot(255, 246, 96, 106), greenHot(255, 74, 216, 110), greyHot(255, 90, 92, 116), greyOnHot(255, 158, 160, 182);
  auto btnRC = [](RECT r2, int idx) { if (g_callBtnHot == idx) ::InflateRect(&r2, S(3), S(3)); return r2; };
  if (g_callState == CallState::Incoming) {
    drawCallBtn(g, btnRC(g_callDeclineR, 1), bi::x_lg, g_callBtnHot == 1 ? redHot : red);
    drawCallBtn(g, btnRC(g_callAcceptR, 0), bi::telephone, g_callBtnHot == 0 ? greenHot : green);
    Color lbl(210, 220, 222, 235);
    drawCentered(g, L"Decline", (REAL)((g_callDeclineR.left + g_callDeclineR.right) / 2), (REAL)(g_callDeclineR.bottom + S(8)), makeFont(9, FontStyleRegular), lbl);
    drawCentered(g, L"Accept", (REAL)((g_callAcceptR.left + g_callAcceptR.right) / 2), (REAL)(g_callAcceptR.bottom + S(8)), makeFont(9, FontStyleRegular), lbl);
  } else {
    drawCallBtn(g, btnRC(g_callMuteR, 2), g_callMuted ? bi::mic_mute : bi::mic,
                g_callMuted ? (g_callBtnHot == 2 ? greyOnHot : greyOn) : (g_callBtnHot == 2 ? greyHot : grey));
    drawCallBtn(g, btnRC(g_callHangupR, 3), bi::x_lg, g_callBtnHot == 3 ? redHot : red);
    if (g_callVideo) drawCallBtn(g, btnRC(g_callCamR, 4), bi::video,
                                  g_callCamOff ? (g_callBtnHot == 4 ? greyHot : grey) : (g_callBtnHot == 4 ? greyOnHot : greyOn));
  }
  // Group active card → expand button (back to the full stage) top-right.
  if (g_callGroup && g_callState == CallState::Active) {
    int b = S(28);
    g_gcExpandR = { r.right - b - S(10), r.top + S(10), r.right - S(10), r.top + S(10) + b };
    SolidBrush cb(Color(220, 44, 42, 66));
    g.FillEllipse(&cb, (REAL)g_gcExpandR.left, (REAL)g_gcExpandR.top, (REAL)b, (REAL)b);
    RECT ib = { g_gcExpandR.left + S(7), g_gcExpandR.top + S(7), g_gcExpandR.right - S(7), g_gcExpandR.bottom - S(7) };
    drawIcon(g, bi::fullscreen, ib, Color(255, 235, 235, 245));
  } else g_gcExpandR = RECT{};
}

// Which call-card button (if any) is under pt: 0 Accept, 1 Decline, 2 Mute,
// 3 Hangup, 4 Camera, -1 none. Shared by hit-testing and hover-tracking.
int callBtnIndexHit(POINT pt) {
  if (::PtInRect(&g_callAcceptR, pt)) return 0;
  if (::PtInRect(&g_callDeclineR, pt)) return 1;
  if (::PtInRect(&g_callMuteR, pt)) return 2;
  if (::PtInRect(&g_callHangupR, pt)) return 3;
  if (g_callVideo && ::PtInRect(&g_callCamR, pt)) return 4;
  return -1;
}
// True if pt hits a call action button (so a card click drags vs. presses).
bool callBtnHit(POINT pt) { return callBtnIndexHit(pt) >= 0; }

// Tear the call down to Idle, optionally leaving a one-line status note.
void endCall(HWND hwnd, const wchar_t* toast) {
  if (g_callGroup) lk::leave();              // native LiveKit: leave the room + stop media
  g_gcParts.clear();
  stopRing();
  rtc::stop();
  ::KillTimer(hwnd, 3);
  bool was = g_callState != CallState::Idle;
  g_callState = CallState::Idle; g_callPeer.clear(); g_callPeerName.clear(); g_callPeerAvatar.clear();
  g_callGroup = false; g_callChatId.clear(); g_callRoom.clear(); g_callToken.clear(); g_callUrl.clear();
  g_callVideo = g_callMuted = g_callCamOff = false; g_callStartTick = 0; g_callStatus.clear();
  g_remoteVBmp.reset(); g_localVBmp.reset(); g_remoteVer = g_localVer = 0;  // drop video frames
  g_callFull = false; g_gcMenuOpen = false; g_gcAddOpen = false; g_gcTiles.clear();  // stage state
  g_gcTileTick.clear(); g_gcStageTick = g_gcMenuTick = g_gcAddTick = 0; g_gcHot = -1;
  g_gcMenuClose = g_gcAddClose = g_gcPressTick = 0; g_gcPress = -1;
  g_callCardX = g_callCardY = -1;   // re-place (centered for incoming) next call
  if (toast && *toast) { g_status = toast; g_statusError = false; }
  if (was) ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Bring up the peer connection + local media (mic, and camera if a video call)
// immediately — so the camera activates and self-view flows while ringing. The
// SDP offer is created later (rtc::negotiate) once the call is answered. The
// engine handles mic capture + speaker playback via default devices.
void rtcOpen(HWND hwnd) {
  if (g_callVideo) ::SetTimer(hwnd, 3, 16, nullptr);   // ~60fps repaint for video
  std::string meLc = narrow(g_me), peerLc = g_callPeer;
  for (char& c : meLc) c = (char)tolower((unsigned char)c);
  for (char& c : peerLc) c = (char)tolower((unsigned char)c);
  g_callWeOffer = meLc < peerLc;                       // glare rule (matches web/mobile)
  if (!rtc::available()) { g_callStatus = L"Media engine unavailable"; return; }
  std::string peer = g_callPeer;
  rtc::start(g_callVideo, kIceServers,
    [peer](const std::string& type, const std::string& sdp) {
      g_sock.emit("webrtc_" + type,
        "{\"recipient\":\"" + peer + "\",\"type\":\"" + type + "\",\"sdp\":\"" + jsonEsc(sdp) + "\"}");
    },
    [peer](const std::string& cand, const std::string& mid, int mline) {
      g_sock.emit("webrtc_ice_candidate",
        "{\"recipient\":\"" + peer + "\",\"candidate\":\"" + jsonEsc(cand) +
        "\",\"sdpMid\":\"" + jsonEsc(mid) + "\",\"sdpMLineIndex\":" + std::to_string(mline) + "}");
    },
    [](const std::string& state) {
      ::PostMessageW(g_mainHwnd, WM_APP_CALL, 0, (LPARAM)new CallEvt{ "rtc_" + state });
    });
}

// Push Settings → Calls & Video into the native engine before a call publishes.
void applyCallPrefs() {
  using namespace set;
  lk::setAudioProcessing(prefBool("calls::Echo cancellation", true),
                         prefBool("calls::Noise suppression", true),
                         prefBool("calls::Auto gain control", true));
  // Resolution + bitrate from Low-data mode / HD video / Video quality.
  int h = 720, kbps = 0;
  std::wstring vq = widen(prefGet("calls::Video quality", "Auto"));
  if (prefBool("calls::Low-data mode", false)) { h = 360; kbps = 350; }
  else if (!prefBool("calls::HD video", true)) { h = 480; kbps = 700; }
  else if (vq == L"High") { h = 720; kbps = 2500; }
  else if (vq == L"Low")  { h = 360; kbps = 500; }
  else { h = 720; kbps = 0; }   // Auto
  lk::setVideoQuality(h, kbps);
  lk::setCameraDeviceIndex(widen(prefGet("calls::Default camera", "Front")) == L"Back" ? 1 : 0);
  g_mirrorSelf = prefBool("calls::Mirror front camera", true);
}

// ── Group calls (LiveKit SFU) ──
// Fetch the SFU config + a room token off the UI thread → WM_APP_CALLTOKEN.
void fetchGroupToken(HWND hwnd, const std::string& chatId) {
  std::thread([hwnd, chatId]() {
    auto cfg = g_api.calls_config();
    alline::CallToken* out;
    if (!cfg.ok || !cfg.sfu) { out = new alline::CallToken(); out->error = "SFU disabled"; }
    else out = new alline::CallToken(g_api.calls_token(chatId));
    ::PostMessageW(hwnd, WM_APP_CALLTOKEN, out->ok ? 1 : 0, (LPARAM)out);
  }).detach();
}
void startGroupCall(HWND hwnd, bool video) {
  if (g_callState != CallState::Idle || g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  const alline::Chat& c = g_chats[g_selChat];
  if (!c.isGroup) return;
  if (!g_sock.connected()) { g_status = L"Connecting\x2026 try again in a moment."; g_statusError = true; ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  g_callGroup = true; g_callChatId = c.id; g_callPeer.clear();
  g_callPeerName = widen(c.name); g_callPeerAvatar = c.avatar;
  g_callVideo = video; g_callMuted = false;
  g_callCamOff = video && set::prefBool("calls::Start calls with video off", false);
  applyCallPrefs();   // push AEC/NS/AGC + quality + camera into the engine
  g_callRoom.clear(); g_callToken.clear(); g_callUrl.clear();
  g_callState = CallState::Active; g_callStartTick = 0; g_callStatus = L"Starting group call\x2026";
  g_callFull = true;   // group calls open on the full Zoom-style stage
  g_gcStageTick = ::GetTickCount64(); g_gcTileTick[""] = g_gcStageTick;
  ::SetTimer(hwnd, 3, 16, nullptr);   // 60fps tick drives video + stage animations
  g_callCardX = g_callCardY = -1;
  // Ring every member of the group (they get sfu_call_incoming).
  g_sock.emit("sfu_call_invite", std::string("{\"chatId\":\"") + c.id + "\",\"kind\":\"" + (video ? "video" : "audio") + "\"}");
  startRing(false);
  fetchGroupToken(hwnd, c.id);   // mint a room token (Phase 2 uses it to connect LiveKit)
  layoutCall(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
void acceptGroupCall(HWND hwnd) {
  if (g_callState != CallState::Incoming || !g_callGroup) return;
  stopRing();
  g_callCamOff = g_callVideo && set::prefBool("calls::Start calls with video off", false);
  applyCallPrefs();
  g_callState = CallState::Active; g_callStartTick = 0; g_callStatus = L"Joining\x2026"; g_callCardX = g_callCardY = -1;
  g_callFull = true;   // joining a group call opens the full stage
  g_gcStageTick = ::GetTickCount64(); g_gcTileTick[""] = g_gcStageTick;
  ::SetTimer(hwnd, 3, 16, nullptr);   // 60fps tick drives video + stage animations
  fetchGroupToken(hwnd, g_callChatId);
  layoutCall(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}

void startOutgoingCall(HWND hwnd, bool video) {
  if (g_callState != CallState::Idle || g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  const alline::Chat& c = g_chats[g_selChat];
  if (c.isGroup) { startGroupCall(hwnd, video); return; }
  if (_stricmp(c.name.c_str(), narrow(g_me).c_str()) == 0) { g_status = L"You can't call yourself."; g_statusError = true; ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  if (!g_sock.connected()) { g_status = L"Connecting\x2026 try again in a moment."; g_statusError = true; ::InvalidateRect(hwnd, nullptr, FALSE); return; }
  fillCallPeer(c.name);
  g_callVideo = video; g_callMuted = false; g_callCamOff = false;
  g_callState = CallState::Outgoing; g_callStatus = L"Ringing\x2026";
  callEmit("start_call", std::string("\"kind\":\"") + (video ? "video" : "audio") + "\"");
  startRing(false);   // ringback tone while we wait for them to pick up
  rtcOpen(hwnd);   // camera/mic on now (self-view while ringing); offer waits for accept
  layoutCall(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}

void acceptIncoming(HWND hwnd) {
  if (g_callState != CallState::Incoming) return;
  if (g_callGroup) { acceptGroupCall(hwnd); return; }
  stopRing();
  callEmit("accept_call");
  g_callState = CallState::Active; g_callStartTick = 0; g_callStatus = L"Connecting\x2026";
  rtcOpen(hwnd);                     // bring up our media
  rtc::negotiate(g_callWeOffer);     // both peer connections now exist → negotiate
  layoutCall(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
void declineIncoming(HWND hwnd) {
  if (g_callState != CallState::Incoming) return;
  if (g_callGroup) { g_sock.emit("sfu_call_decline", std::string("{\"chatId\":\"") + g_callChatId + "\"}"); endCall(hwnd, nullptr); }
  else { callEmit("reject_call"); endCall(hwnd, L"Call declined."); }
}
void hangupCall(HWND hwnd) {
  if (g_callState == CallState::Idle) return;
  if (g_callGroup) endCall(hwnd, nullptr);          // group: just leave the room (Phase 2 disconnects LiveKit)
  else { callEmit("end_call"); endCall(hwnd, nullptr); }
}

// Process one marshalled realtime call event on the UI thread.
void onCallEvent(HWND hwnd, CallEvt* e) {
  const std::string& t = e->type;
  if (t == "sfu_incoming") {   // a group call is ringing
    if (g_callState == CallState::Idle) {
      g_callGroup = true; g_callChatId = e->chatId; g_callPeer.clear();
      g_callPeerName = e->groupName.empty() ? L"Group" : e->groupName; g_callPeerAvatar.clear();
      for (auto& c : g_chats) if (c.isGroup && c.id == e->chatId) { g_callPeerAvatar = c.avatar; break; }
      g_callVideo = e->video; g_callMuted = g_callCamOff = false;
      g_callState = CallState::Incoming; g_callStatus = e->video ? L"Incoming group video call" : L"Incoming group call";
      g_callCardX = g_callCardY = -1; startRingtone();
      layoutCall(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
    }
    return;
  }
  if (t == "sfu_declined") return;   // a member declined; nothing to do (others may still join)
  if (t == "incoming_call") {
    if (g_callState != CallState::Idle) {                    // busy → auto-decline the newcomer
      std::string save = g_callPeer; g_callPeer = e->peer; callEmit("reject_call"); g_callPeer = save;
    } else {
      fillCallPeer(e->peer); g_callVideo = e->video;
      g_callState = CallState::Incoming; g_callStatus = e->video ? L"Incoming video call" : L"Incoming voice call";
      g_callCardX = g_callCardY = -1;   // place centered (see layoutCall)
      startRingtone();                  // ring (chosen Ringtone) until accepted/declined
      layoutCall(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
    }
  } else if (t == "call_accepted") {
    if (g_callState == CallState::Outgoing && _stricmp(e->peer.c_str(), g_callPeer.c_str()) == 0) {
      stopRing();
      g_callState = CallState::Active; g_callStartTick = 0; g_callStatus = L"Connecting\x2026";
      rtc::negotiate(g_callWeOffer);   // media already open (since call start) → negotiate now
      layoutCall(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
    }
  } else if (t == "call_rejected")    { if (g_callState != CallState::Idle) endCall(hwnd, L"Call declined."); }
  else if   (t == "call_ended")       { if (g_callState != CallState::Idle) endCall(hwnd, nullptr); }
  else if   (t == "call_unavailable") { if (g_callState != CallState::Idle) endCall(hwnd, L"User unavailable."); }
  // ── WebRTC negotiation (only while we have a matching active call) ──
  else if (t == "webrtc_offer" || t == "webrtc_answer") {
    if (g_callState != CallState::Idle && _stricmp(e->peer.c_str(), g_callPeer.c_str()) == 0)
      rtc::onRemoteSdp(t == "webrtc_offer" ? "offer" : "answer", e->sdp);
  } else if (t == "webrtc_ice_candidate") {
    if (g_callState != CallState::Idle && _stricmp(e->peer.c_str(), g_callPeer.c_str()) == 0)
      rtc::onRemoteIce(e->cand, e->mid, e->mline);
  } else if (t == "rtc_connected") {
    // Media actually flowing now → start the call timer (not on accept).
    if (g_callState == CallState::Active) { g_callStartTick = ::GetTickCount64(); g_callStatus.clear(); ::InvalidateRect(hwnd, &g_callCardR, FALSE); }
  } else if (t == "rtc_failed") {
    if (g_callState != CallState::Idle) hangupCall(hwnd);   // media couldn't establish
  }
}

// Process one marshalled native LiveKit room/track event on the UI thread.
void onLkEvent(HWND hwnd, lk::Event* e) {
  if (!g_callGroup || g_callState == CallState::Idle) return;
  const std::string& k = e->kind;
  if (k == "connected") { if (g_callStartTick == 0) g_callStartTick = ::GetTickCount64(); g_callStatus.clear(); }
  else if (k == "failed") { endCall(hwnd, L"Call connection failed."); return; }
  else if (k == "disconnected") { endCall(hwnd, nullptr); return; }
  else if (k == "participant_added") {
    bool f = false; for (auto& p : g_gcParts) if (p.identity == e->identity) { f = true; break; }
    if (!f) { g_gcParts.push_back({ e->identity, false, false }); g_gcTileTick[e->identity] = ::GetTickCount64(); }
  } else if (k == "participant_removed") {
    for (size_t i = 0; i < g_gcParts.size(); ++i) if (g_gcParts[i].identity == e->identity) { g_gcParts.erase(g_gcParts.begin() + i); break; }
    g_gcTiles.erase(e->identity + "|camera"); g_gcTiles.erase(e->identity + "|screen");
  } else if (k == "track_added" && e->video) {
    for (auto& p : g_gcParts) if (p.identity == e->identity) { if (e->screen) p.screen = true; else p.video = true; break; }
    ::SetTimer(hwnd, 3, 16, nullptr);   // live video now flowing → ~60fps repaint
  } else if (k == "track_removed" && e->video) {
    for (auto& p : g_gcParts) if (p.identity == e->identity) { if (e->screen) p.screen = false; else p.video = false; break; }
    g_gcTiles.erase(e->identity + (e->screen ? "|screen" : "|camera"));
  }
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Privacy → "Prevent screen capture": exclude the window from screenshots and
// screen recording (black in captures). WDA_EXCLUDEFROMCAPTURE needs Win10 2004+;
// on older builds it fails and we fall back to WDA_MONITOR (blanks on capture).
void applyScreenCaptureGuard(HWND hwnd) {
  bool on = set::prefBool("privacy::Prevent screen capture", false);
  const DWORD WDA_NONE_ = 0x0, WDA_MONITOR_ = 0x1, WDA_EXCLUDEFROMCAPTURE_ = 0x11;
  if (!on) { ::SetWindowDisplayAffinity(hwnd, WDA_NONE_); return; }
  if (!::SetWindowDisplayAffinity(hwnd, WDA_EXCLUDEFROMCAPTURE_))
    ::SetWindowDisplayAffinity(hwnd, WDA_MONITOR_);
}
// This PC's name as a JSON string value (escaped), for the device:opened emit.
std::string thisDeviceLabelJson() {
  wchar_t name[256]; DWORD n = 255;
  std::wstring w = ::GetComputerNameW(name, &n) ? std::wstring(name, n) : L"Windows PC";
  std::string s = narrow(w), out;
  for (char ch : s) { if (ch == '"' || ch == '\\') out += '\\'; if ((unsigned char)ch >= 0x20) out += ch; }
  return out;
}

// ─── Remote screen-block overlay ──────────────────────────────────────────
// Another of my devices blocked this PC's screen. We gate the whole UI behind
// a fullscreen overlay + countdown until the timer runs out or the user unlocks
// with the account password (device:unblock, server-verified).
static void layoutBlockControls(HWND hwnd) {
  if (!g_blockEdit) return;
  RECT rc; ::GetClientRect(hwnd, &rc);
  int cx = (rc.right - rc.left) / 2, cy = (rc.bottom - rc.top) / 2;
  int w = S(280), h = S(40);
  ::MoveWindow(g_blockEdit, cx - w / 2, cy + S(60), w, h, TRUE);
  ::MoveWindow(g_blockBtn,  cx - S(70), cy + S(112), S(140), h, TRUE);
}

static void applyBlock(HWND hwnd, BlockInfo* bi) {
  if (!bi) return;
  g_blockUntil = bi->until; g_blockBy = bi->by; g_blockErr.clear();
  delete bi;
  if (!blockActive()) { g_blockUntil = 0; return; }
  if (!g_blockEdit) {
    HINSTANCE hi = ::GetModuleHandleW(nullptr);
    g_blockEdit = ::CreateWindowExW(0, L"EDIT", L"",
        WS_CHILD | WS_BORDER | ES_PASSWORD | ES_AUTOHSCROLL, 0, 0, 10, 10,
        hwnd, (HMENU)(INT_PTR)IDC_BLOCK_EDIT, hi, nullptr);
    g_blockBtn = ::CreateWindowExW(0, L"BUTTON", L"Unlock",
        WS_CHILD | BS_PUSHBUTTON, 0, 0, 10, 10,
        hwnd, (HMENU)(INT_PTR)IDC_BLOCK_BTN, hi, nullptr);
  }
  ::ShowWindow(g_blockEdit, SW_SHOW); ::ShowWindow(g_blockBtn, SW_SHOW);
  layoutBlockControls(hwnd);
  ::SetFocus(g_blockEdit);
  ::SetTimer(hwnd, BLOCK_TIMER, 1000, nullptr);
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

static void clearBlock(HWND hwnd) {
  g_blockUntil = 0; g_blockBy.clear(); g_blockErr.clear();
  ::KillTimer(hwnd, BLOCK_TIMER);
  if (g_blockEdit) { ::DestroyWindow(g_blockEdit); g_blockEdit = nullptr; }
  if (g_blockBtn)  { ::DestroyWindow(g_blockBtn);  g_blockBtn  = nullptr; }
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

static void attemptUnblock(HWND hwnd) {
  if (!g_blockEdit) return;
  wchar_t buf[256] = { 0 };
  ::GetWindowTextW(g_blockEdit, buf, 255);
  json j; j["password"] = narrow(std::wstring(buf));
  g_blockErr = L"Checking…"; ::InvalidateRect(hwnd, nullptr, FALSE);
  g_sock.emit("device:unblock", j.dump());
}

static void onUnblockResult(HWND hwnd, bool ok) {
  if (ok) clearBlock(hwnd);
  else { g_blockErr = L"Wrong password"; ::InvalidateRect(hwnd, nullptr, FALSE); }
}

static void paintBlock(HWND hwnd) {
  PAINTSTRUCT ps; HDC hdc = ::BeginPaint(hwnd, &ps);
  RECT rc; ::GetClientRect(hwnd, &rc);
  HBRUSH bg = ::CreateSolidBrush(RGB(11, 11, 15));
  ::FillRect(hdc, &rc, bg); ::DeleteObject(bg);
  ::SetBkMode(hdc, TRANSPARENT);
  int cy = (rc.bottom - rc.top) / 2;
  HFONT fTitle = ::CreateFontW(S(32), 0, 0, 0, FW_BOLD, 0, 0, 0, DEFAULT_CHARSET, 0, 0, 0, 0, L"Segoe UI");
  HFONT fBig   = ::CreateFontW(S(52), 0, 0, 0, FW_BOLD, 0, 0, 0, DEFAULT_CHARSET, 0, 0, 0, 0, L"Segoe UI");
  HFONT fSmall = ::CreateFontW(S(15), 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET, 0, 0, 0, 0, L"Segoe UI");
  auto drawCentered = [&](const std::wstring& s, HFONT f, COLORREF c, int y) {
    HFONT old = (HFONT)::SelectObject(hdc, f); ::SetTextColor(hdc, c);
    RECT r{ rc.left, y, rc.right, y + S(70) };
    ::DrawTextW(hdc, s.c_str(), -1, &r, DT_CENTER | DT_TOP | DT_SINGLELINE);
    ::SelectObject(hdc, old);
  };
  drawCentered(L"\U0001F512  Screen blocked", fTitle, RGB(255, 255, 255), cy - S(150));
  long long rem = g_blockUntil - nowEpochMs(); if (rem < 0) rem = 0;
  long long tot = rem / 1000; int h = (int)(tot / 3600), m = (int)((tot % 3600) / 60), s = (int)(tot % 60);
  wchar_t clk[32]; if (h > 0) swprintf(clk, 32, L"%d:%02d:%02d", h, m, s); else swprintf(clk, 32, L"%02d:%02d", m, s);
  drawCentered(clk, fBig, RGB(255, 255, 255), cy - S(95));
  drawCentered(L"Blocked by " + (g_blockBy.empty() ? L"another device" : g_blockBy), fSmall, RGB(170, 170, 180), cy - S(20));
  drawCentered(L"Enter your account password to unlock", fSmall, RGB(140, 140, 150), cy + S(20));
  if (!g_blockErr.empty()) drawCentered(g_blockErr, fSmall, RGB(255, 90, 90), cy + S(160));
  ::DeleteObject(fTitle); ::DeleteObject(fBig); ::DeleteObject(fSmall);
  ::EndPaint(hwnd, &ps);
}

// A REST call answered 401. That USUALLY means this session was revoked from
// another device (Sessions → Sign out) — but a few endpoints also answer 401
// for a wrong password (device approve/revoke), so confirm against /me before
// logging out. Posts WM_APP_SIGNEDOUT wp=1 only when the token is truly dead.
std::atomic<bool> g_authCheckBusy{ false };
void verifySessionAlive(HWND hwnd) {
  if (g_api.token().empty()) return;
  if (g_authCheckBusy.exchange(true)) return;
  std::thread([hwnd]() {
    auto me = g_api.me();
    if (me.status == 401) ::PostMessageW(hwnd, WM_APP_SIGNEDOUT, 1, 0);
    g_authCheckBusy.store(false);
  }).detach();
}

// Configure + start the live signaling socket (safe to call more than once).
void startSocket(HWND hwnd) {
  g_mainHwnd = hwnd;
  applyScreenCaptureGuard(hwnd);   // honor the screen-capture pref at launch
  g_notifyOnOpen = set::prefBool("privacy::Notify my devices when opened", true);
  g_devLabelJson = thisDeviceLabelJson();
  lk::setEventCb([](const lk::Event& e) { ::PostMessageW(g_mainHwnd, WM_APP_LKEVENT, 0, (LPARAM)new lk::Event(e)); });
  g_sock.configure("https://allinechat.com", g_api.token());
  // On the FIRST successful connect after launch, tell my other devices the app
  // was opened here (gated by the Privacy pref). on_state also fires on
  // reconnects, so a one-shot flag keeps blips from re-alerting.
  g_sock.on_state([](bool connected) {
    if (!connected) { g_fgLast.store(-1); return; }
    if (g_notifyOnOpen && !g_openBcastSent.exchange(true))
      // Include deviceId so the server can enrich the alert (location, main-
      // device flag) and, crucially, so another device can target THIS PC for
      // a remote screen-block. UUID chars are JSON-safe, no escaping needed.
      g_sock.emit("device:opened",
                  std::string("{\"platform\":\"Windows\",\"label\":\"") + g_devLabelJson +
                      "\",\"deviceId\":\"" + g_deviceId + "\"}");
    // Report current window state so Active Sessions shows this PC as
    // "Displaying" (foreground) rather than merely "Background".
    pushForeground(true);
  });
  g_sock.on_event([](const std::string& ev, const std::string& data) {
    static const char* calls[] = { "incoming_call", "call_accepted", "call_rejected", "call_ended", "call_unavailable" };
    for (const char* c : calls) if (ev == c) {
      ::PostMessageW(g_mainHwnd, WM_APP_CALL, 0,
                     (LPARAM)new CallEvt{ ev, jField(data, "sender"), jField(data, "kind") == "video" });
      return;
    }
    if (ev == "sfu_call_incoming") {   // group call ringing
      auto* e = new CallEvt{ "sfu_incoming", jField(data, "from"), jField(data, "kind") == "video" };
      e->group = true; e->chatId = jField(data, "chatId"); e->groupName = widen(jField(data, "groupName"));
      ::PostMessageW(g_mainHwnd, WM_APP_CALL, 0, (LPARAM)e); return;
    }
    if (ev == "sfu_call_declined") {
      auto* e = new CallEvt{ "sfu_declined", jField(data, "from"), false };
      e->group = true; e->chatId = jField(data, "chatId");
      ::PostMessageW(g_mainHwnd, WM_APP_CALL, 0, (LPARAM)e); return;
    }
    if (ev == "webrtc_offer" || ev == "webrtc_answer") {
      auto* e = new CallEvt{ ev, jField(data, "sender"), false }; e->sdp = jStr(data, "sdp");
      ::PostMessageW(g_mainHwnd, WM_APP_CALL, 0, (LPARAM)e); return;
    }
    if (ev == "webrtc_ice_candidate") {
      auto* e = new CallEvt{ ev, jField(data, "sender"), false };
      e->cand = jStr(data, "candidate"); e->mid = jStr(data, "sdpMid"); e->mline = jNum(data, "sdpMLineIndex");
      ::PostMessageW(g_mainHwnd, WM_APP_CALL, 0, (LPARAM)e); return;
    }
    if (ev == "messages_read") {   // the peer read my messages → update Read receipts
      ::PostMessageW(g_mainHwnd, WM_APP_READ, 0, (LPARAM)new ReadEvt{ jField(data, "reader"), jField(data, "readAt") });
      return;
    }
    if (ev == "new_message") {   // real-time push → refresh list + open thread, notify
      bool self = _stricmp(jField(data, "sender").c_str(), narrow(g_me).c_str()) == 0;
      ::PostMessageW(g_mainHwnd, WM_APP_NEWMSG, self ? 1 : 0, 0);
      return;
    }
    if (ev == "message_edited" || ev == "message_deleted") {   // reflect edits/deletes live
      ::PostMessageW(g_mainHwnd, WM_APP_NEWMSG, 1, 0);   // refresh only (never notifies)
      return;
    }
    if (ev == "group_left") {   // someone left a group → centered "X left the group" notice
      ::PostMessageW(g_mainHwnd, WM_APP_GRPLEFT, 0,
                     (LPARAM)new std::pair<std::string, std::string>(jField(data, "chatId"), jField(data, "user")));
      return;
    }
    if (ev == "device:activity") {   // another of my devices reported activity (app opened)
      std::string label = jField(data, "label"), platform = jField(data, "platform");
      std::wstring w = L"\U0001F513  Alline Chat was opened on ";
      w += (label.empty() ? (platform.empty() ? L"another device" : widen(platform))
                          : widen(label + (platform.empty() ? "" : " (" + platform + ")")));
      ::PostMessageW(g_mainHwnd, WM_APP_DEVACTIVITY, 0, (LPARAM)new std::wstring(w));
      return;
    }
    if (ev == "device:blocked") {   // remote screen-block from another of my devices
      try {
        auto j = json::parse(data);
        long long until = j.value("until", (long long)0);
        std::string by = j.value("byLabel", std::string("another device"));
        ::PostMessageW(g_mainHwnd, WM_APP_DEVBLOCK, 0, (LPARAM)new BlockInfo{ until, widen(by) });
      } catch (...) {}
      return;
    }
    if (ev == "device:unblocked") { ::PostMessageW(g_mainHwnd, WM_APP_DEVUNBLOCK, 0, 0); return; }
    if (ev == "device:unblock_result") {
      bool ok = false; try { ok = json::parse(data).value("ok", false); } catch (...) {}
      ::PostMessageW(g_mainHwnd, WM_APP_UNBLOCKRES, ok ? 1 : 0, 0);
      return;
    }
    if (ev == "session:signed_out") {   // this session was revoked from another device
      ::PostMessageW(g_mainHwnd, WM_APP_SIGNEDOUT, 1, 0);
      return;
    }
    if (ev == "plus:status") {   // server-verified Plus entitlement changed (any platform)
      try {
        auto j = json::parse(data);
        auto* s = new alline::PlusStatus();
        s->ok = true;
        s->plus = j.value("plus", false);
        s->state = j.value("state", std::string());
        s->provider = j.is_object() && j.contains("provider") && j["provider"].is_string() ? j["provider"].get<std::string>() : std::string();
        s->until = j.value("until", (long long)0);
        s->willRenew = j.value("willRenew", false);
        ::PostMessageW(g_mainHwnd, WM_APP_PLUSSTATUS, 1, (LPARAM)s);
      } catch (...) {}
      return;
    }
  });
  g_sock.start();
  // Seed the Plus entitlement mirror (also re-runs on reconnect — harmless).
  std::thread([] {
    alline::PlusStatus s = g_api.plus_status();
    if (s.ok && g_mainHwnd) ::PostMessageW(g_mainHwnd, WM_APP_PLUSSTATUS, 0, (LPARAM)new alline::PlusStatus(s));
  }).detach();
}

// ─── Right-click message menu (Reply / Copy / Forward / Edit / Delete) ───
void closeMsgMenu(HWND hwnd) {
  if (!g_menuOpen) return;
  g_menuOpen = false; g_menuMsg = -1; g_menuHover = -1;
  g_menuItems.clear(); g_menuItemR.clear();
  ::KillTimer(hwnd, 6); ::InvalidateRect(hwnd, nullptr, FALSE);
}

void openMsgMenu(HWND hwnd, int msgIdx, POINT pt) {
  if (msgIdx < 0 || msgIdx >= (int)g_msgs.size()) return;
  const alline::Message& m = g_msgs[msgIdx];
  if (m.isDeleted) return;
  bool mine = _wcsicmp(widen(m.sender).c_str(), g_me.c_str()) == 0;
  std::wstring dec = decryptedText(m.text);
  bool isText = parseMedia(dec).type == 0;
  bool hasText = isText && !trimw(dec).empty();
  g_menuItems.clear();
  g_menuItems.push_back({ L"Reply", 0, false });
  if (hasText) g_menuItems.push_back({ L"Copy", 1, false });
  if (hasText) g_menuItems.push_back({ L"Forward", 2, false });
  if (mine && hasText) g_menuItems.push_back({ L"Edit", 3, false });
  if (mine) g_menuItems.push_back({ L"Delete", 4, true });

  int iw = S(158), ih = S(38), pad = S(6);
  int h = (int)g_menuItems.size() * ih + pad * 2;
  RECT rc; ::GetClientRect(hwnd, &rc);
  int mx = pt.x, my = pt.y;
  if (mx + iw > rc.right - S(8)) mx = rc.right - S(8) - iw;
  if (mx < S(8)) mx = S(8);
  if (my + h > rc.bottom - S(8)) my -= h;         // flip up near the bottom
  if (my < g_capH + S(6)) my = g_capH + S(6);
  g_menuR = { mx, my, mx + iw, my + h };
  g_menuItemR.clear();
  for (int i = 0; i < (int)g_menuItems.size(); ++i)
    g_menuItemR.push_back({ mx + pad, my + pad + i * ih, mx + iw - pad, my + pad + (i + 1) * ih });
  g_menuOpen = true; g_menuMsg = msgIdx; g_menuHover = -1; g_menuTick = ::GetTickCount64();
  ::SetTimer(hwnd, 6, 15, nullptr);   // grow/fade-in animation
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

void doMsgAction(HWND hwnd, int action) {
  if (g_menuMsg < 0 || g_menuMsg >= (int)g_msgs.size()) { closeMsgMenu(hwnd); return; }
  alline::Message m = g_msgs[g_menuMsg];   // copy — the list may change
  closeMsgMenu(hwnd);
  std::wstring dec = decryptedText(m.text);
  switch (action) {
    case 1:  // Copy
      clipSet(hwnd, dec); g_status = L"Copied"; g_statusError = false; break;
    case 0:  // Reply
      g_replyActive = true; g_editActive = false;
      g_replyId = m.id; g_replySender = m.sender;
      g_replyText = dec.size() > 90 ? dec.substr(0, 90) : dec;
      g_composeActive = true; layoutCompose(hwnd); resetCaretBlink(hwnd);
      break;
    case 3:  // Edit
      g_editActive = true; g_replyActive = false; g_editId = m.id;
      g_replyText = dec.size() > 90 ? dec.substr(0, 90) : dec;   // preview line
      g_compose = dec; g_composeCaret = (int)g_compose.size(); g_composeSel = -1;
      g_composeActive = true; layoutCompose(hwnd); resetCaretBlink(hwnd);
      break;
    case 4:  // Delete (own only)
      g_sock.emit("delete_message", "{\"messageId\":\"" + m.id + "\"}");
      for (auto& mm : g_msgs) if (mm.id == m.id) { mm.isDeleted = true; mm.text.clear(); }
      g_laidDirty = true;
      break;
    case 2:  // Forward → pick a chat
      g_fwdPayload = narrow(dec); g_fwdOpen = true; g_fwdHover = -1;
      break;
  }
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Send the queued forward payload to chat `idx`, then close the picker.
void doForward(HWND hwnd, int idx) {
  if (idx >= 0 && idx < (int)g_chats.size() && !g_fwdPayload.empty()) {
    sendRaw(hwnd, idx, g_fwdPayload);
    g_status = L"Forwarded"; g_statusError = false;
  }
  g_fwdOpen = false; g_fwdPayload.clear(); g_fwdHover = -1;
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Animated (grow + fade) right-click action menu, drawn on top of everything.
void paintMsgMenu(Graphics& g, HWND hwnd) {
  if (!g_menuOpen || g_menuItems.empty()) return;
  float t = (float)(::GetTickCount64() - g_menuTick) / 120.0f; if (t > 1) t = 1;
  float ease = 1.0f - (1.0f - t) * (1.0f - t);   // ease-out
  BYTE a = (BYTE)(255 * ease);
  const RECT& r = g_menuR;
  REAL W = (REAL)(r.right - r.left), H = (REAL)(r.bottom - r.top), rad = (REAL)S(12);
  REAL cx = (REAL)r.left + W / 2, cy = (REAL)r.top;
  REAL sc = 0.90f + 0.10f * ease;
  GraphicsState st = g.Save();
  g.TranslateTransform(cx, cy); g.ScaleTransform(sc, sc); g.TranslateTransform(-cx, -cy);
  for (int i = 4; i >= 1; --i) { REAL grow = (REAL)S(i * 2); GraphicsPath sp;
    addRoundRect(sp, (REAL)r.left - grow, (REAL)r.top - grow + S(4), W + grow * 2, H + grow * 2, rad + grow);
    SolidBrush sb(Color((BYTE)((7 - i) * ease), 24, 20, 45)); g.FillPath(&sb, &sp); }
  GraphicsPath bp; addRoundRect(bp, (REAL)r.left, (REAL)r.top, W, H, rad);
  SolidBrush body(Color(a, kMenuBg.GetR(), kMenuBg.GetG(), kMenuBg.GetB())); g.FillPath(&body, &bp);
  Pen edge(g_dark ? Color((BYTE)(120 * ease), 0, 0, 0) : Color((BYTE)(28 * ease), 0, 0, 0), 1.0f); g.DrawPath(&edge, &bp);
  for (int i = 0; i < (int)g_menuItems.size(); ++i) {
    const RECT& ir = g_menuItemR[i]; const MenuItem& it = g_menuItems[i];
    if (i == g_menuHover) { GraphicsPath hp; addRoundRect(hp, (REAL)ir.left, (REAL)ir.top, (REAL)(ir.right - ir.left), (REAL)(ir.bottom - ir.top), (REAL)S(8));
      SolidBrush hb(it.danger ? Color((BYTE)(26 * ease), 235, 64, 74) : Color((BYTE)(26 * ease), 108, 78, 240)); g.FillPath(&hb, &hp); }
    Color tc = it.danger ? Color(a, 224, 52, 58) : Color(a, kText.GetR(), kText.GetG(), kText.GetB());
    drawStrAt(g, it.label.c_str(), -1, (REAL)(ir.left + S(14)), (REAL)(ir.top + (ir.bottom - ir.top) / 2 - S(9)), makeFont(11, FontStyleRegular), tc);
  }
  g.Restore(st);
}

// "Forward to…" chat picker.
void paintForwardPicker(Graphics& g, HWND hwnd, int cw, int ch) {
  if (!g_fwdOpen) return;
  SolidBrush scrim(Color(140, 10, 10, 20)); g.FillRectangle(&scrim, 0.0f, (REAL)g_capH, (REAL)cw, (REAL)(ch - g_capH));
  int W = S(310), H = std::min(S(440), ch - g_capH - S(48));
  int x0 = (cw - W) / 2, y0 = g_capH + (ch - g_capH - H) / 2;
  g_fwdPanelR = { x0, y0, x0 + W, y0 + H };
  GraphicsPath bp; addRoundRect(bp, (REAL)x0, (REAL)y0, (REAL)W, (REAL)H, (REAL)S(18));
  SolidBrush body(kMenuBg); g.FillPath(&body, &bp);
  drawStrAt(g, L"Forward to\x2026", -1, (REAL)(x0 + S(18)), (REAL)(y0 + S(16)), makeFont(14, FontStyleBold), kText);
  Region save; g.GetClip(&save);
  int listTop = y0 + S(46), listBot = y0 + H - S(8);
  g.SetClip(RectF((REAL)x0, (REAL)listTop, (REAL)W, (REAL)(listBot - listTop)));
  g_fwdRowR.clear(); g_fwdMap.clear();
  int rowH = S(56), y = listTop;
  const Font& nameF = makeFont(12, FontStyleBold);
  for (int i = 0; i < (int)g_chats.size() && y < listBot; ++i) {
    const alline::Chat& c = g_chats[i];
    RECT rr = { x0 + S(8), y, x0 + W - S(8), y + rowH };
    g_fwdRowR.push_back(rr); g_fwdMap.push_back(i);
    if ((int)g_fwdRowR.size() - 1 == g_fwdHover) { GraphicsPath hp; addRoundRect(hp, (REAL)rr.left, (REAL)rr.top, (REAL)(rr.right - rr.left), (REAL)rowH, (REAL)S(10)); SolidBrush hb(kHover); g.FillPath(&hb, &hp); }
    int av = S(40); RECT ar = { rr.left + S(8), y + (rowH - av) / 2, rr.left + S(8) + av, y + (rowH - av) / 2 + av };
    std::wstring title = widen(c.isGroup ? c.name : (c.displayName.empty() ? c.name : c.displayName));
    drawAvatar(g, ar, title, c.isGroup, c.isGroup ? getAvatar(hwnd, c.avatar) : getPeerAvatar(hwnd, c.name, c.avatar), widen(c.name));
    drawStrAt(g, title.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(y + rowH / 2 - S(9)), nameF, kText);
    y += rowH;
  }
  g.SetClip(&save);
}

// ── Notification / profile mute state (peer → tick until muted) ──
std::map<std::string, unsigned long long> g_muteUntil;
std::string lcstr(std::string s) { for (char& c : s) c = (char)tolower((unsigned char)c); return s; }
bool peerMuted(const std::string& peer) {
  auto it = g_muteUntil.find(lcstr(peer));
  return it != g_muteUntil.end() && ::GetTickCount64() < it->second;
}

// ── Countdown / time helpers (group events) ──
long long nowMillis() {
  FILETIME ft; ::GetSystemTimeAsFileTime(&ft);
  ULARGE_INTEGER u; u.LowPart = ft.dwLowDateTime; u.HighPart = ft.dwHighDateTime;
  return (long long)((u.QuadPart - 116444736000000000ULL) / 10000ULL);   // 100ns@1601 → ms@1970
}
// Push an ephemeral centered service notice into the open chat (session-only).
void pushLocalNotice(HWND hwnd, const std::wstring& text) {
  g_localNotices.push_back({ nowMillis(), text });
  g_laidDirty = true; ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
}
// "in 3d 4h" / "2h 5m" / "in 40s" / "3d 4h ago".
std::wstring countdownText(const std::string& atMillis) {
  long long at = 0; try { at = std::stoll(atMillis); } catch (...) { return L""; }
  long long diff = at - nowMillis(); bool past = diff < 0; if (past) diff = -diff;
  long long sec = diff / 1000, mins = sec / 60, hrs = mins / 60, days = hrs / 24;
  std::wstring s;
  if (days > 0)      s = std::to_wstring(days) + L"d " + std::to_wstring(hrs % 24) + L"h";
  else if (hrs > 0)  s = std::to_wstring(hrs)  + L"h " + std::to_wstring(mins % 60) + L"m";
  else if (mins > 0) s = std::to_wstring(mins) + L"m";
  else               s = std::to_wstring(sec)  + L"s";
  return past ? (s + L" ago") : (L"in " + s);
}
// Parse "YYYY-MM-DD" or "YYYY-MM-DD HH:MM" (local time) → epoch millis, 0 on failure.
long long parseWhenMillis(const std::wstring& w) {
  std::wstring s = trimw(w);
  int y = 0, mo = 0, da = 0, h = 0, mi = 0;
  int n = swscanf(s.c_str(), L"%d-%d-%d %d:%d", &y, &mo, &da, &h, &mi);
  if (n < 3) return 0;
  if (y < 1970 || mo < 1 || mo > 12 || da < 1 || da > 31 || h < 0 || h > 23 || mi < 0 || mi > 59) return 0;
  struct tm t {}; t.tm_year = y - 1900; t.tm_mon = mo - 1; t.tm_mday = da; t.tm_hour = h; t.tm_min = mi; t.tm_isdst = -1;
  time_t tt = mktime(&t);
  if (tt == (time_t)-1) return 0;
  return (long long)tt * 1000LL;
}
// The soonest event still in the future within the loaded g_gd (nullptr if none).
const alline::GroupEvent* nearestUpcomingEvent() {
  const alline::GroupEvent* best = nullptr; long long bestAt = 0, now = nowMillis();
  for (auto& e : g_gd.events) {
    long long at = 0; try { at = std::stoll(e.at); } catch (...) { continue; }
    if (at > now && (!best || at < bestAt)) { best = &e; bestAt = at; }
  }
  return best;
}
// Dramatic live clock — "D:HH:MM:SS" (days dropped when zero → "HH:MM:SS").
std::wstring formatCountdown(const std::string& atMillis) {
  long long at = 0; try { at = std::stoll(atMillis); } catch (...) { return L"00:00:00"; }
  long long diff = at - nowMillis(); if (diff < 0) diff = 0;
  long long ts = diff / 1000, d = ts / 86400, h = (ts % 86400) / 3600, m = (ts % 3600) / 60, s = ts % 60;
  wchar_t buf[48];
  if (d > 0) swprintf(buf, 48, L"%lld:%02lld:%02lld:%02lld", d, h, m, s);
  else       swprintf(buf, 48, L"%02lld:%02lld:%02lld", h, m, s);
  return buf;
}

// ═══════════════════════════════════════════════════════════════════════════
// Profile / info panel — opened by tapping the chat header. Slides over the
// left sidebar with the avatar, name, status, 4 action tiles, and a shared-media
// grid (mirrors the web's contact/group info panel).
// ═══════════════════════════════════════════════════════════════════════════
void buildSharedMedia(HWND hwnd) {
  g_sharedMedia.clear();
  std::vector<std::string> toFlag;
  for (auto& m : g_msgs) {
    if (m.isDeleted) continue;
    Media md = parseMedia(decryptedText(m.text));
    if (md.type == 1) {
      g_sharedMedia.push_back({ md.url, false });
      if (!md.url.empty() && !g_mediaFlagReq.count(md.url)) { g_mediaFlagReq.insert(md.url); toFlag.push_back(md.url); }
    } else if (md.type == 2) g_sharedMedia.push_back({ md.url, true });
  }
  std::reverse(g_sharedMedia.begin(), g_sharedMedia.end());   // newest first
  if (!toFlag.empty()) queryMediaFlags(hwnd, toFlag);   // 18+ flags for the grid
}
void loadGroupDetail(HWND hwnd, const std::string& id) {
  std::thread([hwnd, id]() {
    auto* d = new alline::GroupDetail(g_api.group_detail(id));
    ::PostMessageW(hwnd, WM_APP_GROUPINFO, d->ok ? 1 : 0, (LPARAM)d);
  }).detach();
}
void loadGroupStats(HWND hwnd, const std::string& id) {
  std::thread([hwnd, id]() {
    auto* s = new alline::GroupStats(g_api.group_stats(id));
    ::PostMessageW(hwnd, WM_APP_GROUPSTATS, s->ok ? 1 : 0, (LPARAM)s);
  }).detach();
}
void openProfile(HWND hwnd) {
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  g_profileOpen = true; g_pfScroll = 0; g_profileBlocked = false; g_pfHoverTile = -1;
  buildSharedMedia(hwnd);
  const alline::Chat& c = g_chats[g_selChat];
  if (c.isGroup) {   // fetch authoritative member/event detail + stats
    if (g_gdId != c.id) { g_gdLoaded = false; g_gd = alline::GroupDetail{}; }
    if (g_gstatsId != c.id) { g_gstatsLoaded = false; g_gstats = alline::GroupStats{}; }
    g_gdId = c.id; g_gstatsId = c.id; loadGroupDetail(hwnd, c.id); loadGroupStats(hwnd, c.id);
  }
  if (!c.isGroup) {   // fetch block state (1:1)
    std::string peer = c.name;
    std::thread([hwnd, peer]() {
      auto list = g_api.blocked_users();
      std::string lc = lcstr(peer); bool blocked = false;
      for (auto& u : list) if (lcstr(u) == lc) { blocked = true; break; }
      ::PostMessageW(hwnd, WM_APP_BLOCKED, blocked ? 1 : 0, (LPARAM)new std::string(peer));
    }).detach();
  }
  ::InvalidateRect(hwnd, nullptr, FALSE);
}
void closeProfile(HWND hwnd) { if (g_profileOpen) { g_profileOpen = false; ::InvalidateRect(hwnd, nullptr, FALSE); } }

void paintProfile(Graphics& g, HWND hwnd, int cw, int ch) {
  if (!g_profileOpen || g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  const alline::Chat& c = g_chats[g_selChat];
  bool group = c.isGroup;
  std::wstring name = widen(group ? c.name : (c.displayName.empty() ? c.name : c.displayName));
  // Right-docked panel (a second sidebar on the right edge, over the chat pane).
  int panelW = std::min(S(340), (int)(g_mainR.right - g_mainR.left) - S(40)); if (panelW < S(240)) panelW = S(240);
  int x0 = cw - panelW, colW = panelW;
  g_pfPanelR = { x0, g_capH, cw, ch };
  SolidBrush bg(kSideBg); g.FillRectangle(&bg, (REAL)x0, (REAL)g_capH, (REAL)colW, (REAL)(ch - g_capH));
  Pen rb(kBorder, 1.0f); g.DrawLine(&rb, (REAL)x0, (REAL)g_capH, (REAL)x0, (REAL)ch);   // left edge of the right panel
  // Fixed header: back button + title.
  int hh = S(50); int bs = S(34);
  Pen hbd(kBorder, 1.0f); g.DrawLine(&hbd, (REAL)x0, (REAL)(g_capH + hh), (REAL)(x0 + colW), (REAL)(g_capH + hh));
  g_pfCloseR = { x0 + S(12), g_capH + (hh - bs) / 2, x0 + S(12) + bs, g_capH + (hh - bs) / 2 + bs };
  { SolidBrush cbb(kField); g.FillEllipse(&cbb, (REAL)g_pfCloseR.left, (REAL)g_pfCloseR.top, (REAL)bs, (REAL)bs);
    RECT ib = { g_pfCloseR.left + S(10), g_pfCloseR.top + S(10), g_pfCloseR.right - S(10), g_pfCloseR.bottom - S(10) };
    drawIcon(g, bi::back, ib, kText); }
  drawStrAt(g, group ? L"Group info" : L"Contact info", -1, (REAL)(g_pfCloseR.right + S(12)), (REAL)(g_capH + hh / 2 - S(9)), makeFont(13, FontStyleBold), kText);
  // Scrollable content.
  Region clip; g.GetClip(&clip);
  g.SetClip(RectF((REAL)x0, (REAL)(g_capH + hh), (REAL)colW, (REAL)(ch - g_capH - hh)));
  int y = g_capH + hh + S(20) - g_pfScroll; REAL cxc = (REAL)(x0 + colW / 2);
  int av = S(92), ax = x0 + (colW - av) / 2;
  Bitmap* abmp = group ? getAvatar(hwnd, c.avatar) : getPeerAvatar(hwnd, c.name, c.avatar);
  drawAvatar(g, { ax, y, ax + av, y + av }, name, group, abmp, widen(c.name)); y += av + S(14);
  drawCentered(g, name.c_str(), cxc, (REAL)y, makeFont(17, FontStyleBold), kText); y += S(26);
  std::wstring status = group ? std::wstring(c.isChannel ? L"Channel" : L"Group")
                              : (g_selHasPresence ? (g_selOnline ? L"Active now" : L"last seen recently") : std::wstring());
  if (!status.empty()) drawCentered(g, status.c_str(), cxc, (REAL)y, makeFont(11, FontStyleRegular),
                                    (!group && g_selOnline) ? Color(255, 40, 170, 90) : kPlaceholder);
  y += S(26);
  // 4 action tiles.
  struct PTile { const char* icon; std::wstring label; bool danger; bool eo; };
  bool muted = peerMuted(c.name);
  PTile tiles[4];
  if (!group) {
    tiles[0] = { bi::telephone, L"Call", false, false };
    tiles[1] = { bi::video, L"Video", false, true };
    tiles[2] = { bi::bell, muted ? L"Unmute" : L"Mute", false, false };
    tiles[3] = { bi::block, g_profileBlocked ? L"Unblock" : L"Block", !g_profileBlocked, true };
  } else {
    tiles[0] = { bi::bell, muted ? L"Unmute" : L"Mute", false, false };
    tiles[1] = { bi::personadd, L"Add", false, false };
    tiles[2] = { bi::pencil, L"Rename", false, false };
    tiles[3] = { bi::leave, c.isChannel ? L"Unsub" : L"Leave", true, true };
  }
  int pad = S(14), tileGap = S(8), tcw = (colW - pad * 2 - tileGap * 3) / 4, sq = std::min(tcw, S(58)), ty = y;
  for (int i = 0; i < 4; ++i) {
    int tx = x0 + pad + i * (tcw + tileGap), sx = tx + (tcw - sq) / 2;
    g_pfTileR[i] = { tx, ty, tx + tcw, ty + sq + S(20) };
    Color tint = tiles[i].danger ? Color(255, 253, 236, 236) : kField;
    if (g_pfHoverTile == i) tint = tiles[i].danger ? Color(255, 250, 224, 224) : kHover;
    Color icoC = tiles[i].danger ? Color(255, 229, 72, 77) : kAccent;
    GraphicsPath sp; addRoundRect(sp, (REAL)sx, (REAL)ty, (REAL)sq, (REAL)sq, (REAL)S(15)); SolidBrush sb(tint); g.FillPath(&sb, &sp);
    RECT ib = { sx + sq / 2 - S(11), ty + sq / 2 - S(11), sx + sq / 2 + S(11), ty + sq / 2 + S(11) };
    drawIcon(g, tiles[i].icon, ib, icoC, tiles[i].eo);
    drawCentered(g, tiles[i].label.c_str(), (REAL)(tx + tcw / 2), (REAL)(ty + sq + S(3)), makeFont(9, FontStyleRegular), kText);
  }
  y += sq + S(20) + S(22);
  // ── 1:1: the security code (30 digits over every device on both accounts) ──
  g_pfSecR = {};
  if (!group) {
    RECT r = { x0 + pad, y, x0 + colW - pad, y + S(46) };
    g_pfSecR = r;
    GraphicsPath sp; addRoundRect(sp, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top), (REAL)S(14));
    SolidBrush sb(kField); g.FillPath(&sb, &sp);
    drawStrAt(g, L"Security code", -1, (REAL)(r.left + S(14)), (REAL)(r.top + S(14)), makeFont(11, FontStyleBold), kText);
    std::wstring st = securityLabel(c.name);
    const Font& vf = makeFont(10, FontStyleRegular);
    RectF bb; g.MeasureString(st.c_str(), -1, &vf, PointF(0, 0), &bb);
    drawStrAt(g, st.c_str(), -1, (REAL)(r.right - S(14)) - bb.Width, (REAL)(r.top + S(15)), vf,
              st == L"Verified" ? Color(255, 40, 170, 90) : (st.rfind(L"Changed", 0) == 0 ? Color(255, 229, 72, 77) : kAccent));
    y += S(46) + S(18);
  }
  // ── Group info: link · stats · settings · members · events ──
  g_pfMemberR.clear(); g_pfMemberRmR.clear(); g_pfMemberUser.clear();
  g_pfEventR.clear(); g_pfEventRmR.clear(); g_pfEventId.clear();
  g_pfAddEventR = {}; g_pfLinkCopyR = {}; g_pfSetAdminR = {}; g_pfSetApprovalR = {}; g_ebCamR = {};
  if (group) {
    bool detail = g_gdLoaded && g_gdId == c.id;
    bool amOwner = detail && lcstr(narrow(g_me)) == g_gd.creator;
    bool canEditG = detail && (amOwner || !g_gd.adminOnly);
    auto header = [&](const wchar_t* t) { drawStrAt(g, t, -1, (REAL)(x0 + pad), (REAL)y, makeFont(10, FontStyleBold), set::GroupLbl); y += S(24); };
    auto drawToggle = [&](int rx, int ry, bool on) -> RECT {
      int tw = S(42), th = S(24); RECT tr = { rx, ry, rx + tw, ry + th };
      GraphicsPath p; addRoundRect(p, (REAL)rx, (REAL)ry, (REAL)tw, (REAL)th, (REAL)(th / 2));
      SolidBrush b(on ? kAccent : kField); g.FillPath(&b, &p);
      if (!on) { Pen bd(kBorder, 1.0f); g.DrawPath(&bd, &p); }
      int kd = th - S(6), kx = on ? (rx + tw - kd - S(3)) : (rx + S(3));
      SolidBrush kb(Color(255, 255, 255, 255)); g.FillEllipse(&kb, (REAL)kx, (REAL)(ry + S(3)), (REAL)kd, (REAL)kd);
      return tr;
    };
    // ── Big dramatic countdown banner (background image + live D:HH:MM:SS) ──
    const alline::GroupEvent* bev = detail ? nearestUpcomingEvent() : nullptr;
    if (bev) {
      header(L"NEXT EVENT");
      int bh = S(100); RECT br = { x0 + pad, y, x0 + colW - pad, y + bh }; int bw = br.right - br.left;
      GraphicsPath bp; addRoundRect(bp, (REAL)br.left, (REAL)br.top, (REAL)bw, (REAL)bh, (REAL)S(20));
      Region bsave; g.GetClip(&bsave); Region bclip(&bp); g.SetClip(&bclip, CombineModeIntersect);
      Bitmap* img = g_gd.eventBanner.empty() ? nullptr : getAvatar(hwnd, g_gd.eventBanner);
      if (img && img->GetWidth() > 0) {
        int iw = img->GetWidth(), ih = img->GetHeight(); double ta = (double)bw / bh, ia = (double)iw / ih; int sx, sy, sw, sh;
        if (ia > ta) { sh = ih; sw = (int)(ih * ta); sx = (iw - sw) / 2; sy = 0; } else { sw = iw; sh = (int)(iw / ta); sx = 0; sy = (ih - sh) / 2; }
        g.DrawImage(img, Rect(br.left, br.top, bw, bh), sx, sy, sw, sh, UnitPixel);
        LinearGradientBrush ov(Point(br.left, br.top), Point(br.left, br.bottom), Color(64, 0, 0, 0), Color(150, 0, 0, 0)); g.FillRectangle(&ov, br.left, br.top, bw, bh);
      } else { LinearGradientBrush grad(Point(br.left, br.top), Point(br.right, br.bottom), Color(255, 14, 27, 61), Color(255, 42, 77, 168)); g.FillRectangle(&grad, br.left, br.top, bw, bh); }
      g.SetClip(&bsave);
      REAL bcx = (REAL)((br.left + br.right) / 2);
      drawCentered(g, (L"until " + widen(bev->title)).c_str(), bcx, (REAL)(br.top + S(24)), makeFont(11, FontStyleBold), Color(225, 255, 255, 255));
      drawCentered(g, formatCountdown(bev->at).c_str(), bcx, (REAL)(br.top + S(46)), makeFont(26, FontStyleBold), Color(255, 255, 255, 255));
      if (canEditG) { int cd = S(30); g_ebCamR = { br.right - S(12) - cd, br.top + S(12), br.right - S(12), br.top + S(12) + cd };
        SolidBrush cb(Color(105, 0, 0, 0)); g.FillEllipse(&cb, (REAL)g_ebCamR.left, (REAL)g_ebCamR.top, (REAL)cd, (REAL)cd);
        int ins = S(8); RECT xi = { g_ebCamR.left + ins, g_ebCamR.top + ins, g_ebCamR.right - ins, g_ebCamR.bottom - ins }; drawIcon(g, bi::pencil, xi, Color(255, 255, 255, 255)); }
      y += bh + S(16);
    }
    // Invite link — channels and public groups only.
    if (detail && !g_gd.inviteCode.empty() && (g_gd.isChannel || g_gd.visibility == "public")) {
      header(L"INVITE LINK");
      int fh = S(42); RECT copyR = { x0 + colW - pad - S(60), y, x0 + colW - pad, y + fh };
      RECT fieldR = { x0 + pad, y, copyR.left - S(6), y + fh };
      pillG(g, fieldR, kField, (REAL)S(10));
      std::wstring url = L"u.allinechat.com/join/" + widen(g_gd.inviteCode);
      Region cs; g.GetClip(&cs); g.SetClip(RectF((REAL)(fieldR.left + S(10)), (REAL)fieldR.top, (REAL)(fieldR.right - fieldR.left - S(16)), (REAL)fh), CombineModeIntersect);
      dwDrawUncached(g, url, (REAL)(fieldR.left + S(12)), (REAL)(fieldR.top + fh / 2 - S(9)), (int)(makeFont(11, FontStyleRegular).GetSize() + 0.5f), kText, 100000.0f, false);
      g.SetClip(&cs);
      pillG(g, copyR, kAccent, (REAL)S(10));
      { const Font& f = makeFont(11, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
        SolidBrush tb(Color(255, 255, 255, 255)); g.DrawString(L"Copy", -1, &f, RectF((REAL)copyR.left, (REAL)copyR.top, (REAL)(copyR.right - copyR.left), (REAL)fh), &sf, &tb); }
      g_pfLinkCopyR = copyR; y += fh + S(16);
    }
    // Stats.
    if (g_gstatsLoaded && g_gstatsId == c.id) {
      header(c.isChannel ? L"CHANNEL STATS" : L"GROUP STATS");
      struct { const wchar_t* lbl; long long v; } st[6] = {
        { L"Members", g_gstats.subscribers }, { L"Posts", g_gstats.posts }, { L"Photos", g_gstats.photos },
        { L"Videos", g_gstats.videos }, { L"Files", g_gstats.files }, { L"Links", g_gstats.links } };
      int cols = 3, gap = S(8), cellW = (colW - pad * 2 - gap * (cols - 1)) / cols, cellH = S(56);
      for (int i = 0; i < 6; ++i) {
        int cxi = x0 + pad + (i % cols) * (cellW + gap), cyi = y + (i / cols) * (cellH + gap);
        GraphicsPath cp; addRoundRect(cp, (REAL)cxi, (REAL)cyi, (REAL)cellW, (REAL)cellH, (REAL)S(12)); SolidBrush cb(kField); g.FillPath(&cb, &cp);
        drawCentered(g, std::to_wstring(st[i].v).c_str(), (REAL)(cxi + cellW / 2), (REAL)(cyi + S(9)), makeFont(15, FontStyleBold), kText);
        drawCentered(g, st[i].lbl, (REAL)(cxi + cellW / 2), (REAL)(cyi + S(32)), makeFont(9, FontStyleRegular), kPlaceholder);
      }
      y += cellH * 2 + gap + S(16);
    }
    // Settings — creator only.
    if (detail && amOwner) {
      header(L"SETTINGS");
      drawStrAt(g, c.isChannel ? L"Only owner can post" : L"Only owner can edit", -1, (REAL)(x0 + pad + S(2)), (REAL)(y + S(6)), makeFont(12, FontStyleRegular), kText);
      drawStrAt(g, g_gd.adminOnly ? L"Members can't change it" : L"All members can", -1, (REAL)(x0 + pad + S(2)), (REAL)(y + S(25)), makeFont(9, FontStyleRegular), kPlaceholder);
      g_pfSetAdminR = drawToggle(x0 + colW - pad - S(42), y + S(11), g_gd.adminOnly); y += S(46);
      drawStrAt(g, L"Require approval to join", -1, (REAL)(x0 + pad + S(2)), (REAL)(y + S(6)), makeFont(12, FontStyleRegular), kText);
      drawStrAt(g, L"You approve new members", -1, (REAL)(x0 + pad + S(2)), (REAL)(y + S(25)), makeFont(9, FontStyleRegular), kPlaceholder);
      g_pfSetApprovalR = drawToggle(x0 + colW - pad - S(42), y + S(11), g_gd.requireApproval); y += S(46) + S(10);
    }
    // Members.
    std::wstring mh = L"MEMBERS"; if (detail) mh += L" (" + std::to_wstring(g_gd.members.size()) + L")";
    header(mh.c_str());
    if (!detail) { drawStrAt(g, L"Loading\x2026", -1, (REAL)(x0 + pad), (REAL)y, makeFont(11, FontStyleRegular), kPlaceholder); y += S(30); }
    else for (auto& m : g_gd.members) {
      int rh = S(50); RECT row = { x0 + pad, y, x0 + colW - pad, y + rh };
      g_pfMemberR.push_back(row); g_pfMemberUser.push_back(m.username);
      int mav = S(36), may = y + (rh - mav) / 2; RECT ar = { x0 + pad, may, x0 + pad + mav, may + mav };
      std::wstring mn = widen(m.username);
      drawAvatar(g, ar, mn, false, nullptr, mn);
      drawStrAt(g, mn.c_str(), -1, (REAL)(ar.right + S(10)), (REAL)(y + rh / 2 - S(9)), makeFont(12, FontStyleBold), kText);
      std::wstring tag = m.isMe ? (m.isOwner ? L"You \x00B7 Owner" : L"You") : (m.isOwner ? L"Owner" : L"");
      if (!tag.empty()) { REAL tagX = (REAL)(ar.right + S(10)) + measureW(g, mn.c_str(), -1, makeFont(12, FontStyleBold)) + (REAL)S(8);
        drawStrAt(g, tag.c_str(), -1, tagX, (REAL)(y + rh / 2 - S(7)), makeFont(9, FontStyleBold), kAccent); }
      RECT rm{};
      if (amOwner && !m.isMe && !m.isOwner) { int d = S(26); rm = { row.right - d, y + (rh - d) / 2, row.right, y + (rh - d) / 2 + d };
        SolidBrush rb(kField); g.FillEllipse(&rb, (REAL)rm.left, (REAL)rm.top, (REAL)d, (REAL)d);
        RECT xi = { rm.left + S(8), rm.top + S(8), rm.right - S(8), rm.bottom - S(8) }; drawIcon(g, bi::x_lg, xi, Color(255, 229, 72, 77)); }
      g_pfMemberRmR.push_back(rm); y += rh;
    }
    y += S(14);
    // Events.
    header(L"EVENTS");
    if (detail) {
      for (auto& ev : g_gd.events) {
        int rh = S(46); RECT row = { x0 + pad, y, x0 + colW - pad, y + rh };
        g_pfEventR.push_back(row); g_pfEventId.push_back(ev.id);
        drawStrAt(g, widen(ev.title).c_str(), -1, (REAL)(x0 + pad + S(2)), (REAL)(y + S(6)), makeFont(12, FontStyleBold), kText);
        drawStrAt(g, countdownText(ev.at).c_str(), -1, (REAL)(x0 + pad + S(2)), (REAL)(y + S(26)), makeFont(10, FontStyleRegular), kAccent);
        RECT rm{};
        if (amOwner) { int d = S(26); rm = { row.right - d, y + (rh - d) / 2, row.right, y + (rh - d) / 2 + d };
          SolidBrush rb(kField); g.FillEllipse(&rb, (REAL)rm.left, (REAL)rm.top, (REAL)d, (REAL)d);
          RECT xi = { rm.left + S(8), rm.top + S(8), rm.right - S(8), rm.bottom - S(8) }; drawIcon(g, bi::x_lg, xi, kPlaceholder); }
        g_pfEventRmR.push_back(rm); y += rh + S(4);
      }
      if (g_gd.events.empty()) { drawStrAt(g, L"No events yet.", -1, (REAL)(x0 + pad), (REAL)y, makeFont(11, FontStyleRegular), kPlaceholder); y += S(28); }
      int rh = S(40); g_pfAddEventR = { x0 + pad, y, x0 + colW - pad, y + rh };
      GraphicsPath ap; addRoundRect(ap, (REAL)g_pfAddEventR.left, (REAL)y, (REAL)(colW - pad * 2), (REAL)rh, (REAL)S(12));
      Pen apd(kAccent, 1.2f); g.DrawPath(&apd, &ap);
      drawCentered(g, L"+  Add event", cxc, (REAL)(y + rh / 2 - S(8)), makeFont(11, FontStyleBold), kAccent);
      y += rh + S(10);
    }
    y += S(6);
  }
  // Shared media.
  drawStrAt(g, L"SHARED MEDIA", -1, (REAL)(x0 + pad), (REAL)y, makeFont(10, FontStyleBold), set::GroupLbl); y += S(24);
  g_pfMediaR.clear();
  if (g_sharedMedia.empty()) {
    drawCentered(g, L"No shared media yet.", cxc, (REAL)(y + S(6)), makeFont(11, FontStyleRegular), kPlaceholder); y += S(46);
  } else {
    int cols = 3, cellGap = S(4), cellW = (colW - pad * 2 - cellGap * (cols - 1)) / cols, cx = x0 + pad, ci = 0;
    for (auto& sm : g_sharedMedia) {
      RECT cell = { cx, y, cx + cellW, y + cellW }; g_pfMediaR.push_back(cell);
      GraphicsPath cp; addRoundRect(cp, (REAL)cell.left, (REAL)cell.top, (REAL)cellW, (REAL)cellW, (REAL)S(8));
      Region old; g.GetClip(&old); Region cr(&cp); g.SetClip(&cr, CombineModeIntersect);
      // 18+ block: cover flagged images (fail-safe until confirmed clean). Videos
      // aren't classified, so they're never covered here.
      bool cov = !sm.video && !show18Enabled() && !(g_mediaSensitive.count(sm.url) && g_mediaSensitive[sm.url] == 0);
      if (cov) {
        SolidBrush cb(Color(255, 44, 42, 60)); g.FillPath(&cb, &cp);
        const Font& f = makeFont(15, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
        SolidBrush tb(Color(255, 225, 225, 235));
        g.DrawString(L"\U0001F51E", -1, &f, RectF((REAL)cell.left, (REAL)cell.top, (REAL)cellW, (REAL)cellW), &sf, &tb);
      } else {
        Bitmap* mb = getMedia(hwnd, sm.url);
        if (mb && mb->GetWidth() > 0) { int iw = mb->GetWidth(), ih = mb->GetHeight(), side = std::min(iw, ih);
          g.DrawImage(mb, Rect(cell.left, cell.top, cellW, cellW), (iw - side) / 2, (ih - side) / 2, side, side, UnitPixel); }
        else { SolidBrush ph(kField); g.FillPath(&ph, &cp); }
      }
      g.SetClip(&old);
      if (sm.video) { REAL pcx = (REAL)(cell.left + cellW / 2), pcy = (REAL)(cell.top + cellW / 2), prr = (REAL)S(13);
        SolidBrush pb(Color(150, 0, 0, 0)); g.FillEllipse(&pb, pcx - prr, pcy - prr, prr * 2, prr * 2);
        PointF tri[3] = { PointF(pcx - S(4), pcy - S(6)), PointF(pcx - S(4), pcy + S(6)), PointF(pcx + S(7), pcy) };
        SolidBrush tb(Color(255, 255, 255, 255)); g.FillPolygon(&tb, tri, 3); }
      if (++ci >= cols) { ci = 0; cx = x0 + pad; y += cellW + cellGap; } else cx += cellW + cellGap;
    }
    if (ci != 0) y += cellW + cellGap;
  }
  y += S(20);
  g_pfMaxScroll = std::max(0, (y + g_pfScroll) - ch);
  if (g_pfScroll > g_pfMaxScroll) { g_pfScroll = g_pfMaxScroll; ::InvalidateRect(hwnd, &g_pfPanelR, FALSE); }
  g.SetClip(&clip);
}

// Small closable reminder pill: [bell] <title>  <D:HH:MM:SS>  [✕], live-ticking.
void paintEventBanner(Graphics& g, HWND hwnd) {
  if (g_eventBannerR.right <= g_eventBannerR.left) return;
  const alline::GroupEvent* ev = nearestUpcomingEvent();
  if (!ev) return;
  RECT r = g_eventBannerR; int bw = r.right - r.left, bh = r.bottom - r.top;
  GraphicsPath bp; addRoundRect(bp, (REAL)r.left, (REAL)r.top, (REAL)bw, (REAL)bh, (REAL)(bh / 2));
  SolidBrush fill(g_dark ? Color(255, 36, 32, 54) : Color(255, 240, 236, 253)); g.FillPath(&fill, &bp);
  Pen edge(Color(80, kAccent.GetR(), kAccent.GetG(), kAccent.GetB()), 1.0f); g.DrawPath(&edge, &bp);
  int id = S(18), iy = r.top + (bh - id) / 2; RECT ic = { r.left + S(13), iy, r.left + S(13) + id, iy + id };
  drawIcon(g, bi::bell, ic, kAccent);
  REAL tx = (REAL)(ic.right + S(10)), ty = (REAL)(r.top + bh / 2 - S(9));
  std::wstring title = widen(ev->title), cd = formatCountdown(ev->at);
  const Font& tf = makeFont(11, FontStyleBold);
  REAL titleW = measureW(g, title.c_str(), -1, tf);
  Region cs; g.GetClip(&cs); g.SetClip(RectF(tx, (REAL)r.top, (REAL)((REAL)g_eventBannerCloseR.left - tx - (REAL)S(8)), (REAL)bh), CombineModeIntersect);
  drawStrAt(g, title.c_str(), -1, tx, ty, tf, kText);
  drawStrAt(g, cd.c_str(), -1, tx + titleW + S(12), ty, tf, kAccent);
  g.SetClip(&cs);
  { RECT cr = g_eventBannerCloseR; int ins = S(6); RECT xi = { cr.left + ins, cr.top + ins, cr.right - ins, cr.bottom - ins };
    drawIcon(g, bi::x_lg, xi, kPlaceholder); }
}

// Age-verification modal (over everything). Collects a date of birth and gates
// Media Controlling → Show 18+ content on being 18 or older.
void paintAgeVerify(Graphics& g, HWND hwnd, int cw, int ch) {
  if (!g_ageVerifyOpen) return;
  { SolidBrush scrim(Color(170, 0, 0, 0)); g.FillRectangle(&scrim, 0, 0, cw, ch); }
  int pw = S(374), phh = S(286), px = (cw - pw) / 2, py = (ch - phh) / 2;
  g_agePanelR = { px, py, px + pw, py + phh };
  GraphicsPath pp; addRoundRect(pp, (REAL)px, (REAL)py, (REAL)pw, (REAL)phh, (REAL)S(18));
  SolidBrush pbr(kMenuBg); g.FillPath(&pbr, &pp);
  Pen pe(Color(46, 255, 255, 255), 1.0f); g.DrawPath(&pe, &pp);
  REAL cx = (REAL)(px + pw / 2);
  drawCentered(g, L"\U0001F51E  Age Verification", cx, (REAL)(py + S(22)), makeFont(16, FontStyleBold), kText);
  drawCentered(g, L"You must be 18 or older to show 18+ content.", cx, (REAL)(py + S(52)), makeFont(10, FontStyleRegular), set::Sub);
  drawCentered(g, L"Enter your date of birth.", cx, (REAL)(py + S(70)), makeFont(10, FontStyleRegular), set::Sub);
  // Date-of-birth field.
  int fw = pw - S(48), fx = px + S(24), fy = py + S(102), fh = S(46);
  g_ageFieldR = { fx, fy, fx + fw, fy + fh };
  GraphicsPath fp; addRoundRect(fp, (REAL)fx, (REAL)fy, (REAL)fw, (REAL)fh, (REAL)S(12));
  SolidBrush fbb(kField); g.FillPath(&fbb, &fp);
  Pen fpe(kAccent, 1.6f); g.DrawPath(&fpe, &fp);
  REAL tx = (REAL)(fx + S(16)), ty = (REAL)(fy + fh / 2 - S(10));
  if (g_ageInput.empty()) drawStrAt(g, L"YYYY-MM-DD", -1, tx, ty, makeFont(13, FontStyleRegular), kPlaceholder);
  else dwDrawUncached(g, g_ageInput, tx, ty, S(14), kText, (REAL)(fw - S(32)), false);
  if (g_caretOn) { float ccx = 0, ccy = 0; dwCaretPos(g_ageInput, g_ageCaret, S(14), 100000.0f, ccx, ccy);
    Pen cp(kText, 1.0f); g.DrawLine(&cp, tx + ccx, ty + 1, tx + ccx, ty + S(18)); }
  if (!g_ageError.empty())
    drawCentered(g, g_ageError.c_str(), cx, (REAL)(fy + fh + S(8)), makeFont(9, FontStyleRegular), Color(255, 229, 72, 77));
  // Buttons: Cancel + Verify.
  int bh = S(44), by = py + phh - S(22) - bh, gap = S(12), bw = (fw - gap) / 2;
  g_ageCancelR = { fx, by, fx + bw, by + bh };
  g_ageOkR = { fx + bw + gap, by, fx + fw, by + bh };
  pillG(g, g_ageCancelR, kField, (REAL)S(12));
  pillG(g, g_ageOkR, kAccent, (REAL)S(12));
  StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
  const Font& bf = makeFont(13, FontStyleBold);
  SolidBrush ct(kText); g.DrawString(L"Cancel", -1, &bf, RectF((REAL)g_ageCancelR.left, (REAL)by, (REAL)bw, (REAL)bh), &sf, &ct);
  SolidBrush cwB(Color(255, 255, 255, 255)); g.DrawString(L"Verify", -1, &bf, RectF((REAL)g_ageOkR.left, (REAL)by, (REAL)bw, (REAL)bh), &sf, &cwB);
}

void paintHome(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc);
  int cw = rc.right, ch = rc.bottom;
  PAINTSTRUCT ps; HDC hdc = ::BeginPaint(hwnd, &ps);
  HDC mem = ensureBackbuffer(hdc, cw, ch);
  RECT pr = ps.rcPaint;                    // only this region is invalid
  Graphics g(mem);
  g.SetSmoothingMode(SmoothingModeAntiAlias);
  g.SetInterpolationMode(InterpolationModeHighQualityBicubic);
  g.SetTextRenderingHint(TextRenderingHintClearTypeGridFit);
  // Restrict all drawing to the invalid region — a sidebar-only scroll never
  // touches the (expensive) message pane, and vice-versa.
  g.SetClip(Rect(pr.left, pr.top, pr.right - pr.left, pr.bottom - pr.top));

  // Full-screen group-call stage covers everything below the caption — skip the
  // whole Home UI so 60fps video repaints only cost the stage itself.
  if (g_callGroup && g_callFull && g_callState == CallState::Active) {
    paintGroupStage(g, hwnd, cw, ch);
    drawCaption(g, hwnd, cw, true);
    ::BitBlt(hdc, pr.left, pr.top, pr.right - pr.left, pr.bottom - pr.top, mem, pr.left, pr.top, SRCCOPY);
    ::EndPaint(hwnd, &ps);
    return;
  }

  { SolidBrush b(kBg); g.FillRectangle(&b, 0, 0, cw, ch); }
  // Nav rail + top bar share the chrome colour (kRailBg) — no divider line.
  { SolidBrush b(kRailBg); g.FillRectangle(&b, 0.0f, 0.0f, (REAL)g_railR.right, (REAL)ch); }
  // Conversation sidebar (kSideBg) with a rounded top-left corner; the chrome
  // shows through the corner (WhatsApp-style rounded panel).
  { REAL Rc = (REAL)S(12), Lx = (REAL)g_sideR.left, Ty = (REAL)g_capH, Rx = (REAL)g_sideR.right, By = (REAL)ch;
    SolidBrush cb(kRailBg); g.FillRectangle(&cb, Lx, Ty, Rc, Rc);   // chrome behind the corner
    GraphicsPath sp; sp.AddArc(Lx, Ty, Rc * 2, Rc * 2, 180, 90);
    sp.AddLine(Lx + Rc, Ty, Rx, Ty); sp.AddLine(Rx, Ty, Rx, By); sp.AddLine(Rx, By, Lx, By); sp.AddLine(Lx, By, Lx, Ty + Rc); sp.CloseFigure();
    SolidBrush b(kSideBg); g.FillPath(&b, &sp); }

  // ── Nav rail ──
  const char* railIcons[5] = { bi::chat, bi::people, bi::compass, bi::gear, bi::person };
  const wchar_t* railLabels[5] = { L"Chats", L"Contacts", L"Communities", L"Settings", L"You" };
  const Font& railF = makeFont(11, FontStyleBold);
  for (int i = 0; i < 5; ++i) {
    const RECT& r = g_railBtnR[i]; bool active = (i == (int)g_navView);
    if (active) { GraphicsPath bp; addRoundRect(bp, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top), (REAL)S(12));
      SolidBrush b(kAccent); g.FillPath(&b, &bp); }
    int isz = S(24), iy = r.top + (r.bottom - r.top - isz) / 2;
    int ix = g_railExpanded ? r.left + S(12) : r.left + (r.right - r.left - isz) / 2;
    RECT ib = { ix, iy, ix + isz, iy + isz };
    drawIcon(g, railIcons[i], ib, active ? Color(255, 255, 255, 255) : kIconIdle);
    if (g_railExpanded) {
      RectF lr((REAL)(ix + isz + S(12)), (REAL)r.top, (REAL)(r.right - ix - isz - S(16)), (REAL)(r.bottom - r.top));
      StringFormat lf; lf.SetLineAlignment(StringAlignmentCenter); lf.SetFormatFlags(StringFormatFlagsNoWrap);
      SolidBrush tb(active ? Color(255, 255, 255, 255) : Color(255, 90, 90, 105));
      g.DrawString(railLabels[i], -1, &railF, lr, &lf, &tb);
    }
  }

  // Contacts / Communities / You paint their own minimal page and are done.
  // Settings is special: it renders in the sidebar while the main chat pane
  // keeps rendering (like the web app), so it falls through the Chats path.
  if (g_navView != Nav::Chats && g_navView != Nav::Settings) {
    paintAltView(g, hwnd, cw, ch);
    paintAgeVerify(g, hwnd, cw, ch);   // global modal must show over any view
    drawCaption(g, hwnd, cw, true);
    ::BitBlt(hdc, pr.left, pr.top, pr.right - pr.left, pr.bottom - pr.top, mem, pr.left, pr.top, SRCCOPY);
    ::EndPaint(hwnd, &ps);
    return;
  }

  // ── Sidebar header + search ──
  if (g_navView == Nav::Settings) { paintSettings(g, hwnd, cw, ch); }
  else if (g_newChatOpen) { paintNewChat(g, hwnd, cw, ch); }
  else if (g_createOpen) { paintCreate(g, hwnd, cw, ch); }
  else if (g_addMemOpen) { paintAddMembers(g, hwnd, cw, ch); }
  else if (g_addEventOpen) { paintAddEvent(g, hwnd, cw, ch); }
  else {
  drawStrAt(g, L"Chats", -1, (REAL)(g_sideR.left + S(18)), (REAL)(g_capH + S(19)), makeFont(17, FontStyleBold), kText);
  drawCircleBtn(g, g_newChatR, bi::pencil);
  drawCircleBtn(g, g_newGroupR, bi::people, g_newMenuOpen);
  { REAL sx = (REAL)(g_sideR.left + S(14)), sy = (REAL)(g_sideHdrR.bottom + S(6)), sw = (REAL)(g_sideR.right - g_sideR.left - S(28)), sh = (REAL)S(38);
    GraphicsPath bp; addRoundRect(bp, sx, sy, sw, sh, sh / 2); SolidBrush b(kField); g.FillPath(&b, &bp);
    RECT si = { (int)sx + S(10), (int)sy + S(9), (int)sx + S(30), (int)sy + S(29) };
    drawIcon(g, bi::search, si, kPlaceholder);
    drawStrAt(g, L"Search", -1, sx + S(38), sy + sh / 2 - S(9), makeFont(11, FontStyleRegular), kPlaceholder); }

  // ── Conversation rows ── (no divider lines — the colour change reads the edges)
  if (g_chats.empty()) {
    if (g_loadingChats)
      drawCentered(g, L"Loading conversations...", (REAL)((g_sideR.left + g_sideR.right) / 2),
                   (REAL)(g_sideHdrR.bottom + S(80)), makeFont(11, FontStyleRegular), kPlaceholder);
    else
      drawEmptyState(g, g_sideHdrR.bottom + S(60), bi::chat, L"No conversations yet.");
  }
  const Font& nameF = makeFont(12, FontStyleBold), &subF = makeFont(10, FontStyleRegular);
  // Build the ellipsized row strings ONCE (per chats/width change) — measuring
  // every visible row every frame was the real scroll killer.
  REAL rowTw = (REAL)(g_sideR.right - S(14) - (g_sideR.left + S(14) + S(48) + S(12)));
  if (g_rowTextDirty || g_rowTextW != (g_sideR.right - g_sideR.left)) {
    g_rowText.assign(g_chats.size(), RowText{});
    for (size_t i = 0; i < g_chats.size(); ++i) {
      const alline::Chat& c = g_chats[i];
      std::wstring title = widen(c.isGroup ? c.name : (c.displayName.empty() ? c.name : c.displayName));
      std::wstring last = decryptedText(c.lastMessage);
      { Media pm = parseMedia(last);
        if (pm.type == 1) last = L"\U0001F4F7 Photo" + (pm.caption.empty() ? L"" : (L"  " + pm.caption));
        else if (pm.type == 2) last = L"\U0001F3AC Video" + (pm.caption.empty() ? L"" : (L"  " + pm.caption));
        else if (pm.type == 3) last = L"\U0001F4CE " + pm.name; }
      if (c.status == "pending") last = L"Message request";
      g_rowText[i].title = ellipsize(g, title, nameF, rowTw - S(40));
      g_rowText[i].last  = ellipsize(g, last, subF, rowTw);
      g_rowText[i].time  = widen(c.time);
    }
    g_rowTextW = g_sideR.right - g_sideR.left; g_rowTextDirty = false;
    g_rowBmp.clear();  // row bitmaps depend on the text — force a re-render
  }
  Region listClipSave; g.GetClip(&listClipSave);
  int listTop = g_sideHdrR.bottom + S(53);
  g.SetClip(RectF((REAL)g_sideR.left, (REAL)listTop, (REAL)(g_sideR.right - g_sideR.left), (REAL)(ch - listTop)));
  for (size_t i = 0; i < g_chats.size(); ++i) {
    const RECT& r = g_chatRowR[i]; const alline::Chat& c = g_chats[i];
    if (r.top >= ch) break; if (r.bottom <= listTop) continue;
    { RECT _ir; if (!::IntersectRect(&_ir, &pr, &r)) continue; }   // skip rows outside the invalid area
    if ((int)i == g_selChat) { SolidBrush hl(kHover); g.FillRectangle(&hl, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top)); }
    else if ((int)i == g_sideHotRow) {   // lighter tint than selected, so the two stay visually distinct
      SolidBrush hl(Color(90, kHover.GetR(), kHover.GetG(), kHover.GetB()));
      g.FillRectangle(&hl, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top));
    }
    Bitmap* rb = rowBitmap(hwnd, (int)i, r.right - r.left, r.bottom - r.top);
    if (rb) g.DrawImage(rb, (INT)r.left, (INT)r.top);
  }
  g.SetClip(&listClipSave);
  if (g_newMenuOpen) paintNewMenu(g);   // Group/Channel chooser floats over the list
  }  // end !g_newChatOpen

  // ── Chat pane ──
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) {
    drawCentered(g, L"Select a conversation to start", (REAL)((g_mainR.left + g_mainR.right) / 2),
                 (REAL)((g_mainR.top + g_mainR.bottom) / 2 - S(10)), makeFont(13, FontStyleRegular), kPlaceholder);
    paintProfile(g, hwnd, cw, ch);
    paintAgeVerify(g, hwnd, cw, ch);   // global modals must show even with no chat open
    drawCaption(g, hwnd, cw, true);
    ::BitBlt(hdc, pr.left, pr.top, pr.right - pr.left, pr.bottom - pr.top, mem, pr.left, pr.top, SRCCOPY);
    ::EndPaint(hwnd, &ps);
    return;
  }
  const alline::Chat& sel = g_chats[g_selChat];
  bool isGroup = sel.isGroup;
  std::wstring selTitle = widen(isGroup ? sel.name : (sel.displayName.empty() ? sel.name : sel.displayName));

  // Message-area backdrop — a single blit of the pre-baked faint doodle.
  ensureBgCache(g_msgViewR.right - g_msgViewR.left, g_msgViewR.bottom - g_msgViewR.top);
  if (g_bgCache) g.DrawImage(g_bgCache.get(), Rect(g_msgViewR.left, g_msgViewR.top, g_bgW, g_bgH));

  // Chat header (avatar, title, status, call/video).
  { SolidBrush b(kSideBg); g.FillRectangle(&b, (REAL)g_chatHdrR.left, 0.0f, (REAL)(cw - g_chatHdrR.left), (REAL)g_chatHdrR.bottom);
    Pen p(kBorder, 1.0f); g.DrawLine(&p, (REAL)g_chatHdrR.left, (REAL)g_chatHdrR.bottom, (REAL)cw, (REAL)g_chatHdrR.bottom); }
  { int av = S(40), hh = g_chatHdrR.bottom - g_chatHdrR.top;
    RECT ar = { g_chatHdrR.left + S(16), g_chatHdrR.top + (hh - av) / 2, g_chatHdrR.left + S(16) + av, g_chatHdrR.top + (hh - av) / 2 + av };
    drawAvatar(g, ar, selTitle, isGroup, isGroup ? getAvatar(hwnd, sel.avatar) : getPeerAvatar(hwnd, sel.name, sel.avatar), widen(sel.name));
    drawStrAt(g, selTitle.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(g_chatHdrR.top + S(13)), makeFont(13, FontStyleBold), kText);
    std::wstring status = isGroup ? L"Group" : (g_selHasPresence ? (g_selOnline ? L"Active now" : L"last seen recently") : L"");
    if (!status.empty())
      drawStrAt(g, status.c_str(), -1, (REAL)(ar.right + S(12)), (REAL)(g_chatHdrR.top + S(34)), makeFont(9, FontStyleRegular),
                g_selOnline && !isGroup ? Color(255, 40, 170, 90) : Color(255, 140, 140, 150));
    drawCircleBtn(g, g_callR, bi::telephone);
    drawCircleBtn(g, g_videoR, bi::video); }

  // Event countdown banner in its reserved strip below the header (blend the
  // strip's margins with the chat wallpaper base first).
  if (g_eventBannerR.right > g_eventBannerR.left) {
    SolidBrush wb(g_wallColor); g.FillRectangle(&wb, (REAL)g_mainR.left, (REAL)g_chatHdrR.bottom, (REAL)(cw - g_mainR.left), (REAL)(g_msgViewR.top - g_chatHdrR.bottom));
    paintEventBanner(g, hwnd);
  }

  // Message bubbles (bottom-anchored, scrollable). Layout is cached and only
  // recomputed when the messages or the available width change.
  // Chat Settings → "Message text size" scales the bubble font (16 = 11pt base);
  // Personalization → "Text size" is the shared fallback.
  double txtSize = set::prefNum("chat::Message text size", set::prefNum("personalization::Text size", 16));
  int msgPt = (int)(11.0 * txtSize / 16.0 + 0.5); if (msgPt < 8) msgPt = 8; if (msgPt > 20) msgPt = 20;
  bool showTs = set::prefBool("chat::Show message timestamps", false);   // per-message time label
  bool h24 = set::prefBool("chat::24-hour time", false);
  const Font& msgF = makeFont(msgPt, FontStyleRegular);
  REAL maxBubble = (REAL)(g_mainR.right - g_mainR.left) * 0.60f;
  REAL padB = (REAL)(g_compact ? S(8) : S(10)), gapB = (REAL)S(g_compact ? std::max(2, g_msgGap - 4) : g_msgGap);
  REAL minBubble = (REAL)S(76);   // short messages still get a comfortably wide bubble
  int msgSz = (int)(msgF.GetSize() + 0.5f);
  // Media Controlling → Preview size (30–55% of the message pane).
  double prevPct = set::prefNum("media::Preview size", 42); if (prevPct < 30) prevPct = 30; if (prevPct > 55) prevPct = 55;
  REAL imgMaxW = (REAL)(g_mainR.right - g_mainR.left) * (REAL)(prevPct / 100.0);
  if (g_laidDirty || g_laidW != (int)maxBubble) {
    clearBubbleFillCache();   // bubble sizes are about to change; drop stale-size entries
    g_laid.clear(); g_laidTotal = 0;
    // Only lay out the most-recent window (grows by 50 as the user scrolls up).
    size_t start = g_msgs.size() > (size_t)g_msgWindow ? g_msgs.size() - (size_t)g_msgWindow : 0;
    auto pushCenter = [&](int sp, const std::wstring& txt, REAL h) {
      Laid C{}; C.special = sp; C.text = txt; C.msgIdx = -1; C.w = 0; C.h = h;
      g_laidTotal += C.h + gapB; g_laid.push_back(std::move(C));
    };
    // Conversation start: the "Alline Chat / Encrypted" intro + "created the group".
    if (start == 0 && !g_msgs.empty()) {
      pushCenter(2, L"", (REAL)S(58));
      if (isGroup && g_gdLoaded && g_gdId == sel.id && !g_gd.creator.empty()) {
        std::wstring who = (lcstr(g_gd.creator) == lcstr(narrow(g_me))) ? std::wstring(L"You") : widen(g_gd.creator);
        pushCenter(1, who + L" created the group", (REAL)S(30));
      }
    }
    long long prevMs = 0; size_t ni = 0;
    for (size_t mi = start; mi < g_msgs.size(); ++mi) {
      const alline::Message& m = g_msgs[mi];
      // Date / time separators + interleaved service notices.
      long long ms = parseIsoMs(m.timestamp);
      if (ms > 0) {
        if (prevMs == 0 || !sameDayMs(prevMs, ms)) pushCenter(3, dayLabel(ms) + L"  \x00B7  " + clockLabel(ms, h24), (REAL)S(26));
        else if (ms - prevMs >= 300000) pushCenter(3, clockLabel(ms, h24), (REAL)S(24));
        while (ni < g_localNotices.size() && g_localNotices[ni].ts <= ms) { pushCenter(1, g_localNotices[ni].text, (REAL)S(30)); ni++; }
        prevMs = ms;
      }
      Laid L{};
      L.msgIdx = (int)mi;
      L.mine = _wcsicmp(widen(m.sender).c_str(), g_me.c_str()) == 0;
      L.deleted = m.isDeleted; L.edited = m.isEdited;
      if (showTs) L.timeStr = set::fmtMsgTime(m.timestamp, h24);
      // Reply quote — resolve the original message locally by id (keeps the quote E2E).
      if (!m.isDeleted && (!m.replyToId.empty() || !m.replyToSender.empty())) {
        L.replySender = widen(m.replyToSender);
        for (auto& o : g_msgs) if (!m.replyToId.empty() && o.id == m.replyToId) { L.replyText = decryptedText(o.text); break; }
        if (L.replyText.empty() && !m.replyToText.empty()) L.replyText = decryptedText(m.replyToText);
        L.replyH = (REAL)S(30);
      }
      if (m.isDeleted) {   // tombstone
        L.mtype = 0; L.text = L"This message was deleted";
        float mw = 0, mh = 0; dwMeasure(L.text, msgSz, g_boldText, maxBubble - padB * 2, true, mw, mh);
        L.w = mw + padB * 2; if (L.w < minBubble) L.w = minBubble; L.h = mh + padB * 2;
        L.h += L.replyH; g_laidTotal += L.h + gapB; g_laid.push_back(std::move(L)); continue;
      }
      std::wstring dec = decryptedText(m.text);
      if (isCallSystemText(dec)) { pushCenter(1, dec, (REAL)S(30)); continue; }   // call event → centered pill
      Media md = parseMedia(dec);
      L.mtype = md.type; L.murl = md.url; L.mcaption = md.caption;
      if (md.type != 0) { L.replyH = 0; L.replySender.clear(); L.replyText.clear(); }  // quote only on text
      if (md.type == 0) {
        L.text = dec.empty() ? L" " : dec;
        if (m.isEdited) L.text += L"  (edited)";
        // Personalization → Larger emoji: enlarge emoji-only messages.
        int ec = g_largerEmoji && !m.isEdited ? emojiOnlyCount(L.text) : 0;
        if (ec > 0 && ec <= 8) L.textSz = (int)(msgSz * (ec == 1 ? 2.6f : ec <= 3 ? 2.0f : 1.5f));
        int useSz = L.textSz ? L.textSz : msgSz;
        float mw = 0, mh = 0; dwMeasure(L.text, useSz, g_boldText, maxBubble - padB * 2, true, mw, mh);
        L.w = mw + padB * 2; if (L.w < minBubble) L.w = minBubble; L.h = mh + padB * 2;
        if (L.replyH > 0) {   // widen the bubble so the reply quote reads well
          int qsz = ::MulDiv(8, g_dpi, 96);
          std::wstring rprev = L.replyText.size() > 40 ? (L.replyText.substr(0, 40) + L"\x2026") : L.replyText;
          float sw = 0, sh = 0, pw = 0, ph = 0;
          dwMeasure(L.replySender, qsz, true, 100000.0f, false, sw, sh);
          dwMeasure(rprev, qsz, false, 100000.0f, false, pw, ph);
          REAL quoteW = padB * 2 + (REAL)S(7) + (REAL)std::max(sw, pw) + (REAL)S(8);
          if (quoteW > L.w) L.w = quoteW;
          if (L.w > maxBubble) L.w = maxBubble;
        }
      } else if (md.type == 1) {   // image
        Bitmap* img = getMedia(hwnd, md.url);
        if (img && img->GetWidth() > 0) { REAL rw = (REAL)img->GetWidth(), rh = (REAL)img->GetHeight();
          L.imgW = std::min(imgMaxW, rw); L.imgH = L.imgW * rh / rw; }
        else { L.imgW = imgMaxW; L.imgH = imgMaxW * 0.62f; }
        if (!L.mcaption.empty()) { float cw2 = 0, ch2 = 0; dwMeasure(L.mcaption, msgSz, false, L.imgW, true, cw2, ch2); L.capH = ch2; }
        L.w = L.imgW + S(6); L.h = L.imgH + S(6) + (L.capH > 0 ? L.capH + S(8) : 0);
      } else if (md.type == 4) {   // voice player
        L.mdur = md.size; L.mname = fmtDur(md.size);
        L.w = (REAL)S(210); L.h = (REAL)S(48);
      } else {                     // video / file chip
        L.mname = (md.type == 3) ? md.name : L"Video";
        L.w = std::min(imgMaxW + S(60), (REAL)S(300));
        if (!L.mcaption.empty()) { float cw2 = 0, ch2 = 0; dwMeasure(L.mcaption, msgSz, false, L.w - padB * 2, true, cw2, ch2); L.capH = ch2; }
        L.h = (REAL)S(58) + (L.capH > 0 ? L.capH + S(6) : 0);
      }
      L.h += L.replyH;   // room for the reply quote above the content
      if (!L.timeStr.empty()) L.h += (REAL)S(13);   // reserved strip for the time
      g_laidTotal += L.h + gapB; g_laid.push_back(std::move(L));
    }
    // Any service notices newer than the last message (just muted, someone left…).
    while (ni < g_localNotices.size()) { pushCenter(1, g_localNotices[ni].text, (REAL)S(30)); ni++; }
    // Reserve a line under the newest OWN bubble for its Delivered/Queued/Read label.
    g_statusLaidIdx = -1;
    for (int k = (int)g_laid.size() - 1; k >= 0; --k) if (g_laid[k].special == 0 && g_laid[k].mine) { g_statusLaidIdx = k; break; }
    g_laidStatus = g_statusLaidIdx >= 0;
    if (g_laidStatus) g_laidTotal += S(18);
    g_laidW = (int)maxBubble; g_laidDirty = false;
    // New-message rise-in: only once the chat's already been loaded once (not
    // the initial bulk-history layout, where g_lastKnownMsgCount is reset to 0
    // by selectChat) and only the newest message gets the treatment.
    if (g_lastKnownMsgCount > 0 && g_msgs.size() > g_lastKnownMsgCount) {
      g_newMsgAnimIdx = (int)g_msgs.size() - 1;
      g_newMsgAnimStart = ::GetTickCount64();
      ::SetTimer(hwnd, 10, 16, nullptr);
    }
    g_lastKnownMsgCount = g_msgs.size();
    // Ask the server which received images are 18+ (for the "Show 18+ content"
    // cover). One batched, deduped query per new set of image URLs.
    std::vector<std::string> toFlag;
    for (auto& L : g_laid)
      if (L.mtype == 1 && !L.mine && !L.murl.empty() && !g_mediaFlagReq.count(L.murl)) {
        g_mediaFlagReq.insert(L.murl); toFlag.push_back(L.murl);
      }
    if (!toFlag.empty()) queryMediaFlags(hwnd, toFlag);
  }
  std::vector<Laid>& laid = g_laid; REAL total = g_laidTotal;
  g_msgContentH = (int)total;
  REAL viewTop = (REAL)(g_msgViewR.top + S(10)), viewBot = (REAL)(g_msgViewR.bottom - S(6));
  REAL viewH = viewBot - viewTop;
  g_msgMaxScroll = (int)std::max(0.0f, total - viewH);
  if (g_msgScroll > g_msgMaxScroll) g_msgScroll = g_msgMaxScroll;
  if (g_msgScroll < 0) g_msgScroll = 0;
  // g_msgScroll counts px scrolled UP from the newest; 0 pins to the bottom.
  REAL startY = viewBot - total + (REAL)g_msgScroll;
  Region clip; g.GetClip(&clip);
  g.SetClip(RectF((REAL)g_msgViewR.left, (REAL)g_msgViewR.top, (REAL)(g_msgViewR.right - g_msgViewR.left), (REAL)(g_msgViewR.bottom - g_msgViewR.top)));
  REAL y = startY;
  g_mediaHit.clear(); g_voiceHit.clear(); g_msgHitRects.clear();
  for (size_t li = 0; li < laid.size(); ++li) {
    auto& L = laid[li];
    if (L.special != 0) {   // centered service rows: encrypted intro / system pill / date-time separator
      if (y + L.h >= viewTop - S(40) && y <= viewBot + S(40)) {
        REAL ccx = (REAL)((g_mainR.left + g_mainR.right) / 2);
        if (L.special == 2) {   // "Alline Chat" / "🔒 End-to-end encrypted" grey pill
          std::wstring l1 = L"Alline Chat", l2 = L"End-to-end encrypted";
          const Font& f1 = makeFont(10, FontStyleRegular), &f2 = makeFont(9, FontStyleRegular);
          REAL w1 = measureW(g, l1.c_str(), -1, f1), w2 = measureW(g, l2.c_str(), -1, f2), lk = (REAL)S(12);
          REAL pw = std::max(w1, w2 + lk + S(5)) + S(28), ph = (REAL)S(46), px = ccx - pw / 2, py = y + (L.h - ph) / 2;
          GraphicsPath pp; addRoundRect(pp, px, py, pw, ph, (REAL)S(12));
          SolidBrush pb(g_dark ? Color(255, 44, 44, 52) : Color(255, 229, 229, 234)); g.FillPath(&pb, &pp);
          Color tc = g_dark ? Color(255, 168, 168, 178) : Color(180, 60, 60, 67);
          drawCentered(g, l1.c_str(), ccx, py + S(7), f1, tc);
          REAL r2 = w2 + lk + S(5), r2x = ccx - r2 / 2;
          RECT lr = { (int)r2x, (int)(py + S(25)), (int)(r2x + lk), (int)(py + S(25) + lk) }; drawIcon(g, bi::lock, lr, tc);
          drawStrAt(g, l2.c_str(), -1, r2x + lk + S(5), py + S(24), f2, tc);
        } else if (L.special == 3) {   // date / time separator (no pill)
          drawCentered(g, L.text.c_str(), ccx, y + L.h / 2 - S(8), makeFont(9, FontStyleBold), g_dark ? Color(210, 150, 150, 162) : Color(170, 90, 90, 100));
        } else {   // system pill (mute, created group, member changes, call events)
          const Font& sf = makeFont(9, FontStyleRegular);
          REAL tw = measureW(g, L.text.c_str(), -1, sf), pw = tw + S(24), ph = (REAL)S(24), px = ccx - pw / 2, py = y + (L.h - ph) / 2;
          GraphicsPath pp; addRoundRect(pp, px, py, pw, ph, (REAL)(ph / 2));
          SolidBrush pb(g_dark ? Color(255, 40, 40, 48) : Color(255, 232, 232, 238)); g.FillPath(&pb, &pp);
          drawCentered(g, L.text.c_str(), ccx, py + S(4), sf, g_dark ? Color(235, 175, 175, 185) : Color(210, 90, 90, 100));
        }
      }
      y += L.h + gapB; continue;
    }
    if (y + L.h >= viewTop - S(40) && y <= viewBot + S(40)) {
      REAL x = L.mine ? (REAL)(g_mainR.right - S(18)) - L.w : (REAL)(g_mainR.left + S(18));
      Color txtCol = L.mine ? Color(255, 255, 255, 255) : kText;
      if (L.msgIdx >= 0) g_msgHitRects.push_back({ { (int)x, (int)y, (int)(x + L.w), (int)(y + L.h) }, L.msgIdx });
      // Rise-in for a just-arrived message (hit-rects above stay at the final
      // position — only the drawing itself is offset — so there's a brief,
      // harmless mismatch between click target and visual position during
      // the ~180ms animation).
      GraphicsState gsMsg = g.Save();
      if (L.msgIdx >= 0 && L.msgIdx == g_newMsgAnimIdx) {
        float riseP = easeOutCubic(g_newMsgAnimStart, 180);
        if (riseP < 1.0f) g.TranslateTransform(0.0f, (1.0f - riseP) * (REAL)S(10));
      }
      if (L.mtype == 0) {
        Color bubble = L.deleted ? (L.mine ? Color(255, 150, 138, 220) : Color(255, 232, 232, 238))
                                 : (L.mine ? kAccent : kBubbleTheirs);
        drawBubble(g, x, y, L.w, L.h, L.mine, bubble, L.msgIdx);
        REAL ty = y + padB;
        if (L.replyH > 0) {   // reply quote at the top of the bubble
          REAL qx = x + padB, qy = y + S(5), qw = L.w - padB * 2;
          Color bar = L.mine ? Color(255, 255, 255, 255) : kAccent;
          SolidBrush barb(bar); g.FillRectangle(&barb, qx, qy, (REAL)S(2), (REAL)S(24));
          drawStrAt(g, L.replySender.c_str(), -1, qx + S(7), qy, makeFont(8, FontStyleBold), L.mine ? Color(230, 255, 255, 255) : kAccent);
          std::wstring rt = L.replyText; if (rt.size() > 40) rt = rt.substr(0, 40) + L"\x2026";
          drawStrAt(g, rt.c_str(), -1, qx + S(7), qy + S(12), makeFont(8, FontStyleRegular), L.mine ? Color(200, 255, 255, 255) : Color(255, 130, 130, 145));
          ty = y + L.replyH + S(3);
        }
        Color tc = L.deleted ? (L.mine ? Color(210, 255, 255, 255) : Color(255, 150, 150, 162)) : txtCol;
        dwDraw(g, L.text, x + padB, ty, L.textSz ? L.textSz : msgSz, g_boldText, tc, L.w - padB * 2, true);
      } else if (L.mtype == 1) {   // image
        drawBubble(g, x, y, L.w, L.h, L.mine, L.mine ? kAccent : kBubbleTheirs, L.msgIdx);
        RECT ir = { (int)(x + S(3)), (int)(y + S(3)), (int)(x + S(3) + L.imgW), (int)(y + S(3) + L.imgH) };
        GraphicsPath icp; addRoundRect(icp, (REAL)ir.left, (REAL)ir.top, L.imgW, L.imgH, (REAL)S(11));
        Region rg(&icp); Region old; g.GetClip(&old); g.SetClip(&rg);
        // Media Controlling → Show 18+ content: block received media the server
        // classified 18+ (nudity/porn or gore/violence) ENTIRELY — no tap-to-view.
        // Fail-safe: an image whose flag hasn't come back yet (not in
        // g_mediaSensitive, or ==1) is covered; only a confirmed-clean image (==0)
        // shows through. The only way to view is to enable Show 18+ content.
        bool clean = g_mediaSensitive.count(L.murl) && g_mediaSensitive[L.murl] == 0;
        bool covered = !L.mine && !show18Enabled() && !clean;
        if (covered) {
          SolidBrush cb(Color(255, 44, 42, 60)); g.FillRectangle(&cb, (REAL)ir.left, (REAL)ir.top, L.imgW, L.imgH);
          const Font& f = makeFont(10, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
          SolidBrush tb(Color(255, 225, 225, 235));
          g.DrawString(L"\U0001F51E  Sensitive content\nHidden", -1, &f, RectF((REAL)ir.left, (REAL)ir.top, L.imgW, L.imgH), &sf, &tb);
        } else {
          Bitmap* img = getMedia(hwnd, L.murl);
          if (img) g.DrawImage(img, Rect(ir.left, ir.top, (int)L.imgW, (int)L.imgH));
          else {
            SolidBrush ph(Color(255, 226, 226, 233)); g.FillRectangle(&ph, (REAL)ir.left, (REAL)ir.top, L.imgW, L.imgH);
            // Auto-download off + not yet loaded → prompt to tap.
            bool gated = !g_mediaForced.count(L.murl) && !g_mediaPending.count(L.murl) && !set::prefBool("chat::Auto-download media", true);
            if (gated) {
              const Font& f = makeFont(11, FontStyleBold); StringFormat sf; sf.SetAlignment(StringAlignmentCenter); sf.SetLineAlignment(StringAlignmentCenter);
              SolidBrush tb(Color(255, 120, 120, 132));
              g.DrawString(L"\U0001F4F7  Tap to load", -1, &f, RectF((REAL)ir.left, (REAL)ir.top, L.imgW, L.imgH), &sf, &tb);
            }
          }
        }
        g.SetClip(&old);
        if (L.capH > 0) dwDrawUncached(g, L.mcaption, x + S(6), y + S(3) + L.imgH + S(6), msgSz, txtCol, L.imgW - S(2), true);
        g_mediaHit.push_back({ ir, L.murl, 1, covered });
      } else if (L.mtype == 4) {   // built-in voice player: play/pause + track + time
        drawBubble(g, x, y, L.w, L.h, L.mine, L.mine ? kAccent : kBubbleTheirs, L.msgIdx);
        bool active = (g_vpUrl == L.murl);
        bool playing = active && g_vpPlaying;
        Color btnBg = L.mine ? Color(255, 255, 255, 255) : kAccent;
        Color icoCol = L.mine ? kAccent : Color(255, 255, 255, 255);
        REAL bd = (REAL)S(30), bx = x + S(9), by2 = y + (L.h - bd) / 2;
        SolidBrush bb(btnBg); g.FillEllipse(&bb, bx, by2, bd, bd);
        REAL bcx = bx + bd / 2, bcy = by2 + bd / 2;
        SolidBrush ib(icoCol);
        if (playing) {   // pause bars
          REAL bw = (REAL)S(3), bh = (REAL)S(11), gp = (REAL)S(3);
          g.FillRectangle(&ib, bcx - gp - bw, bcy - bh / 2, bw, bh);
          g.FillRectangle(&ib, bcx + gp, bcy - bh / 2, bw, bh);
        } else {         // play triangle
          PointF tri[3] = { PointF(bcx - S(4), bcy - S(6)), PointF(bcx - S(4), bcy + S(6)), PointF(bcx + S(7), bcy) };
          g.FillPolygon(&ib, tri, 3);
        }
        // Progress track + fill.
        REAL tx2 = bx + bd + S(11), trackY = bcy - S(2), trackW = x + L.w - S(14) - tx2, trackH = (REAL)S(3);
        Color trackBg = L.mine ? Color(90, 255, 255, 255) : Color(255, 214, 214, 224);
        Color fillC = L.mine ? Color(255, 255, 255, 255) : kAccent;
        { GraphicsPath tp; addRoundRect(tp, tx2, trackY, trackW, trackH, trackH / 2); SolidBrush tb(trackBg); g.FillPath(&tb, &tp); }
        float prog = (active && g_vpLenMs > 0) ? (float)g_vpPosMs / (float)g_vpLenMs : 0.0f;
        prog = prog < 0 ? 0 : prog > 1 ? 1 : prog;
        if (prog > 0.001f) { GraphicsPath fp; addRoundRect(fp, tx2, trackY, trackW * prog, trackH, trackH / 2); SolidBrush fb(fillC); g.FillPath(&fb, &fp); }
        long long showMs = active ? g_vpPosMs : L.mdur;
        drawStrAt(g, fmtDur(showMs).c_str(), -1, tx2, trackY + S(9), makeFont(9, FontStyleRegular),
                  L.mine ? Color(220, 255, 255, 255) : Color(255, 130, 130, 145));
        RECT vr = { (int)x, (int)y, (int)(x + L.w), (int)(y + L.h) };
        g_voiceHit.push_back({ vr, L.murl, L.mdur });
      } else {                     // video / file chip
        drawBubble(g, x, y, L.w, L.h, L.mine, L.mine ? kAccent : kBubbleTheirs, L.msgIdx);
        std::wstring lbl = L.mtype == 2 ? std::wstring(L"\U0001F3AC  Video") : (L"\U0001F4CE  " + L.mname);
        dwDrawUncached(g, lbl, x + padB, y + S(12), msgSz, txtCol, L.w - padB * 2, false);
        drawStrAt(g, L.mtype == 2 ? L"Tap to open" : L"Tap to download", -1, x + padB, y + S(34),
                  makeFont(9, FontStyleRegular), L.mine ? Color(200, 255, 255, 255) : Color(255, 140, 140, 150));
        if (L.capH > 0) dwDrawUncached(g, L.mcaption, x + padB, y + S(58), msgSz, txtCol, L.w - padB * 2, true);
        RECT cr = { (int)x, (int)y, (int)(x + L.w), (int)(y + L.h) };
        g_mediaHit.push_back({ cr, L.murl, L.mtype });   // 2 video, 3 file
      }
      // Per-message time in the reserved bottom strip ("Show message timestamps").
      if (!L.timeStr.empty()) {
        const Font& tf = makeFont(8, FontStyleRegular);
        REAL tw = measureW(g, L.timeStr.c_str(), -1, tf);
        drawStrAt(g, L.timeStr.c_str(), -1, x + L.w - padB - tw, y + L.h - (REAL)S(14), tf,
                  L.mine ? Color(205, 255, 255, 255) : Color(255, 150, 150, 162));
      }
      g.Restore(gsMsg);
    }
    // Delivered / Queued / Read label under the newest own bubble, with a fade-in
    // crossfade whenever the status changes.
    if (g_laidStatus && (int)li == g_statusLaidIdx) {
      std::wstring st = computeMsgStatus();
      if (st != g_statusShown) { g_statusShown = st; g_statusTick = ::GetTickCount64(); ::SetTimer(hwnd, 7, 30, nullptr); }
      if (!st.empty()) {
        float prog = std::min(1.0f, (float)(::GetTickCount64() - g_statusTick) / 260.0f);
        BYTE a = (BYTE)(215 * prog); REAL slide = (1.0f - prog) * (REAL)S(5);
        float sw = 0, sh = 0; dwMeasure(st, (int)(makeFont(9, FontStyleRegular).GetSize() + 0.5f), false, 300, false, sw, sh);
        REAL sx = (REAL)(g_mainR.right - S(18)) - sw, sy = y + L.h + S(3) - slide;
        drawStrAt(g, st.c_str(), -1, sx, sy, makeFont(9, FontStyleBold),
                  g_dark ? Color(a, 170, 170, 182) : Color(a, 120, 120, 130));
        g_msgStatusR = { (int)sx - S(6), (int)(y + L.h), g_mainR.right - S(8), (int)(y + L.h + S(20)) };
      } else g_msgStatusR = RECT{};
    }
    y += L.h + gapB;
  }
  g.SetClip(&clip);
  if (g_msgs.empty())
    drawCentered(g, g_loadingMsgs ? L"Loading messages..." : L"No messages yet. Say hello!",
                 (REAL)((g_mainR.left + g_mainR.right) / 2), (REAL)((g_msgViewR.top + g_msgViewR.bottom) / 2),
                 makeFont(11, FontStyleRegular), kPlaceholder);

  // Compose bar.
  { SolidBrush b(kSideBg); g.FillRectangle(&b, (REAL)g_mainR.left, (REAL)g_msgViewR.bottom, (REAL)(cw - g_mainR.left), (REAL)(ch - g_msgViewR.bottom));
    Pen p(kBorder, 1.0f); g.DrawLine(&p, (REAL)g_mainR.left, (REAL)g_msgViewR.bottom, (REAL)cw, (REAL)g_msgViewR.bottom); }
  // Reply / edit preview banner in its reserved strip above the input.
  g_replyCancelR = RECT{};
  if ((g_replyActive || g_editActive) && !selChatAwaitingApproval() && g_replyBannerR.right > g_replyBannerR.left) {
    const RECT& b = g_replyBannerR; REAL bh = (REAL)(b.bottom - b.top);
    GraphicsPath bnp; addRoundRect(bnp, (REAL)b.left, (REAL)b.top, (REAL)(b.right - b.left), bh, (REAL)S(13));
    SolidBrush bnb(Color(255, 240, 236, 252)); g.FillPath(&bnb, &bnp);
    // Rounded accent bar on the left.
    { GraphicsPath ba; addRoundRect(ba, (REAL)(b.left + S(12)), (REAL)(b.top + S(10)), (REAL)S(3), bh - S(20), (REAL)S(2)); SolidBrush bar(kAccent); g.FillPath(&bar, &ba); }
    REAL tx = (REAL)(b.left + S(23)), rightLim = (REAL)(b.right - S(46));
    std::wstring title = g_editActive ? std::wstring(L"Editing message") : (L"Reply to " + widen(g_replySender));
    drawStrAt(g, title.c_str(), -1, tx, (REAL)(b.top + S(8)), makeFont(10, FontStyleBold), kAccent);
    std::wstring pv = g_replyText;
    { float pw = 0, ph = 0; int psz = ::MulDiv(9, g_dpi, 96);
      while (!pv.empty()) { dwMeasure(pv, psz, false, 100000.0f, false, pw, ph); if (tx + pw <= rightLim) break; pv.pop_back(); } }
    if (pv.size() < g_replyText.size() && pv.size() > 1) { pv.pop_back(); pv += L"\x2026"; }
    drawStrAt(g, pv.c_str(), -1, tx, (REAL)(b.top + S(24)), makeFont(9, FontStyleRegular), Color(255, 122, 122, 134));
    // Round ✕ close button.
    int cd = S(26); g_replyCancelR = { b.right - S(12) - cd, (b.top + b.bottom) / 2 - cd / 2, b.right - S(12), (b.top + b.bottom) / 2 + cd / 2 };
    SolidBrush cb(Color(255, 230, 224, 247)); g.FillEllipse(&cb, (REAL)g_replyCancelR.left, (REAL)g_replyCancelR.top, (REAL)cd, (REAL)cd);
    Pen xp(kAccent, Sf(1.7f)); xp.SetStartCap(LineCapRound); xp.SetEndCap(LineCapRound);
    REAL xcx = (REAL)((g_replyCancelR.left + g_replyCancelR.right) / 2), xcy = (REAL)((g_replyCancelR.top + g_replyCancelR.bottom) / 2), xk = (REAL)S(4);
    g.DrawLine(&xp, xcx - xk, xcy - xk, xcx + xk, xcy + xk); g.DrawLine(&xp, xcx - xk, xcy + xk, xcx + xk, xcy - xk);
  }
  // Pasted-image preview banner (Ctrl+V) directly above the input.
  if (hasPasteImg() && !selChatAwaitingApproval() && g_pasteBannerR.right > g_pasteBannerR.left) {
    const RECT& b = g_pasteBannerR; REAL bh = (REAL)(b.bottom - b.top);
    GraphicsPath bnp; addRoundRect(bnp, (REAL)b.left, (REAL)b.top, (REAL)(b.right - b.left), bh, (REAL)S(13));
    SolidBrush bnb(g_dark ? Color(255, 34, 34, 44) : Color(255, 240, 236, 252)); g.FillPath(&bnb, &bnp);
    // Thumbnail (aspect-fit) on the left.
    int th = (int)bh - S(16), tw = th; int tx = b.left + S(10), ty = b.top + S(8);
    RECT thumbR = { tx, ty, tx + tw, ty + th };
    { GraphicsPath tp; addRoundRect(tp, (REAL)tx, (REAL)ty, (REAL)tw, (REAL)th, (REAL)S(8));
      SolidBrush dk(Color(255, 20, 18, 34)); g.FillPath(&dk, &tp);
      Region save; g.GetClip(&save); g.SetClip(&tp);
      if (g_pasteThumb) drawCover(g, g_pasteThumb.get(), thumbR);
      g.SetClip(&save); }
    drawStrAt(g, L"Image ready to send", -1, (REAL)(tx + tw + S(14)), (REAL)(b.top + S(14)), makeFont(11, FontStyleBold), g_dark ? kText : kAccent);
    wchar_t dim[48] = L"";
    if (g_pasteThumb) swprintf(dim, 48, L"%u \x00D7 %u", g_pasteThumb->GetWidth(), g_pasteThumb->GetHeight());
    drawStrAt(g, dim, -1, (REAL)(tx + tw + S(14)), (REAL)(b.top + S(34)), makeFont(9, FontStyleRegular), Color(255, 130, 130, 142));
    int cd = S(26); g_pasteCancelR = { b.right - S(12) - cd, (b.top + b.bottom) / 2 - cd / 2, b.right - S(12), (b.top + b.bottom) / 2 + cd / 2 };
    SolidBrush cb(g_dark ? Color(255, 48, 46, 60) : Color(255, 230, 224, 247)); g.FillEllipse(&cb, (REAL)g_pasteCancelR.left, (REAL)g_pasteCancelR.top, (REAL)cd, (REAL)cd);
    Pen xp(kAccent, Sf(1.7f)); xp.SetStartCap(LineCapRound); xp.SetEndCap(LineCapRound);
    REAL xcx = (REAL)((g_pasteCancelR.left + g_pasteCancelR.right) / 2), xcy = (REAL)((g_pasteCancelR.top + g_pasteCancelR.bottom) / 2), xk = (REAL)S(4);
    g.DrawLine(&xp, xcx - xk, xcy - xk, xcx + xk, xcy + xk); g.DrawLine(&xp, xcx - xk, xcy + xk, xcx + xk, xcy - xk);
  } else g_pasteCancelR = RECT{};
  if (selChatAwaitingApproval()) {
    // Outgoing message request — replace the composer with a waiting banner.
    std::wstring peer = widen(g_chats[g_selChat].displayName.empty()
                              ? g_chats[g_selChat].name : g_chats[g_selChat].displayName);
    REAL cx = (REAL)((g_mainR.left + cw) / 2), cy = (REAL)((g_msgViewR.bottom + ch) / 2);
    drawCentered(g, L"Message request sent", cx, cy - S(9), makeFont(11, FontStyleBold), kText);
    drawCentered(g, (L"Waiting for " + peer + L" to accept\x2026").c_str(), cx, cy + S(11),
                 makeFont(9, FontStyleRegular), kPlaceholder);
  } else {
  // + attach button (becomes a cancel ✕ while recording a voice message).
  { REAL ax = (REAL)g_attachR.left, ay2 = (REAL)g_attachR.top, ad = (REAL)(g_attachR.right - g_attachR.left);
    REAL cxp = ax + ad / 2, cyp = ay2 + ad / 2, k = ad * 0.21f;
    if (g_recording) {
      SolidBrush b(Color(255, 253, 236, 237)); g.FillEllipse(&b, ax, ay2, ad, ad);
      Pen pp(Color(255, 235, 64, 74), Sf(2.0f)); pp.SetStartCap(LineCapRound); pp.SetEndCap(LineCapRound);
      g.DrawLine(&pp, cxp - k, cyp - k, cxp + k, cyp + k); g.DrawLine(&pp, cxp - k, cyp + k, cxp + k, cyp - k);
    } else {
      SolidBrush b(g_attachMenuOpen ? kAccent : kField); g.FillEllipse(&b, ax, ay2, ad, ad);
      Color pc = g_attachMenuOpen ? Color(255, 255, 255, 255) : kAccent;
      Pen pp(pc, Sf(2.0f)); pp.SetStartCap(LineCapRound); pp.SetEndCap(LineCapRound);
      g.DrawLine(&pp, cxp - k, cyp, cxp + k, cyp); g.DrawLine(&pp, cxp, cyp - k, cxp, cyp + k);
    } }
  {
    REAL x = (REAL)g_composeR.left, y2 = (REAL)g_composeR.top, w = (REAL)(g_composeR.right - g_composeR.left), h = (REAL)(g_composeR.bottom - g_composeR.top);
    REAL rad = std::min(h / 2, (REAL)S(20));
    GraphicsPath bp; addRoundRect(bp, x, y2, w, h, rad);
    SolidBrush bg(kField); g.FillPath(&bg, &bp);
    Pen pen(g_composeActive ? kAccent : kBorder, g_composeActive ? 1.6f : 1.2f); g.DrawPath(&pen, &bp);
    REAL tx = x + S(18), innerW = w - S(18) - S(16), ty = y2 + (REAL)S(11);
    // Vertically center the typed text + caret in the bar (like the placeholder).
    if (!g_recording && !g_compose.empty()) {
      float tw2 = 0, th2 = 0; dwMeasure(g_compose, msgSz, false, innerW, true, tw2, th2);
      ty = y2 + std::max((REAL)0, (h - (REAL)th2) / 2);
    }
    if (g_recording) {
      // Pulsing red dot + elapsed time while recording a voice message.
      REAL dotR = (REAL)S(5), dcy = y2 + h / 2;
      bool on = ((::GetTickCount64() - g_recStartTick) / 500) % 2 == 0;
      SolidBrush rb(on ? Color(255, 235, 64, 74) : Color(120, 235, 64, 74));
      g.FillEllipse(&rb, tx, dcy - dotR, dotR * 2, dotR * 2);
      std::wstring el = L"Recording  " + fmtDur((long long)(::GetTickCount64() - g_recStartTick));
      drawStrAt(g, el.c_str(), -1, tx + S(16), ty, msgF, kText);
    } else if (g_compose.empty()) {
      float pw = 0, ph = 0; dwMeasure(L"Message…", msgSz, false, 0, false, pw, ph);   // strictly centered
      drawStrAt(g, L"Message\x2026", -1, tx, y2 + (h - (REAL)ph) / 2, msgF, kPlaceholder);
    } else {
      Region cc; g.GetClip(&cc); g.SetClip(RectF(x + S(4), y2, w - S(8), h));
      // selection highlight
      if (composeHasSel()) {
        auto rects = dwSelRects(g_compose, composeSelMin(), composeSelMax(), msgSz, innerW);
        SolidBrush selb(Color(90, 108, 78, 240));
        for (auto& r : rects) g.FillRectangle(&selb, tx + r.X, ty + r.Y, r.Width, r.Height);
      }
      dwDrawUncached(g, g_compose, tx, ty, msgSz, kText, innerW, true);
      // Chat Settings → "Spell check": red squiggles under misspelled words.
      if (set::prefBool("chat::Spell check", true)) {
        if (g_compose != g_spellText) { g_spellText = g_compose; g_spellRanges = spellErrors(g_compose); }
        float lw2 = 0, lh2 = 0; dwMeasure(L"Ag", msgSz, false, 0, false, lw2, lh2); if (lh2 < 1) lh2 = (float)msgSz * 1.3f;
        for (auto& rgn : g_spellRanges) {
          float sxp = 0, syp = 0, exp2 = 0, eyp = 0;
          dwCaretPos(g_compose, rgn.first, msgSz, innerW, sxp, syp);
          dwCaretPos(g_compose, rgn.first + rgn.second, msgSz, innerW, exp2, eyp);
          if (fabsf(syp - eyp) < 1.0f && exp2 > sxp)
            drawSquiggle(g, tx + sxp, tx + exp2, ty + syp + lh2 - Sf(1.0f), Color(255, 232, 70, 70));
        }
      } else if (!g_spellRanges.empty()) { g_spellRanges.clear(); g_spellText.clear(); }
      g.SetClip(&cc);
    }
    if (g_composeActive && g_caretOn) {
      float cxp = 0, cyp = 0; dwCaretPos(g_compose, g_composeCaret, msgSz, innerW, cxp, cyp);
      REAL lh = (REAL)S(18); { float tmp = 0, hh = 0; dwMeasure(L"Ag", msgSz, false, 0, false, tmp, hh); if (hh > 1) lh = hh; }
      Pen cp(kText, 1.4f); g.DrawLine(&cp, tx + cxp, ty + cyp, tx + cxp, ty + cyp + lh);
    }
    // Round action button: paper-plane Send when there's text (or while recording,
    // it stops+sends); otherwise a mic to start a voice message.
    bool content = !trimw(g_compose).empty();
    bool showSend = content || g_recording || hasPasteImg();
    REAL sx = (REAL)g_sendR.left, sy = (REAL)g_sendR.top, sd = (REAL)(g_sendR.right - g_sendR.left);
    SolidBrush sb(g_sending ? Color(255, 168, 156, 236) : kAccent); g.FillEllipse(&sb, sx, sy, sd, sd);
    { int sdi = g_sendR.right - g_sendR.left, isz = (int)(sdi * 0.46f);
      int ix = g_sendR.left + (sdi - isz) / 2, iy = g_sendR.top + (sdi - isz) / 2;
      RECT si = { ix, iy, ix + isz, iy + isz };
      drawIcon(g, showSend ? bi::send : bi::mic, si, Color(255, 255, 255, 255)); }
  }
  if (g_uploading)
    drawStrAt(g, L"Uploading\x2026", -1, (REAL)(g_composeR.left + S(6)), (REAL)(g_composeR.top - S(18)), makeFont(9, FontStyleRegular), Color(255, 120, 120, 130));
  else if (!g_status.empty())
    drawStrAt(g, g_status.c_str(), -1, (REAL)(g_composeR.left + S(6)), (REAL)(g_composeR.top - S(18)),
              makeFont(9, FontStyleRegular), g_statusError ? Color(255, 214, 69, 69) : Color(255, 120, 120, 130));

  // Attach menu popup (drawn on top of the compose bar).
  if (g_attachMenuOpen) {
    for (int i = 0; i < 3; ++i) { REAL grow = (REAL)S(3 + i * 4);
      GraphicsPath sh; addRoundRect(sh, (REAL)g_attachMenuR.left - grow, (REAL)g_attachMenuR.top - grow + S(4), (REAL)(g_attachMenuR.right - g_attachMenuR.left) + grow * 2, (REAL)(g_attachMenuR.bottom - g_attachMenuR.top) + grow * 2, (REAL)S(18));
      SolidBrush sb(Color((BYTE)(14 - i * 4), 50, 40, 110)); g.FillPath(&sb, &sh); }
    GraphicsPath mp; addRoundRect(mp, (REAL)g_attachMenuR.left, (REAL)g_attachMenuR.top, (REAL)(g_attachMenuR.right - g_attachMenuR.left), (REAL)(g_attachMenuR.bottom - g_attachMenuR.top), (REAL)S(14));
    SolidBrush mb(kMenuBg); g.FillPath(&mb, &mp);
    const wchar_t* labels[2] = { L"Photo or Video", L"Document" };
    const char* icons[2] = { bi::video, bi::doc };   // was bi::compass/bi::pencil — wrong icons entirely
    for (int i = 0; i < 2; ++i) {
      const RECT& r = g_attachItemR[i];
      if (i == g_attachHotItem) { GraphicsPath hp; addRoundRect(hp, (REAL)r.left, (REAL)r.top, (REAL)(r.right - r.left), (REAL)(r.bottom - r.top), (REAL)Radius::md()); SolidBrush hb(kHover); g.FillPath(&hb, &hp); }
      RECT ic = { r.left + S(12), r.top + (r.bottom - r.top) / 2 - S(11), r.left + S(12) + S(22), r.top + (r.bottom - r.top) / 2 + S(11) };
      drawIcon(g, icons[i], ic, kAccent);
      drawStrAt(g, labels[i], -1, (REAL)(ic.right + S(12)), (REAL)(r.top + (r.bottom - r.top) / 2 - S(9)), makeFont(11, FontStyleRegular), kText);
    }
  }
  }  // end !selChatAwaitingApproval() composer

  paintProfile(g, hwnd, cw, ch);       // info panel over the left sidebar
  paintCallOverlay(g, hwnd, cw, ch);   // modal call surface, on top of Home
  paintForwardPicker(g, hwnd, cw, ch);
  paintMsgMenu(g, hwnd);
  paintAgeVerify(g, hwnd, cw, ch);     // age-gate modal, above all
  drawCaption(g, hwnd, cw, true);
  ::BitBlt(hdc, pr.left, pr.top, pr.right - pr.left, pr.bottom - pr.top, mem, pr.left, pr.top, SRCCOPY);
  ::EndPaint(hwnd, &ps);
}

void selectChat(HWND hwnd, int i) {
  if (i == g_selChat) return;
  g_profileOpen = false;                             // the info panel was for the previous chat
  if (hasPasteImg()) clearPasteImg();                // discard a pending pasted image
  if (g_recording) finishVoiceRecord(hwnd, false);   // switching chats discards a half-recording
  if (!g_vpUrl.empty()) { voiceStop(); ::KillTimer(hwnd, 5); }   // stop any playing voice note
  g_selChat = i; g_msgScroll = 0; g_msgWindow = 50; g_status.clear(); g_laidDirty = true;
  g_lastKnownMsgCount = 0; g_newMsgAnimIdx = -1;   // don't rise-in the whole bulk-loaded history
  g_selHasPresence = false; g_selOnline = false; g_eventBannerDismissed = false;   // reminder shows again on each open
  g_localNotices.clear(); g_statusShown.clear(); g_msgStatusR = RECT{};             // fresh service notices per chat
  g_composeActive = true; g_compose.clear(); g_composeCaret = 0; g_composeSel = -1;
  layoutCompose(hwnd);
  // 1:1: fresh device lists → security-code check (+ E2E3 sessions/registry).
  if (!g_chats[i].isGroup && lcstr(g_chats[i].name) != lcstr(narrow(g_me))) loadSecurityInfo(hwnd, g_chats[i].name, false);
  // Groups: fetch detail (events + banner) so the top-of-chat countdown shows
  // without needing to open the info panel.
  if (g_chats[i].isGroup) {
    if (g_gdId != g_chats[i].id) { g_gdLoaded = false; g_gd = alline::GroupDetail{}; }
    g_gdId = g_chats[i].id; loadGroupDetail(hwnd, g_chats[i].id);
  }
  // Show any cached history instantly, then refresh from the network.
  g_msgs = loadMsgsCache(g_chats[i].id);
  loadMessages(hwnd, i); loadPresence(hwnd, i);
  // Tell the peer we've read their messages (so their client shows "Read") —
  // unless Chat Settings → "Read receipts" is off.
  if (!g_chats[i].isGroup && !g_chats[i].name.empty() && set::prefBool("chat::Read receipts", true))
    g_sock.emit("mark_read", "{\"peer\":\"" + g_chats[i].name + "\"}");
  ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Open (or start) a 1:1 chat with a user chosen from the new-conversation panel.
void openChatWith(HWND hwnd, const std::string& username, const std::wstring& display, const std::string& avatar) {
  g_newChatOpen = false; g_search.clear(); g_searchCaret = 0; g_searchFound = false;
  for (int i = 0; i < (int)g_chats.size(); ++i)
    if (!g_chats[i].isGroup && _stricmp(g_chats[i].name.c_str(), username.c_str()) == 0) {
      g_draftName.clear(); layoutHome(hwnd);
      if (g_selChat != i) selectChat(hwnd, i); else ::InvalidateRect(hwnd, nullptr, FALSE);
      return;
    }
  // Brand-new peer → prepend a draft chat; the first message creates the real
  // (pending) request server-side.
  g_draftName = username; g_draftDisplay = display; g_draftAvatar = avatar;
  alline::Chat d; d.name = username; d.displayName = narrow(display); d.avatar = avatar; d.isGroup = false; d.status = "";
  g_chats.insert(g_chats.begin(), d);
  g_rowTextDirty = true; layoutHome(hwnd);
  g_selChat = -1; selectChat(hwnd, 0);
}

// ── Create group / channel ──
void openCreatePanel(HWND hwnd, bool channel) {
  g_newMenuOpen = false; g_newChatOpen = false; g_addMemOpen = false; g_addEventOpen = false;
  g_createOpen = true; g_createEditMode = false; g_createIsChannel = channel;
  g_createPublic = true; g_createField = 1;
  g_crName.clear(); g_crNameCaret = 0; g_crDesc.clear(); g_crDescCaret = 0;
  g_crAvatarUrl.clear(); g_crUploading = false; g_crBusy = false; g_crDone = false;
  g_crError.clear(); g_crInvite.clear(); g_crNewId.clear();
  layoutHome(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
// Open the create panel in EDIT mode (prefilled) to rename / re-photo / re-describe a group.
void openEditGroup(HWND hwnd) {
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  const alline::Chat& c = g_chats[g_selChat];
  bool haveDetail = g_gdLoaded && g_gdId == c.id;
  g_newMenuOpen = false; g_newChatOpen = false; g_addMemOpen = false; g_addEventOpen = false; g_profileOpen = false;
  g_createOpen = true; g_createEditMode = true; g_editGid = c.id; g_createIsChannel = c.isChannel;
  g_crName = widen(haveDetail ? g_gd.name : c.name);
  g_crDesc = widen(haveDetail ? g_gd.description : std::string());
  g_crAvatarUrl = haveDetail ? g_gd.avatar : c.avatar;
  g_crNameCaret = (int)g_crName.size(); g_crDescCaret = (int)g_crDesc.size();
  g_createPublic = !haveDetail || g_gd.visibility == "public";
  g_createField = 1; g_crUploading = false; g_crBusy = false; g_crDone = false;
  g_crError.clear(); g_crInvite.clear(); g_crNewId.clear();
  layoutHome(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
void closeCreatePanel(HWND hwnd) {
  g_createOpen = false; g_createField = 0;
  layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
void pickGroupAvatar(HWND hwnd) {
  if (g_crUploading) return;
  std::wstring path = pickFile(hwnd, L"Images\0*.jpg;*.jpeg;*.png;*.gif;*.webp;*.bmp\0All Files\0*.*\0\0");
  if (path.empty()) return;
  g_crUploading = true; g_crError.clear(); ::InvalidateRect(hwnd, &g_sideR, FALSE);
  std::thread([hwnd, path]() {
    std::string bytes = readFileBytes(path);
    std::string ext = lowerExt(path);
    std::string ct = ext == "png" ? "image/png" : ext == "gif" ? "image/gif" : ext == "webp" ? "image/webp" : "image/jpeg";
    std::string url = bytes.empty() ? std::string() : g_api.upload_media("/upload/image", bytes, ct);
    ::PostMessageW(hwnd, WM_APP_GRPAVATAR, url.empty() ? 0 : 1, (LPARAM)new std::string(url));
  }).detach();
}
void submitCreate(HWND hwnd) {
  if (trimw(g_crName).empty() || g_crBusy) return;
  g_crBusy = true; g_crError.clear(); ::InvalidateRect(hwnd, &g_sideR, FALSE);
  std::string n = narrow(g_crName), d = narrow(g_crDesc), av = g_crAvatarUrl;
  if (g_createEditMode) {   // save changes to an existing group
    std::string gid = g_editGid;
    std::thread([hwnd, gid, n, d, av]() {
      auto r = g_api.update_group(gid, n, d, av);
      ::PostMessageW(hwnd, WM_APP_GRPACTION, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r));
    }).detach();
    return;
  }
  bool chan = g_createIsChannel, pub = g_createPublic;
  std::thread([hwnd, n, d, av, chan, pub]() {
    auto r = g_api.create_group(n, chan, av, d, pub);
    ::PostMessageW(hwnd, WM_APP_GROUPDONE, r.ok ? 1 : 0, (LPARAM)new GroupDone{ r.ok, r.id, r.inviteCode, r.error });
  }).detach();
}

// ── Add-members picker ──
void openAddMembers(HWND hwnd) {
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  g_addMemOpen = true; g_addMemGid = g_chats[g_selChat].id;
  g_amSearch.clear(); g_amCaret = 0; g_amFound = false; g_amLoading = false; g_amSel.clear(); g_amBusy = false; g_amScroll = 0;
  g_newChatOpen = false; g_createOpen = false; g_newMenuOpen = false; g_addEventOpen = false; g_profileOpen = false;
  layoutHome(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
void closeAddMembers(HWND hwnd) { g_addMemOpen = false; layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); }
void doAmSearch(HWND hwnd) {
  std::wstring q = trimw(g_amSearch);
  if (q.empty()) { g_amFound = false; g_amLoading = false; return; }
  g_amLoading = true; std::string qn = narrow(q);
  std::thread([hwnd, qn]() {
    auto r = g_api.search_user(qn);
    auto* d = new SearchDone{ r.success, r.success ? r.user.username : std::string(), r.success ? r.user.avatar : std::string(),
                              r.success ? widen(r.user.username) : std::wstring(), widen(qn) };
    ::PostMessageW(hwnd, WM_APP_AMSEARCH, 0, (LPARAM)d);
  }).detach();
}
void submitAddMembers(HWND hwnd) {
  if (g_amSel.empty() || g_amBusy) return;
  g_amBusy = true; ::InvalidateRect(hwnd, &g_sideR, FALSE);
  std::string gid = g_addMemGid;
  std::vector<std::string> mem(g_amSel.begin(), g_amSel.end());
  // Compose the "You added …" service notice, surfaced once the add succeeds.
  { std::wstring names; int n = 0; for (auto& u : g_amSel) { if (n) names += L", "; names += widen(u); if (++n >= 3) break; }
    if (g_amSel.size() > 3) names += L" +" + std::to_wstring(g_amSel.size() - 3);
    g_pendingAddNotice = L"You added " + names + L" to the group"; }
  std::thread([hwnd, gid, mem]() {
    auto r = g_api.add_group_members(gid, mem);
    ::PostMessageW(hwnd, WM_APP_AMDONE, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r));
  }).detach();
}

// ── Add-countdown form ──
void openAddEvent(HWND hwnd) {
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  g_addEventOpen = true; g_evGid = g_chats[g_selChat].id;
  g_evTitle.clear(); g_evTitleCaret = 0; g_evWhen.clear(); g_evWhenCaret = 0; g_evField = 1; g_evBusy = false; g_evError.clear();
  g_evBannerUrl.clear(); g_evBannerUploading = false;   // start from the group's current banner
  g_newChatOpen = false; g_createOpen = false; g_newMenuOpen = false; g_addMemOpen = false; g_profileOpen = false;
  layoutHome(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}
void closeAddEvent(HWND hwnd) { g_addEventOpen = false; layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); }
void submitAddEvent(HWND hwnd) {
  if (trimw(g_evTitle).empty()) { g_evError = L"Enter a title"; ::InvalidateRect(hwnd, &g_sideR, FALSE); return; }
  long long at = parseWhenMillis(g_evWhen);
  if (at <= 0) { g_evError = L"Use a date like 2026-12-31 18:00"; ::InvalidateRect(hwnd, &g_sideR, FALSE); return; }
  if (g_evBusy || g_evBannerUploading) return;
  g_evBusy = true; g_evError.clear(); ::InvalidateRect(hwnd, &g_sideR, FALSE);
  std::string gid = g_evGid, title = narrow(trimw(g_evTitle)), atS = std::to_string(at);
  std::string banner = g_evBannerUrl;   // "" = leave the group's current banner as-is
  std::string cur = (g_gdLoaded && g_gdId == gid) ? g_gd.eventBanner : std::string();
  std::thread([hwnd, gid, title, atS, banner, cur]() {
    if (!banner.empty() && banner != cur) g_api.set_event_banner(gid, banner);   // group-level banner
    auto r = g_api.add_group_event(gid, title, atS);
    ::PostMessageW(hwnd, WM_APP_EVDONE, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r));
  }).detach();
}
// Upload an image → set as the add-event form's chosen banner (applied on submit).
void pickEventBanner(HWND hwnd) {
  if (g_evBannerUploading) return;
  std::wstring path = pickFile(hwnd, L"Images\0*.jpg;*.jpeg;*.png;*.gif;*.webp;*.bmp\0All Files\0*.*\0\0");
  if (path.empty()) return;
  g_evBannerUploading = true; g_evError.clear(); ::InvalidateRect(hwnd, &g_sideR, FALSE);
  std::thread([hwnd, path]() {
    std::string bytes = readFileBytes(path), ext = lowerExt(path);
    std::string ct = ext == "png" ? "image/png" : ext == "gif" ? "image/gif" : ext == "webp" ? "image/webp" : "image/jpeg";
    std::string url = bytes.empty() ? std::string() : g_api.upload_media("/upload/image", bytes, ct);
    ::PostMessageW(hwnd, WM_APP_EVBANNER, url.empty() ? 0 : 1, (LPARAM)new std::string(url));
  }).detach();
}
// Owner taps the camera on the live chat banner → upload + set the group banner immediately.
void pickChatBanner(HWND hwnd) {
  if (g_selChat < 0 || g_selChat >= (int)g_chats.size()) return;
  std::wstring path = pickFile(hwnd, L"Images\0*.jpg;*.jpeg;*.png;*.gif;*.webp;*.bmp\0All Files\0*.*\0\0");
  if (path.empty()) return;
  std::string gid = g_chats[g_selChat].id;
  std::thread([hwnd, path, gid]() {
    std::string bytes = readFileBytes(path), ext = lowerExt(path);
    std::string ct = ext == "png" ? "image/png" : ext == "gif" ? "image/gif" : ext == "webp" ? "image/webp" : "image/jpeg";
    std::string url = bytes.empty() ? std::string() : g_api.upload_media("/upload/image", bytes, ct);
    if (url.empty()) return;
    auto r = g_api.set_event_banner(gid, url);
    ::PostMessageW(hwnd, WM_APP_GRPACTION, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r));
  }).detach();
}

void doLogout(HWND hwnd) {
  lk::leave();
  g_sock.stop(); g_callState = CallState::Idle; g_callPeer.clear(); g_callStartTick = 0;
  g_openBcastSent.store(false);   // a future re-login is a fresh session → re-notify devices
  g_screen = Screen::Auth; g_api.set_token(""); g_selChat = -1; g_chats.clear(); g_msgs.clear();
  g_navView = Nav::Chats; g_e2eStatus = "init"; g_e2eReady = false; g_myDevices.clear(); g_devMsg.clear();
  clearSession(); g_status.clear(); buildFields(); computeLayout(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
}

// Returns true if the Home screen consumed the message.
bool homeProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
  switch (msg) {
    case WM_APP_CHATS: {
      auto* v = (std::vector<alline::Chat>*)lp; g_loadingChats = false;
      // Keep the cached list if the network came back empty (offline / failure).
      if (!v->empty()) {
        std::string selName = (g_selChat >= 0 && g_selChat < (int)g_chats.size()) ? g_chats[g_selChat].name : std::string();
        bool wasAwaiting = selChatAwaitingApproval();
        g_chats = std::move(*v);
        // Keep a draft peer prepended until the first message creates the real (pending) chat.
        if (!g_draftName.empty()) {
          bool present = false;
          for (auto& c : g_chats) if (!c.isGroup && _stricmp(c.name.c_str(), g_draftName.c_str()) == 0) { present = true; break; }
          if (present) g_draftName.clear();
          else { alline::Chat d; d.name = g_draftName; d.displayName = narrow(g_draftDisplay); d.avatar = g_draftAvatar; d.isGroup = false; g_chats.insert(g_chats.begin(), d); }
        }
        // Re-find the selected chat by name (the list can reorder on refresh).
        if (!selName.empty()) { int ni = -1; for (int i = 0; i < (int)g_chats.size(); ++i) if (_stricmp(g_chats[i].name.c_str(), selName.c_str()) == 0) { ni = i; break; } g_selChat = ni; }
        // A freshly-created group/channel just landed → open it.
        if (!g_selectGroupId.empty()) {
          for (int i = 0; i < (int)g_chats.size(); ++i)
            if (g_chats[i].id == g_selectGroupId) { g_selChat = -1; selectChat(hwnd, i); break; }
          g_selectGroupId.clear();
        }
        // The recipient just accepted our request → focus the freshly-unlocked composer.
        if (wasAwaiting && !selChatAwaitingApproval() && g_selChat >= 0) { g_composeActive = true; resetCaretBlink(hwnd); }
        saveChatsCache(); g_rowTextDirty = true;
        // New-message notification: the newest chat timestamp moved forward.
        std::string newMax; int newIdx = -1;
        for (int i = 0; i < (int)g_chats.size(); ++i) {
          const std::string& ts = g_chats[i].lastTimestamp;
          if (!ts.empty() && ts > newMax) { newMax = ts; newIdx = i; }
        }
        if (!newMax.empty()) {
          if (g_lastNotifTs.empty()) g_lastNotifTs = newMax;   // first load → don't alert the backlog
          else if (newMax > g_lastNotifTs) {
            bool myEcho = (newIdx == g_selChat) && (::GetTickCount64() - g_lastSentTick < 4000);
            if (!myEcho && !g_suppressNextNotif) showNotification(hwnd, newIdx);
            g_lastNotifTs = newMax;
          }
        }
      }
      g_suppressNextNotif = false;
      delete v; layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
      return true;
    }
    case WM_APP_GRPAVATAR: {   // group-avatar upload finished
      auto* s = (std::string*)lp; g_crUploading = false;
      if (wp && s && !s->empty()) g_crAvatarUrl = *s;
      else g_crError = L"Couldn't upload picture";
      delete s; ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
    }
    case WM_APP_GROUPDONE: {   // create group/channel finished
      auto* gd = (GroupDone*)lp; g_crBusy = false;
      if (gd->ok) { g_crDone = true; g_crInvite = gd->invite; g_crNewId = gd->id; g_crError.clear(); loadChats(hwnd); }
      else g_crError = gd->error.empty() ? L"Couldn't create" : widen(gd->error);
      delete gd; ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
    }
    case WM_APP_GROUPINFO: {   // group detail loaded (member/event list + banner)
      auto* d = (alline::GroupDetail*)lp;
      if (d->ok && d->id == g_gdId) { g_gd = *d; g_gdLoaded = true;
        layoutHome(hwnd); g_laidDirty = true; ::InvalidateRect(hwnd, nullptr, FALSE); }   // relayout: the event banner may appear
      delete d; return true;
    }
    case WM_APP_GROUPSTATS: {   // group/channel counters loaded
      auto* s = (alline::GroupStats*)lp;
      if (s->ok && s->id == g_gstatsId) { g_gstats = *s; g_gstatsLoaded = true; ::InvalidateRect(hwnd, &g_pfPanelR, FALSE); }
      delete s; return true;
    }
    case WM_APP_GRPACTION: {   // member remove / group edit result (returns full detail)
      auto* d = (alline::GroupDetail*)lp;
      bool wasEdit = g_createOpen && g_createEditMode; g_grpBusy = false;
      if (d->ok) {
        if (d->id == g_gdId) { g_gd = *d; g_gdLoaded = true; }
        if (wasEdit) { g_crBusy = false; closeCreatePanel(hwnd); }
        loadChats(hwnd);   // name/avatar/membership may have changed
      } else if (wasEdit) { g_crBusy = false; g_crError = d->error.empty() ? L"Couldn't save" : widen(d->error); }
      else { g_status = d->error.empty() ? L"Action failed" : widen(d->error); g_statusError = true; }
      delete d; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_AMSEARCH: {    // add-member username lookup
      auto* d = (SearchDone*)lp; g_amLoading = false;
      if (d->query == trimw(g_amSearch)) {
        g_amFound = d->found; g_amSrUser = d->user; g_amSrName = d->name; g_amSrAvatar = d->avatar;
        layoutHome(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE);
      }
      delete d; return true;
    }
    case WM_APP_AMDONE: {      // add-members result
      auto* d = (alline::GroupDetail*)lp; g_amBusy = false;
      if (d->ok) {
        if (d->id == g_gdId) { g_gd = *d; g_gdLoaded = true; }
        g_addMemOpen = false; g_amSel.clear(); g_amSearch.clear(); g_amFound = false;
        if (!g_pendingAddNotice.empty()) { pushLocalNotice(hwnd, g_pendingAddNotice); g_pendingAddNotice.clear(); }
        layoutHome(hwnd); loadChats(hwnd);
      } else { g_pendingAddNotice.clear(); g_status = d->error.empty() ? L"Couldn't add members" : widen(d->error); g_statusError = true; }
      delete d; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_EVDONE: {      // add-event result
      auto* d = (alline::GroupDetail*)lp; g_evBusy = false;
      if (d->ok) { if (d->id == g_gdId) { g_gd = *d; g_gdLoaded = true; }
        g_addEventOpen = false; layoutHome(hwnd); g_laidDirty = true; }
      else g_evError = d->error.empty() ? L"Couldn't add" : widen(d->error);
      delete d; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_EVBANNER: {    // add-event form background uploaded
      auto* s = (std::string*)lp; g_evBannerUploading = false;
      if (wp && s && !s->empty()) g_evBannerUrl = *s;
      else g_evError = L"Couldn't upload image";
      delete s; ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
    }
    case WM_APP_GRPLEFT: {     // a member left a group (socket group_left)
      auto* p = (std::pair<std::string, std::string>*)lp;
      if (g_selChat >= 0 && g_selChat < (int)g_chats.size() && g_chats[g_selChat].isGroup
          && g_chats[g_selChat].id == p->first && !p->second.empty())
        pushLocalNotice(hwnd, widen(p->second) + L" left the group");
      if (!g_loadingChats) loadChats(hwnd);
      delete p; return true;
    }
    case WM_APP_DEVACTIVITY: {  // security alert: another of my devices opened the app
      auto* s = (std::wstring*)lp;
      g_status = *s; g_statusError = false;
      if (g_statusShown != g_status) { g_statusShown = g_status; g_statusTick = ::GetTickCount64(); ::SetTimer(hwnd, 7, 30, nullptr); }
      ::InvalidateRect(hwnd, nullptr, FALSE);
      if (::GetForegroundWindow() != hwnd) {   // flag the taskbar if we're in the background
        FLASHWINFO fw{ sizeof(FLASHWINFO), hwnd, FLASHW_TRAY | FLASHW_TIMERNOFG, 0, 0 };
        ::FlashWindowEx(&fw);
      }
      if (set::prefBool("notifications::Play sound", true)) playNotifSound();
      delete s; return true;
    }
    case WM_APP_NEWMSG: {   // socket push → refresh the open thread + list in real time
      if (wp) g_suppressNextNotif = true;   // self / edit / delete → refresh silently
      if (!e2eGated() && g_selChat >= 0 && !g_loadingMsgs) loadMessages(hwnd, g_selChat);
      if (!e2eGated() && !g_loadingChats) loadChats(hwnd);
      return true;
    }
    case WM_APP_SEARCH: {
      auto* d = (SearchDone*)lp; g_searchLoading = false;
      if (d->query == trimw(g_search)) {
        g_searchFound = d->found; g_srUser = d->user; g_srName = d->name; g_srAvatar = d->avatar;
        layoutHome(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE);
      }
      delete d; return true;
    }
    case WM_APP_MSGS: {
      auto* ld = (MsgLoad*)lp;
      g_loadingMsgs = false;   // always clear the in-flight guard, even if the selection changed mid-load
      if (ld->chatIndex == g_selChat) {
        bool wasAtBottom = g_msgScroll <= S(8);   // a background refresh shouldn't yank a scrolled-up reader down
        // Keep optimistic (local-*) bubbles that the server hasn't echoed yet.
        std::vector<alline::Message> pending;
        for (auto& m : g_msgs) if (m.id.rfind("local-", 0) == 0) pending.push_back(m);
        g_msgs = std::move(ld->msgs); g_laidDirty = true;
        for (auto& p : pending) {
          std::wstring pt = decryptedText(p.text);
          bool delivered = false;
          for (auto& r : g_msgs) {
            if (r.id.rfind("local-", 0) == 0) continue;
            if (_wcsicmp(widen(r.sender).c_str(), g_me.c_str()) != 0) continue;
            if (decryptedText(r.text) == pt) { delivered = true; break; }
          }
          if (!delivered) g_msgs.push_back(p);   // still queued → keep showing it
        }
        if (wasAtBottom) g_msgScroll = 0;
        if (g_selChat >= 0 && g_selChat < (int)g_chats.size()) saveMsgsCache(g_chats[g_selChat].id, g_msgs);
        ::InvalidateRect(hwnd, nullptr, FALSE);
      }
      delete ld; return true;
    }
    case WM_APP_VOICE: {
      auto* v = (VoiceReady*)lp;
      if (g_vpLoadingUrl == v->url) {   // still the clip the user asked for
        if (!v->path.empty() && fileExists(v->path)) voiceStartMci(hwnd, v->path, v->url, v->durMs);
        else { g_vpLoading = false; g_status = L"Couldn't load voice message"; g_statusError = true; ::InvalidateRect(hwnd, nullptr, FALSE); }
      }
      delete v; return true;
    }
    case WM_APP_READ: {
      auto* rv = (ReadEvt*)lp;
      // The peer read my messages → stamp readAt on my unread sent messages here.
      if (g_selChat >= 0 && g_selChat < (int)g_chats.size() && !g_chats[g_selChat].isGroup &&
          _stricmp(g_chats[g_selChat].name.c_str(), rv->reader.c_str()) == 0) {
        bool changed = false;
        for (auto& m : g_msgs)
          if (m.readAt.empty() && _wcsicmp(widen(m.sender).c_str(), g_me.c_str()) == 0) { m.readAt = rv->readAt; changed = true; }
        if (changed) { g_laidDirty = true; ::InvalidateRect(hwnd, &g_msgViewR, FALSE); }
      }
      delete rv; return true;
    }
    case WM_APP_SENTDONE: {
      auto* si = (SentInfo*)lp; g_sending = false;
      if (!si->envelope.empty()) { g_decCache[si->envelope] = si->plain; g_laidDirty = true; }
      if (si->ok) loadMessages(hwnd, si->idx);
      else {
        g_status = L"Message failed to send."; g_statusError = true;
        // The optimistic pending-lock was set for this (first) message; since it
        // never left, unlock the composer so the user can retry. Only a brand-new
        // request reaches here — established pending chats can't send.
        if (si->idx >= 0 && si->idx < (int)g_chats.size() && !g_chats[si->idx].isGroup &&
            g_chats[si->idx].status == "pending") {
          g_chats[si->idx].status = ""; if (si->idx == g_selChat) { g_composeActive = true; resetCaretBlink(hwnd); }
        }
      }
      delete si; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_UPLOADED: {
      auto* si = (SentInfo*)lp; g_uploading = false;
      if (si->ok && !si->envelope.empty()) sendRaw(hwnd, si->idx, si->envelope);  // envelope = media payload
      else { g_status = L"Upload failed."; g_statusError = true; }
      delete si; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_MEDIA: {
      auto* al = (AvatarLoad*)lp; g_mediaPending.erase(al->url);
      bool had = al->bmp != nullptr;
      g_mediaCache[al->url] = std::move(al->bmp);   // cache result (null = failed, don't refetch)
      delete al;
      if (had) { g_laidDirty = true; ::InvalidateRect(hwnd, &g_msgViewR, FALSE); }
      return true;
    }
    case WM_APP_AVATAR: {
      auto* al = (AvatarLoad*)lp;
      g_avatarPending.erase(al->url);
      // Always record the result — even a null (undecodable, e.g. WebP) — so we
      // never re-request the same avatar and thrash the paint loop. Pre-mask to
      // a circle once here so paints never clip.
      bool had = al->bmp != nullptr;
      std::string url = al->url;
      g_avatarCache[url] = had ? makeCircular(al->bmp.get(), 96) : nullptr;
      delete al;
      if (had) {
        // Re-render rows that use this avatar — either directly on the row, or via
        // a username-resolved URL (DM peers whose /chats row had no avatar).
        for (size_t i = 0; i < g_chats.size() && i < g_rowBmp.size(); ++i) {
          if (g_chats[i].avatar == url) { g_rowBmp[i].reset(); continue; }
          if (!g_chats[i].isGroup && g_chats[i].avatar.empty()) {
            std::string lc = g_chats[i].name; for (char& c : lc) c = (char)tolower((unsigned char)c);
            auto it = g_userAvatarUrl.find(lc);
            if (it != g_userAvatarUrl.end() && it->second == url) g_rowBmp[i].reset();
          }
        }
        ::InvalidateRect(hwnd, &g_sideR, FALSE); ::InvalidateRect(hwnd, &g_chatHdrR, FALSE);
        ::InvalidateRect(hwnd, &g_mainR, FALSE);   // You-page self avatar
      }
      return true;
    }
    case WM_APP_USERAV: {
      auto* ua = (UserAvatar*)lp;
      g_userAvatarPending.erase(ua->userLc);
      g_userAvatarUrl[ua->userLc] = ua->url;   // "" = none set (keep the letter)
      if (!ua->url.empty()) {
        getAvatar(hwnd, ua->url);              // start fetching the real image now
        for (size_t i = 0; i < g_chats.size() && i < g_rowBmp.size(); ++i) {
          if (g_chats[i].isGroup || !g_chats[i].avatar.empty()) continue;
          std::string lc = g_chats[i].name; for (char& c : lc) c = (char)tolower((unsigned char)c);
          if (lc == ua->userLc) g_rowBmp[i].reset();
        }
        ::InvalidateRect(hwnd, &g_sideR, FALSE); ::InvalidateRect(hwnd, &g_chatHdrR, FALSE);
        ::InvalidateRect(hwnd, &g_mainR, FALSE);   // You-page self avatar
      }
      delete ua; return true;
    }
    case WM_APP_CALL: {
      auto* e = (CallEvt*)lp; onCallEvent(hwnd, e); delete e; return true;
    }
    case WM_APP_CALLTOKEN: {   // LiveKit group-call token fetched → connect the native room
      auto* tk = (alline::CallToken*)lp;
      if (g_callGroup && g_callState != CallState::Idle) {
        if (tk->ok) {
          g_callRoom = tk->room; g_callToken = tk->token; g_callUrl = tk->url; stopRing();
          g_callStatus = L"Connecting\x2026";
          if (!lk::available()) { endCall(hwnd, L"Group-call media engine unavailable."); }
          else if (!lk::connect(tk->url, tk->token, true, g_callVideo && !g_callCamOff)) endCall(hwnd, L"Couldn't join the call.");
          else if (g_callVideo) ::SetTimer(hwnd, 3, 16, nullptr);   // ~60fps repaint for live video
          ::InvalidateRect(hwnd, nullptr, FALSE);
        } else {
          endCall(hwnd, tk->error == "SFU disabled" ? L"Group calling isn't enabled on the server yet."
                                                     : L"Couldn't start the group call.");
        }
      }
      delete tk; return true;
    }
    case WM_APP_LKEVENT: {   // native LiveKit room/track event
      auto* e = (lk::Event*)lp; onLkEvent(hwnd, e); delete e; return true;
    }
    case WM_APP_GCADD: {   // added a member to the group during a live call
      auto* u = (std::string*)lp;
      if (wp) {
        // Ring the group again so the new member's devices get the call.
        if (g_callGroup && g_callState == CallState::Active)
          g_sock.emit("sfu_call_invite", std::string("{\"chatId\":\"") + g_callChatId +
                      "\",\"kind\":\"" + (g_callVideo ? "video" : "audio") + "\"}");
        g_status = widen(*u) + L" was added \x2014 ringing them now."; g_statusError = false;
      } else { g_status = L"Couldn't add " + widen(*u) + L"."; g_statusError = true; }
      delete u; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_BLOCKEDLS: {   // blocked-contacts list loaded / refreshed after unblock
      auto* v = (std::vector<std::string>*)lp;
      g_blockedLoading = false; g_blockedList = std::move(*v); delete v;
      if (g_navView == Nav::Settings && g_setRoute == "blocked") ::InvalidateRect(hwnd, &g_sideR, FALSE);
      return true;
    }
    case WM_APP_MEDIAFLAGS: {   // 18+ classification results for a batch of media URLs
      auto* p = (std::pair<std::vector<std::string>, std::vector<std::string>>*)lp;
      std::set<std::string> sset(p->second.begin(), p->second.end());
      bool changed = false;
      for (auto& u : p->first) { int v = sset.count(u) ? 1 : 0; if (g_mediaSensitive[u] != v) { g_mediaSensitive[u] = v; changed = true; } }
      delete p;
      if (changed) ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
      return true;
    }
    case WM_APP_PRESENCE: {
      if ((int)lp == g_selChat) { g_selOnline = (wp == 1); g_selHasPresence = true; ::InvalidateRect(hwnd, &g_chatHdrR, FALSE); }
      return true;
    }
    case WM_APP_BLOCKED: {
      auto* p = (std::string*)lp;
      if (g_profileOpen && g_selChat >= 0 && g_selChat < (int)g_chats.size() && _stricmp(g_chats[g_selChat].name.c_str(), p->c_str()) == 0) {
        g_profileBlocked = (wp == 1); ::InvalidateRect(hwnd, &g_pfPanelR, FALSE);
      }
      delete p; return true;
    }
    case WM_APP_E2E: {
      auto* p = (std::string*)lp; g_e2eStatus = *p; g_e2eReady = (*p == "trusted"); delete p;
      if (g_e2eStatus == "pending" || g_e2eStatus == "generating") pollDevices(hwnd);  // start watching for approval
      // Newly-trusted → previously-locked messages may now decrypt; refresh views.
      g_decCache.clear(); g_laidDirty = true; g_rowTextDirty = true; g_rowBmp.clear();
      if (g_e2eReady) layoutHome(hwnd);
      ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_E2E3READY: {   // E2E3 up — envelopes that couldn't open yet can now
      g_laidDirty = true; g_rowTextDirty = true; g_rowBmp.clear();
      ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_SECINFO: {
      std::unique_ptr<SecInfo> si((SecInfo*)lp);
      if (!si->ok) { if (wp == 1) { g_status = L"Couldn't load the security code."; g_statusError = true; ::InvalidateRect(hwnd, nullptr, FALSE); } return true; }
      g_secPeerFp[lcstr(si->peer)] = si->peerFp;
      // Re-render: the registry/sessions it filled may unlock E2E3 messages.
      g_laidDirty = true; ::InvalidateRect(hwnd, nullptr, FALSE);
      if (wp == 1) { bool wv = false; safetyObserve(si->peer, si->peerFp, wv); showSecurityDialog(hwnd, *si); return true; }
      bool wasVerified = false;
      bool isOpen = g_selChat >= 0 && g_selChat < (int)g_chats.size() && !g_chats[g_selChat].isGroup &&
                    lcstr(g_chats[g_selChat].name) == lcstr(si->peer);
      if (safetyObserve(si->peer, si->peerFp, wasVerified) && isOpen)
        pushLocalNotice(hwnd, wasVerified
          ? L"@" + widen(lcstr(si->peer)) + L"'s devices changed since you verified them \u2014 check the security code in their profile"
          : L"Your security code with @" + widen(lcstr(si->peer)) + L" changed \u2014 verify it in their profile");
      return true;
    }
    case WM_APP_DEVICES: {
      auto* v = (std::vector<alline::MyDevice>*)lp; g_devicesLoading = false;
      g_myDevices = std::move(*v); delete v;
      for (auto& d : g_myDevices) if (d.isThisDevice && d.status != g_e2eStatus) {
        g_e2eStatus = d.status; g_e2eReady = (d.status == "trusted");
        if (g_e2eReady) { g_decCache.clear(); g_laidDirty = true; g_rowTextDirty = true; g_rowBmp.clear(); layoutHome(hwnd); startE2E3Async(hwnd); }
      }
      ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_APP_DEVACTION: {
      g_devMsg = (wp == 1) ? L"Updated." : L"That action failed.";
      pollDevices(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_TIMER:
      if (wp == 10) {   // new-message rise-in animation
        if (g_newMsgAnimIdx < 0 || easeOutCubic(g_newMsgAnimStart, 180) >= 1.0f) { g_newMsgAnimIdx = -1; ::KillTimer(hwnd, 10); }
        ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
        return true;
      }
      if (wp == 9) {   // settings toggle-switch slide animation
        bool anyActive = false;
        for (auto it = g_toggleAnims.begin(); it != g_toggleAnims.end(); ) {
          if (easeOutCubic(it->second.start, 160) >= 1.0f) it = g_toggleAnims.erase(it);
          else { anyActive = true; ++it; }
        }
        ::InvalidateRect(hwnd, &g_sideR, FALSE);
        if (!anyActive) ::KillTimer(hwnd, 9);
        return true;
      }
      if (wp == 6) {   // right-click menu grow/fade animation
        if (!g_menuOpen || ::GetTickCount64() - g_menuTick >= 150) ::KillTimer(hwnd, 6);
        RECT inv = g_menuR; ::InflateRect(&inv, S(36), S(36)); ::InvalidateRect(hwnd, &inv, FALSE);
        return true;
      }
      if (wp == 5) {   // voice playback: poll position, detect end
        wchar_t mode[32] = {0}; ::mciSendStringW(L"status allinevoice mode", mode, 32, nullptr);
        if (wcscmp(mode, L"playing") == 0) {
          wchar_t buf[64] = {0}; ::mciSendStringW(L"status allinevoice position", buf, 64, nullptr);
          g_vpPosMs = _wtoi64(buf); ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
        } else {   // reached the end → reset to the play state
          std::string ended = g_vpUrl;
          ::mciSendStringW(L"close allinevoice", nullptr, 0, nullptr);
          g_vpPlaying = false; g_vpUrl.clear(); g_vpPosMs = 0; ::KillTimer(hwnd, 5); ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
          // Media Controlling → Continuous playback: chain to the next voice note.
          if (set::prefBool("media::Continuous playback", true)) {
            for (size_t i = 0; i + 1 < g_voiceHit.size(); ++i)
              if (g_voiceHit[i].url == ended) { voiceToggle(hwnd, g_voiceHit[i + 1].url, g_voiceHit[i + 1].durMs); break; }
          }
        }
        return true;
      }
      if (wp == 4) {   // voice-recording elapsed refresh + hard cap
        if (g_recording) {
          if ((long long)(::GetTickCount64() - g_recStartTick) >= (long long)kMaxRecSec * 1000) finishVoiceRecord(hwnd, true);
          else ::InvalidateRect(hwnd, &g_composeR, FALSE);
        }
        return true;
      }
      if (wp == 3) {   // video frame tick (up to ~60fps)
        if (g_callGroup && g_callFull) {
          // Repaint the stage ONLY when a pixel actually changed: a new video
          // frame landed, an animation is mid-flight, hover moved, or the
          // elapsed-timer second rolled over. Skipping identical frames halves
          // the paint load (camera is 30fps, tick is 60) and idles near zero.
          static unsigned long long s_frames = ~0ULL; static int s_sec = -1, s_hot = -2;
          ULONGLONG now = ::GetTickCount64();
          unsigned long long ft = lk::framesTick();
          bool anims =
              (g_gcStageTick && now - g_gcStageTick < 260) ||
              (g_gcMenuTick && now - g_gcMenuTick < 220) || (g_gcMenuClose && now - g_gcMenuClose < 200) ||
              (g_gcAddTick && now - g_gcAddTick < 240) || (g_gcAddClose && now - g_gcAddClose < 220) ||
              (g_gcPressTick && now - g_gcPressTick < 240);
          if (!anims) for (auto& kv : g_gcTileTick) if (now - kv.second < 300) { anims = true; break; }
          int sec = (int)((g_callStartTick ? now - g_callStartTick : 0) / 1000);
          if (anims || ft != s_frames || sec != s_sec || g_gcHot != s_hot) {
            s_frames = ft; s_sec = sec; s_hot = g_gcHot;
            ::InvalidateRect(hwnd, nullptr, FALSE);
          }
        } else ::InvalidateRect(hwnd, &g_callCardR, FALSE);
        return true;
      }
      if (wp == 7) {   // status-label fade ticker (self-stops after the crossfade)
        if (g_msgStatusR.right > g_msgStatusR.left) ::InvalidateRect(hwnd, &g_msgStatusR, FALSE);
        if (::GetTickCount64() - g_statusTick > 320) ::KillTimer(hwnd, 7);
        return true;
      }
      if (wp == PLUS_POLL_TIMER) {   // Paddle checkout open in browser → poll status
        if (!g_plusCheckoutPending || ++g_plusPolls > 75) {   // ~5 min at 4s
          g_plusCheckoutPending = false; g_plusPolls = 0;
          ::KillTimer(hwnd, PLUS_POLL_TIMER);
        } else {
          std::thread([hwnd] {
            alline::PlusStatus s = g_api.plus_status();
            if (s.ok && g_mainHwnd) ::PostMessageW(g_mainHwnd, WM_APP_PLUSSTATUS, 0, (LPARAM)new alline::PlusStatus(s));
          }).detach();
        }
        return true;
      }
      if (wp == 8) {   // Privacy: clear clipboard after copy (one-shot)
        ::KillTimer(hwnd, 8);
        // Only wipe if the clipboard still holds exactly what we copied, so a
        // later copy of something else is never destroyed.
        if (!g_clipGuardText.empty() && clipGet(hwnd) == g_clipGuardText && ::OpenClipboard(hwnd)) {
          ::EmptyClipboard(); ::CloseClipboard();
        }
        g_clipGuardText.clear();
        return true;
      }
      if (wp == 1) { g_caretOn = !g_caretOn;
        if (g_ageVerifyOpen) ::InvalidateRect(hwnd, &g_agePanelR, FALSE);   // blink the DOB field caret
        else if (g_callState == CallState::Active) ::InvalidateRect(hwnd, nullptr, FALSE);   // tick the call timer
        else ::InvalidateRect(hwnd, g_newChatOpen ? &g_ncSearchR : &g_composeR, FALSE);
        if (g_eventBannerR.right > g_eventBannerR.left) {   // live countdown
          if (nearestUpcomingEvent()) ::InvalidateRect(hwnd, &g_eventBannerR, FALSE);
          else { layoutHome(hwnd); g_laidDirty = true; ::InvalidateRect(hwnd, nullptr, FALSE); }   // event passed → reclaim the strip
        }
        // Refresh the status strip when the newest own message is pending/unread
        // (drives the 5s Queued transition + Read updates when nothing else repaints).
        if (g_navView == Nav::Chats && g_selChat >= 0 && g_selChat < (int)g_chats.size() && !g_msgs.empty()) {
          const alline::Message& mb = g_msgs.back();
          if (_wcsicmp(widen(mb.sender).c_str(), g_me.c_str()) == 0 && (mb.id.rfind("local-", 0) == 0 || mb.readAt.empty())) {
            RECT strip = { g_mainR.left, g_msgViewR.bottom - S(64), g_mainR.right, g_msgViewR.bottom };
            ::InvalidateRect(hwnd, &strip, FALSE);
          }
        } }
      if (wp == 2) {
        // The server rate-limits authed REST at 120 req/min per IP. New messages
        // arrive over the WebSocket in real time, so this fallback poll must stay
        // sparse — polling /messages + /devices every 2s (≈60/min) left no budget
        // and any incoming message's follow-up fetch got 429'd. Poll /messages
        // only when the socket is down (fast) or as an occasional safety net;
        // poll device status slowly.
        static unsigned pollTick = 0; ++pollTick;
        if (pollTick == 1 || pollTick % 8 == 0) pollDevices(hwnd);   // device status ~every 16s
        bool sockUp = g_sock.connected();
        if (!e2eGated() && g_selChat >= 0 && !g_loadingMsgs && (!sockUp || pollTick % 10 == 0))
          loadMessages(hwnd, g_selChat);
        // Waiting on an outgoing message request → poll /chats so the composer
        // unlocks in ~real time the moment the recipient accepts.
        if (!e2eGated() && selChatAwaitingApproval() && !g_loadingChats) loadChats(hwnd);
      }
      return true;
    case WM_MOUSEWHEEL: {
      // WM_MOUSEWHEEL carries SCREEN coords — convert to client to hit-test panes.
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) }; ::ScreenToClient(hwnd, &pt);
      // Proportional to the raw delta (not integer notches) so high-resolution
      // trackpads scroll smoothly instead of truncating small deltas to zero.
      int step = ::MulDiv(GET_WHEEL_DELTA_WPARAM(wp), S(58), WHEEL_DELTA);
      if (g_callGroup && g_callFull && g_callState == CallState::Active) {  // stage is modal
        if (g_gcAddOpen && ::PtInRect(&g_gcAddPanelR, pt)) {                // scroll the picker
          int before = g_gcAddScroll;
          g_gcAddScroll -= step;
          if (g_gcAddScroll < 0) g_gcAddScroll = 0;
          if (g_gcAddScroll > g_gcAddMaxScroll) g_gcAddScroll = g_gcAddMaxScroll;
          if (g_gcAddScroll != before) ::InvalidateRect(hwnd, &g_gcAddPanelR, FALSE);
        }
        return true;
      }
      if (g_profileOpen && ::PtInRect(&g_pfPanelR, pt)) {           // profile panel
        int before = g_pfScroll;
        g_pfScroll -= step; if (g_pfScroll < 0) g_pfScroll = 0; if (g_pfScroll > g_pfMaxScroll) g_pfScroll = g_pfMaxScroll;
        if (g_pfScroll != before) ::InvalidateRect(hwnd, &g_pfPanelR, FALSE);
        return true;
      }
      if (g_navView == Nav::You && ::PtInRect(&g_mainR, pt)) {      // You / devices page
        int before = g_youScroll;
        g_youScroll -= step; if (g_youScroll < 0) g_youScroll = 0; if (g_youScroll > g_youMaxScroll) g_youScroll = g_youMaxScroll;
        if (g_youScroll != before) ::InvalidateRect(hwnd, &g_mainR, FALSE);
        return true;
      }
      if (g_navView == Nav::Settings && ::PtInRect(&g_sideR, pt)) {  // Settings column (sidebar)
        int before = g_setScroll;
        g_setScroll -= step; if (g_setScroll < 0) g_setScroll = 0; if (g_setScroll > g_setMaxScroll) g_setScroll = g_setMaxScroll;
        if (g_setScroll != before) ::InvalidateRect(hwnd, &g_sideR, FALSE);
        return true;
      }
      if (g_newChatOpen && ::PtInRect(&g_sideR, pt)) {              // new-chat contact list
        int before = g_ncScroll;
        g_ncScroll -= step;                                         // wheel-up → toward top
        layoutHome(hwnd);
        if (g_ncScroll != before) ::InvalidateRect(hwnd, &g_sideR, FALSE);
      } else if (g_addMemOpen && ::PtInRect(&g_sideR, pt)) {        // add-member contact list
        int before = g_amScroll;
        g_amScroll -= step;
        layoutHome(hwnd);
        if (g_amScroll != before) ::InvalidateRect(hwnd, &g_sideR, FALSE);
      } else if (::PtInRect(&g_sideR, pt) && pt.y > g_sideHdrR.bottom) {   // conversation list
        int before = g_sideScroll;
        g_sideScroll -= step;                                       // wheel-up → toward top
        layoutHome(hwnd);
        if (g_sideScroll != before) {
          RECT lst = { g_sideR.left, g_sideHdrR.bottom + S(53), g_sideR.right, g_railR.bottom };
          ::InvalidateRect(hwnd, &lst, FALSE);
        }
      } else {                                                      // message thread
        int before = g_msgScroll; bool grew = false;
        g_msgScroll += step;                                        // wheel-up → older
        if (g_msgScroll < 0) g_msgScroll = 0;
        if (g_msgScroll >= g_msgMaxScroll) {
          g_msgScroll = g_msgMaxScroll;
          // Reached the top of the loaded window → reveal 50 older messages.
          if (g_msgWindow < (int)g_msgs.size()) { g_msgWindow += 50; g_laidDirty = true; grew = true; }
        }
        if (g_msgScroll != before || grew) ::InvalidateRect(hwnd, &g_msgViewR, FALSE);
      }
      return true;
    }
    case WM_MOUSEMOVE: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      if (g_setSliderDrag) { setSliderFromX(hwnd, pt.x); return true; }
      if (g_callGroup && g_callFull && g_callState == CallState::Active) {   // stage hover
        if (g_gcAddOpen && ::PtInRect(&g_gcAddPanelR, pt)) {   // "Add people" popup row hover
          int hotAdd = -1;
          for (int i = 0; i < (int)g_gcAddRowR.size(); ++i) if (::PtInRect(&g_gcAddRowR[i], pt)) { hotAdd = i; break; }
          g_gcAddHotRow = hotAdd;   // the 60fps stage tick repaints; no invalidate needed
          ::SetCursor(::LoadCursorW(nullptr, hotAdd >= 0 ? IDC_HAND : IDC_ARROW));
          return true;
        }
        int hot = -1;
        const RECT* br[7] = { &g_callMuteR, &g_callCamR, &g_gcShareR, &g_gcAddR, &g_gcMoreR, &g_callHangupR, &g_gcMinR };
        for (int i = 0; i < 7; ++i) if (::PtInRect(br[i], pt)) { hot = i; break; }
        g_gcHot = hot;   // the 60fps stage tick repaints; no invalidate needed
        ::SetCursor(::LoadCursorW(nullptr, hot >= 0 ? IDC_HAND : IDC_ARROW));
        return true;
      }
      if (g_profileOpen && ::PtInRect(&g_pfPanelR, pt)) {   // profile-panel hover
        int ht = -1; for (int i = 0; i < 4; ++i) if (::PtInRect(&g_pfTileR[i], pt)) { ht = i; break; }
        bool hand = (ht >= 0) || ::PtInRect(&g_pfCloseR, pt);
        if (!hand) for (auto& r : g_pfMediaR) if (::PtInRect(&r, pt)) { hand = true; break; }
        if (!hand) for (auto& r : g_pfMemberRmR) if (r.right > r.left && ::PtInRect(&r, pt)) { hand = true; break; }
        if (!hand) for (auto& r : g_pfEventRmR) if (r.right > r.left && ::PtInRect(&r, pt)) { hand = true; break; }
        if (!hand && g_pfAddEventR.right > g_pfAddEventR.left && ::PtInRect(&g_pfAddEventR, pt)) hand = true;
        if (!hand && g_pfLinkCopyR.right > g_pfLinkCopyR.left && ::PtInRect(&g_pfLinkCopyR, pt)) hand = true;
        if (!hand && g_pfSetAdminR.right > g_pfSetAdminR.left && ::PtInRect(&g_pfSetAdminR, pt)) hand = true;
        if (!hand && g_pfSetApprovalR.right > g_pfSetApprovalR.left && ::PtInRect(&g_pfSetApprovalR, pt)) hand = true;
        if (!hand && g_ebCamR.right > g_ebCamR.left && ::PtInRect(&g_ebCamR, pt)) hand = true;
        ::SetCursor(::LoadCursorW(nullptr, hand ? IDC_HAND : IDC_ARROW));
        if (ht != g_pfHoverTile) { g_pfHoverTile = ht; ::InvalidateRect(hwnd, &g_pfPanelR, FALSE); }
        return true;
      }
      if (g_composeDragging) {   // drag-select text in the compose field
        int idx = composeCaretFromPoint(pt);
        g_composeCaret = idx; g_composeSel = (idx == g_composeDragAnchor) ? -1 : g_composeDragAnchor;
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_composeR, FALSE); return true;
      }
      if (g_navView == Nav::Settings && ::PtInRect(&g_sideR, pt)) {   // hand cursor over clickable rows
        bool hand = ::PtInRect(&g_setBackR, pt) || ::PtInRect(&g_setSearchR, pt);
        RECT newHot{};
        if (!hand) for (auto& sh : g_shits) if (::PtInRect(&sh.r, pt)) { hand = true; newHot = sh.r; break; }
        if (!hand) for (auto& sl : g_ssliders) if (::PtInRect(&sl.track, pt)) { hand = true; break; }
        ::SetCursor(::LoadCursorW(nullptr, hand ? IDC_HAND : IDC_ARROW));
        if (!::EqualRect(&newHot, &g_setHotR)) { g_setHotR = newHot; ::InvalidateRect(hwnd, &g_sideR, FALSE); }
        return true;
      } else if (g_navView == Nav::Settings && (g_setHotR.left || g_setHotR.top || g_setHotR.right || g_setHotR.bottom)) {
        // Cursor moved within the window but off the settings content pane
        // (e.g. onto the nav rail) — drop the stale row highlight.
        g_setHotR = RECT{}; ::InvalidateRect(hwnd, &g_sideR, FALSE);
      }
      if (g_menuOpen) {   // hover-highlight the action menu
        int h = -1; for (int i = 0; i < (int)g_menuItemR.size(); ++i) if (::PtInRect(&g_menuItemR[i], pt)) { h = i; break; }
        ::SetCursor(::LoadCursorW(nullptr, h >= 0 ? IDC_HAND : IDC_ARROW));
        if (h != g_menuHover) { g_menuHover = h; ::InvalidateRect(hwnd, nullptr, FALSE); }
        return true;
      }
      if (g_fwdOpen) {    // hover-highlight the forward picker
        int h = -1; for (size_t i = 0; i < g_fwdRowR.size(); ++i) if (::PtInRect(&g_fwdRowR[i], pt)) { h = (int)i; break; }
        ::SetCursor(::LoadCursorW(nullptr, h >= 0 ? IDC_HAND : IDC_ARROW));
        if (h != g_fwdHover) { g_fwdHover = h; ::InvalidateRect(hwnd, &g_fwdPanelR, FALSE); }
        return true;
      }
      if (g_callDrag) {   // dragging the floating call card
        g_callCardX = pt.x - g_callDragOff.x; g_callCardY = pt.y - g_callDragOff.y;
        layoutCall(hwnd); ::SetCursor(::LoadCursorW(nullptr, IDC_SIZEALL)); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      if (g_callState != CallState::Idle && ::PtInRect(&g_callCardR, pt)) {
        int hotBtn = callBtnIndexHit(pt);
        ::SetCursor(::LoadCursorW(nullptr, hotBtn >= 0 ? IDC_HAND : IDC_SIZEALL));
        if (hotBtn != g_callBtnHot) { g_callBtnHot = hotBtn; ::InvalidateRect(hwnd, &g_callCardR, FALSE); }
        return true;
      }
      bool onRow = false; for (auto& r : g_chatRowR) if (::PtInRect(&r, pt)) { onRow = true; break; }
      bool onRail = ::PtInRect(&g_logoBtnR, pt) != 0; for (auto& r : g_railBtnR) if (::PtInRect(&r, pt)) { onRail = true; break; }
      for (auto& r : g_altRowR) if (::PtInRect(&r, pt)) { onRow = true; break; }
      bool onVoice = false; for (auto& vh : g_voiceHit) if (::PtInRect(&vh.r, pt)) { onVoice = true; break; }
      bool onMedia = false; for (auto& mh : g_mediaHit) if (::PtInRect(&mh.r, pt)) { onMedia = true; break; }
      bool onCreate = g_createOpen && (::PtInRect(&g_crBackR, pt) || (!g_crDone && (::PtInRect(&g_crAvatarR, pt) || (!g_createEditMode && (::PtInRect(&g_crPubR, pt) || ::PtInRect(&g_crPrivR, pt))) || ::PtInRect(&g_crSubmitR, pt))) || (g_crDone && (::PtInRect(&g_crCopyR, pt) || ::PtInRect(&g_crOpenR, pt))));
      bool onNewMenu = g_newMenuOpen && (::PtInRect(&g_nmGroupR, pt) || ::PtInRect(&g_nmChannelR, pt));
      bool onAddMem = g_addMemOpen && (::PtInRect(&g_amBackR, pt) || ::PtInRect(&g_amAddBtnR, pt) || (g_amFound && ::PtInRect(&g_amResultR, pt)) || [&]{ for (auto& r : g_amRowR) if (::PtInRect(&r, pt)) return true; return false; }());
      bool onAddEvent = g_addEventOpen && (::PtInRect(&g_evBackR, pt) || ::PtInRect(&g_evSubmitR, pt) || ::PtInRect(&g_evBannerPickR, pt));
      bool onBanner = (g_eventBannerCloseR.right > g_eventBannerCloseR.left) && ::PtInRect(&g_eventBannerCloseR, pt);
      bool onNewChat = g_newChatOpen && [&]{ for (auto& r : g_ncRowR) if (::PtInRect(&r, pt)) return true; return false; }();
      bool onAttachMenu = g_attachMenuOpen && (::PtInRect(&g_attachItemR[0], pt) || ::PtInRect(&g_attachItemR[1], pt));
      bool hand = onRow || onRail || onVoice || onMedia || onCreate || onNewMenu || onAddMem || onAddEvent || onBanner || onNewChat || onAttachMenu || ::PtInRect(&g_sendR, pt) || ::PtInRect(&g_callR, pt) ||
                  ::PtInRect(&g_videoR, pt) || ::PtInRect(&g_newChatR, pt) || ::PtInRect(&g_newGroupR, pt) ||
                  ::PtInRect(&g_attachR, pt) || (g_navView == Nav::You && ::PtInRect(&g_youLogoutR, pt));
      bool ibeam = !g_recording && (::PtInRect(&g_composeR, pt) != 0 || (g_createOpen && !g_crDone && (::PtInRect(&g_crNameR, pt) || ::PtInRect(&g_crDescR, pt)))
                  || (g_addMemOpen && ::PtInRect(&g_amSearchR, pt)) || (g_addEventOpen && (::PtInRect(&g_evTitleR, pt) || ::PtInRect(&g_evWhenR, pt))));
      ::SetCursor(::LoadCursorW(nullptr, ibeam ? IDC_IBEAM : (hand ? IDC_HAND : IDC_ARROW)));
      // Chat-list row hover — separate from the cursor-shape check above so a
      // change here only ever invalidates the sidebar strip, not the window.
      { int hotRow = -1;
        if (g_navView == Nav::Chats) for (int i = 0; i < (int)g_chatRowR.size(); ++i) if (::PtInRect(&g_chatRowR[i], pt)) { hotRow = i; break; }
        if (hotRow != g_sideHotRow) { g_sideHotRow = hotRow; ::InvalidateRect(hwnd, &g_sideR, FALSE); } }
      { int hotAlt = -1;
        if (g_navView == Nav::Contacts || g_navView == Nav::Communities)
          for (int i = 0; i < (int)g_altRowR.size(); ++i) if (::PtInRect(&g_altRowR[i], pt)) { hotAlt = i; break; }
        if (hotAlt != g_altHotRow) { g_altHotRow = hotAlt; ::InvalidateRect(hwnd, &g_sideR, FALSE); } }
      { int hotNc = -1;
        if (g_newChatOpen) for (int i = 0; i < (int)g_ncRowR.size(); ++i) if (::PtInRect(&g_ncRowR[i], pt)) { hotNc = i; break; }
        if (hotNc != g_ncHotRow) { g_ncHotRow = hotNc; ::InvalidateRect(hwnd, &g_sideR, FALSE); } }
      { int hotAm = -1;
        if (g_addMemOpen) for (int i = 0; i < (int)g_amRowR.size(); ++i) if (::PtInRect(&g_amRowR[i], pt)) { hotAm = i; break; }
        if (hotAm != g_amHotRow) { g_amHotRow = hotAm; ::InvalidateRect(hwnd, &g_sideR, FALSE); } }
      { int hotAt = -1;
        if (g_attachMenuOpen) for (int i = 0; i < 2; ++i) if (::PtInRect(&g_attachItemR[i], pt)) { hotAt = i; break; }
        if (hotAt != g_attachHotItem) { g_attachHotItem = hotAt; ::InvalidateRect(hwnd, &g_attachMenuR, FALSE); } }
      { int hotNm = -1;
        if (g_newMenuOpen) { if (::PtInRect(&g_nmGroupR, pt)) hotNm = 0; else if (::PtInRect(&g_nmChannelR, pt)) hotNm = 1; }
        if (hotNm != g_nmHotItem) { g_nmHotItem = hotNm; ::InvalidateRect(hwnd, &g_sideR, FALSE); } }
      return true;
    }
    case WM_RBUTTONDOWN: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      if (g_callGroup && g_callFull && g_callState == CallState::Active) return true;   // stage is modal
      if (g_menuOpen) { closeMsgMenu(hwnd); return true; }
      for (auto& mh : g_msgHitRects) if (::PtInRect(&mh.r, pt)) { openMsgMenu(hwnd, mh.msgIdx, pt); return true; }
      return true;
    }
    case WM_LBUTTONDOWN: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      ::SetFocus(hwnd);
      if (g_ageVerifyOpen) {   // age-verification modal
        if (::PtInRect(&g_ageOkR, pt)) { submitAgeVerify(hwnd); return true; }
        if (::PtInRect(&g_ageCancelR, pt)) { closeAgeVerify(hwnd); return true; }
        return true;   // swallow everything else (modal)
      }
      if (g_menuOpen) {   // right-click action menu is modal
        for (int i = 0; i < (int)g_menuItemR.size(); ++i) if (::PtInRect(&g_menuItemR[i], pt)) { doMsgAction(hwnd, g_menuItems[i].action); return true; }
        closeMsgMenu(hwnd); return true;
      }
      if (g_fwdOpen) {    // forward chat-picker is modal
        for (size_t i = 0; i < g_fwdRowR.size(); ++i) if (::PtInRect(&g_fwdRowR[i], pt)) { doForward(hwnd, g_fwdMap[i]); return true; }
        if (!::PtInRect(&g_fwdPanelR, pt)) { g_fwdOpen = false; g_fwdPayload.clear(); ::InvalidateRect(hwnd, nullptr, FALSE); }
        return true;
      }
      if ((g_replyActive || g_editActive) && ::PtInRect(&g_replyCancelR, pt)) {   // ✕ cancels reply/edit
        bool wasEdit = g_editActive;
        g_replyActive = g_editActive = false; g_replyId.clear(); g_replySender.clear(); g_replyText.clear(); g_editId.clear();
        if (wasEdit) { g_compose.clear(); g_composeCaret = 0; }
        layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      if (hasPasteImg() && ::PtInRect(&g_pasteCancelR, pt)) {   // ✕ discards the pasted image
        clearPasteImg(); layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      // ── Full-screen group-call stage: modal below the caption bar. ──
      if (g_callGroup && g_callFull && g_callState == CallState::Active && pt.y >= g_capH) {
        if (g_gcAddOpen) {                       // "Add people" picker is on top
          if (::PtInRect(&g_gcAddCloseR, pt) || !::PtInRect(&g_gcAddPanelR, pt)) {
            g_gcAddOpen = false; g_gcAddClose = ::GetTickCount64();
            ::InvalidateRect(hwnd, nullptr, FALSE); return true;
          }
          for (size_t i = 0; i < g_gcAddRowR.size(); ++i) if (::PtInRect(&g_gcAddRowR[i], pt)) {
            int ci = g_gcAddMap[i];
            if (ci >= 0 && ci < (int)g_chats.size()) {
              std::string user = g_chats[ci].name, gid = g_callChatId;
              std::thread([hwnd, user, gid]() {   // add to the group off-thread → GCADD
                alline::GroupDetail gd = g_api.add_group_members(gid, { user });
                ::PostMessageW(hwnd, WM_APP_GCADD, gd.id.empty() ? 0 : 1, (LPARAM)new std::string(user));
              }).detach();
              g_gcAddOpen = false; g_gcAddClose = ::GetTickCount64();
              g_status = L"Adding " + widen(user) + L"\x2026"; g_statusError = false;
              ::InvalidateRect(hwnd, nullptr, FALSE);
            }
            return true;
          }
          return true;
        }
        if (g_gcMenuOpen) {                      // 3-dot menu
          if (::PtInRect(&g_gcMenuItemR[0], pt)) { g_gcMenuOpen = false; g_gcMenuClose = ::GetTickCount64(); g_gcAddOpen = true; g_gcAddScroll = 0; g_gcAddTick = g_gcMenuClose; ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
          if (::PtInRect(&g_gcMenuItemR[1], pt)) { g_gcMenuOpen = false; g_callFull = false; ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
          if (::PtInRect(&g_gcMenuItemR[2], pt)) { g_gcMenuOpen = false; hangupCall(hwnd); return true; }
          g_gcMenuOpen = false; g_gcMenuClose = ::GetTickCount64(); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
        }
        auto press = [](int idx) { g_gcPress = idx; g_gcPressTick = ::GetTickCount64(); };
        if (::PtInRect(&g_gcMinR, pt))     { press(6); g_callFull = false; ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
        if (::PtInRect(&g_callHangupR, pt)) { press(5); hangupCall(hwnd); return true; }
        if (::PtInRect(&g_callMuteR, pt))  { press(0); g_callMuted = !g_callMuted; lk::setMicEnabled(!g_callMuted); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
        if (::PtInRect(&g_callCamR, pt)) {
          press(1);
          g_callCamOff = !g_callCamOff;
          lk::setCameraEnabled(!g_callCamOff);
          if (!g_callCamOff) { g_callVideo = true; ::SetTimer(hwnd, 3, 16, nullptr); }
          ::InvalidateRect(hwnd, nullptr, FALSE); return true;
        }
        if (::PtInRect(&g_gcShareR, pt)) {       // toggle native screen share
          press(2);
          if (lk::isScreenSharing()) lk::setScreenShareEnabled(false);
          else if (lk::setScreenShareEnabled(true)) ::SetTimer(hwnd, 3, 16, nullptr);
          else { g_status = L"Screen sharing is unavailable right now."; g_statusError = true; }
          ::InvalidateRect(hwnd, nullptr, FALSE); return true;
        }
        if (::PtInRect(&g_gcAddR, pt))  { press(3); g_gcAddOpen = true; g_gcAddScroll = 0; g_gcAddTick = ::GetTickCount64(); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
        if (::PtInRect(&g_gcMoreR, pt)) { press(4); g_gcMenuOpen = true; g_gcMenuTick = ::GetTickCount64(); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
        return true;   // stage swallows every other click below the caption
      }
      if (g_callState != CallState::Idle && ::PtInRect(&g_callCardR, pt)) {  // floating card (non-modal)
        if (g_callGroup && g_callState == CallState::Active && ::PtInRect(&g_gcExpandR, pt)) {
          g_callFull = true; g_gcStageTick = ::GetTickCount64();   // back to the stage (animated)
          ::SetTimer(hwnd, 3, 16, nullptr);
          ::InvalidateRect(hwnd, nullptr, FALSE); return true;
        }
        if (g_callState == CallState::Incoming) {
          if (::PtInRect(&g_callAcceptR, pt)) { acceptIncoming(hwnd); return true; }
          if (::PtInRect(&g_callDeclineR, pt)) { declineIncoming(hwnd); return true; }
        } else {
          if (::PtInRect(&g_callHangupR, pt)) { hangupCall(hwnd); return true; }
          if (::PtInRect(&g_callMuteR, pt)) {
            g_callMuted = !g_callMuted;
            if (g_callGroup) lk::setMicEnabled(!g_callMuted); else rtc::setMuted(g_callMuted);
            ::InvalidateRect(hwnd, &g_callCardR, FALSE); return true;
          }
          if (g_callVideo && ::PtInRect(&g_callCamR, pt)) {
            g_callCamOff = !g_callCamOff;
            if (g_callGroup) lk::setCameraEnabled(!g_callCamOff);
            else {
              rtc::setCameraEnabled(!g_callCamOff);
              callEmit("camera_toggle", std::string("\"enabled\":") + (g_callCamOff ? "false" : "true"));
            }
            ::InvalidateRect(hwnd, &g_callCardR, FALSE); return true;
          }
        }
        // Not on a button → grab the card to drag it.
        g_callDrag = true; g_callDragOff = { pt.x - g_callCardR.left, pt.y - g_callCardR.top }; ::SetCapture(hwnd);
        return true;
      }
      if (::PtInRect(&g_logoBtnR, pt)) {  // toggle the nav rail (collapsed ⇄ labeled)
        g_railExpanded = !g_railExpanded; layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      // Nav rail → switch views.
      for (int i = 0; i < (int)g_railBtnR.size(); ++i) if (::PtInRect(&g_railBtnR[i], pt)) {
        if ((Nav)i != g_navView) { g_navView = (Nav)i; g_composeActive = false; g_profileOpen = false;
          g_newMenuOpen = false; g_createOpen = false; g_newChatOpen = false; g_addMemOpen = false; g_addEventOpen = false; layoutHome(hwnd);
          if (g_navView == Nav::You) { g_devMsg.clear(); g_youScroll = 0; pollDevices(hwnd); }
          if (g_navView == Nav::Settings) { g_setRoute.clear(); g_setOptionTitle.clear(); g_setSearch.clear(); g_setSearchCaret = 0; g_setSearchActive = false; g_setScroll = 0; }
          ::InvalidateRect(hwnd, nullptr, FALSE); }
        return true;
      }
      if (g_navView == Nav::You) {
        if (::PtInRect(&g_youLogoutR, pt)) { doLogout(hwnd); return true; }   // sign out
        for (auto& a : g_devActions) if (::PtInRect(&a.r, pt)) {              // approve / revoke a device
          g_devMsg = (a.kind == 1) ? L"Approving\x2026" : L"Revoking\x2026";
          deviceAction(hwnd, a.deviceId, a.kind, std::string());
          ::InvalidateRect(hwnd, nullptr, FALSE); return true;
        }
      }
      // Contacts / Communities rows → open that chat.
      if (g_navView == Nav::Contacts || g_navView == Nav::Communities) {
        for (int i = 0; i < (int)g_altRowR.size(); ++i) if (::PtInRect(&g_altRowR[i], pt)) {
          g_navView = Nav::Chats; layoutHome(hwnd); selectChat(hwnd, g_altMap[i]); return true;
        }
        return true;
      }
      if (g_navView == Nav::Settings && ::PtInRect(&g_sideR, pt)) {
        // Back button (option → detail → main list).
        if ((g_setRoute.size() || g_setOptionTitle.size()) && ::PtInRect(&g_setBackR, pt)) {
          if (!g_setOptionTitle.empty()) g_setOptionTitle.clear(); else g_setRoute.clear();
          g_setSearch.clear(); g_setSearchCaret = 0; g_setSearchActive = false; g_setScroll = 0;
          ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
        // Blocked-contacts Unblock buttons.
        if (g_setRoute == "blocked") {
          for (size_t i = 0; i < g_blockedUnbR.size(); ++i) if (::PtInRect(&g_blockedUnbR[i], pt)) {
            std::string u = g_blockedUnbMap[i];
            g_blockedList.erase(std::remove(g_blockedList.begin(), g_blockedList.end(), u), g_blockedList.end());
            unblockUser(hwnd, u);
            ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
          }
        }
        // Focus / blur the detail search field.
        bool searchable = (!g_setRoute.empty() && g_setOptionTitle.empty() && g_setRoute != "account" && g_setRoute != "blocked");
        bool wasSearch = g_setSearchActive;
        if (searchable && ::PtInRect(&g_setSearchR, pt)) {
          g_setSearchActive = true; g_composeActive = false; g_setSearchCaret = (int)g_setSearch.size(); resetCaretBlink(hwnd);
          ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
        g_setSearchActive = false; if (wasSearch) ::InvalidateRect(hwnd, &g_sideR, FALSE);
        // Slider tracks (begin a drag).
        for (auto& sl : g_ssliders) if (::PtInRect(&sl.track, pt)) {
          g_setSliderDrag = true; g_setDragSlider = sl; ::SetCapture(hwnd); setSliderFromX(hwnd, pt.x); return true;
        }
        // Everything else — rows, toggles, pickers.
        for (auto& sh : g_shits) if (::PtInRect(&sh.r, pt)) {
          switch (sh.kind) {
            case SH_ROUTE:
              if (sh.a == "devices") { g_navView = Nav::You; g_devMsg.clear(); g_youScroll = 0; layoutHome(hwnd); pollDevices(hwnd); }
              else { g_setRoute = sh.a; g_setOptionTitle.clear(); g_setSearch.clear(); g_setSearchCaret = 0; g_setSearchActive = false; g_setScroll = 0; }
              ::InvalidateRect(hwnd, nullptr, FALSE); return true;
            case SH_TOGGLE:
              if (sh.a == "media::Show 18+ content") {   // gate ON behind age verification
                if (sh.b == "1") set::prefSet(sh.a, "0");             // turning off — always allowed
                else if (isAgeVerified()) set::prefSet(sh.a, "1");    // already verified
                else { openAgeVerify(hwnd); return true; }           // must verify first
                g_laidDirty = true; g_rowBmp.clear(); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
              }
              g_toggleAnims[sh.a] = { ::GetTickCount64(), sh.b == "1" };
              ::SetTimer(hwnd, 9, 16, nullptr);
              set::prefSet(sh.a, sh.b == "1" ? "0" : "1");
              if (sh.a == "privacy::Prevent screen capture") { applyScreenCaptureGuard(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
              if (sh.a == "privacy::Notify my devices when opened") { g_notifyOnOpen = set::prefBool(sh.a, true); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
              if (sh.a == "personalization::Dark mode" || sh.a == "personalization::Increase contrast") { applyTheme(); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
              if (set::affectsAppearance(sh.a)) { applyPersonalization(); layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
              ::InvalidateRect(hwnd, &g_sideR, FALSE);
              if (set::affectsMessages(sh.a)) { g_laidDirty = true; ::InvalidateRect(hwnd, &g_mainR, FALSE); } return true;
            case SH_OPT: g_setOptionTitle = widen(sh.b); g_setScroll = 0; ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
            case SH_OPTPICK: set::prefSet(sh.a, sh.b);
              if (sh.a == "notifications::Notification sound" || sh.a == "notifications::Ringtone")
                playSoundFile(soundBase(widen(sh.b)), false);   // preview the picked sound
              ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
            case SH_ACCENT: set::prefSet("accent", sh.b); applyAccent(); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
            case SH_WALL: set::prefSet("wallpaper", sh.b); applyWallpaper(); ::InvalidateRect(hwnd, &g_sideR, FALSE); ::InvalidateRect(hwnd, &g_mainR, FALSE); return true;
            case SH_CHOICE: set::prefSet(sh.a, sh.b);
              if (sh.a == "font") { applyPersonalization(); layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
              ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
            case SH_ACTION:
              if (sh.a == "devices") { g_navView = Nav::You; g_devMsg.clear(); g_youScroll = 0; layoutHome(hwnd); pollDevices(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); }
              else if (sh.a == "clearcache") {
                clearAppCache();
                g_status = L"Media cache cleared."; g_statusError = false;
                ::InvalidateRect(hwnd, nullptr, FALSE);
              }
              else if (sh.a == "clearchats") {
                clearChatCache();
                g_status = L"Chat cache cleared."; g_statusError = false;
                ::InvalidateRect(hwnd, nullptr, FALSE);
              }
              else if (sh.a == "opendownloads") {
                std::wstring d = downloadsDir(); ::CreateDirectoryW(d.c_str(), nullptr);
                ::ShellExecuteW(hwnd, L"open", d.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
              }
              else if (sh.a == "opendata") ::ShellExecuteW(hwnd, L"open", cacheDir().c_str(), nullptr, nullptr, SW_SHOWNORMAL);
              else if (sh.a == "blocked") { g_setRoute = "blocked"; g_setScroll = 0; loadBlockedList(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); }
              else if (sh.a == "plus_subscribe") {
                // Paddle checkout in the system browser. No secrets in the app;
                // Plus unlocks only after the backend verifies the webhook.
                std::thread([hwnd] {
                  std::string err;
                  std::string url = g_api.plus_checkout(&err);
                  if (!url.empty()) {
                    ::ShellExecuteW(nullptr, L"open", widen(url).c_str(), nullptr, nullptr, SW_SHOWNORMAL);
                    g_plusCheckoutPending = true; g_plusPolls = 0;
                    if (g_mainHwnd) ::SetTimer(g_mainHwnd, PLUS_POLL_TIMER, 4000, nullptr);
                  } else if (g_mainHwnd) {
                    const wchar_t* m = (err == "billing_unavailable")
                      ? L"Payments aren't open yet — Alline Plus is coming soon."
                      : L"Couldn't start checkout. Check your connection and try again.";
                    ::MessageBoxW(g_mainHwnd, m, L"Alline Plus", MB_OK | MB_ICONINFORMATION);
                  }
                  if (g_mainHwnd) ::InvalidateRect(g_mainHwnd, nullptr, FALSE);
                }).detach();
              }
              else if (sh.a == "plus_manage") {
                std::thread([] {
                  std::string url;
                  if (g_plus.provider == "paddle") url = g_api.plus_portal_url();
                  else if (g_plus.provider == "google") url = "https://play.google.com/store/account/subscriptions";
                  else if (g_plus.provider == "apple") url = "https://apps.apple.com/account/subscriptions";
                  if (!url.empty()) ::ShellExecuteW(nullptr, L"open", widen(url).c_str(), nullptr, nullptr, SW_SHOWNORMAL);
                  else if (g_mainHwnd) ::MessageBoxW(g_mainHwnd, L"Nothing to manage for this subscription type.", L"Alline Plus", MB_OK | MB_ICONINFORMATION);
                }).detach();
              }
              else if (sh.a == "plus_restore") {
                std::thread([] {
                  alline::PlusStatus s = g_api.plus_restore();
                  if (g_mainHwnd) {
                    if (s.ok) ::PostMessageW(g_mainHwnd, WM_APP_PLUSSTATUS, 0, (LPARAM)new alline::PlusStatus(s));
                    ::MessageBoxW(g_mainHwnd, s.plus ? L"Subscription restored ✦" : L"No previous purchases found for this account.", L"Alline Plus", MB_OK | MB_ICONINFORMATION);
                  }
                }).detach();
              }
              else if (sh.a.rfind("url:", 0) == 0) ::ShellExecuteW(hwnd, L"open", widen(sh.a.substr(4)).c_str(), nullptr, nullptr, SW_SHOWNORMAL);
              return true;
            case SH_LOGOUT: doLogout(hwnd); return true;
          }
        }
        return true;  // consume any other sidebar click
      }
      if (g_navView == Nav::Settings && g_setSearchActive) { g_setSearchActive = false; ::InvalidateRect(hwnd, &g_sideR, FALSE); }
      if (g_navView != Nav::Chats && g_navView != Nav::Settings) return true;  // You: inert (handled above)
      // Profile / info panel (overlays the left sidebar).
      if (g_profileOpen && ::PtInRect(&g_pfPanelR, pt)) {
        if (::PtInRect(&g_pfCloseR, pt)) { closeProfile(hwnd); return true; }
        for (size_t i = 0; i < g_pfMediaR.size(); ++i) if (::PtInRect(&g_pfMediaR[i], pt)) {
          const SharedMedia& sm = g_sharedMedia[i];
          // 18+ block: a covered image can't be opened.
          if (!sm.video && !show18Enabled() && !(g_mediaSensitive.count(sm.url) && g_mediaSensitive[sm.url] == 0)) return true;
          ::ShellExecuteW(hwnd, L"open", widen(absUrl(sm.url)).c_str(), nullptr, nullptr, SW_SHOWNORMAL); return true;
        }
        if (g_selChat >= 0 && g_selChat < (int)g_chats.size()) {
          const alline::Chat& pc = g_chats[g_selChat]; bool grp = pc.isGroup;
          // Remove a member (owner only — ✕ rects are empty for non-removable rows).
          for (size_t i = 0; i < g_pfMemberRmR.size(); ++i)
            if (g_pfMemberRmR[i].right > g_pfMemberRmR[i].left && ::PtInRect(&g_pfMemberRmR[i], pt)) {
              std::string gid = pc.id, mem = g_pfMemberUser[i]; g_grpBusy = true;
              std::thread([hwnd, gid, mem]() { auto r = g_api.remove_group_member(gid, mem);
                ::PostMessageW(hwnd, WM_APP_GRPACTION, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r)); }).detach();
              return true;
            }
          // Remove a countdown.
          for (size_t i = 0; i < g_pfEventRmR.size(); ++i)
            if (g_pfEventRmR[i].right > g_pfEventRmR[i].left && ::PtInRect(&g_pfEventRmR[i], pt)) {
              std::string gid = pc.id, eid = g_pfEventId[i];
              std::thread([hwnd, gid, eid]() { auto r = g_api.remove_group_event(gid, eid);
                ::PostMessageW(hwnd, WM_APP_GRPACTION, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r)); }).detach();
              return true;
            }
          if (grp && g_pfAddEventR.right > g_pfAddEventR.left && ::PtInRect(&g_pfAddEventR, pt)) { openAddEvent(hwnd); return true; }
          // Change the countdown-banner background image (owner/editor).
          if (g_ebCamR.right > g_ebCamR.left && ::PtInRect(&g_ebCamR, pt)) { pickChatBanner(hwnd); return true; }
          // Invite-link Copy (channels / public groups).
          if (g_pfLinkCopyR.right > g_pfLinkCopyR.left && ::PtInRect(&g_pfLinkCopyR, pt)) {
            clipSet(hwnd, L"https://u.allinechat.com/join/" + widen(g_gd.inviteCode));
            g_status = L"Invite link copied"; g_statusError = false; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
          }
          // Settings toggles (creator only) → POST /groups/settings (optimistic).
          if (g_pfSetAdminR.right > g_pfSetAdminR.left && ::PtInRect(&g_pfSetAdminR, pt)) {
            std::string gid = pc.id; bool admin = !g_gd.adminOnly, appr = g_gd.requireApproval; g_gd.adminOnly = admin;
            std::thread([hwnd, gid, admin, appr]() { auto r = g_api.update_group_settings(gid, admin, appr);
              ::PostMessageW(hwnd, WM_APP_GRPACTION, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r)); }).detach();
            ::InvalidateRect(hwnd, &g_pfPanelR, FALSE); return true;
          }
          if (g_pfSetApprovalR.right > g_pfSetApprovalR.left && ::PtInRect(&g_pfSetApprovalR, pt)) {
            std::string gid = pc.id; bool admin = g_gd.adminOnly, appr = !g_gd.requireApproval; g_gd.requireApproval = appr;
            std::thread([hwnd, gid, admin, appr]() { auto r = g_api.update_group_settings(gid, admin, appr);
              ::PostMessageW(hwnd, WM_APP_GRPACTION, r.ok ? 1 : 0, (LPARAM)new alline::GroupDetail(r)); }).detach();
            ::InvalidateRect(hwnd, &g_pfPanelR, FALSE); return true;
          }
          if (!grp && g_pfSecR.right > g_pfSecR.left && ::PtInRect(&g_pfSecR, pt)) {
            loadSecurityInfo(hwnd, pc.name, true);
            return true;
          }
          for (int i = 0; i < 4; ++i) if (::PtInRect(&g_pfTileR[i], pt)) {
            auto toggleMute = [&]{ std::string k = lcstr(pc.name); bool nowMuted = !peerMuted(pc.name);
              if (nowMuted) g_muteUntil[k] = ::GetTickCount64() + 315360000000ULL; else g_muteUntil.erase(k);
              std::string cid = pc.id; std::thread([cid, nowMuted]() { g_api.set_chat_muted(cid, nowMuted); }).detach();
              std::wstring who = pc.isChannel ? L"this channel" : (pc.isGroup ? L"this group" : widen(pc.displayName.empty() ? pc.name : pc.displayName));
              pushLocalNotice(hwnd, nowMuted ? (L"You silenced notifications for " + who) : (L"You unmuted " + who));
              ::InvalidateRect(hwnd, &g_pfPanelR, FALSE); };
            if (!grp) {
              if (i == 0) startOutgoingCall(hwnd, false);
              else if (i == 1) startOutgoingCall(hwnd, true);
              else if (i == 2) toggleMute();
              else { bool nb = !g_profileBlocked; g_profileBlocked = nb; std::string peer = pc.name;
                std::thread([peer, nb]() { g_api.set_blocked(peer, nb); }).detach(); ::InvalidateRect(hwnd, &g_pfPanelR, FALSE); }
            } else {
              if (i == 0) toggleMute();
              else if (i == 1) openAddMembers(hwnd);   // Add members
              else if (i == 2) openEditGroup(hwnd);    // Rename / edit
              else { std::string gid = pc.id; std::thread([gid]() { g_api.leave_group(gid); }).detach();
                closeProfile(hwnd); g_selChat = -1; g_msgs.clear(); g_laidDirty = true; loadChats(hwnd); layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); }
            }
            return true;
          }
        }
        return true;   // consume any other click on the panel
      }
      if (g_newMenuOpen) {                         // Group/Channel chooser dropdown
        if (::PtInRect(&g_nmGroupR, pt))   { openCreatePanel(hwnd, false); return true; }
        if (::PtInRect(&g_nmChannelR, pt)) { openCreatePanel(hwnd, true);  return true; }
        g_newMenuOpen = false; ::InvalidateRect(hwnd, nullptr, FALSE); return true;   // click-away dismisses
      }
      if (g_createOpen) {                          // create group / channel panel
        if (::PtInRect(&g_crBackR, pt)) { closeCreatePanel(hwnd); return true; }
        if (g_crDone) {                            // invite-link screen
          if (::PtInRect(&g_crCopyR, pt)) { clipSet(hwnd, L"https://u.allinechat.com/join/" + widen(g_crInvite));
            g_status = L"Invite link copied"; g_statusError = false; ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
          if (::PtInRect(&g_crOpenR, pt)) { g_selectGroupId = g_crNewId; closeCreatePanel(hwnd); loadChats(hwnd); return true; }
          return true;
        }
        if (::PtInRect(&g_crAvatarR, pt)) { pickGroupAvatar(hwnd); return true; }
        if (::PtInRect(&g_crNameR, pt)) { g_createField = 1; g_composeActive = false; g_crNameCaret = (int)g_crName.size(); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
        if (::PtInRect(&g_crDescR, pt)) { g_createField = 2; g_composeActive = false; g_crDescCaret = (int)g_crDesc.size(); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
        if (::PtInRect(&g_crPubR, pt))  { g_createPublic = true;  ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
        if (::PtInRect(&g_crPrivR, pt)) { g_createPublic = false; ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
        if (::PtInRect(&g_crSubmitR, pt)) { submitCreate(hwnd); return true; }
        if (g_createField) { g_createField = 0; ::InvalidateRect(hwnd, &g_sideR, FALSE); }
        return true;
      }
      if (g_addMemOpen) {                          // add-members picker
        if (::PtInRect(&g_amBackR, pt)) { closeAddMembers(hwnd); return true; }
        if (::PtInRect(&g_amAddBtnR, pt)) { submitAddMembers(hwnd); return true; }
        if (g_amFound && ::PtInRect(&g_amResultR, pt)) {
          std::string k = lcstr(g_amSrUser); if (g_amSel.count(k)) g_amSel.erase(k); else g_amSel.insert(k);
          ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
        for (size_t i = 0; i < g_amRowR.size(); ++i) if (::PtInRect(&g_amRowR[i], pt)) {
          std::string k = lcstr(g_chats[g_amMap[i]].name); if (g_amSel.count(k)) g_amSel.erase(k); else g_amSel.insert(k);
          ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
        resetCaretBlink(hwnd); return true;   // keep focus in the search field
      }
      if (g_addEventOpen) {                        // add-event form
        if (::PtInRect(&g_evBackR, pt)) { closeAddEvent(hwnd); return true; }
        if (::PtInRect(&g_evBannerPickR, pt)) { pickEventBanner(hwnd); return true; }
        if (::PtInRect(&g_evTitleR, pt)) { g_evField = 1; g_composeActive = false; g_evTitleCaret = (int)g_evTitle.size(); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
        if (::PtInRect(&g_evWhenR, pt)) { g_evField = 2; g_composeActive = false; g_evWhenCaret = (int)g_evWhen.size(); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true; }
        if (::PtInRect(&g_evSubmitR, pt)) { submitAddEvent(hwnd); return true; }
        return true;
      }
      if (g_newChatOpen) {                        // new-conversation panel
        if (::PtInRect(&g_ncBackR, pt) || ::PtInRect(&g_newChatR, pt)) { g_newChatOpen = false; g_search.clear(); g_searchFound = false; layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
        if (g_searchFound && ::PtInRect(&g_ncResultR, pt)) { openChatWith(hwnd, g_srUser, g_srName, g_srAvatar); return true; }
        for (size_t i = 0; i < g_ncRowR.size(); ++i) if (::PtInRect(&g_ncRowR[i], pt)) {
          const alline::Chat& c = g_chats[g_ncMap[i]]; openChatWith(hwnd, c.name, widen(c.displayName.empty() ? c.name : c.displayName), c.avatar); return true;
        }
        resetCaretBlink(hwnd); return true;   // keep focus in the search field
      }
      if (::PtInRect(&g_newChatR, pt)) { g_newChatOpen = true; g_search.clear(); g_searchCaret = 0; g_searchFound = false; g_ncScroll = 0; layoutHome(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }
      if (::PtInRect(&g_newGroupR, pt)) { g_newMenuOpen = !g_newMenuOpen; layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true; }   // Group/Channel chooser
      if (g_attachMenuOpen) {                     // route clicks to the attach menu
        if (::PtInRect(&g_attachItemR[0], pt)) { chooseAttachment(hwnd, 0); return true; }
        if (::PtInRect(&g_attachItemR[1], pt)) { chooseAttachment(hwnd, 1); return true; }
        g_attachMenuOpen = false; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      if (::PtInRect(&g_attachR, pt)) {
        if (g_recording) { finishVoiceRecord(hwnd, false); return true; }   // ✕ cancels the recording
        if (g_selChat >= 0 && !selChatAwaitingApproval()) openAttachMenu(hwnd); return true;
      }
      for (int i = 0; i < (int)g_chatRowR.size(); ++i) if (::PtInRect(&g_chatRowR[i], pt)) { selectChat(hwnd, i); return true; }
      if (::PtInRect(&g_composeR, pt) && !g_recording && !selChatAwaitingApproval()) {
        g_composeActive = true;
        int idx = composeCaretFromPoint(pt);
        // Count rapid clicks in place: 1=caret, 2=word, 3=select-all.
        unsigned long long now = ::GetTickCount64();
        bool same = std::abs(pt.x - g_composeClickPt.x) <= S(4) && std::abs(pt.y - g_composeClickPt.y) <= S(4);
        g_composeClicks = (same && now - g_composeClickTick <= ::GetDoubleClickTime()) ? g_composeClicks + 1 : 1;
        g_composeClickTick = now; g_composeClickPt = pt;
        int mode = (g_composeClicks - 1) % 3 + 1;
        if (mode == 2) { int a, b; composeWordBounds(g_compose, idx, a, b); g_composeSel = a; g_composeCaret = b; }
        else if (mode == 3) { g_composeSel = (int)g_compose.size() ? 0 : -1; g_composeCaret = (int)g_compose.size(); }
        else { g_composeCaret = idx; g_composeSel = -1; g_composeDragging = true; g_composeDragAnchor = idx; ::SetCapture(hwnd); }
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      if (::PtInRect(&g_sendR, pt)) {
        if (g_recording) finishVoiceRecord(hwnd, true);                     // stop & send
        else if (!trimw(g_compose).empty() || hasPasteImg()) composeSend(hwnd);   // send text / pasted image
        else if (!selChatAwaitingApproval()) startVoiceRecord(hwnd);        // start recording
        return true;
      }
      if (::PtInRect(&g_callR, pt)) { startOutgoingCall(hwnd, false); return true; }
      if (::PtInRect(&g_videoR, pt)) { startOutgoingCall(hwnd, true); return true; }
      // Dismiss the small countdown reminder for this visit.
      if (g_eventBannerCloseR.right > g_eventBannerCloseR.left && ::PtInRect(&g_eventBannerCloseR, pt)) {
        g_eventBannerDismissed = true; layoutHome(hwnd); g_laidDirty = true; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      // Tap the chat header (avatar/name) → open the profile / info panel.
      if (g_selChat >= 0 && ::PtInRect(&g_chatHdrR, pt)) { if (g_profileOpen) closeProfile(hwnd); else openProfile(hwnd); return true; }
      for (auto& vh : g_voiceHit) if (::PtInRect(&vh.r, pt)) {   // play/pause voice in-app
        voiceToggle(hwnd, vh.url, vh.durMs); return true;
      }
      for (auto& mh : g_mediaHit) if (::PtInRect(&mh.r, pt)) {
        // Sensitive-content cover: blocked entirely — a tap does nothing. The
        // only way to view is Settings → Media Controlling → Show 18+ content.
        if (mh.covered) return true;
        // Gated image not yet loaded → tap loads it.
        if (mh.type == 1 && g_mediaCache.count(mh.url) == 0 && g_mediaPending.count(mh.url) == 0 &&
            !g_mediaForced.count(mh.url) && !set::prefBool("chat::Auto-download media", true)) {
          getMedia(hwnd, mh.url, true); ::InvalidateRect(hwnd, &g_msgViewR, FALSE); return true;
        }
        // Media Controlling → Open videos with = Default player.
        if (mh.type == 2 && set::prefGet("media::Open videos with", "Browser") == "Default player") {
          downloadVideoAndOpen(hwnd, mh.url); return true;
        }
        // Media Controlling → Confirm before opening files.
        if (mh.type == 3 && set::prefBool("media::Confirm before opening files", true)) {
          if (::MessageBoxW(hwnd, L"Open this file? It will open with your default app.",
                            L"Open file", MB_OKCANCEL | MB_ICONQUESTION) != IDOK) return true;
        }
        ::ShellExecuteW(hwnd, L"open", widen(absUrl(mh.url)).c_str(), nullptr, nullptr, SW_SHOWNORMAL); return true;
      }
      g_composeActive = false; ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_LBUTTONUP:
      if (g_composeDragging) { g_composeDragging = false; ::ReleaseCapture(); return true; }
      if (g_setSliderDrag) { g_setSliderDrag = false; ::ReleaseCapture(); set::savePrefs(); return true; }
      if (g_callDrag) { g_callDrag = false; ::ReleaseCapture(); return true; }
      return false;
    case WM_CHAR: {
      wchar_t ch = (wchar_t)wp;
      if (g_ageVerifyOpen) {   // date-of-birth entry (digits + dashes, YYYY-MM-DD)
        if ((ch >= L'0' && ch <= L'9') || ch == L'-') {
          if (g_ageInput.size() < 10) {
            if (g_ageCaret > (int)g_ageInput.size()) g_ageCaret = (int)g_ageInput.size();
            g_ageInput.insert(g_ageInput.begin() + g_ageCaret, ch); g_ageCaret++;
            g_ageError.clear(); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_agePanelR, FALSE);
          }
        }
        return true;
      }
      if (g_navView == Nav::Settings && g_setSearchActive) {   // detail-page search filter
        if ((::GetKeyState(VK_CONTROL) & 0x8000) || ch == L'\r' || ch == L'\n' || ch < 32 || ch == 127) return true;
        if (g_setSearchCaret > (int)g_setSearch.size()) g_setSearchCaret = (int)g_setSearch.size();
        g_setSearch.insert(g_setSearch.begin() + g_setSearchCaret, ch); g_setSearchCaret++;
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
      }
      if (g_newChatOpen) {   // edit the username search field
        if ((::GetKeyState(VK_CONTROL) & 0x8000) || ch == L'\r' || ch == L'\n' || ch < 32 || ch == 127) return true;
        if (g_searchCaret > (int)g_search.size()) g_searchCaret = (int)g_search.size();
        g_search.insert(g_search.begin() + g_searchCaret, ch); g_searchCaret++;
        doSearch(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
      }
      if (g_createOpen && g_createField && !g_crDone) {   // edit the name / description fields
        if ((::GetKeyState(VK_CONTROL) & 0x8000) || ch == L'\r' || ch == L'\n' || ch < 32 || ch == 127) return true;
        std::wstring& s = (g_createField == 1) ? g_crName : g_crDesc;
        int& car = (g_createField == 1) ? g_crNameCaret : g_crDescCaret;
        size_t maxLen = (g_createField == 1) ? 100u : 300u;
        if (s.size() >= maxLen) return true;
        if (car > (int)s.size()) car = (int)s.size();
        s.insert(s.begin() + car, ch); car++;
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
      }
      if (g_addMemOpen) {   // edit the add-member username search
        if ((::GetKeyState(VK_CONTROL) & 0x8000) || ch == L'\r' || ch == L'\n' || ch < 32 || ch == 127) return true;
        if (g_amCaret > (int)g_amSearch.size()) g_amCaret = (int)g_amSearch.size();
        g_amSearch.insert(g_amSearch.begin() + g_amCaret, ch); g_amCaret++;
        doAmSearch(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
      }
      if (g_addEventOpen && g_evField) {   // edit the countdown title / when fields
        if ((::GetKeyState(VK_CONTROL) & 0x8000) || ch == L'\r' || ch == L'\n' || ch < 32 || ch == 127) return true;
        std::wstring& s = (g_evField == 1) ? g_evTitle : g_evWhen;
        int& car = (g_evField == 1) ? g_evTitleCaret : g_evWhenCaret;
        size_t maxLen = (g_evField == 1) ? 80u : 40u;
        if (s.size() >= maxLen) return true;
        if (car > (int)s.size()) car = (int)s.size();
        s.insert(s.begin() + car, ch); car++;
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
      }
      if (!g_composeActive) return true;
      if (::GetKeyState(VK_CONTROL) & 0x8000) return true;   // Ctrl+key handled in WM_KEYDOWN
      if (ch == L'\r' || ch == L'\n') return true;           // Enter handled in WM_KEYDOWN
      if (ch < 32 || ch == 127) return true;
      if (composeHasSel()) composeDeleteSel();
      if (g_composeCaret > (int)g_compose.size()) g_composeCaret = (int)g_compose.size();
      g_compose.insert(g_compose.begin() + g_composeCaret, ch); g_composeCaret++; g_composeSel = -1;
      // Chat Settings → "Autocorrect": fix the finished word when a boundary is typed.
      if ((ch == L' ' || wcschr(L".,!?;:", ch)) && set::prefBool("chat::Autocorrect", true)) maybeAutocorrect();
      layoutCompose(hwnd); resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
    case WM_KEYDOWN: {
      if (g_ageVerifyOpen) {   // date-of-birth field editing
        if (wp == VK_ESCAPE) { closeAgeVerify(hwnd); return true; }
        if (wp == VK_RETURN) { submitAgeVerify(hwnd); return true; }
        if (wp == VK_BACK && g_ageCaret > 0) { g_ageInput.erase(g_ageInput.begin() + g_ageCaret - 1); g_ageCaret--; g_ageError.clear(); ::InvalidateRect(hwnd, &g_agePanelR, FALSE); return true; }
        if (wp == VK_LEFT && g_ageCaret > 0) { g_ageCaret--; ::InvalidateRect(hwnd, &g_agePanelR, FALSE); return true; }
        if (wp == VK_RIGHT && g_ageCaret < (int)g_ageInput.size()) { g_ageCaret++; ::InvalidateRect(hwnd, &g_agePanelR, FALSE); return true; }
        return true;   // modal: swallow other keys
      }
      if (wp == VK_ESCAPE && g_profileOpen) { closeProfile(hwnd); return true; }
      if (wp == VK_ESCAPE && (g_menuOpen || g_fwdOpen || g_replyActive || g_editActive)) {
        if (g_menuOpen) closeMsgMenu(hwnd);
        else if (g_fwdOpen) { g_fwdOpen = false; g_fwdPayload.clear(); ::InvalidateRect(hwnd, nullptr, FALSE); }
        else { bool wasEdit = g_editActive; g_replyActive = g_editActive = false; g_replyId.clear(); g_replySender.clear(); g_replyText.clear(); g_editId.clear();
               if (wasEdit) { g_compose.clear(); g_composeCaret = 0; } layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); }
        return true;
      }
      if (g_navView == Nav::Settings) {
        if (g_setSearchActive) {   // search field editing
          int len = (int)g_setSearch.size();
          switch (wp) {
            case VK_ESCAPE: g_setSearchActive = false; break;
            case VK_BACK: if (g_setSearchCaret > 0) { g_setSearch.erase(g_setSearch.begin() + g_setSearchCaret - 1); g_setSearchCaret--; } break;
            case VK_DELETE: if (g_setSearchCaret < len) g_setSearch.erase(g_setSearch.begin() + g_setSearchCaret); break;
            case VK_LEFT: if (g_setSearchCaret > 0) g_setSearchCaret--; break;
            case VK_RIGHT: if (g_setSearchCaret < len) g_setSearchCaret++; break;
            case VK_HOME: g_setSearchCaret = 0; break;
            case VK_END: g_setSearchCaret = len; break;
            default: return true;
          }
          resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
        if (wp == VK_ESCAPE && (g_setRoute.size() || g_setOptionTitle.size())) {   // back a level
          if (!g_setOptionTitle.empty()) g_setOptionTitle.clear(); else g_setRoute.clear();
          g_setSearch.clear(); g_setSearchCaret = 0; g_setScroll = 0;
          ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
      }
      if (g_createOpen) {   // create-panel field navigation
        if (wp == VK_ESCAPE) { if (g_createField) { g_createField = 0; ::InvalidateRect(hwnd, &g_sideR, FALSE); } else closeCreatePanel(hwnd); return true; }
        if (g_createField && !g_crDone) {
          std::wstring& s = (g_createField == 1) ? g_crName : g_crDesc;
          int& car = (g_createField == 1) ? g_crNameCaret : g_crDescCaret;
          int len = (int)s.size();
          switch (wp) {
            case VK_BACK: if (car > 0) { s.erase(s.begin() + car - 1); car--; } break;
            case VK_DELETE: if (car < len) s.erase(s.begin() + car); break;
            case VK_LEFT: if (car > 0) car--; break;
            case VK_RIGHT: if (car < len) car++; break;
            case VK_HOME: car = 0; break;
            case VK_END: car = len; break;
            case VK_TAB: g_createField = (g_createField == 1) ? 2 : 1; break;
            case VK_RETURN: if (g_createField == 1) g_createField = 2; else submitCreate(hwnd); break;
            default: return true;
          }
          resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
        return true;
      }
      if (g_addMemOpen) {   // add-member search navigation
        int len = (int)g_amSearch.size();
        switch (wp) {
          case VK_ESCAPE: closeAddMembers(hwnd); return true;
          case VK_BACK: if (g_amCaret > 0) { g_amSearch.erase(g_amSearch.begin() + g_amCaret - 1); g_amCaret--; doAmSearch(hwnd); } break;
          case VK_DELETE: if (g_amCaret < len) { g_amSearch.erase(g_amSearch.begin() + g_amCaret); doAmSearch(hwnd); } break;
          case VK_LEFT: if (g_amCaret > 0) g_amCaret--; break;
          case VK_RIGHT: if (g_amCaret < len) g_amCaret++; break;
          case VK_HOME: g_amCaret = 0; break;
          case VK_END: g_amCaret = len; break;
          case VK_RETURN: submitAddMembers(hwnd); return true;
          default: return true;
        }
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
      }
      if (g_addEventOpen) {   // add-countdown field navigation
        if (wp == VK_ESCAPE) { if (g_evField) { g_evField = 0; ::InvalidateRect(hwnd, &g_sideR, FALSE); } else closeAddEvent(hwnd); return true; }
        if (g_evField) {
          std::wstring& s = (g_evField == 1) ? g_evTitle : g_evWhen;
          int& car = (g_evField == 1) ? g_evTitleCaret : g_evWhenCaret;
          int len = (int)s.size();
          switch (wp) {
            case VK_BACK: if (car > 0) { s.erase(s.begin() + car - 1); car--; } break;
            case VK_DELETE: if (car < len) s.erase(s.begin() + car); break;
            case VK_LEFT: if (car > 0) car--; break;
            case VK_RIGHT: if (car < len) car++; break;
            case VK_HOME: car = 0; break;
            case VK_END: car = len; break;
            case VK_TAB: g_evField = (g_evField == 1) ? 2 : 1; break;
            case VK_RETURN: if (g_evField == 1) g_evField = 2; else submitAddEvent(hwnd); break;
            default: return true;
          }
          resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
        }
        return true;
      }
      if (g_newChatOpen) {   // search field navigation
        int len = (int)g_search.size();
        switch (wp) {
          case VK_ESCAPE: g_newChatOpen = false; g_search.clear(); g_searchFound = false; layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); break;
          case VK_BACK: if (g_searchCaret > 0) { g_search.erase(g_search.begin() + g_searchCaret - 1); g_searchCaret--; doSearch(hwnd); } break;
          case VK_DELETE: if (g_searchCaret < len) { g_search.erase(g_search.begin() + g_searchCaret); doSearch(hwnd); } break;
          case VK_LEFT: if (g_searchCaret > 0) g_searchCaret--; break;
          case VK_RIGHT: if (g_searchCaret < len) g_searchCaret++; break;
          case VK_HOME: g_searchCaret = 0; break;
          case VK_END: g_searchCaret = len; break;
          case VK_RETURN: if (g_searchFound) openChatWith(hwnd, g_srUser, g_srName, g_srAvatar); break;
          default: return true;
        }
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, &g_sideR, FALSE); return true;
      }
      if (!g_composeActive) return true;
      bool ctrl = (::GetKeyState(VK_CONTROL) & 0x8000) != 0;
      bool shift = (::GetKeyState(VK_SHIFT) & 0x8000) != 0;
      int len = (int)g_compose.size();
      if (ctrl) {
        switch (wp) {
          case 'A': g_composeSel = 0; g_composeCaret = len; break;
          case 'C': if (composeHasSel()) clipSet(hwnd, g_compose.substr(composeSelMin(), composeSelMax() - composeSelMin())); break;
          case 'X': if (composeHasSel()) { clipSet(hwnd, g_compose.substr(composeSelMin(), composeSelMax() - composeSelMin())); composeDeleteSel(); layoutCompose(hwnd); } break;
          case 'V': {
            if (setPasteImageFromClipboard(hwnd)) { layoutCompose(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); break; }  // image → attach above input
            std::wstring p = clipGet(hwnd); if (!p.empty()) { if (composeHasSel()) composeDeleteSel();
                        g_compose.insert((size_t)g_composeCaret, p); g_composeCaret += (int)p.size(); g_composeSel = -1; layoutCompose(hwnd); } break; }
          case VK_RETURN: composeSend(hwnd); return true;   // Ctrl+Enter always sends
          default: return true;
        }
        resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
      }
      auto anchor = [&]() { if (shift) { if (g_composeSel < 0) g_composeSel = g_composeCaret; } else g_composeSel = -1; };
      switch (wp) {
        case VK_BACK: if (composeHasSel()) composeDeleteSel(); else if (g_composeCaret > 0) { g_compose.erase(g_compose.begin() + g_composeCaret - 1); g_composeCaret--; } g_composeSel = -1; layoutCompose(hwnd); break;
        case VK_DELETE: if (composeHasSel()) composeDeleteSel(); else if (g_composeCaret < len) g_compose.erase(g_compose.begin() + g_composeCaret); g_composeSel = -1; layoutCompose(hwnd); break;
        case VK_LEFT: anchor(); if (g_composeCaret > 0) g_composeCaret--; break;
        case VK_RIGHT: anchor(); if (g_composeCaret < len) g_composeCaret++; break;
        case VK_HOME: anchor(); g_composeCaret = 0; break;
        case VK_END: anchor(); g_composeCaret = len; break;
        case VK_RETURN: {
          // Chat Settings → "Enter is send". When off, Enter inserts a newline
          // (Ctrl+Enter still sends, handled in the Ctrl block above).
          bool enterSends = set::prefBool("chat::Enter is send", true);
          if ((enterSends && !shift) || (hasPasteImg() && !shift)) composeSend(hwnd);
          else { if (composeHasSel()) composeDeleteSel(); g_compose.insert((size_t)g_composeCaret, 1, L'\n'); g_composeCaret++; g_composeSel = -1; layoutCompose(hwnd); }
          break;
        }
        default: return true;
      }
      resetCaretBlink(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return true;
    }
  }
  return false;
}
// Turn the window borderless (client covers the whole frame) while keeping the
// resize/snap/animations, then draw our own title bar.
void setupFrame(HWND hwnd) {
  MARGINS m{ 0, 0, 0, 1 };                 // 1px so DWM keeps the drop shadow
  ::DwmExtendFrameIntoClientArea(hwnd, &m);
  int corner = 2;                          // DWMWCP_ROUND (Win11 rounded corners)
  ::DwmSetWindowAttribute(hwnd, 33 /*DWMWA_WINDOW_CORNER_PREFERENCE*/, &corner, sizeof(corner));
  ::SetWindowPos(hwnd, nullptr, 0, 0, 0, 0, SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER);
}
LRESULT captionNcHitTest(HWND hwnd, LPARAM lp) {
  POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
  RECT wr; ::GetWindowRect(hwnd, &wr);
  int x = pt.x - wr.left, y = pt.y - wr.top, cw = wr.right - wr.left, ch = wr.bottom - wr.top, b = S(6);
  if (!isMaximized(hwnd)) {
    bool L = x < b, R = x >= cw - b, T = y < b, B = y >= ch - b;
    if (T && L) return HTTOPLEFT;   if (T && R) return HTTOPRIGHT;
    if (B && L) return HTBOTTOMLEFT; if (B && R) return HTBOTTOMRIGHT;
    if (L) return HTLEFT; if (R) return HTRIGHT; if (T) return HTTOP; if (B) return HTBOTTOM;
  }
  if (y < g_capH) return captionHit(x, y) ? HTCLIENT : HTCAPTION;  // buttons vs drag
  return HTCLIENT;
}
bool handleCaptionMouse(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
  RECT cap{ 0, 0, 30000, g_capH };
  if (msg == WM_MOUSEMOVE) {
    POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
    bool over = pt.y < g_capH && pt.x >= g_minR.left && pt.x <= g_closeR.right;
    if (over != g_capHover) { g_capHover = over; ::InvalidateRect(hwnd, &cap, FALSE); }
    if (over) { TRACKMOUSEEVENT tme{ sizeof(tme), TME_LEAVE, hwnd, 0 }; ::TrackMouseEvent(&tme); }
    return false;  // content still gets the move
  }
  if (msg == WM_MOUSELEAVE) {
    if (g_capHover) { g_capHover = false; ::InvalidateRect(hwnd, &cap, FALSE); }
    return false;
  }
  if (msg == WM_LBUTTONDOWN) {
    int h = captionHit(GET_X_LPARAM(lp), GET_Y_LPARAM(lp));
    if (h) { g_capPressed = h; ::SetCapture(hwnd); ::InvalidateRect(hwnd, &cap, FALSE); return true; }
    return false;
  }
  if (msg == WM_LBUTTONUP && g_capPressed) {
    int h = captionHit(GET_X_LPARAM(lp), GET_Y_LPARAM(lp)), pressed = g_capPressed;
    g_capPressed = 0; ::ReleaseCapture(); ::InvalidateRect(hwnd, &cap, FALSE);
    if (h == pressed) {
      if (h == 1) ::ShowWindow(hwnd, SW_MINIMIZE);
      else if (h == 2) ::ShowWindow(hwnd, isMaximized(hwnd) ? SW_RESTORE : SW_MAXIMIZE);
      else if (h == 3) ::PostMessageW(hwnd, WM_CLOSE, 0, 0);
    }
    return true;
  }
  return false;
}

// ═══════════════════════════════════════════════════════════════════════════
// Custom message-notification popup — a compact rounded card (bottom-right of
// the screen, or inside the app when it's focused) with the sender's avatar +
// name, the message, a close ✕, a mute button (silences that user for 5 min),
// and a fully owner-drawn reply field (no native controls). Click body → open.
// ═══════════════════════════════════════════════════════════════════════════
HWND g_notifHwnd = nullptr;
struct NotifData { std::string peer; std::wstring name; std::string avatar; bool group = false; std::wstring text; int chatIdx = -1; };
NotifData g_notif;
std::wstring g_ntfReply; int g_ntfCaret = 0; bool g_ntfFocused = false, g_ntfCaretOn = true;
RECT g_ntfClose{}, g_ntfMute{}, g_ntfSend{}, g_ntfBar{};
int g_ntfHotBtn = -1;   // 0 close, 1 mute, 2 send, -1 none — had no hover feedback at all
int NW_() { return S(322); }
int NH_() { return S(112); }
int ntfSz() { return (int)(makeFont(12, FontStyleRegular).GetSize() + 0.5f); }
// Reply text origin + wrap width — kept in one place so paint and hit-testing agree.
void ntfReplyGeom(int w, int h, REAL& tx, REAL& ty, float& innerW) {
  int barTop = h - S(38), barBot = h - S(10), barL = S(12), barR = w - S(44);
  tx = (REAL)(barL + S(12)); ty = (REAL)((barTop + barBot) / 2 - S(8));
  innerW = (float)((barR - S(6)) - (barL + S(12)));
}
void notifClose() {
  if (!g_notifHwnd) return;
  ::KillTimer(g_notifHwnd, 1); ::KillTimer(g_notifHwnd, 2); ::KillTimer(g_notifHwnd, 3);
  g_ntfReply.clear(); g_ntfCaret = 0; g_ntfFocused = false;
  ::ShowWindow(g_notifHwnd, SW_HIDE);
}
void notifSendReply() {
  if (g_notif.chatIdx < 0) { notifClose(); return; }
  std::wstring t = trimw(g_ntfReply);
  if (t.empty()) { notifClose(); return; }
  if (set::prefBool("chat::Replace emoticons", false)) t = set::applyEmoticons(t);
  sendRaw(g_mainHwnd, g_notif.chatIdx, narrow(t));
  notifClose();
}
std::wstring notifPreview(const alline::Chat& c) {
  if (c.status == "pending") return L"Message request";
  // Notifications → Show Previews: "Never" hides the message body.
  if (set::prefGet("notifications::Show Previews", "When Unlocked") == "Never") return L"New message";
  std::wstring last = decryptedText(c.lastMessage);
  Media pm = parseMedia(last);
  if (pm.type == 1) return L"\U0001F4F7 Photo" + (pm.caption.empty() ? L"" : (L"  " + pm.caption));
  if (pm.type == 2) return L"\U0001F3AC Video" + (pm.caption.empty() ? L"" : (L"  " + pm.caption));
  if (pm.type == 3) return L"\U0001F4CE " + pm.name;
  if (pm.type == 4) return L"\U0001F3A4 Voice message";
  if (last.size() > 140) last = last.substr(0, 140) + L"…";
  return last;
}
// Persistent backbuffer for the notification toast — separate HDC/bitmap from
// the main window's ensureBackbuffer (different HWND/size). Previously this
// tore down and recreated a CreateCompatibleDC/Bitmap pair on every single
// WM_PAINT; the toast is small so the cost was low, but it's needless churn
// and inconsistent with how every other window paints in this app.
HDC g_notifMemDC = nullptr; HBITMAP g_notifMemBmp = nullptr; HGDIOBJ g_notifMemOld = nullptr;
int g_notifMemW = -1, g_notifMemH = -1;
HDC ensureNotifBackbuffer(HDC hdc, int w, int h) {
  if (g_notifMemDC && g_notifMemW == w && g_notifMemH == h) return g_notifMemDC;
  if (g_notifMemDC) { ::SelectObject(g_notifMemDC, g_notifMemOld); ::DeleteObject(g_notifMemBmp); ::DeleteDC(g_notifMemDC); }
  g_notifMemDC = ::CreateCompatibleDC(hdc);
  g_notifMemBmp = ::CreateCompatibleBitmap(hdc, w, h);
  g_notifMemOld = ::SelectObject(g_notifMemDC, g_notifMemBmp);
  g_notifMemW = w; g_notifMemH = h;
  return g_notifMemDC;
}
void freeNotifBackbuffer() {
  if (g_notifMemDC) { ::SelectObject(g_notifMemDC, g_notifMemOld); ::DeleteObject(g_notifMemBmp); ::DeleteDC(g_notifMemDC); g_notifMemDC = nullptr; g_notifMemBmp = nullptr; }
}

void paintNotif(HWND hwnd) {
  RECT rc; ::GetClientRect(hwnd, &rc); int w = rc.right, h = rc.bottom;
  PAINTSTRUCT ps; HDC hdc = ::BeginPaint(hwnd, &ps);
  HDC mem = ensureNotifBackbuffer(hdc, w, h);
  {
    Graphics g(mem);
    g.SetSmoothingMode(SmoothingModeAntiAlias); g.SetInterpolationMode(InterpolationModeHighQualityBicubic);
    g.SetTextRenderingHint(TextRenderingHintClearTypeGridFit);
    g.Clear(kMenuBg);
    GraphicsPath bp; addRoundRect(bp, 0.5f, 0.5f, (REAL)w - 1, (REAL)h - 1, (REAL)S(15));
    SolidBrush bgb(kMenuBg); g.FillPath(&bgb, &bp);
    Pen bd(kBorder, 1.2f); g.DrawPath(&bd, &bp);
    int av = S(34), ax = S(12), ay = S(12);
    Bitmap* abmp = g_notif.group ? getAvatar(g_mainHwnd, g_notif.avatar) : getPeerAvatar(g_mainHwnd, g_notif.peer, g_notif.avatar);
    drawAvatar(g, { ax, ay, ax + av, ay + av }, g_notif.name, g_notif.group, abmp, widen(g_notif.peer));
    int tx0 = ax + av + S(10);
    drawStrAt(g, g_notif.name.c_str(), -1, (REAL)tx0, (REAL)S(13), makeFont(12, FontStyleBold), kText);
    // close ✕
    g_ntfClose = { w - S(31), S(9), w - S(11), S(29) };
    { if (g_ntfHotBtn == 0) { SolidBrush hb(kHover); g.FillEllipse(&hb, (REAL)g_ntfClose.left, (REAL)g_ntfClose.top, (REAL)(g_ntfClose.right - g_ntfClose.left), (REAL)(g_ntfClose.bottom - g_ntfClose.top)); }
      int cx = (g_ntfClose.left + g_ntfClose.right) / 2, cy = (g_ntfClose.top + g_ntfClose.bottom) / 2, k = S(4);
      Pen xp(Color(255, 150, 150, 158), Sf(1.6f)); xp.SetStartCap(LineCapRound); xp.SetEndCap(LineCapRound);
      g.DrawLine(&xp, (REAL)(cx - k), (REAL)(cy - k), (REAL)(cx + k), (REAL)(cy + k));
      g.DrawLine(&xp, (REAL)(cx - k), (REAL)(cy + k), (REAL)(cx + k), (REAL)(cy - k)); }
    // mute (bell with a slash)
    g_ntfMute = { w - S(53), S(9), w - S(35), S(29) };
    { if (g_ntfHotBtn == 1) { SolidBrush hb(kHover); g.FillEllipse(&hb, (REAL)g_ntfMute.left, (REAL)g_ntfMute.top, (REAL)(g_ntfMute.right - g_ntfMute.left), (REAL)(g_ntfMute.bottom - g_ntfMute.top)); }
      RECT ib = { g_ntfMute.left + S(1), g_ntfMute.top + S(2), g_ntfMute.right - S(1), g_ntfMute.bottom - S(2) };
      drawIcon(g, bi::bell, ib, Color(255, 150, 150, 158));
      Pen sp(Color(255, 150, 150, 158), Sf(1.6f)); sp.SetStartCap(LineCapRound); sp.SetEndCap(LineCapRound);
      g.DrawLine(&sp, (REAL)(g_ntfMute.left + S(2)), (REAL)(g_ntfMute.top + S(3)), (REAL)(g_ntfMute.right - S(2)), (REAL)(g_ntfMute.bottom - S(3))); }
    // message (up to two lines)
    dwDrawUncached(g, g_notif.text, (REAL)tx0, (REAL)S(32), ntfSz(), Color(255, 96, 96, 106), (REAL)(w - tx0 - S(12)), true);
    // reply bar
    int barTop = h - S(38), barBot = h - S(10), barL = S(12), barR = w - S(44);
    g_ntfBar = { barL, barTop, barR, barBot };
    { GraphicsPath rp; addRoundRect(rp, (REAL)barL, (REAL)barTop, (REAL)(barR - barL), (REAL)(barBot - barTop), (REAL)((barBot - barTop) / 2));
      SolidBrush rb(kField); g.FillPath(&rb, &rp);
      if (g_ntfFocused) { Pen fp(kAccent, 1.3f); g.DrawPath(&fp, &rp); } }
    REAL rtx, rty; float riw; ntfReplyGeom(w, h, rtx, rty, riw);
    if (g_ntfReply.empty()) drawStrAt(g, L"Reply", -1, rtx, rty, makeFont(12, FontStyleRegular), kPlaceholder);
    else { Region cc; g.GetClip(&cc); g.SetClip(RectF((REAL)barL, (REAL)barTop, (REAL)(barR - barL), (REAL)(barBot - barTop)));
      dwDrawUncached(g, g_ntfReply, rtx, rty, ntfSz(), kText, riw, false); g.SetClip(&cc); }
    if (g_ntfFocused && g_ntfCaretOn) {
      float cxp = 0, cyp = 0; dwCaretPos(g_ntfReply, g_ntfCaret, ntfSz(), riw, cxp, cyp);
      Pen cp(kText, 1.3f); g.DrawLine(&cp, rtx + cxp, rty, rtx + cxp, rty + (REAL)S(16)); }
    // send circle
    int sd = barBot - barTop; g_ntfSend = { w - S(40), barTop, w - S(40) + sd, barBot };
    { SolidBrush sb(g_ntfHotBtn == 2 ? kAccentDim : kAccent); g.FillEllipse(&sb, (REAL)g_ntfSend.left, (REAL)g_ntfSend.top, (REAL)sd, (REAL)sd);
      RECT si = { g_ntfSend.left + S(8), g_ntfSend.top + S(8), g_ntfSend.right - S(8), g_ntfSend.bottom - S(8) };
      drawIcon(g, bi::send, si, Color(255, 255, 255, 255)); }
  }
  ::BitBlt(hdc, 0, 0, w, h, mem, 0, 0, SRCCOPY);
  ::EndPaint(hwnd, &ps);
}
int ntfCaretFromPoint(int px) {
  if (g_ntfReply.empty()) return 0;
  RECT rc; ::GetClientRect(g_notifHwnd, &rc);
  REAL tx, ty; float iw; ntfReplyGeom(rc.right, rc.bottom, tx, ty, iw);
  return dwHitTestPos(g_ntfReply, ntfSz(), iw, (float)px - tx, 0);
}
LRESULT CALLBACK NotifProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
  switch (msg) {
    case WM_ERASEBKGND: return 1;
    case WM_PAINT: paintNotif(hwnd); return 0;
    case WM_LBUTTONDOWN: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      if (::PtInRect(&g_ntfClose, pt)) { notifClose(); return 0; }
      if (::PtInRect(&g_ntfMute, pt)) { g_muteUntil[lcstr(g_notif.peer)] = ::GetTickCount64() + 5ULL * 60 * 1000; notifClose(); return 0; }
      if (::PtInRect(&g_ntfSend, pt)) { notifSendReply(); return 0; }
      if (::PtInRect(&g_ntfBar, pt)) {   // focus + place caret in the owner-drawn reply field
        ::SetForegroundWindow(hwnd);
        g_ntfFocused = true; g_ntfCaret = ntfCaretFromPoint(pt.x); g_ntfCaretOn = true;
        ::SetTimer(hwnd, 3, 530, nullptr); ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
      }
      int idx = g_notif.chatIdx; notifClose();   // body → open the chat
      if (idx >= 0) {
        if (::IsIconic(g_mainHwnd)) ::ShowWindow(g_mainHwnd, SW_RESTORE);
        ::SetForegroundWindow(g_mainHwnd);
        g_navView = Nav::Chats; layoutHome(g_mainHwnd); selectChat(g_mainHwnd, idx);
        ::InvalidateRect(g_mainHwnd, nullptr, FALSE);
      }
      return 0;
    }
    case WM_MOUSEMOVE: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      bool ibeam = ::PtInRect(&g_ntfBar, pt);
      int hotBtn = ::PtInRect(&g_ntfClose, pt) ? 0 : ::PtInRect(&g_ntfMute, pt) ? 1 : ::PtInRect(&g_ntfSend, pt) ? 2 : -1;
      ::SetCursor(::LoadCursorW(nullptr, ibeam ? IDC_IBEAM : (hotBtn >= 0 ? IDC_HAND : IDC_ARROW)));
      if (hotBtn != g_ntfHotBtn) { g_ntfHotBtn = hotBtn; ::InvalidateRect(hwnd, nullptr, FALSE); }
      TRACKMOUSEEVENT tme{ sizeof(tme), TME_LEAVE, hwnd, 0 }; ::TrackMouseEvent(&tme);
      return 0;
    }
    case WM_MOUSELEAVE:
      if (g_ntfHotBtn != -1) { g_ntfHotBtn = -1; ::InvalidateRect(hwnd, nullptr, FALSE); }
      return 0;
    case WM_CHAR: {
      if (!g_ntfFocused) return 0;
      wchar_t ch = (wchar_t)wp;
      if ((::GetKeyState(VK_CONTROL) & 0x8000) || ch < 32 || ch == 127) return 0;
      if (g_ntfCaret > (int)g_ntfReply.size()) g_ntfCaret = (int)g_ntfReply.size();
      g_ntfReply.insert(g_ntfReply.begin() + g_ntfCaret, ch); g_ntfCaret++;
      g_ntfCaretOn = true; ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
    }
    case WM_KEYDOWN: {
      if (!g_ntfFocused) break;
      int len = (int)g_ntfReply.size();
      if ((::GetKeyState(VK_CONTROL) & 0x8000) && wp == 'V') {   // paste
        std::wstring p = clipGet(hwnd); for (auto& c : p) if (c == L'\r' || c == L'\n') c = L' ';
        if (!p.empty()) { g_ntfReply.insert((size_t)g_ntfCaret, p); g_ntfCaret += (int)p.size(); ::InvalidateRect(hwnd, nullptr, FALSE); }
        return 0;
      }
      switch (wp) {
        case VK_RETURN: notifSendReply(); return 0;
        case VK_ESCAPE: notifClose(); return 0;
        case VK_BACK: if (g_ntfCaret > 0) { g_ntfReply.erase(g_ntfReply.begin() + g_ntfCaret - 1); g_ntfCaret--; } break;
        case VK_DELETE: if (g_ntfCaret < len) g_ntfReply.erase(g_ntfReply.begin() + g_ntfCaret); break;
        case VK_LEFT: if (g_ntfCaret > 0) g_ntfCaret--; break;
        case VK_RIGHT: if (g_ntfCaret < len) g_ntfCaret++; break;
        case VK_HOME: g_ntfCaret = 0; break;
        case VK_END: g_ntfCaret = len; break;
        default: return 0;
      }
      g_ntfCaretOn = true; ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
    }
    case WM_KILLFOCUS: g_ntfFocused = false; ::KillTimer(hwnd, 3); ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
    case WM_TIMER:
      if (wp == 1) { if (!g_ntfFocused) notifClose(); return 0; }
      if (wp == 2) { ::KillTimer(hwnd, 2); ::InvalidateRect(hwnd, nullptr, FALSE); return 0; }  // late avatar
      if (wp == 3) { g_ntfCaretOn = !g_ntfCaretOn; ::InvalidateRect(hwnd, nullptr, FALSE); return 0; }
      break;
  }
  return ::DefWindowProcW(hwnd, msg, wp, lp);
}
void createNotifWindow(HWND) {
  static bool reg = false; HINSTANCE inst = ::GetModuleHandleW(nullptr);
  if (!reg) {
    WNDCLASSEXW wc{ sizeof(wc) }; wc.lpfnWndProc = NotifProc; wc.hInstance = inst;
    wc.hCursor = ::LoadCursorW(nullptr, IDC_ARROW); wc.lpszClassName = L"AllineNotif";
    ::RegisterClassExW(&wc); reg = true;
  }
  g_notifHwnd = ::CreateWindowExW(WS_EX_TOOLWINDOW | WS_EX_TOPMOST, L"AllineNotif", L"", WS_POPUP,
                                  0, 0, NW_(), NH_(), nullptr, nullptr, inst, nullptr);
  ::SetWindowRgn(g_notifHwnd, ::CreateRoundRectRgn(0, 0, NW_() + 1, NH_() + 1, S(15), S(15)), TRUE);
}
void showNotification(HWND mainHwnd, int idx) {
  if (idx < 0 || idx >= (int)g_chats.size()) return;
  const alline::Chat& c = g_chats[idx];
  if (peerMuted(c.name)) return;
  if (!set::prefBool("notifications::Allow Notifications", true)) return;
  if (!set::prefBool("notifications::Message notifications", true)) return;
  if (inQuietHours()) return;
  bool foreground = (::GetForegroundWindow() == mainHwnd);
  if (foreground && idx == g_selChat) return;   // already looking at this chat
  // Keep an in-progress reply if the same peer messages again while I'm typing.
  bool keepReply = g_notifHwnd && ::IsWindowVisible(g_notifHwnd) && g_ntfFocused && lcstr(g_notif.peer) == lcstr(c.name);
  g_notif.peer = c.name; g_notif.group = c.isGroup; g_notif.avatar = c.avatar; g_notif.chatIdx = idx;
  g_notif.name = widen(c.isGroup ? c.name : (c.displayName.empty() ? c.name : c.displayName));
  g_notif.text = notifPreview(c);
  if (!keepReply) { g_ntfReply.clear(); g_ntfCaret = 0; g_ntfFocused = false; }
  if (!g_notifHwnd) createNotifWindow(mainHwnd);
  int nw = NW_(), nh = NH_(), margin = S(18), x, y;
  if (foreground) { RECT ar; ::GetWindowRect(mainHwnd, &ar); x = ar.right - nw - margin; y = ar.bottom - nh - margin; }
  else { RECT wa; ::SystemParametersInfoW(SPI_GETWORKAREA, 0, &wa, 0); x = wa.right - nw - margin; y = wa.bottom - nh - margin; }
  ::SetWindowPos(g_notifHwnd, HWND_TOPMOST, x, y, nw, nh, SWP_NOACTIVATE);
  ::ShowWindow(g_notifHwnd, SW_SHOWNA);
  ::InvalidateRect(g_notifHwnd, nullptr, FALSE);
  ::SetTimer(g_notifHwnd, 1, 7000, nullptr);
  ::SetTimer(g_notifHwnd, 2, 450, nullptr);
  if (set::prefBool("notifications::Play sound", true)) playNotifSound();
  // Notifications → App icon badge: flag the taskbar button until the app is focused.
  if (!foreground && set::prefBool("notifications::App icon badge", true)) {
    FLASHWINFO fw{ sizeof(FLASHWINFO), mainHwnd, FLASHW_TRAY | FLASHW_TIMERNOFG, 0, 0 };
    ::FlashWindowEx(&fw);
  }
}

LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
  if (msg == WM_NCCALCSIZE && wp) {                 // borderless: client = whole window
    if (isMaximized(hwnd)) {
      auto* p = (NCCALCSIZE_PARAMS*)lp; int dpi = (int)::GetDpiForWindow(hwnd);
      int fx = ::GetSystemMetricsForDpi(SM_CXFRAME, dpi) + ::GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi);
      int fy = ::GetSystemMetricsForDpi(SM_CYFRAME, dpi) + ::GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi);
      p->rgrc[0].left += fx; p->rgrc[0].right -= fx; p->rgrc[0].top += fy; p->rgrc[0].bottom -= fy;
    }
    return 0;
  }
  if (msg == WM_NCHITTEST) return captionNcHitTest(hwnd, lp);
  if (handleCaptionMouse(hwnd, msg, wp, lp)) return 0;

  // Report foreground/background so Active Sessions shows this PC as
  // "Displaying" while it's the active, non-minimized window. Observe only —
  // fall through to the normal handling below.
  if (msg == WM_ACTIVATEAPP) { g_fgDesired.store(wp != 0); pushForeground(); }
  else if (msg == WM_SIZE) {
    if (wp == SIZE_MINIMIZED) { g_fgDesired.store(false); pushForeground(); }
    else if (wp == SIZE_RESTORED || wp == SIZE_MAXIMIZED) { g_fgDesired.store(true); pushForeground(); }
  }

  // Remote screen-block: always process the block/unblock control messages, and
  // while blocked, gate the ENTIRE app behind the fullscreen overlay.
  if (msg == WM_APP_DEVBLOCK)   { applyBlock(hwnd, (BlockInfo*)lp); return 0; }
  if (msg == WM_APP_DEVUNBLOCK) { clearBlock(hwnd); return 0; }
  if (msg == WM_APP_UNBLOCKRES) { onUnblockResult(hwnd, wp != 0); return 0; }
  // Remote sign-out (Sessions → Sign out on another device). wp=1 is definitive
  // (socket event or verified 401) → drop to the login screen immediately.
  if (msg == WM_APP_SIGNEDOUT) {
    if (g_screen == Screen::Home) {
      if (wp == 1) {
        doLogout(hwnd);
        setStatus(L"Signed out from another device", true);
        ::InvalidateRect(hwnd, nullptr, FALSE);
      } else {
        verifySessionAlive(hwnd);
      }
    }
    return 0;
  }
  // Alline Plus entitlement update (socket push or checkout poll). Features
  // unlock ONLY from this server-verified state — never from the redirect.
  if (msg == WM_APP_PLUSSTATUS) {
    std::unique_ptr<alline::PlusStatus> s((alline::PlusStatus*)lp);
    if (s && s->ok) {
      bool wasPlus = g_plus.plus;
      g_plus = *s;
      if (g_plus.plus && g_plusCheckoutPending) {
        g_plusCheckoutPending = false; g_plusPolls = 0;
        ::KillTimer(hwnd, PLUS_POLL_TIMER);
        ::MessageBoxW(hwnd, L"You're all set ✦\n\nAlline Plus is active on your account — every signed-in device unlocks instantly.", L"Alline Plus", MB_OK | MB_ICONINFORMATION);
      } else if (g_plus.plus && !wasPlus) {
        setStatus(L"✦ Alline Plus is active", false);
      } else if (!g_plus.plus && wasPlus) {
        setStatus(L"Your Alline Plus subscription has ended", true);
      }
      ::InvalidateRect(hwnd, nullptr, FALSE);
    }
    return 0;
  }
  if (blockActive()) {
    switch (msg) {
      case WM_PAINT: paintBlock(hwnd); return 0;
      case WM_ERASEBKGND: return 1;
      case WM_SIZE: layoutBlockControls(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
      case WM_TIMER:
        if (wp == BLOCK_TIMER) { if (!blockActive()) clearBlock(hwnd); else ::InvalidateRect(hwnd, nullptr, FALSE); }
        return 0;  // swallow all other timers while blocked
      case WM_COMMAND:
        if ((HWND)lp == g_blockBtn && HIWORD(wp) == BN_CLICKED) attemptUnblock(hwnd);
        return 0;
      case WM_CHAR: case WM_KEYDOWN: case WM_MOUSEWHEEL:
      case WM_LBUTTONDOWN: case WM_RBUTTONDOWN: case WM_MOUSEMOVE:
        return 0;  // the password field + button are child HWNDs with their own input
      default: break;  // WM_DESTROY, etc. fall through
    }
  }

  if (g_screen == Screen::Home) {
    // Async data + timers are processed the same whether or not the device is gated.
    if (msg == WM_TIMER || msg == WM_APP_CHATS || msg == WM_APP_MSGS || msg == WM_APP_SENTDONE ||
        msg == WM_APP_AVATAR || msg == WM_APP_PRESENCE || msg == WM_APP_E2E || msg == WM_APP_DEVICES ||
        msg == WM_APP_DEVACTION || msg == WM_APP_UPLOADED || msg == WM_APP_MEDIA || msg == WM_APP_SEARCH ||
        msg == WM_APP_USERAV || msg == WM_APP_CALL || msg == WM_APP_READ || msg == WM_APP_VOICE) {
      if (homeProc(hwnd, msg, wp, lp)) return 0;
    }
    if (e2eGated()) {                       // block the app until this device is approved
      switch (msg) {                        // handle only the gate's own UI; everything
        case WM_PAINT: paintGate(hwnd); return 0;   // else (WM_CREATE/DESTROY/…) falls through
        case WM_SIZE: ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
        case WM_ERASEBKGND: return 1;
        case WM_MOUSEMOVE: { POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
          ::SetCursor(::LoadCursorW(nullptr, ::PtInRect(&g_gateBtnR, pt) ? IDC_HAND : IDC_ARROW)); return 0; }
        case WM_LBUTTONDOWN: { POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
          if (::PtInRect(&g_gateBtnR, pt)) doLogout(hwnd); return 0; }
        case WM_CHAR: case WM_KEYDOWN: case WM_MOUSEWHEEL: return 0;  // no chat access
      }
    } else {
      if (msg == WM_PAINT) { paintHome(hwnd); return 0; }
      if (msg == WM_SIZE) { layoutHome(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return 0; }
      if (homeProc(hwnd, msg, wp, lp)) return 0;
    }
  }
  switch (msg) {
    case WM_CREATE:
      g_mainHwnd = hwnd;
      // Watch every REST response for a 401 — the remote-sign-out signal when
      // the socket is down. wp=0 → the handler double-checks against /me.
      alline::http::on_status([](long st) {
        if (st == 401 && g_mainHwnd) ::PostMessageW(g_mainHwnd, WM_APP_SIGNEDOUT, 0, 0);
      });
      setupFrame(hwnd);
      ::SetTimer(hwnd, 1, 530, nullptr);
      if (g_screen == Screen::Home) {           // restored session → straight to Home
        layoutHome(hwnd); loadChats(hwnd); initE2E(hwnd); startSocket(hwnd);
        ::SetTimer(hwnd, 2, 2000, nullptr);
      } else {
        buildFields(); computeLayout(hwnd); g_active = 0; g_caret = 0;
      }
      return 0;
    case WM_SIZE: computeLayout(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
    case WM_GETMINMAXINFO: { auto* m = (MINMAXINFO*)lp; m->ptMinTrackSize.x = S(560); m->ptMinTrackSize.y = S(600); return 0; }
    case WM_ERASEBKGND: return 1;
    case WM_PAINT: onPaint(hwnd); return 0;
    case WM_TIMER: if (wp == 1) { g_caretOn = !g_caretOn; ::InvalidateRect(hwnd, nullptr, FALSE); } return 0;
    case WM_SETFOCUS: case WM_KILLFOCUS: ::InvalidateRect(hwnd, nullptr, FALSE); return 0;
    case WM_MOUSEMOVE: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      bool hot = ::PtInRect(&g_btnR, pt) != 0;
      bool onField = false; for (auto& fr : g_fieldR) if (::PtInRect(&fr, pt)) { onField = true; break; }
      bool onLink = hot || ::PtInRect(&g_createR, pt);
      ::SetCursor(::LoadCursorW(nullptr, onField ? IDC_IBEAM : (onLink ? IDC_HAND : IDC_ARROW)));
      if (hot != g_btnHot) { g_btnHot = hot; ::InvalidateRect(hwnd, &g_btnR, FALSE); }
      return 0;
    }
    case WM_LBUTTONDOWN: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      ::SetFocus(hwnd);
      int hit = -1; for (int i = 0; i < (int)g_fieldR.size(); ++i) if (::PtInRect(&g_fieldR[i], pt)) { hit = i; break; }
      if (hit >= 0) { g_active = hit; g_caret = (int)g_vals[hit].size(); resetCaretBlink(hwnd); }
      else if (::PtInRect(&g_btnR, pt)) { g_btnDown = true; ::InvalidateRect(hwnd, &g_btnR, FALSE); }
      else if (::PtInRect(&g_createR, pt) && !g_busy) {
        g_mode = (g_mode == Mode::Login) ? Mode::Register : Mode::Login;
        buildFields(); setStatus(L"", false); computeLayout(hwnd); ::InvalidateRect(hwnd, nullptr, FALSE);
      }
      else { g_active = -1; ::InvalidateRect(hwnd, nullptr, FALSE); }
      return 0;
    }
    case WM_LBUTTONUP: {
      POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
      if (g_btnDown) { g_btnDown = false; ::InvalidateRect(hwnd, &g_btnR, FALSE); if (::PtInRect(&g_btnR, pt)) doSubmit(hwnd); }
      return 0;
    }
    case WM_CHAR: onChar(hwnd, (wchar_t)wp); return 0;
    case WM_KEYDOWN: onKey(hwnd, wp); return 0;
    case WM_APP_LOGINDONE: {
      auto* res = (LoginResult*)lp; g_busy = false;
      if (res->success) {
        g_me = res->message;               // username
        saveSession();                      // remember the login across restarts
        g_screen = Screen::Home; g_status.clear(); g_selChat = -1;
        g_chats = loadChatsCache();         // show cached list instantly
        layoutHome(hwnd); loadChats(hwnd); initE2E(hwnd); startSocket(hwnd);
        ::SetTimer(hwnd, 2, 2000, nullptr);  // light message refresh while open
        ::InvalidateRect(hwnd, nullptr, FALSE);
      } else {
        setStatus(res->message, true); ::InvalidateRect(hwnd, nullptr, FALSE);
      }
      delete res; return 0;
    }
    case WM_DESTROY:
      if (g_callGroup) lk::leave();
      // Data & Storage → Clear cache on exit.
      if (set::prefBool("storage::Clear cache on exit", false)) clearAppCache();
      g_sock.stop(); rtc::stop();
      if (g_waveIn) { ::waveInReset(g_waveIn); ::waveInClose(g_waveIn); g_waveIn = nullptr; }
      ::mciSendStringW(L"close allinevoice", nullptr, 0, nullptr);
      ::KillTimer(hwnd, 1); ::KillTimer(hwnd, 2); ::KillTimer(hwnd, 3); ::KillTimer(hwnd, 4); ::KillTimer(hwnd, 5); ::KillTimer(hwnd, 6); ::KillTimer(hwnd, 7); ::KillTimer(hwnd, 9); ::KillTimer(hwnd, 10);
      freeBackbuffer(); freeNotifBackbuffer(); ::PostQuitMessage(0); return 0;
  }
  return ::DefWindowProcW(hwnd, msg, wp, lp);
}

}  // namespace

// Safety net: log a symbolized stack trace whenever a debug CRT assert
// (e.g. "vector subscript out of range") fires, then continue without the
// blocking dialog. (Temporary — remove once no asserts are seen in the log.)
int __cdecl allineAssertHook(int, char* message, int* returnValue) {
  if (returnValue) *returnValue = 0;   // continue execution (suppress abort/dialog)
  void* frames[62]; USHORT n = ::CaptureStackBackTrace(0, 62, frames, nullptr);
  HANDLE proc = ::GetCurrentProcess();
  static bool inited = false;
  if (!inited) { ::SymSetOptions(SYMOPT_LOAD_LINES | SYMOPT_DEFERRED_LOADS); ::SymInitialize(proc, nullptr, TRUE); inited = true; }
  std::string out = "=== assert ===\n";
  if (message) out += std::string(message) + "\n";
  char buf[sizeof(SYMBOL_INFO) + 260];
  SYMBOL_INFO* sym = (SYMBOL_INFO*)buf; sym->SizeOfStruct = sizeof(SYMBOL_INFO); sym->MaxNameLen = 255;
  for (USHORT i = 0; i < n; ++i) {
    DWORD64 addr = (DWORD64)frames[i], disp = 0; char nm[300] = "?";
    if (::SymFromAddr(proc, addr, &disp, sym)) { strncpy(nm, sym->Name, 299); nm[299] = 0; }
    IMAGEHLP_LINE64 line{}; line.SizeOfStruct = sizeof(line); DWORD ld = 0; char ln[500];
    if (::SymGetLineFromAddr64(proc, addr, &ld, &line)) snprintf(ln, sizeof ln, "  %s  (%s:%lu)\n", nm, line.FileName, line.LineNumber);
    else snprintf(ln, sizeof ln, "  %s\n", nm);
    out += ln;
  }
  out += "\n";
  std::ofstream f(cacheDir() + L"\\assert.log", std::ios::app); f << out;
  return TRUE;   // handled — do not show the dialog or break
}

int WINAPI wWinMain(HINSTANCE hInst, HINSTANCE, PWSTR, int nShow) {
  _CrtSetReportHook(allineAssertHook);
  ::SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
  ::CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
  ULONG_PTR gdipToken = 0; GdiplusStartupInput gdipInput; GdiplusStartup(&gdipToken, &gdipInput, nullptr);
  initDirectWrite();  // color-emoji text rendering

  std::wstring dir = exeDir();
  g_pattern = loadBitmapUnlocked(dir + L"\\pattern.png");
  // Prefer the browser-accurate pre-rendered wordmark (correct gradient stroke);
  // fall back to the nanosvg rasterization, then the plain logo mark.
  g_logo = loadBitmapUnlocked(dir + L"\\alline.png");
  if (!g_logo) g_logo = rasterizeSvg(dir + L"\\alline.svg", 560);
  if (!g_logo) g_logo = loadBitmapUnlocked(dir + L"\\logo.png");
  g_mark = loadBitmapUnlocked(dir + L"\\logo.png");  // rail badge (favicon "A" mark)

  set::loadPrefs();   // chat/appearance settings drive real behavior app-wide
  applyTheme();       // restore dark mode + chat wallpaper

  // Remember-me: if a saved session exists, start on Home with the cached list.
  if (loadSession()) { g_screen = Screen::Home; g_chats = loadChatsCache(); }

  WNDCLASSEXW wc{ sizeof(wc) };
  wc.lpfnWndProc = WndProc; wc.hInstance = hInst;
  wc.hCursor = ::LoadCursorW(nullptr, IDC_ARROW);
  wc.hbrBackground = nullptr; wc.style = CS_HREDRAW | CS_VREDRAW;
  wc.lpszClassName = L"AllineChatLogin"; wc.hIcon = ::LoadIconW(nullptr, IDI_APPLICATION);
  ::RegisterClassExW(&wc);

  int dpi = (int)::GetDpiForSystem();
  int w = ::MulDiv(1000, dpi, 96), h = ::MulDiv(720, dpi, 96);
  int x = (::GetSystemMetrics(SM_CXSCREEN) - w) / 2, y = (::GetSystemMetrics(SM_CYSCREEN) - h) / 2;
  HWND hwnd = ::CreateWindowExW(0, wc.lpszClassName, L"Alline Chat", WS_OVERLAPPEDWINDOW,
                                x, y, w, h, nullptr, nullptr, hInst, nullptr);
  // Reflect the pref already restored by applyTheme() above — it no-op'd on the
  // DWM attribute earlier since g_mainHwnd (and this hwnd) didn't exist yet.
  BOOL dark = g_dark; ::DwmSetWindowAttribute(hwnd, 20, &dark, sizeof(dark));
  ::ShowWindow(hwnd, nShow); ::SetFocus(hwnd); ::UpdateWindow(hwnd);

  MSG msg;
  while (::GetMessageW(&msg, nullptr, 0, 0) > 0) { ::TranslateMessage(&msg); ::DispatchMessageW(&msg); }
  GdiplusShutdown(gdipToken);
  return 0;
}
