// Interop test harness for the CNG crypto. Subcommands emit/consume artifacts
// that openssl.exe cross-checks (see tests/crypto_interop.sh).
#include "alline/crypto.h"
#include "alline/e2e.h"
#include <cstdio>
#include <string>
#include <fstream>

using namespace alline;

static std::string readFile(const char* p) {
  std::ifstream f(p, std::ios::binary);
  return std::string((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
}
static void writeFile(const char* p, const std::string& d) {
  std::ofstream f(p, std::ios::binary); f.write(d.data(), (std::streamsize)d.size());
}
static std::string fixedKey() { std::string k(32, '\0'); for (int i = 0; i < 32; ++i) k[i] = (char)i; return k; }
static std::string toHex(const std::string& s) {
  static const char* h = "0123456789abcdef"; std::string o;
  for (unsigned char c : s) { o += h[c >> 4]; o += h[c & 15]; } return o;
}

int main(int argc, char** argv) {
  std::string mode = argc > 1 ? argv[1] : "selftest";

  if (mode == "keygen") {          // keygen <privOut.b64> <spkiOut.b64>
    crypto::RsaKey k;
    if (!crypto::rsaGenerate(k)) { printf("keygen FAIL\n"); return 1; }
    writeFile(argv[2], crypto::rsaExportPrivateB64(k));
    writeFile(argv[3], crypto::rsaExportSpkiB64(k));
    printf("ok\n"); return 0;
  }
  if (mode == "wrap") {            // wrap <spki.b64> <out.bin>  (wraps the fixed key)
    crypto::RsaKey pub;
    if (!crypto::rsaImportSpkiB64(readFile(argv[2]), pub)) { printf("import FAIL\n"); return 1; }
    std::string w = crypto::rsaOaepWrapSha256Mgf1Sha1(pub, fixedKey());
    if (w.empty()) { printf("wrap FAIL\n"); return 1; }
    writeFile(argv[3], w); printf("ok\n"); return 0;
  }
  if (mode == "unwrap") {          // unwrap <priv.b64> <wrapped.bin>  -> prints hex
    crypto::RsaKey priv;
    if (!crypto::rsaImportPrivateB64(readFile(argv[2]), priv)) { printf("import FAIL\n"); return 1; }
    std::string k = crypto::rsaOaepUnwrapSha256Mgf1Sha1(priv, readFile(argv[3]));
    printf("%s\n", toHex(k).c_str()); return 0;
  }
  if (mode == "sign") {            // sign <priv.b64> <nonce.bin> <sig.bin>
    crypto::RsaKey priv;
    if (!crypto::rsaImportPrivateB64(readFile(argv[2]), priv)) { printf("import FAIL\n"); return 1; }
    std::string sig = crypto::rsaSignPkcs1Sha256(priv, readFile(argv[3]));
    writeFile(argv[4], sig); printf("ok\n"); return 0;
  }
  if (mode == "encfor") {          // encfor <spki.b64> <deviceId> <plaintext> -> prints envelope
    std::vector<e2e::Device> devs = { { argv[3], readFile(argv[2]) } };
    printf("%s", e2e::encryptForDevices(argv[4], devs).c_str()); return 0;
  }
  if (mode == "decfor") {          // decfor <priv.b64> <deviceId> <envelopeFile> -> prints plaintext
    crypto::RsaKey priv;
    if (!crypto::rsaImportPrivateB64(readFile(argv[2]), priv)) { printf("import FAIL\n"); return 1; }
    auto d = e2e::decryptE2E2(readFile(argv[4]), argv[3], priv);
    if (!d.ok) { printf("DECRYPT FAIL\n"); return 1; }
    printf("%s", d.text.c_str()); return 0;
  }

  // selftest — internal round-trips.
  int fails = 0;
  {
    crypto::RsaKey k; bool ok = crypto::rsaGenerate(k);
    std::string spki = crypto::rsaExportSpkiB64(k);
    crypto::RsaKey pub; ok &= crypto::rsaImportSpkiB64(spki, pub);
    std::string key = fixedKey();
    std::string w = crypto::rsaOaepWrapSha256Mgf1Sha1(pub, key);
    std::string u = crypto::rsaOaepUnwrapSha256Mgf1Sha1(k, w);
    printf("[%s] OAEP wrap/unwrap round-trip\n", (ok && u == key) ? "PASS" : "FAIL"); fails += !(ok && u == key);
  }
  {
    std::string key = fixedKey(), iv = crypto::randomBytes(12), pt = "hello \xF0\x9F\x98\x80 world";
    std::string ct = crypto::aesGcmEncrypt(key, iv, pt);
    bool dok = false; std::string back = crypto::aesGcmDecrypt(key, iv, ct, dok);
    printf("[%s] AES-256-GCM round-trip\n", (dok && back == pt) ? "PASS" : "FAIL"); fails += !(dok && back == pt);
    // Tamper → must fail.
    std::string bad = ct; bad[0] ^= 1; bool tok = true; crypto::aesGcmDecrypt(key, iv, bad, tok);
    printf("[%s] GCM tamper rejected\n", (!tok) ? "PASS" : "FAIL"); fails += (tok);
  }
  {
    crypto::RsaKey a; crypto::rsaGenerate(a);
    std::string spki = crypto::rsaExportSpkiB64(a);
    std::vector<e2e::Device> devs = { { "dev-1", spki } };
    std::string env = e2e::encryptForDevices("secret \xF0\x9F\x94\x92 msg", devs);
    bool isEnv = env.rfind("[E2E2]", 0) == 0;
    auto d = e2e::decryptE2E2(env, "dev-1", a);
    printf("[%s] E2E2 envelope round-trip\n", (isEnv && d.ok && d.text == "secret \xF0\x9F\x94\x92 msg") ? "PASS" : "FAIL");
    fails += !(isEnv && d.ok && d.text == "secret \xF0\x9F\x94\x92 msg");
    // Wrong device → not decryptable.
    auto d2 = e2e::decryptE2E2(env, "other", a);
    printf("[%s] wrong-device rejected\n", (!d2.ok) ? "PASS" : "FAIL"); fails += (d2.ok);
  }
  printf(fails ? "\nSELFTEST FAILED (%d)\n" : "\nSELFTEST OK\n", fails);
  return fails ? 1 : 0;
}
