// WinHTTP-WebSocket implementation of alline::SocketIO.
//
// Speaks Engine.IO v4 + Socket.IO over a single WebSocket:
//   • Engine.IO OPEN  "0{...}"      → we reply Socket.IO CONNECT "40"
//   • Engine.IO PING  "2"           → we reply PONG "3"
//   • Socket.IO CONNECT ack "40{…}" → connection is live
//   • Socket.IO EVENT "42[ev,data]" → dispatched to the handler
// Emits are "42["+JSON.stringify([event,data]). The background thread owns the
// connection and reconnects with exponential backoff.
#include "alline/socket.h"

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <winhttp.h>
#include <algorithm>
#include <cctype>

#include <nlohmann/json.hpp>

#pragma comment(lib, "winhttp.lib")

using json = nlohmann::json;

namespace alline {
namespace {

std::wstring widen(const std::string& s) {
  if (s.empty()) return {};
  int n = ::MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), nullptr, 0);
  std::wstring w(n, L'\0');
  ::MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), w.data(), n);
  return w;
}

std::string urlEncode(const std::string& s) {
  static const char* hex = "0123456789ABCDEF";
  std::string out;
  for (unsigned char c : s) {
    if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
        (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~') {
      out += (char)c;
    } else { out += '%'; out += hex[c >> 4]; out += hex[c & 0xF]; }
  }
  return out;
}

}  // namespace

SocketIO::SocketIO() = default;
SocketIO::~SocketIO() { stop(); }

void SocketIO::configure(std::string base_url, std::string token) {
  base_ = std::move(base_url);
  token_ = std::move(token);
}

void SocketIO::start() {
  if (running_.exchange(true)) return;          // already running
  lastRx_.store(::GetTickCount64());
  thread_ = std::thread([this] { run(); });
  watchdog_ = std::thread([this] { watch(); });
}

void SocketIO::stop() {
  bool was = running_.exchange(false);
  closeSocket();                                // unblock a pending receive
  if (thread_.joinable()) thread_.join();
  if (watchdog_.joinable()) watchdog_.join();
  (void)was;
}

// Liveness watchdog. Engine.IO pings every ~25 s, so a healthy connection is
// never silent for long. When an intermediary (CDN edge / proxy) drops the
// origin side without closing ours, the blocking receive would wait forever on
// a zombie socket — force-close the handles to error it out so run() can
// reconnect with a fresh handshake.
void SocketIO::watch() {
  constexpr unsigned long long kSilentMs = 60000;
  while (running_.load()) {
    for (int i = 0; i < 20 && running_.load(); ++i) ::Sleep(100);
    if (!running_.load()) break;
    if (connected_.load() && ::GetTickCount64() - lastRx_.load() > kSilentMs) closeSocket();
  }
}

void SocketIO::run() {
  int backoff = 1000;
  while (running_.load()) {
    bool didConnect = connectOnce();
    if (!running_.load()) break;
    if (didConnect) backoff = 1000;             // healthy session → reset backoff
    for (int slept = 0; slept < backoff && running_.load(); slept += 100) ::Sleep(100);
    backoff = std::min(backoff * 2, 10000);
  }
}

