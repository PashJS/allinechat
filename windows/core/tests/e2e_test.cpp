// End-to-end E2E test against live prod: account A sends an encrypted DM to
// account B through the real server; B decrypts it with its private key.
#include "alline/api.h"
#include "alline/crypto.h"
#include "alline/e2e.h"
#include <cstdio>
#include <string>
#include <ctime>
#include <thread>
#include <chrono>

using namespace alline;

static std::string mkDeviceId(const std::string& tag) {
  std::string r = crypto::randomBytes(8);
  std::string h; static const char* hex = "0123456789abcdef";
  for (unsigned char c : r) { h += hex[c >> 4]; h += hex[c & 15]; }
  return tag + "-" + h;
}

// Register a device for `api`'s logged-in user; returns its status.
static std::string registerDevice(Api& api, crypto::RsaKey& priv, std::string& deviceId, const char* label) {
  crypto::rsaGenerate(priv);
  deviceId = mkDeviceId(label);
  std::string spki = crypto::rsaExportSpkiB64(priv);
  auto ch = api.devices_challenge();
  if (!ch.ok) return "challenge-fail";
  std::string sig = crypto::rsaSignPkcs1Sha256(priv, crypto::b64decode(ch.nonce));
  auto reg = api.devices_register(deviceId, spki, label, ch.nonce, crypto::b64encode(sig));
  return reg.ok ? reg.status : ("register-fail: " + reg.error);
}

int main() {
  const std::string BASE = "https://allinechat.com";

  // Account A — the existing throwaway.
  Api A(BASE);
  auto la = A.login("wintest_83018", "testpass123");
  printf("A login: %s (%s)\n", la.success ? "ok" : "FAIL", la.user.username.c_str());
  if (!la.success) return 1;

  crypto::RsaKey privA; std::string devA;
  printf("A device: %s\n", registerDevice(A, privA, devA, "winA").c_str());

  // Account B — a fresh account.
  Api B(BASE);
  std::string bu = "winb_" + std::to_string((long)time(nullptr) % 1000000);
  auto rb = B.regist(bu, bu + "@example.com", "", "testpass123");
  printf("B register: %s (%s)\n", rb.success ? "ok" : "FAIL", rb.user.username.c_str());
  if (!rb.success) { printf("  err=%s\n", rb.error.c_str()); return 1; }

  crypto::RsaKey privB; std::string devB;
  printf("B device: %s\n", registerDevice(B, privB, devB, "winB").c_str());

  // A → B encrypted DM.
  auto bDevs = A.devices_of(bu);
  auto aDevs = A.devices_of("wintest_83018");
  printf("A sees B devices=%zu, own devices=%zu\n", bDevs.size(), aDevs.size());
  std::vector<e2e::Device> all = bDevs; all.insert(all.end(), aDevs.begin(), aDevs.end());
  const std::string msg = "hello from native E2E \xF0\x9F\x94\x92\xF0\x9F\x8E\x89";
  std::string env = e2e::encryptForDevices(msg, all);
  printf("envelope encrypted: %s\n", e2e::isEncrypted(env) ? "YES" : "NO (plaintext!)");
  bool sent = A.send_dm(bu, env);
  printf("send_dm: %s\n", sent ? "ok" : "FAIL");

  std::this_thread::sleep_for(std::chrono::milliseconds(1500));

  // B reads + decrypts.
  auto msgs = B.messages_with("wintest_83018");
  printf("B fetched %zu messages\n", msgs.size());
  bool pass = false;
  for (auto it = msgs.rbegin(); it != msgs.rend(); ++it) {
    if (!e2e::isEncrypted(it->text)) continue;
    auto d = e2e::decryptE2E2(it->text, devB, privB);
    printf("B decrypt: ok=%d text=\"%s\"\n", d.ok, d.text.c_str());
    if (d.ok && d.text == msg) { pass = true; break; }
  }
  printf(pass ? "\nE2E END-TO-END: PASS\n" : "\nE2E END-TO-END: FAIL\n");
  return pass ? 0 : 1;
}
