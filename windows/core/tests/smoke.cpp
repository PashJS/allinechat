// Smoke test for the Windows native core. Proves the toolchain end-to-end:
// MSVC compiles it, WinHTTP does real TLS to the production server, and
// nlohmann/json parses the responses. No secrets, no account mutation — it
// only hits public/negative paths.
#include <iostream>
#include "alline/http.h"
#include "alline/api.h"

static void line() { std::cout << "----------------------------------------\n"; }

int main() {
  using namespace alline;
  const std::string BASE = "https://allinechat.com";

  std::cout << "Alline Chat - Windows native core smoke test\n";
  line();

  // 1) Raw HTTPS GET — proves WinHTTP + TLS + read loop.
  auto v = http::get(BASE + "/version");
  std::cout << "GET /version  -> status=" << v.status
            << " network_ok=" << v.network_ok
            << " bytes=" << v.body.size() << "\n";
  if (!v.error.empty()) std::cout << "   error: " << v.error << "\n";
  std::cout << "   body: " << v.body.substr(0, 160) << "\n";
  line();

  // 2) Typed login with bogus creds — proves POST + JSON build/parse.
  //    Expect a non-success AuthResult with an error string (400/401).
  Api api(BASE);
  auto lr = api.login("__nobody_smoke__@example.com", "definitely-wrong");
  std::cout << "POST /login (bogus) -> status=" << lr.status
            << " success=" << lr.success
            << " banned=" << lr.banned << "\n";
  std::cout << "   error: " << lr.error << "\n";
  line();

  // Verdict: the stack works if we got real HTTP responses back.
  const bool ok = v.network_ok && lr.status != 0 && !lr.success;
  std::cout << (ok ? "SMOKE OK - native core talks to the server.\n"
                   : "SMOKE FAILED - see errors above.\n");
  return ok ? 0 : 1;
}