bool SocketIO::connectOnce() {
  connected_.store(false);
  bool sawConnect = false;

  std::wstring wurl = widen(base_ + "/socket.io/?EIO=4&transport=websocket&token=" + urlEncode(token_));
  URL_COMPONENTS uc{}; uc.dwStructSize = sizeof(uc);
  wchar_t host[256] = {0}, path[2048] = {0};
  uc.lpszHostName = host; uc.dwHostNameLength = (DWORD)std::size(host);
  uc.lpszUrlPath = path; uc.dwUrlPathLength = (DWORD)std::size(path);
  uc.dwSchemeLength = (DWORD)-1;
  if (!::WinHttpCrackUrl(wurl.c_str(), (DWORD)wurl.size(), 0, &uc)) return false;
  const bool secure = (uc.nScheme == INTERNET_SCHEME_HTTPS);

  HINTERNET session = ::WinHttpOpen(L"AllineChat-Windows/0.1", WINHTTP_ACCESS_TYPE_AUTOMATIC_PROXY,
                                    WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0);
  if (!session) return false;
  HINTERNET conn = ::WinHttpConnect(session, host, uc.nPort, 0);
  if (!conn) { ::WinHttpCloseHandle(session); return false; }
  HINTERNET req = ::WinHttpOpenRequest(conn, L"GET", path, nullptr, WINHTTP_NO_REFERER,
                                       WINHTTP_DEFAULT_ACCEPT_TYPES, secure ? WINHTTP_FLAG_SECURE : 0);
  if (!req) { ::WinHttpCloseHandle(conn); ::WinHttpCloseHandle(session); return false; }

  BOOL ok = ::WinHttpSetOption(req, WINHTTP_OPTION_UPGRADE_TO_WEB_SOCKET, nullptr, 0) &&
            ::WinHttpSendRequest(req, WINHTTP_NO_ADDITIONAL_HEADERS, 0, nullptr, 0, 0, 0) &&
            ::WinHttpReceiveResponse(req, nullptr);
  HINTERNET ws = ok ? ::WinHttpWebSocketCompleteUpgrade(req, 0) : nullptr;
  if (!ws) { ::WinHttpCloseHandle(req); ::WinHttpCloseHandle(conn); ::WinHttpCloseHandle(session); return false; }

  { std::lock_guard<std::mutex> lk(handleMx_); session_ = session; conn_ = conn; request_ = req; ws_ = ws; }
  if (!running_.load()) { closeSocket(); return false; }

  // Receive loop — accumulate fragments into a full message, then dispatch.
  BYTE buf[8192];
  std::string msg;
  for (;;) {
    DWORD read = 0; WINHTTP_WEB_SOCKET_BUFFER_TYPE type;
    DWORD rc = ::WinHttpWebSocketReceive(ws, buf, sizeof(buf), &read, &type);
    if (rc != NO_ERROR) break;                              // closed / cancelled / error
    lastRx_.store(::GetTickCount64());                      // feed the liveness watchdog
    if (type == WINHTTP_WEB_SOCKET_CLOSE_BUFFER_TYPE) break;
    if (read) msg.append((const char*)buf, read);
    if (type == WINHTTP_WEB_SOCKET_UTF8_MESSAGE_BUFFER_TYPE ||
        type == WINHTTP_WEB_SOCKET_BINARY_MESSAGE_BUFFER_TYPE) {
      // A CONNECT ack arriving here marks us live; track it for backoff reset.
      if (!connected_.load() && msg.size() >= 2 && msg[0] == '4' && msg[1] == '0') sawConnect = true;
      dispatch(msg);
      msg.clear();
    }
    if (!running_.load()) break;
  }

  if (connected_.exchange(false) && onState_) onState_(false);
  closeSocket();
  return sawConnect;
}

void SocketIO::dispatch(const std::string& msg) {
  if (msg.empty()) return;
  const char eio = msg[0];
  if (eio == '0') { sendFrame("40"); return; }              // Engine.IO OPEN → Socket.IO CONNECT
  if (eio == '2') { sendFrame("3"); return; }               // Engine.IO PING → PONG
  if (eio == '3') return;                                    // PONG (unused)
  if (eio != '4' || msg.size() < 2) return;                 // only Engine.IO MESSAGE below
  const char sio = msg[1];
  if (sio == '0') {                                          // Socket.IO CONNECT ack
    connected_.store(true);
    if (onState_) onState_(true);
    return;
  }
  if (sio != '2') return;                                    // only EVENT below
  // "42" (+ optional numeric ack id) + JSON array [event, data].
  size_t p = 2;
  while (p < msg.size() && std::isdigit((unsigned char)msg[p])) ++p;
  json arr = json::parse(msg.begin() + p, msg.end(), nullptr, false);
  if (!arr.is_array() || arr.empty() || !arr[0].is_string()) return;
  std::string ev = arr[0].get<std::string>();
  std::string data = arr.size() > 1 ? arr[1].dump() : std::string("{}");
  if (onEvent_) onEvent_(ev, data);
}

bool SocketIO::emit(const std::string& event, const std::string& dataJson) {
  if (!connected_.load()) return false;
  json d = json::parse(dataJson, nullptr, false);
  if (d.is_discarded()) d = json::object();
  json arr = json::array(); arr.push_back(event); arr.push_back(d);
  return sendFrame("42" + arr.dump());
}

bool SocketIO::sendFrame(const std::string& frame) {
  HINTERNET h;
  { std::lock_guard<std::mutex> lk(handleMx_); h = (HINTERNET)ws_; }
  if (!h) return false;
  std::lock_guard<std::mutex> s(sendMx_);
  DWORD rc = ::WinHttpWebSocketSend(h, WINHTTP_WEB_SOCKET_UTF8_MESSAGE_BUFFER_TYPE,
                                    (PVOID)frame.data(), (DWORD)frame.size());
  return rc == NO_ERROR;
}

void SocketIO::closeSocket() {
  std::lock_guard<std::mutex> lk(handleMx_);
  if (ws_)      { ::WinHttpCloseHandle((HINTERNET)ws_); ws_ = nullptr; }
  if (request_) { ::WinHttpCloseHandle((HINTERNET)request_); request_ = nullptr; }
  if (conn_)    { ::WinHttpCloseHandle((HINTERNET)conn_); conn_ = nullptr; }
  if (session_) { ::WinHttpCloseHandle((HINTERNET)session_); session_ = nullptr; }
}

}  // namespace alline
