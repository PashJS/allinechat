// WinHTTP implementation of alline::http. Synchronous; one connection per call.
// Good enough for the REST surface (login, chats, messages, devices). Realtime
// runs over the Socket.IO client instead, not here.
#include "alline/http.h"

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <winhttp.h>
#include <atomic>
#include <memory>

#pragma comment(lib, "winhttp.lib")

namespace alline::http {
namespace {

std::wstring widen(const std::string& s) {
  if (s.empty()) return {};
  int n = ::MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), nullptr, 0);
  std::wstring w(n, L'\0');
  ::MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), w.data(), n);
  return w;
}

// RAII for WinHTTP handles.
struct Handle {
  HINTERNET h = nullptr;
  Handle() = default;
  explicit Handle(HINTERNET x) : h(x) {}
  ~Handle() { if (h) ::WinHttpCloseHandle(h); }
  Handle(const Handle&) = delete;
  Handle& operator=(const Handle&) = delete;
  operator HINTERNET() const { return h; }
  explicit operator bool() const { return h != nullptr; }
};

Response fail(const std::string& msg) {
  Response r;
  r.error = msg + " (win32=" + std::to_string(::GetLastError()) + ")";
  return r;
}

}  // namespace

// Global response-status observer (see http.h). Plain atomic function pointer:
// requests run on many worker threads and this avoids std::function locking.
static std::atomic<void (*)(long)> g_statusCb{nullptr};
void on_status(void (*cb)(long)) { g_statusCb.store(cb); }

Response request(const std::string& method, const std::string& url,
                 const std::string& body, const std::vector<Header>& headers) {
  std::wstring wurl = widen(url);

  URL_COMPONENTS uc{};
  uc.dwStructSize = sizeof(uc);
  wchar_t host[256] = {0};
  wchar_t path[2048] = {0};
  uc.lpszHostName = host; uc.dwHostNameLength = (DWORD)std::size(host);
  uc.lpszUrlPath = path; uc.dwUrlPathLength = (DWORD)std::size(path);
  uc.dwSchemeLength = (DWORD)-1;
  if (!::WinHttpCrackUrl(wurl.c_str(), (DWORD)wurl.size(), 0, &uc))
    return fail("WinHttpCrackUrl");

  const bool secure = (uc.nScheme == INTERNET_SCHEME_HTTPS);

  Handle session(::WinHttpOpen(L"AllineChat-Windows/0.1",
                               WINHTTP_ACCESS_TYPE_AUTOMATIC_PROXY,
                               WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0));
  if (!session) return fail("WinHttpOpen");

  Handle connect(::WinHttpConnect(session, host, uc.nPort, 0));
  if (!connect) return fail("WinHttpConnect");

  std::wstring full_path = path[0] ? path : L"/";
  Handle req(::WinHttpOpenRequest(
      connect, widen(method).c_str(), full_path.c_str(), nullptr,
      WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES,
      secure ? WINHTTP_FLAG_SECURE : 0));
  if (!req) return fail("WinHttpOpenRequest");

  // Default to JSON, but let the caller override Content-Type (e.g. uploads).
  bool has_ct = false;
  for (const auto& h : headers) if (_wcsicmp(h.name.c_str(), L"Content-Type") == 0) has_ct = true;
  std::wstring hdrs;
  if (!has_ct) hdrs += L"Content-Type: application/json\r\n";
  hdrs += L"Accept: application/json\r\n";
  for (const auto& h : headers) hdrs += h.name + L": " + h.value + L"\r\n";

  if (!::WinHttpSendRequest(req, hdrs.c_str(), (DWORD)-1,
                            body.empty() ? WINHTTP_NO_REQUEST_DATA : (LPVOID)body.data(),
                            (DWORD)body.size(), (DWORD)body.size(), 0))
    return fail("WinHttpSendRequest");

  if (!::WinHttpReceiveResponse(req, nullptr)) return fail("WinHttpReceiveResponse");

  Response out;
  out.network_ok = true;

  DWORD code = 0, len = sizeof(code);
  if (::WinHttpQueryHeaders(req, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
                            WINHTTP_HEADER_NAME_BY_INDEX, &code, &len, WINHTTP_NO_HEADER_INDEX))
    out.status = (long)code;

  for (;;) {
    DWORD avail = 0;
    if (!::WinHttpQueryDataAvailable(req, &avail)) { out.error = "QueryDataAvailable"; break; }
    if (avail == 0) break;
    std::string chunk(avail, '\0');
    DWORD read = 0;
    if (!::WinHttpReadData(req, chunk.data(), avail, &read)) { out.error = "ReadData"; break; }
    out.body.append(chunk.data(), read);
  }
  if (auto cb = g_statusCb.load()) cb(out.status);
  return out;
}

Response get(const std::string& url, const std::string& bearer) {
  std::vector<Header> h;
  if (!bearer.empty()) h.push_back({L"Authorization", widen("Bearer " + bearer)});
  return request("GET", url, {}, h);
}

Response post_json(const std::string& url, const std::string& json_body,
                   const std::string& bearer) {
  std::vector<Header> h;
  if (!bearer.empty()) h.push_back({L"Authorization", widen("Bearer " + bearer)});
  return request("POST", url, json_body, h);
}

Response post_raw(const std::string& url, const std::string& body,
                  const std::string& content_type, const std::string& bearer) {
  std::vector<Header> h;
  h.push_back({L"Content-Type", widen(content_type)});
  if (!bearer.empty()) h.push_back({L"Authorization", widen("Bearer " + bearer)});
  return request("POST", url, body, h);
}

}  // namespace alline::http
