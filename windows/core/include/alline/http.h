// Alline Chat — Windows native core: HTTP client.
//
// A thin synchronous wrapper over WinHTTP (ships with Windows, no extra deps).
// Everything the app needs to talk to the Alline backend is same-origin JSON
// over HTTPS, so this stays deliberately small: build a request, get back a
// status code + body. The typed API layer (api.h) sits on top of this.
#pragma once

#include <string>
#include <vector>
#include <utility>

namespace alline::http {

struct Header {
  std::wstring name;
  std::wstring value;
};

struct Response {
  long status = 0;          // HTTP status code, or 0 on a transport failure
  std::string body;         // raw response body (UTF-8 for our JSON APIs)
  std::string error;        // non-empty when the request never completed
  bool network_ok = false;  // true if we got any HTTP response at all

  // 2xx convenience.
  bool ok() const { return status >= 200 && status < 300; }
};

// Core request. `method` is "GET"/"POST"/etc. `url` is a full https URL.
// `body` is sent as-is (may be empty). Extra headers are appended verbatim;
// Content-Type/Accept default to application/json unless overridden.
Response request(const std::string& method,
                 const std::string& url,
                 const std::string& body = {},
                 const std::vector<Header>& headers = {});

// Convenience helpers. `bearer` (when non-empty) adds Authorization: Bearer …
Response get(const std::string& url, const std::string& bearer = {});
Response post_json(const std::string& url, const std::string& json_body,
                   const std::string& bearer = {});
// POST a raw body with an explicit Content-Type (no JSON default) — for uploads.
Response post_raw(const std::string& url, const std::string& body,
                  const std::string& content_type, const std::string& bearer = {});

// Observe every completed response's HTTP status. Fires on the requesting
// thread — keep the callback cheap and thread-safe (e.g. PostMessage). The app
// uses this to notice 401s, which mean the session was revoked remotely.
void on_status(void (*cb)(long));

}  // namespace alline::http
