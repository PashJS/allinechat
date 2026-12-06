// Sets up a revoked device end-to-end and seeds it as the Windows app's identity
// so launching the app lands on the "This device was removed" screen.
#include "alline/api.h"
#include "alline/crypto.h"
#include <cstdio>
#include <string>
#include <ctime>
#include <fstream>
#include <cstdlib>
#include <nlohmann/json.hpp>
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>

using namespace alline;
using json = nlohmann::json;

static std::string mkId(const std::string& tag) {
  std::string r = crypto::randomBytes(6), h; static const char* hex = "0123456789abcdef";
  for (unsigned char c : r) { h += hex[c >> 4]; h += hex[c & 15]; }
  return tag + "-" + h;
}
static std::string reg(Api& api, crypto::RsaKey& priv, std::string& id, const char* label) {
  crypto::rsaGenerate(priv); id = mkId(label);
  auto ch = api.devices_challenge();
  std::string sig = crypto::rsaSignPkcs1Sha256(priv, crypto::b64decode(ch.nonce));
  auto r = api.devices_register(id, crypto::rsaExportSpkiB64(priv), label, ch.nonce, crypto::b64encode(sig));
  return r.ok ? r.status : ("FAIL:" + r.error);
}

int main() {
  const std::string BASE = "https://allinechat.com", PW = "testpass123";
  std::string u = "revk_" + std::to_string((long)time(nullptr) % 1000000);

  Api A(BASE);
  auto rr = A.regist(u, u + "@example.com", "", PW);
  printf("account %s: %s\n", u.c_str(), rr.success ? "ok" : "FAIL");
  if (!rr.success) return 1;

  Api B(BASE); B.login(u, PW);   // second session/token

  crypto::RsaKey pA, pB; std::string dA, dB;
  printf("device A (trusted phone): %s\n", reg(A, pA, dA, "Pixel 8 Pro").c_str());
  printf("device B (this Windows) : %s\n", reg(B, pB, dB, "Windows \xC2\xB7 Desktop").c_str());

  auto ap = A.device_approve(dB); printf("approve B: %s (%s)\n", ap.ok ? "ok" : "FAIL", ap.status.c_str());
  auto rv = A.device_revoke(dB, PW); printf("revoke B: %s (%s%s)\n", rv.ok ? "ok" : "FAIL", rv.status.c_str(), rv.error.c_str());

  // Seed the Windows app cache to BE device B (now revoked).
  wchar_t* base = _wgetenv(L"LOCALAPPDATA");
  std::wstring dir = std::wstring(base ? base : L".") + L"\\AllineChat";
  ::CreateDirectoryW(dir.c_str(), nullptr);
  { json s; s["token"] = B.token(); s["username"] = u;
    std::ofstream(dir + L"\\session.json", std::ios::binary) << s.dump(); }
  { json d; d["deviceId"] = dB; d["priv"] = crypto::rsaExportPrivateB64(pB);
    std::wstring path = dir + L"\\device_" + std::wstring(u.begin(), u.end()) + L".json";
    std::ofstream(path, std::ios::binary) << d.dump(); }
  printf("seeded cache as revoked device B for user %s\n", u.c_str());
  return 0;
}
