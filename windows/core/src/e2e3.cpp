// E2E3 for the Windows core. See e2e3.h — a port of server/src/e2e3.ts.
#include "alline/e2e3.h"
#include "alline/api.h"
#include "alline/crypto.h"

#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <bcrypt.h>
#include <wincrypt.h>
#include <dpapi.h>
#include <cctype>
#include <cstdio>
#include <algorithm>
#include <cstring>
#include <fstream>
#include <sstream>
#include <stdexcept>
#include <nlohmann/json.hpp>

#pragma comment(lib, "bcrypt.lib")
#pragma comment(lib, "crypt32.lib")

namespace alline::e2e3 {

using ojson = nlohmann::ordered_json;

const char* const kTag = "[E2E3]";
const char* const kSelfMark = "self";

namespace {

const char* kInfoRoot = "AllineE2E3 v1 root";
const char* kInfoRootPq = "AllineE2E3 v1 root pq";   // hybrid handshakes: a different label
const char* kPqSigPrefix = "AllineE2E3 v1 pqkem|";
const char* kInfoChain = "AllineE2E3 v1 chain";
constexpr int kMaxSkip = 1000;
constexpr size_t kMaxStates = 3;

inline bool NT_OK(NTSTATUS s) { return s >= 0; }
[[noreturn]] void fail(const char* what) { throw std::runtime_error(std::string("E2E3: ") + what); }

BCRYPT_ALG_HANDLE openAlg(LPCWSTR id, ULONG flags = 0) {
  BCRYPT_ALG_HANDLE h = nullptr;
  BCryptOpenAlgorithmProvider(&h, id, nullptr, flags);
  return h;
}
BCRYPT_ALG_HANDLE ecdhAlg() { static BCRYPT_ALG_HANDLE h = openAlg(BCRYPT_ECDH_P256_ALGORITHM); return h; }
BCRYPT_ALG_HANDLE ecdsaAlg() { static BCRYPT_ALG_HANDLE h = openAlg(BCRYPT_ECDSA_P256_ALGORITHM); return h; }
BCRYPT_ALG_HANDLE hmacAlg() { static BCRYPT_ALG_HANDLE h = openAlg(BCRYPT_SHA256_ALGORITHM, BCRYPT_ALG_HANDLE_HMAC_FLAG); return h; }
BCRYPT_ALG_HANDLE gcmAlg() {
  static BCRYPT_ALG_HANDLE h = [] {
    BCRYPT_ALG_HANDLE a = openAlg(BCRYPT_AES_ALGORITHM);
    BCryptSetProperty(a, BCRYPT_CHAINING_MODE, (PUCHAR)BCRYPT_CHAIN_MODE_GCM, sizeof(BCRYPT_CHAIN_MODE_GCM), 0);
    return a;
  }();
  return h;
}

std::shared_ptr<void> own(BCRYPT_KEY_HANDLE k) {
  return std::shared_ptr<void>(k, [](void* p) { if (p) BCryptDestroyKey((BCRYPT_KEY_HANDLE)p); });
}

// BCRYPT_ECCKEY_BLOB header + X + Y [+ d].
Bytes eccBlob(ULONG magic, const Bytes& pub65, const Bytes* d) {
  if (pub65.size() != 65 || (unsigned char)pub65[0] != 0x04) fail("not an uncompressed P-256 point");
  BCRYPT_ECCKEY_BLOB hdr{ magic, 32 };
  Bytes blob((const char*)&hdr, sizeof(hdr));
  blob += pub65.substr(1, 64);
  if (d) blob += *d;
  return blob;
}

Bytes exportBlob(BCRYPT_KEY_HANDLE k, LPCWSTR type) {
  ULONG cb = 0;
  if (!NT_OK(BCryptExportKey(k, nullptr, type, nullptr, 0, &cb, 0))) return {};
  Bytes out(cb, '\0');
  if (!NT_OK(BCryptExportKey(k, nullptr, type, (PUCHAR)out.data(), cb, &cb, 0))) return {};
  out.resize(cb);
  return out;
}

Bytes pubFromHandle(BCRYPT_KEY_HANDLE k) {
  Bytes blob = exportBlob(k, BCRYPT_ECCPUBLIC_BLOB);
  if (blob.size() < sizeof(BCRYPT_ECCKEY_BLOB) + 64) return {};
  return std::string("\x04", 1) + blob.substr(sizeof(BCRYPT_ECCKEY_BLOB), 64);
}

// Import a peer's public point. CNG validates it's on the curve.
std::shared_ptr<void> importPub(BCRYPT_ALG_HANDLE alg, ULONG magic, const Bytes& pub65) {
  Bytes blob = eccBlob(magic, pub65, nullptr);
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptImportKeyPair(alg, nullptr, BCRYPT_ECCPUBLIC_BLOB, &k, (PUCHAR)blob.data(), (ULONG)blob.size(), 0)))
    fail("public key rejected (not a valid P-256 point)");
  return own(k);
}

Bytes hmac(const Bytes& key, const Bytes& data) {
  BCRYPT_HASH_HANDLE hh = nullptr;
  if (!NT_OK(BCryptCreateHash(hmacAlg(), &hh, nullptr, 0, (PUCHAR)key.data(), (ULONG)key.size(), 0))) fail("hmac");
  Bytes out(32, '\0');
  BCryptHashData(hh, (PUCHAR)data.data(), (ULONG)data.size(), 0);
  BCryptFinishHash(hh, (PUCHAR)out.data(), 32, 0);
  BCryptDestroyHash(hh);
  return out;
}

Bytes hkdf(const Bytes& ikm, const Bytes& salt, const char* info, size_t len) {
  Bytes prk = hmac(salt.empty() ? Bytes(32, '\0') : salt, ikm);
  Bytes out, t;
  for (unsigned char c = 1; out.size() < len; ++c) {
    t = hmac(prk, t + info + std::string(1, (char)c));
    out += t;
  }
  out.resize(len);
  return out;
}

struct Step { Bytes messageKey, nextChain; };
Step chainStep(const Bytes& ck) { return { hmac(ck, std::string("\x01", 1)), hmac(ck, std::string("\x02", 1)) }; }

Bytes gcm(bool encrypt, const Bytes& key, const Bytes& iv, const Bytes& aad, const Bytes& in, bool* ok = nullptr) {
  if (ok) *ok = false;
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptGenerateSymmetricKey(gcmAlg(), &k, nullptr, 0, (PUCHAR)key.data(), (ULONG)key.size(), 0))) return {};
  Bytes nonce = iv, a = aad, tag(16, '\0'), body = in;
  if (!encrypt) {
    if (in.size() < 16) { BCryptDestroyKey(k); return {}; }
    tag = in.substr(in.size() - 16);
    body = in.substr(0, in.size() - 16);
  }
  BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO info;
  BCRYPT_INIT_AUTH_MODE_INFO(info);
  info.pbNonce = (PUCHAR)nonce.data(); info.cbNonce = (ULONG)nonce.size();
  info.pbAuthData = (PUCHAR)a.data(); info.cbAuthData = (ULONG)a.size();
  info.pbTag = (PUCHAR)tag.data(); info.cbTag = 16;
  Bytes out(body.size(), '\0');
  ULONG cb = 0;
  NTSTATUS s = encrypt
      ? BCryptEncrypt(k, (PUCHAR)body.data(), (ULONG)body.size(), &info, nullptr, 0, (PUCHAR)out.data(), (ULONG)out.size(), &cb, 0)
      : BCryptDecrypt(k, (PUCHAR)body.data(), (ULONG)body.size(), &info, nullptr, 0, (PUCHAR)out.data(), (ULONG)out.size(), &cb, 0);
  BCryptDestroyKey(k);
  if (!NT_OK(s)) return {};
  out.resize(cb);
  if (ok) *ok = true;
  return encrypt ? out + tag : out;   // ciphertext ‖ tag, as WebCrypto
}
Bytes aeadSeal(const Bytes& key, const Bytes& iv, const Bytes& aad, const Bytes& pt) {
  bool ok = false;
  Bytes ct = gcm(true, key, iv, aad, pt, &ok);
  if (!ok) fail("encrypt");
  return ct;
}
Bytes aeadOpen(const Bytes& key, const Bytes& iv, const Bytes& aad, const Bytes& ct) {
  bool ok = false;
  Bytes pt = gcm(false, key, iv, aad, ct, &ok);
  if (!ok) fail("decrypt (authentication failed)");
  return pt;
}

std::string b64(const Bytes& b) { return crypto::b64encode(b); }
Bytes unb64(const std::string& s) { return crypto::b64decode(s); }
std::string hex(const Bytes& b) {
  static const char* H = "0123456789abcdef";
  std::string out;
  for (unsigned char c : b) { out += H[c >> 4]; out += H[c & 15]; }
  return out;
}
std::string lower(std::string s) { for (auto& c : s) c = (char)tolower((unsigned char)c); return s; }
// A padded body uses its own AAD, so the unauthenticated "p" flag can't be
// stripped or added without the body failing to open.
std::string bodyAad(const std::string& from, bool padded = false) {
  return (padded ? "AllineE2E3 padded body|" : "AllineE2E3 body|") + from;
}

std::string jstr(const ojson& o, const char* k) {
  auto it = o.find(k);
  return (it != o.end() && it->is_string()) ? it->get<std::string>() : std::string();
}
int jint(const ojson& o, const char* k) {
  auto it = o.find(k);
  return (it != o.end() && it->is_number_integer()) ? it->get<int>() : -1;
}

std::vector<std::string> splitBar(const std::string& s) {
  std::vector<std::string> out;
  size_t start = 0;
  for (;;) {
    size_t p = s.find('|', start);
    out.push_back(s.substr(start, p == std::string::npos ? std::string::npos : p - start));
    if (p == std::string::npos) break;
    start = p + 1;
  }
  return out;
}

}  // namespace

bool isRatchetEnvelope(const std::string& text) {
  if (text.rfind(kTag, 0) != 0) return false;
  return splitBar(text.substr(6)).size() == 3;
}

// ── Keys ────────────────────────────────────────────────────────────────────

DhKey dhGenerate() {
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptGenerateKeyPair(ecdhAlg(), &k, 256, 0)) || !NT_OK(BCryptFinalizeKeyPair(k, 0))) fail("ecdh keygen");
  DhKey out; out.h = own(k); out.pub = pubFromHandle(k);
  return out;
}
SignKey signGenerate() {
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptGenerateKeyPair(ecdsaAlg(), &k, 256, 0)) || !NT_OK(BCryptFinalizeKeyPair(k, 0))) fail("ecdsa keygen");
  SignKey out; out.h = own(k); out.pub = pubFromHandle(k);
  return out;
}

std::string dhExport(const DhKey& k) { return b64(exportBlob((BCRYPT_KEY_HANDLE)k.h.get(), BCRYPT_ECCPRIVATE_BLOB)); }
std::string signExport(const SignKey& k) { return b64(exportBlob((BCRYPT_KEY_HANDLE)k.h.get(), BCRYPT_ECCPRIVATE_BLOB)); }

static bool importPrivate(BCRYPT_ALG_HANDLE alg, const Bytes& blob, std::shared_ptr<void>& h, Bytes& pub) {
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptImportKeyPair(alg, nullptr, BCRYPT_ECCPRIVATE_BLOB, &k, (PUCHAR)blob.data(), (ULONG)blob.size(), 0)))
    return false;
  h = own(k);
  pub = pubFromHandle(k);
  return !pub.empty();
}
bool dhImport(const std::string& s, DhKey& out) { return importPrivate(ecdhAlg(), unb64(s), out.h, out.pub); }
bool signImport(const std::string& s, SignKey& out) { return importPrivate(ecdsaAlg(), unb64(s), out.h, out.pub); }
bool dhFromScalar(const Bytes& d, const Bytes& pub, DhKey& out) {
  try { return importPrivate(ecdhAlg(), eccBlob(BCRYPT_ECDH_PRIVATE_P256_MAGIC, pub, &d), out.h, out.pub); }
  catch (...) { return false; }
}
bool signFromScalar(const Bytes& d, const Bytes& pub, SignKey& out) {
  try { return importPrivate(ecdsaAlg(), eccBlob(BCRYPT_ECDSA_PRIVATE_P256_MAGIC, pub, &d), out.h, out.pub); }
  catch (...) { return false; }
}

// PKCS#8 as WebCrypto exports a P-256 key: the ECPrivateKey inside carries
// OCTET STRING(32) d and [1] BIT STRING(04‖X‖Y). Walk the DER just enough.
bool pkcs8P256(const Bytes& der, Bytes& d, Bytes& pub) {
  const auto* p = (const unsigned char*)der.data();
  size_t n = der.size();
  for (size_t i = 0; i + 34 <= n; ++i) {
    // ECPrivateKey: 02 01 01 04 20 <32 bytes d>
    if (p[i] == 0x02 && p[i + 1] == 0x01 && p[i + 2] == 0x01 && p[i + 3] == 0x04 && p[i + 4] == 0x20 && i + 5 + 32 <= n) {
      d = der.substr(i + 5, 32);
      // ... A1 44 03 42 00 04 <64 bytes>
      for (size_t j = i + 37; j + 3 + 65 <= n; ++j) {
        if (p[j] == 0x03 && p[j + 1] == 0x42 && p[j + 2] == 0x00 && p[j + 3] == 0x04) {
          pub = der.substr(j + 3, 65);
          return true;
        }
      }
      return false;
    }
  }
  return false;
}

Bytes ecdh(const DhKey& mine, const Bytes& theirPub) {
  auto their = importPub(ecdhAlg(), BCRYPT_ECDH_PUBLIC_P256_MAGIC, theirPub);
  BCRYPT_SECRET_HANDLE sec = nullptr;
  if (!NT_OK(BCryptSecretAgreement((BCRYPT_KEY_HANDLE)mine.h.get(), (BCRYPT_KEY_HANDLE)their.get(), &sec, 0))) fail("ecdh");
  Bytes out(32, '\0');
  ULONG cb = 0;
  NTSTATUS s = BCryptDeriveKey(sec, BCRYPT_KDF_RAW_SECRET, nullptr, (PUCHAR)out.data(), 32, &cb, 0);
  BCryptDestroySecret(sec);
  if (!NT_OK(s) || cb != 32) fail("ecdh derive");
  std::reverse(out.begin(), out.end());   // CNG's raw secret is little-endian
  return out;
}

Bytes sign(const SignKey& k, const Bytes& data) {
  Bytes h = crypto::sha256(data);
  Bytes sig(64, '\0');
  ULONG cb = 0;
  if (!NT_OK(BCryptSignHash((BCRYPT_KEY_HANDLE)k.h.get(), nullptr, (PUCHAR)h.data(), (ULONG)h.size(),
                            (PUCHAR)sig.data(), 64, &cb, 0)) || cb != 64) fail("sign");
  return sig;
}

bool verifySignedPreKey(const Bytes& identitySignPub, const Bytes& spkPub, const Bytes& sig) {
  if (sig.size() != 64) return false;
  try {
    auto k = importPub(ecdsaAlg(), BCRYPT_ECDSA_PUBLIC_P256_MAGIC, identitySignPub);
    Bytes h = crypto::sha256(spkPub);
    return NT_OK(BCryptVerifySignature((BCRYPT_KEY_HANDLE)k.get(), nullptr, (PUCHAR)h.data(), (ULONG)h.size(),
                                       (PUCHAR)sig.data(), (ULONG)sig.size(), 0));
  } catch (...) { return false; }
}

// ── ML-KEM-768 (runtime-resolved CNG) ───────────────────────────────────────

namespace {
// Local copies of the CNG ML-KEM constants: the SDK only declares them for
// NTDDI_WIN11_GE builds, and we deliberately don't target that.
constexpr ULONG kMlkemPublicMagic = 0x504B4C4D;       // MLKP
constexpr ULONG kMlkemPrivateSeedMagic = 0x534B4C4D;  // MLKS
const wchar_t* kMlkemPublicBlob = L"MLKEMPUBLICBLOB";
const wchar_t* kMlkemPrivateSeedBlob = L"MLKEMPRIVATESEEDBLOB";
const wchar_t kMlkemSet[] = L"768";
struct MlkemBlobHeader { ULONG dwMagic, cbParameterSet, cbKey; };

using EncapsFn = NTSTATUS(WINAPI*)(BCRYPT_KEY_HANDLE, PUCHAR, ULONG, ULONG*, PUCHAR, ULONG, ULONG*, ULONG);
using DecapsFn = NTSTATUS(WINAPI*)(BCRYPT_KEY_HANDLE, PUCHAR, ULONG, PUCHAR, ULONG, ULONG*, ULONG);

struct Kem {
  BCRYPT_ALG_HANDLE alg = nullptr;
  EncapsFn encaps = nullptr;
  DecapsFn decaps = nullptr;
};
const Kem& kem() {
  static Kem k = [] {
    Kem r;
    HMODULE bc = GetModuleHandleW(L"bcrypt.dll");
    if (!bc) bc = LoadLibraryW(L"bcrypt.dll");
    if (bc) {
      r.encaps = (EncapsFn)GetProcAddress(bc, "BCryptEncapsulate");
      r.decaps = (DecapsFn)GetProcAddress(bc, "BCryptDecapsulate");
    }
    if (r.encaps && r.decaps && !NT_OK(BCryptOpenAlgorithmProvider(&r.alg, L"ML-KEM", nullptr, 0))) r.alg = nullptr;
    return r;
  }();
  return k;
}

Bytes mlkemBlob(ULONG magic, const Bytes& key) {
  MlkemBlobHeader h{ magic, (ULONG)sizeof(kMlkemSet), (ULONG)key.size() };
  Bytes b((const char*)&h, sizeof(h));
  b.append((const char*)kMlkemSet, sizeof(kMlkemSet));
  b += key;
  return b;
}
std::shared_ptr<void> mlkemImport(const wchar_t* type, ULONG magic, const Bytes& key) {
  Bytes blob = mlkemBlob(magic, key);
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptImportKeyPair(kem().alg, nullptr, type, &k, (PUCHAR)blob.data(), (ULONG)blob.size(), 0)))
    fail("ML-KEM key import");
  return own(k);
}
Bytes pqSigMessage(const std::string& id, const Bytes& pub) { return kPqSigPrefix + id + "|" + pub; }

struct Encapsulated { Bytes ct, ss; };
Encapsulated pqEncapsulate(const Bytes& pub) {
  auto k = mlkemImport(kMlkemPublicBlob, kMlkemPublicMagic, pub);
  Bytes ss(32, '\0'), ct(1088, '\0');
  ULONG cbS = 0, cbC = 0;
  if (!NT_OK(kem().encaps((BCRYPT_KEY_HANDLE)k.get(), (PUCHAR)ss.data(), 32, &cbS, (PUCHAR)ct.data(), 1088, &cbC, 0)))
    fail("ML-KEM encapsulate");
  ss.resize(cbS); ct.resize(cbC);
  return { ct, ss };
}
Bytes pqDecapsulate(const Bytes& ct, const Bytes& seed) {
  auto k = mlkemImport(kMlkemPrivateSeedBlob, kMlkemPrivateSeedMagic, seed);
  Bytes ss(32, '\0');
  ULONG cb = 0;
  if (!NT_OK(kem().decaps((BCRYPT_KEY_HANDLE)k.get(), (PUCHAR)ct.data(), (ULONG)ct.size(), (PUCHAR)ss.data(), 32, &cb, 0)))
    fail("ML-KEM decapsulate");
  ss.resize(cb);
  return ss;
}
}  // namespace

bool pqAvailable() { return kem().alg != nullptr; }

Bytes pqPublicFromSeed(const Bytes& seed) {
  if (!pqAvailable()) fail("ML-KEM not available on this Windows");
  auto k = mlkemImport(kMlkemPrivateSeedBlob, kMlkemPrivateSeedMagic, seed);
  Bytes blob = exportBlob((BCRYPT_KEY_HANDLE)k.get(), kMlkemPublicBlob);
  if (blob.size() < sizeof(MlkemBlobHeader)) fail("ML-KEM public export");
  MlkemBlobHeader h;
  memcpy(&h, blob.data(), sizeof(h));
  return blob.substr(sizeof(h) + h.cbParameterSet, h.cbKey);
}

PqPreKey generatePqPreKey(const Identity& me, const std::string& id) {
  PqPreKey k;
  k.id = id;
  k.seed = crypto::randomBytes(64);
  k.pub = pqPublicFromSeed(k.seed);
  k.sig = sign(me.sign, pqSigMessage(id, k.pub));
  return k;
}

bool verifyPqPreKey(const Bytes& identitySignPub, const std::string& id, const Bytes& pub, const Bytes& sig) {
  return verifySignedPreKey(identitySignPub, pqSigMessage(id, pub), sig);
}

// ── X3DH ────────────────────────────────────────────────────────────────────

std::string peerKey(const std::string& username, const std::string& deviceId) { return lower(username) + "/" + deviceId; }

Initiated initiateSession(const Identity& me, const Bundle& b) {
  if (!verifySignedPreKey(b.identitySignPub, b.signedPreKeyPub, b.signedPreKeySig))
    fail("signed prekey signature does not verify — refusing session");
  DhKey ek = dhGenerate();
  Bytes ikm = ecdh(me.dh, b.signedPreKeyPub) + ecdh(ek, b.identityDhPub) + ecdh(ek, b.signedPreKeyPub);
  if (!b.oneTimePreKeyPub.empty()) ikm += ecdh(ek, b.oneTimePreKeyPub);
  // Hybrid: encapsulate to their ML-KEM prekey and mix the secret in — breaking
  // the session then needs P-256 AND ML-KEM-768 broken. A prekey whose
  // signature fails is refused, never quietly skipped.
  const char* rootInfo = kInfoRoot;
  std::string kid, kc;
  if (pqAvailable() && !b.pqPreKeyPub.empty() && !b.pqPreKeyId.empty() && !b.pqPreKeySig.empty()) {
    if (!verifyPqPreKey(b.identitySignPub, b.pqPreKeyId, b.pqPreKeyPub, b.pqPreKeySig))
      fail("post-quantum prekey signature does not verify — refusing session");
    Encapsulated e = pqEncapsulate(b.pqPreKeyPub);
    ikm += e.ss;
    rootInfo = kInfoRootPq;
    kid = b.pqPreKeyId;
    kc = b64(e.ct);
  }
  Bytes sk = hkdf(ikm, Bytes(32, '\0'), rootInfo, 32);
  DhKey ratchet = dhGenerate();
  Bytes d = hkdf(ecdh(ratchet, b.signedPreKeyPub), sk, kInfoChain, 64);
  Initiated out;
  out.session.rootKey = d.substr(0, 32);
  out.session.sendChain = d.substr(32, 32);
  out.session.ratchet = ratchet;
  out.session.theirRatchetPub = b.signedPreKeyPub;
  out.handshake = { b64(ek.pub), b64(me.dh.pub), b.oneTimePreKeyId, kid, kc };
  return out;
}

static Session receiveFromHeader(const Identity& me, const DhKey& spk, const DhKey* opk, const ojson& h, const Bytes& pqSeed) {
  std::string ekB64 = jstr(h, "ek"), ikB64 = jstr(h, "ik");
  if (ekB64.empty() || ikB64.empty()) fail("first message is missing handshake keys");
  Bytes ekPub = unb64(ekB64);
  Bytes ikm = ecdh(spk, unb64(ikB64)) + ecdh(me.dh, ekPub) + ecdh(spk, ekPub);
  if (opk) ikm += ecdh(*opk, ekPub);
  const char* rootInfo = kInfoRoot;
  std::string kc = jstr(h, "kc");
  if (!kc.empty()) {
    if (pqSeed.size() != 64 || !pqAvailable()) fail("post-quantum handshake, but no matching ML-KEM key here");
    ikm += pqDecapsulate(unb64(kc), pqSeed);
    rootInfo = kInfoRootPq;
  }
  Session s;
  s.rootKey = hkdf(ikm, Bytes(32, '\0'), rootInfo, 32);
  s.ratchet = spk;   // our signed prekey IS our first ratchet key
  return s;
}

Session receiveSession(const Identity& me, const DhKey& spk, const DhKey* opk, const std::string& headerJson,
                       const Bytes& pqSeed) {
  return receiveFromHeader(me, spk, opk, ojson::parse(headerJson), pqSeed);
}

// ── Double Ratchet ──────────────────────────────────────────────────────────

static void dhRatchet(Session& s, const Bytes& theirPub) {
  s.prevSendN = s.sendN; s.sendN = 0; s.recvN = 0;
  s.theirRatchetPub = theirPub;
  Bytes d = hkdf(ecdh(s.ratchet, theirPub), s.rootKey, kInfoChain, 64);
  s.rootKey = d.substr(0, 32); s.recvChain = d.substr(32, 32);
  s.ratchet = dhGenerate();
  d = hkdf(ecdh(s.ratchet, theirPub), s.rootKey, kInfoChain, 64);
  s.rootKey = d.substr(0, 32); s.sendChain = d.substr(32, 32);
}

static void skipTo(Session& s, int until) {
  if (s.recvChain.empty()) return;
  if (until - s.recvN > kMaxSkip) fail("refusing to skip that many messages");
  std::string pub = s.theirRatchetPub.empty() ? std::string() : b64(s.theirRatchetPub);
  while (s.recvN < until) {
    Step st = chainStep(s.recvChain);
    s.skipped.emplace_back(pub + ":" + std::to_string(s.recvN), st.messageKey);
    s.recvChain = st.nextChain;
    s.recvN++;
  }
  if ((int)s.skipped.size() > kMaxSkip) s.skipped.erase(s.skipped.begin(), s.skipped.end() - kMaxSkip);
}

struct Sealed { ojson header; Bytes ct, iv; };

static Sealed ratchetEncrypt(Session& s, const std::string& plaintext, const Handshake* hs) {
  if (s.sendChain.empty()) fail("no sending chain");
  Step st = chainStep(s.sendChain);
  s.sendChain = st.nextChain;
  ojson h;   // field order is the reference's: dh, pn, n, then ek, ik, ok
  h["dh"] = b64(s.ratchet.pub);
  h["pn"] = s.prevSendN;
  h["n"] = s.sendN;
  if (hs) {
    h["ek"] = hs->ek;
    h["ik"] = hs->ik;
    if (!hs->ok.empty()) h["ok"] = hs->ok;
    if (!hs->kid.empty()) h["kid"] = hs->kid;
    if (!hs->kc.empty()) h["kc"] = hs->kc;
  }
  s.sendN++;
  Bytes iv = crypto::randomBytes(12);
  Bytes ct = aeadSeal(st.messageKey, iv, h.dump(), plaintext);
  return { h, ct, iv };
}

static std::string ratchetDecryptH(Session& s, const ojson& h, const Bytes& ct, const Bytes& iv) {
  std::string dh = jstr(h, "dh");
  int n = jint(h, "n"), pn = jint(h, "pn");
  if (dh.empty() || n < 0 || pn < 0) fail("bad header");
  const std::string aad = h.dump();
  std::string cacheKey = dh + ":" + std::to_string(n);
  for (auto it = s.skipped.begin(); it != s.skipped.end(); ++it) {
    if (it->first == cacheKey) {
      Bytes mk = it->second;
      s.skipped.erase(it);
      return aeadOpen(mk, iv, aad, ct);
    }
  }
  Bytes theirPub = unb64(dh);
  if (s.theirRatchetPub != theirPub) {
    if (!s.recvChain.empty()) skipTo(s, pn);
    dhRatchet(s, theirPub);
  }
  skipTo(s, n);
  if (s.recvChain.empty()) fail("no receiving chain");
  Step st = chainStep(s.recvChain);
  s.recvChain = st.nextChain;
  s.recvN++;
  return aeadOpen(st.messageKey, iv, aad, ct);
}

std::string ratchetDecrypt(Session& s, const std::string& headerJson, const Bytes& ct, const Bytes& iv) {
  return ratchetDecryptH(s, ojson::parse(headerJson), ct, iv);
}

// ── Length padding (same rule as the reference; see e2e3.ts) ───────────────
//   [4-byte BE length][plaintext][zeros], total = paddedSize(4 + length):
//   <=256 -> 256; <=4096 -> next power of two; above -> Padme.

// Rollout switch (see e2e3.ts): every client reads padded bodies before any sends them.
static bool gPadOutgoing = false;
void setPadOutgoing(bool on) { gPadOutgoing = on; }

size_t paddedSize(size_t n) {
  if (n <= 256) return 256;
  if (n <= 4096) { size_t s = 256; while (s < n) s *= 2; return s; }
  int e = 0; while ((size_t(1) << (e + 1)) <= n) e++;          // floor(log2 n)
  int sBits = 0; while ((1 << (sBits + 1)) <= e) sBits++; sBits++;  // floor(log2 e) + 1
  size_t m = size_t(1) << (e - sBits);
  return (n + m - 1) / m * m;
}

Bytes padBody(const Bytes& plain) {
  Bytes out(paddedSize(4 + plain.size()), '\0');
  uint32_t n = (uint32_t)plain.size();
  out[0] = (char)(n >> 24); out[1] = (char)(n >> 16); out[2] = (char)(n >> 8); out[3] = (char)n;
  std::copy(plain.begin(), plain.end(), out.begin() + 4);
  return out;
}

Bytes unpadBody(const Bytes& padded) {
  if (padded.size() < 4) fail("padded body too short");
  const auto* b = reinterpret_cast<const unsigned char*>(padded.data());
  size_t n = (size_t(b[0]) << 24) | (size_t(b[1]) << 16) | (size_t(b[2]) << 8) | size_t(b[3]);
  if (n > padded.size() - 4) fail("padded length out of range");
  if (padded.size() != paddedSize(4 + n)) fail("padded size is not the bucket for its length");
  for (size_t i = 4 + n; i < padded.size(); i++) if (b[i] != 0) fail("padding is not zeros");
  return padded.substr(4, n);
}

// ── Envelope ────────────────────────────────────────────────────────────────

namespace {
struct Parsed { std::string from; ojson to; Bytes body, bodyIv; bool padded = false; };

bool parse(const std::string& text, Parsed& p) {
  if (!isRatchetEnvelope(text)) return false;
  auto parts = splitBar(text.substr(6));
  ojson meta = ojson::parse(unb64(parts[0]), nullptr, false);
  if (!meta.is_object() || jint(meta, "v") != 1) return false;
  p.from = jstr(meta, "from");
  if (meta.contains("p")) {
    if (jint(meta, "p") != 1) return false;
    p.padded = true;
  }
  auto to = meta.find("to");
  if (p.from.empty() || to == meta.end() || !to->is_object()) return false;
  p.to = *to;
  p.body = unb64(parts[1]);
  p.bodyIv = unb64(parts[2]);
  return true;
}

std::string openBody(const Parsed& p, const Bytes& k) {
  Bytes pt = aeadOpen(k, p.bodyIv, bodyAad(p.from, p.padded), p.body);
  return p.padded ? unpadBody(pt) : pt;
}

std::string openWith(const Parsed& p, const std::string& me, Session& s) {
  auto e = p.to.find(me);
  if (e == p.to.end() || !e->is_object()) fail("message is not addressed to this device");
  auto h = e->find("h");
  if (h == e->end() || !h->is_object()) fail("bad entry");
  std::string kB64 = ratchetDecryptH(s, *h, unb64(jstr(*e, "k")), unb64(jstr(*e, "i")));
  return openBody(p, unb64(kB64));
}
}  // namespace

std::string envelopeFrom(const std::string& text) {
  Parsed p;
  return parse(text, p) ? p.from : std::string();
}

std::string openEnvelopeFor(const std::string& text, const std::string& myDeviceId, Session& s) {
  Parsed p;
  if (!parse(text, p)) fail("not an envelope");
  return openWith(p, myDeviceId, s);
}

std::string sealEnvelope(const std::string& from, std::vector<Recipient>& recipients,
                         const std::string& plaintext, const Bytes& selfKey, bool pad) {
  if (recipients.empty()) fail("no recipients");
  Bytes k = crypto::randomBytes(32), bodyIv = crypto::randomBytes(12);
  Bytes body = aeadSeal(k, bodyIv, bodyAad(from, pad), pad ? padBody(plaintext) : plaintext);
  std::string kB64 = b64(k);
  ojson to = ojson::object();
  for (auto& r : recipients) {
    Sealed s = ratchetEncrypt(r.session, kB64, r.hasHandshake ? &r.handshake : nullptr);
    ojson e; e["h"] = s.header; e["k"] = b64(s.ct); e["i"] = b64(s.iv);
    to[r.deviceId] = e;
  }
  if (selfKey.size() == 32) {
    Bytes iv = crypto::randomBytes(12);
    ojson h; h["dh"] = kSelfMark; h["pn"] = 0; h["n"] = 0;
    ojson e; e["h"] = h; e["k"] = b64(aeadSeal(selfKey, iv, bodyAad(from), k)); e["i"] = b64(iv);
    to[from] = e;
  }
  ojson meta; meta["v"] = 1; meta["from"] = from;
  if (pad) meta["p"] = 1;
  meta["to"] = to;
  return std::string(kTag) + b64(meta.dump()) + "|" + b64(body) + "|" + b64(bodyIv);
}

// ── Session manager (same rules as the reference; see e2e3.ts) ─────────────

std::string encryptMessage(Store& store, const std::string& myDeviceId,
                           const std::vector<Target>& targets, const std::string& plaintext) {
  Identity me = store.identity();
  std::vector<Recipient> recipients;
  std::vector<std::pair<std::string, std::vector<SessionState>>> commits;
  for (const auto& t : targets) {
    if (t.deviceId == myDeviceId) continue;
    std::string peer = peerKey(t.username, t.deviceId);
    auto states = store.load(peer);
    if (states.empty() || states[0].session.sendChain.empty()) {
      if (!t.hasBundle) fail("no session and no bundle");
      Initiated in = initiateSession(me, t.bundle);
      SessionState st; st.session = in.session; st.ek = in.handshake.ek; st.hasPending = true; st.pending = in.handshake;
      states.insert(states.begin(), st);
    }
    Recipient r; r.deviceId = t.deviceId; r.session = states[0].session;
    r.hasHandshake = states[0].hasPending; r.handshake = states[0].pending;
    recipients.push_back(r);
    commits.emplace_back(peer, states);
  }
  std::string env = sealEnvelope(myDeviceId, recipients, plaintext, store.selfKey(), gPadOutgoing);
  for (size_t i = 0; i < commits.size(); ++i) {
    auto& states = commits[i].second;
    states[0].session = recipients[i].session;
    if (states.size() > kMaxStates) states.resize(kMaxStates);
    store.save(commits[i].first, states);
  }
  return env;
}

// Constant-time compare; the identity keys are public, but there is no reason
// to leak a comparison profile and it costs nothing.
static bool ctEqual(const Bytes& a, const Bytes& b) {
  if (a.size() != b.size()) return false;
  unsigned char d = 0;
  for (size_t i = 0; i < a.size(); ++i) d |= (unsigned char)(a[i] ^ b[i]);
  return d == 0;
}

// Authenticate the device a prekey message claims to come from. Without this,
// decryptMessage builds a session out of whatever identity the header names,
// so anyone who can place bytes on the wire — the server included — forges a
// handshake "from" any device, and that forged session is promoted to
// states[0] and used for every reply. Nothing state-changing may run first.
static void assertSenderIdentity(const PeerIdentity* expected, const std::string& headerIk,
                                 const std::string& user, const std::string& deviceId) {
  std::string who = lower(user) + "/" + deviceId;
  if (!expected || expected->dh.empty()) {
    throw IdentityUnknown("E2E3: no verified identity for " + who + " — sync the key log and retry");
  }
  Bytes got, want;
  try { got = unb64(headerIk); want = unb64(expected->dh); }
  catch (...) { throw IdentityMismatch("E2E3: identity key for " + who + " is malformed"); }
  if (!ctEqual(got, want)) {
    throw IdentityMismatch("E2E3: handshake identity for " + who + " is not the one the key log states");
  }
}

std::string decryptMessage(Store& store, const std::string& myDeviceId,
                           const std::string& senderUsername, const std::string& text,
                           const PeerIdentity* expected) {
  Parsed p;
  if (!parse(text, p)) fail("not an E2E3 envelope");
  auto e = p.to.find(myDeviceId);
  if (e == p.to.end()) fail("message is not addressed to this device");
  const ojson h = (*e)["h"];

  if (p.from == myDeviceId && jstr(h, "dh") == kSelfMark) {
    Bytes sk = store.selfKey();
    if (sk.size() != 32) fail("this device has lost its self-copy key");
    return openBody(p, aeadOpen(sk, unb64(jstr(*e, "i")), bodyAad(myDeviceId), unb64(jstr(*e, "k"))));
  }

  std::string peer = peerKey(senderUsername, p.from);
  auto states = store.load(peer);
  for (size_t i = 0; i < states.size(); ++i) {
    Session trial = states[i].session;     // copy; committed only on success
    try {
      std::string pt = openWith(p, myDeviceId, trial);
      SessionState hit = states[i]; hit.session = trial; hit.hasPending = false;
      states.erase(states.begin() + i);
      states.insert(states.begin(), hit);
      if (states.size() > kMaxStates) states.resize(kMaxStates);
      store.save(peer, states);
      return pt;
    } catch (...) { /* not this one */ }
  }

  std::string ek = jstr(h, "ek"), ok = jstr(h, "ok"), kid = jstr(h, "kid");
  std::string ik = jstr(h, "ik");
  if (ek.empty() || ik.empty()) fail("no session can decrypt this message");

  // Authenticate the sender BEFORE anything is built from their handshake.
  // Everything below is state-changing — a session, a saved state, a consumed
  // one-time or ML-KEM prekey — and none of it may happen for an identity the
  // key log does not state.
  assertSenderIdentity(expected, ik, senderUsername, p.from);

  for (const auto& st : states) if (st.ek == ek) fail("duplicate of a message this device already consumed");
  Identity me = store.identity();
  DhKey opk;
  bool haveOpk = false;
  if (!ok.empty()) {
    if (!store.oneTimePreKey(ok, opk)) fail("one-time prekey is no longer held");
    haveOpk = true;
  }
  Bytes pqSeed;
  if (!jstr(h, "kc").empty()) {
    pqSeed = kid.empty() ? Bytes() : store.pqPreKey(kid);
    if (pqSeed.size() != 64) fail("post-quantum prekey is not held");
  }
  for (const auto& spk : store.signedPreKeys()) {
    Session s = receiveFromHeader(me, spk, haveOpk ? &opk : nullptr, h, pqSeed);
    try {
      std::string pt = openWith(p, myDeviceId, s);
      if (haveOpk) store.deleteOneTimePreKey(ok);   // only once it WORKED
      if (!kid.empty()) store.deletePqPreKey(kid);
      SessionState st; st.session = s; st.ek = ek;
      states.insert(states.begin(), st);
      if (states.size() > kMaxStates) states.resize(kMaxStates);
      store.save(peer, states);
      return pt;
    } catch (...) { /* try the previous signed prekey */ }
  }
  fail("could not establish a session from this message");
}

// ── Persistence ─────────────────────────────────────────────────────────────

std::string sessionsToJson(const std::vector<SessionState>& states) {
  ojson arr = ojson::array();
  for (const auto& st : states) {
    const Session& s = st.session;
    ojson o;
    o["rk"] = b64(s.rootKey); o["sc"] = b64(s.sendChain); o["rc"] = b64(s.recvChain);
    o["rpriv"] = dhExport(s.ratchet); o["trp"] = b64(s.theirRatchetPub);
    o["sn"] = s.sendN; o["rn"] = s.recvN; o["psn"] = s.prevSendN;
    ojson sk = ojson::array();
    for (const auto& kv : s.skipped) sk.push_back(ojson::array({ kv.first, b64(kv.second) }));
    o["sk"] = sk;
    o["ek"] = st.ek;
    if (st.hasPending) o["pend"] = ojson{ { "ek", st.pending.ek }, { "ik", st.pending.ik }, { "ok", st.pending.ok },
                                          { "kid", st.pending.kid }, { "kc", st.pending.kc } };
    arr.push_back(o);
  }
  return arr.dump();
}

std::vector<SessionState> sessionsFromJson(const std::string& text) {
  std::vector<SessionState> out;
  ojson arr = ojson::parse(text, nullptr, false);
  if (!arr.is_array()) return out;
  for (const auto& o : arr) {
    SessionState st;
    Session& s = st.session;
    s.rootKey = unb64(jstr(o, "rk")); s.sendChain = unb64(jstr(o, "sc")); s.recvChain = unb64(jstr(o, "rc"));
    if (!dhImport(jstr(o, "rpriv"), s.ratchet)) continue;
    s.theirRatchetPub = unb64(jstr(o, "trp"));
    s.sendN = std::max(0, jint(o, "sn")); s.recvN = std::max(0, jint(o, "rn")); s.prevSendN = std::max(0, jint(o, "psn"));
    if (o.contains("sk") && o["sk"].is_array())
      for (const auto& kv : o["sk"])
        if (kv.is_array() && kv.size() == 2) s.skipped.emplace_back(kv[0].get<std::string>(), unb64(kv[1].get<std::string>()));
    st.ek = jstr(o, "ek");
    if (o.contains("pend") && o["pend"].is_object()) {
      st.hasPending = true;
      st.pending = { jstr(o["pend"], "ek"), jstr(o["pend"], "ik"), jstr(o["pend"], "ok"),
                     jstr(o["pend"], "kid"), jstr(o["pend"], "kc") };
    }
    out.push_back(std::move(st));
  }
  return out;
}

// ── Security code ───────────────────────────────────────────────────────────

std::string accountFingerprint(const std::string& username, const std::vector<AccountDevice>& devices) {
  std::vector<std::string> lines;
  for (const auto& d : devices) lines.push_back(d.deviceId + "|" + d.publicKey + "|" + d.ikSign + "|" + d.ikDh);
  std::sort(lines.begin(), lines.end());   // byte order == JS order for these ASCII lines
  std::string text = "AllineSafety v1|" + lower(username) + "\n";
  for (size_t i = 0; i < lines.size(); ++i) { if (i) text += "\n"; text += lines[i]; }
  return hex(crypto::sha256(text));
}

std::string securityCode(const std::string& fpA, const std::string& fpB) {
  Bytes d = crypto::sha256(fpA < fpB ? fpA + fpB : fpB + fpA);
  std::string out;
  for (int i = 0; i < 6; ++i) {
    int n = (((unsigned char)d[i * 2] << 8) | (unsigned char)d[i * 2 + 1]) % 100000;
    char buf[8]; snprintf(buf, sizeof(buf), "%05d", n);
    out += buf;
  }
  return out;
}

std::string ktKeyHash(const std::string& pk, const std::string& ikSign, const std::string& ikDh, bool pq) {
  return hex(crypto::sha256(pk + "|" + ikSign + "|" + ikDh + (pq ? "|pq" : "")));
}
std::string approvalSignature(const crypto::RsaKey& approverPriv, const std::string& user, const std::string& deviceId,
                              const std::string& pk, const std::string& ikSign, const std::string& ikDh, bool pq) {
  std::string msg = "AllineKT v1 add|" + lower(user) + "|" + deviceId + "|" + ktKeyHash(pk, ikSign, ikDh, pq);
  return crypto::b64encode(crypto::rsaSignPkcs1Sha256(approverPriv, msg));
}

std::string securityQr(const std::string& from, const std::string& to, const std::string& code) {
  return "alline-verify:1:" + lower(from) + ":" + lower(to) + ":" + code;
}

// ═══ Manager ═════════════════════════════════════════════════════════════════

namespace {
constexpr int kOpkBatch = 100;
constexpr int kOpkLow = 20;
constexpr int kPqBatch = 50;   // ML-KEM keys are 1.2 KB each — fewer of them
constexpr int kPqLow = 10;
constexpr long long kSpkMaxAgeMs = 7LL * 24 * 60 * 60 * 1000;

long long nowMs() {
  FILETIME ft; GetSystemTimeAsFileTime(&ft);
  ULARGE_INTEGER u; u.LowPart = ft.dwLowDateTime; u.HighPart = ft.dwHighDateTime;
  return (long long)(u.QuadPart / 10000ULL) - 11644473600000LL;
}

std::wstring widen(const std::string& s) {
  if (s.empty()) return {};
  int n = MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), nullptr, 0);
  std::wstring w(n, L'\0');
  MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), w.data(), n);
  return w;
}

Bytes readFile(const std::wstring& path) {
  std::ifstream f(path, std::ios::binary);
  if (!f) return {};
  std::ostringstream ss; ss << f.rdbuf();
  return ss.str();
}
bool writeFileAtomic(const std::wstring& path, const Bytes& data) {
  std::wstring tmp = path + L".tmp";
  { std::ofstream f(tmp, std::ios::binary | std::ios::trunc); if (!f) return false; f.write(data.data(), (std::streamsize)data.size()); }
  return MoveFileExW(tmp.c_str(), path.c_str(), MOVEFILE_REPLACE_EXISTING) != 0;
}

Bytes dpapi(bool protect, const Bytes& in) {
  DATA_BLOB a{ (DWORD)in.size(), (BYTE*)in.data() }, b{};
  BOOL ok = protect
      ? CryptProtectData(&a, L"alline-e2e3", nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &b)
      : CryptUnprotectData(&a, nullptr, nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &b);
  if (!ok) return {};
  Bytes out((const char*)b.pbData, b.cbData);
  LocalFree(b.pbData);
  return out;
}
}  // namespace

struct DeviceInfo { std::string username; int e2e = 2; std::string ikDh, ikSign; bool pq = false; };

struct Manager::Impl : Store {
  std::wstring dir;
  Bytes dataKey;
  std::string username, deviceId;
  Identity ident;
  std::string identSignB64, identDhB64;
  bool ready = false;
  std::map<std::string, std::vector<SessionState>> sessionMem;
  std::map<std::string, std::string> ptMem;
  std::map<std::string, DeviceInfo> registry;

  // Sealed files: AES-GCM under the data key, the file name as AAD.
  void put(const std::string& name, const Bytes& data) {
    Bytes iv = crypto::randomBytes(12);
    writeFileAtomic(dir + L"\\" + widen(name), iv + aeadSeal(dataKey, iv, name, data));
  }
  bool get(const std::string& name, Bytes& out) {
    Bytes b = readFile(dir + L"\\" + widen(name));
    if (b.size() < 12 + 16) return false;
    bool ok = false;
    out = gcm(false, dataKey, b.substr(0, 12), name, b.substr(12), &ok);
    return ok;
  }
  ojson getJson(const std::string& name) {
    Bytes b;
    return get(name, b) ? ojson::parse(b, nullptr, false) : ojson();
  }
  void putJson(const std::string& name, const ojson& v) { put(name, v.dump()); }

  void saveRegistry() {
    ojson o = ojson::object();
    for (const auto& kv : registry)
      o[kv.first] = ojson{ { "u", kv.second.username }, { "e", kv.second.e2e }, { "d", kv.second.ikDh }, { "s", kv.second.ikSign },
                           { "q", kv.second.pq } };
    putJson("registry", o);
  }
  void loadRegistry() {
    ojson o = getJson("registry");
    if (!o.is_object()) return;
    for (auto it = o.begin(); it != o.end(); ++it)
      registry[it.key()] = { jstr(*it, "u"), std::max(2, jint(*it, "e")), jstr(*it, "d"), jstr(*it, "s"),
                             it->contains("q") && (*it)["q"].is_boolean() && (*it)["q"].get<bool>() };
  }

  // Store
  Identity identity() override { return ident; }
  std::vector<DhKey> signedPreKeys() override {
    std::vector<DhKey> out;
    ojson spks = getJson("spks");
    if (spks.is_array())
      for (const auto& e : spks) { DhKey k; if (dhImport(jstr(e, "priv"), k)) out.push_back(k); }
    return out;
  }
  bool oneTimePreKey(const std::string& id, DhKey& out) override {
    ojson o = getJson("opks");
    return o.is_object() && o.contains(id) && dhImport(o[id].get<std::string>(), out);
  }
  void deleteOneTimePreKey(const std::string& id) override {
    ojson o = getJson("opks");
    if (o.is_object()) { o.erase(id); putJson("opks", o); }
  }
  std::vector<SessionState> load(const std::string& peer) override {
    auto it = sessionMem.find(peer);
    if (it != sessionMem.end()) return it->second;
    Bytes b;
    auto states = get("s_" + hex(crypto::sha256(peer)), b) ? sessionsFromJson(b) : std::vector<SessionState>();
    sessionMem[peer] = states;
    return states;
  }
  void save(const std::string& peer, const std::vector<SessionState>& states) override {
    put("s_" + hex(crypto::sha256(peer)), sessionsToJson(states));
    sessionMem[peer] = states;
  }
  Bytes selfKey() override { Bytes b; return get("self", b) ? b : Bytes(); }
  Bytes pqPreKey(const std::string& id) override {
    ojson o = getJson("pq");
    return o.is_object() && o.contains(id) ? unb64(o[id].get<std::string>()) : Bytes();
  }
  void deletePqPreKey(const std::string& id) override {
    ojson lasts = getJson("pqLastIds");
    if (lasts.is_array()) for (const auto& l : lasts) if (l == id) return;   // last-resort keys stay
    ojson o = getJson("pq");
    if (o.is_object() && o.contains(id)) { o.erase(id); putJson("pq", o); }
  }
  // A new signed ML-KEM last-resort key; the previous one is kept for late senders.
  ojson newPqLast() {
    PqPreKey k = generatePqPreKey(ident, "pql-" + hex(crypto::randomBytes(12)));
    ojson seeds = getJson("pq");
    if (!seeds.is_object()) seeds = ojson::object();
    seeds[k.id] = b64(k.seed);
    putJson("pq", seeds);
    ojson lasts = getJson("pqLastIds");
    if (!lasts.is_array()) lasts = ojson::array();
    lasts.push_back(k.id);
    while (lasts.size() > 2) lasts.erase(lasts.begin());
    putJson("pqLastIds", lasts);
    ojson pub{ { "id", k.id }, { "pub", b64(k.pub) }, { "sig", b64(k.sig) } };
    putJson("pqLast", pub);
    return pub;
  }

  std::string pin(const std::string& peer) {
    ojson o = getJson("pins");
    return o.is_object() ? jstr(o, peer.c_str()) : std::string();
  }
  void pinSave(const std::string& peer, const std::string& ikDh) {
    if (ikDh.empty()) return;
    ojson o = getJson("pins");
    if (!o.is_object()) o = ojson::object();
    if (jstr(o, peer.c_str()) == ikDh) return;
    o[peer] = ikDh;
    putJson("pins", o);
  }
  void cachePut(const std::string& text, const std::string& pt) {
    std::string key = hex(crypto::sha256(text));
    put("pt_" + key, pt);
    ptMem[key] = pt;
    if (ptMem.size() > 500) ptMem.clear();
  }
  ojson makeSpk() {
    DhKey kp = dhGenerate();
    return ojson{ { "priv", dhExport(kp) }, { "pub", b64(kp.pub) }, { "sig", b64(sign(ident.sign, kp.pub)) }, { "at", nowMs() } };
  }
};

Manager& Manager::instance() { static Manager m; return m; }

bool Manager::ready() {
  std::lock_guard<std::mutex> lk(mx_);
  return impl_ && impl_->ready;
}

void Manager::noteDevices(const std::string& owner, const std::vector<e2e::Device>& devices) {
  std::lock_guard<std::mutex> lk(mx_);
  if (!impl_) return;
  for (const auto& d : devices) impl_->registry[d.deviceId] = { lower(owner), d.e2e, d.ikDh, d.ikSign, d.pq };
  if (!impl_->dir.empty()) impl_->saveRegistry();
}

bool Manager::start(Api& api, const std::string& username, const std::string& deviceId,
                    const crypto::RsaKey& devicePriv) {
  std::string u = lower(username);
  std::shared_ptr<Impl> I;
  {
    std::lock_guard<std::mutex> lk(mx_);
    if (impl_ && impl_->ready && impl_->username == u && impl_->deviceId == deviceId) return true;
    try {
      I = std::make_shared<Impl>();
      I->username = u;
      I->deviceId = deviceId;
      wchar_t base[MAX_PATH] = {};
      if (!GetEnvironmentVariableW(L"LOCALAPPDATA", base, MAX_PATH)) return false;
      std::wstring root = std::wstring(base) + L"\\AllineChat";
      CreateDirectoryW(root.c_str(), nullptr);
      root += L"\\e2e3";
      CreateDirectoryW(root.c_str(), nullptr);
      std::string safe;
      for (char c : u) safe += (isalnum((unsigned char)c) || c == '_' || c == '.' || c == '-') ? c : '_';
      I->dir = root + L"\\" + widen(safe + "_" + deviceId);
      CreateDirectoryW(I->dir.c_str(), nullptr);

      // Data key, DPAPI-protected to this Windows user.
      Bytes wrapped = readFile(I->dir + L"\\dk");
      I->dataKey = wrapped.empty() ? Bytes() : dpapi(false, wrapped);
      if (I->dataKey.size() != 32) {
        if (!wrapped.empty()) return false;   // can't unwrap an existing key — don't clobber state
        I->dataKey = crypto::randomBytes(32);
        if (!writeFileAtomic(I->dir + L"\\dk", dpapi(true, I->dataKey))) return false;
      }

      ojson id = I->getJson("id");
      if (!id.is_object() || !signImport(jstr(id, "sign"), I->ident.sign) || !dhImport(jstr(id, "dh"), I->ident.dh)) {
        I->ident.sign = signGenerate();
        I->ident.dh = dhGenerate();
        I->putJson("id", ojson{ { "sign", signExport(I->ident.sign) }, { "dh", dhExport(I->ident.dh) } });
        I->putJson("spks", ojson::array({ I->makeSpk() }));
        I->putJson("opks", ojson::object());
        I->put("self", crypto::randomBytes(32));
      }
      I->identSignB64 = b64(I->ident.sign.pub);
      I->identDhB64 = b64(I->ident.dh.pub);
      I->loadRegistry();
      impl_ = I;
    } catch (...) {
      return false;
    }
  }

  // Does the server hold OUR identity for this device?
  auto mine = api.devices_of(username);
  noteDevices(username, mine);
  bool published = false;
  for (const auto& d : mine)
    if (d.deviceId == deviceId) published = d.e2e == 3 && d.ikDh == I->identDhB64 && d.ikSign == I->identSignB64;

  auto publish = [&](int count, bool replaceAll, int pqCount) -> bool {
    std::string body;
    {
      std::lock_guard<std::mutex> lk(mx_);
      // Post-quantum: a last-resort key always, plus one-time keys.
      ojson pqLast, pqUpload = ojson::array();
      if (pqAvailable()) {
        pqLast = replaceAll || !I->getJson("pqLast").is_object() ? I->newPqLast() : I->getJson("pqLast");
        ojson seeds = I->getJson("pq");
        if (!seeds.is_object()) seeds = ojson::object();
        for (int i = 0; i < pqCount; ++i) {
          PqPreKey k = generatePqPreKey(I->ident, "pq-" + hex(crypto::randomBytes(12)));
          seeds[k.id] = b64(k.seed);
          pqUpload.push_back(ojson{ { "id", k.id }, { "pub", b64(k.pub) }, { "sig", b64(k.sig) } });
        }
        // The server holds at most 60 one-time keys; drop the oldest seeds
        // beyond a margin — but never a last-resort key's.
        ojson lasts = I->getJson("pqLastIds");
        auto isLast = [&](const std::string& id) {
          if (lasts.is_array()) for (const auto& l : lasts) if (l == id) return true;
          return false;
        };
        while (seeds.size() > 120) {
          auto it = seeds.begin();
          while (it != seeds.end() && isLast(it.key())) ++it;
          if (it == seeds.end()) break;
          seeds.erase(it);
        }
        I->putJson("pq", seeds);
      }
      ojson opks = replaceAll ? ojson::object() : I->getJson("opks");
      if (!opks.is_object()) opks = ojson::object();
      ojson upload = ojson::array();
      for (int i = 0; i < count; ++i) {
        DhKey kp = dhGenerate();
        std::string oid = hex(crypto::randomBytes(12));
        opks[oid] = dhExport(kp);
        upload.push_back(ojson{ { "id", oid }, { "pub", b64(kp.pub) } });
      }
      while (opks.size() > 240) opks.erase(opks.begin());   // the server holds at most 120
      I->putJson("opks", opks);
      ojson spks = I->getJson("spks");
      if (!spks.is_array() || spks.empty()) return false;
      ojson b;
      b["ikSign"] = I->identSignB64; b["ikDh"] = I->identDhB64;
      b["spk"] = jstr(spks[0], "pub"); b["spkSig"] = jstr(spks[0], "sig");
      b["opks"] = upload;
      if (pqLast.is_object()) { b["pqLast"] = pqLast; b["pqOpks"] = pqUpload; }
      body = b.dump();
    }
    // The device's RSA proof over a fresh nonce: without it the server refuses,
    // so a stolen session token can't plant keys on this device.
    auto ch = api.devices_challenge();
    if (!ch.ok) return false;
    std::string sig = crypto::b64encode(crypto::rsaSignPkcs1Sha256(devicePriv, crypto::b64decode(ch.nonce)));
    ojson full = ojson::parse(body);
    full["nonce"] = ch.nonce;
    full["signature"] = sig;
    // Key transparency: sign our own new keys, so the public log shows they
    // came from this device (its other devices check exactly that).
    std::string pk = crypto::rsaExportSpkiB64(devicePriv);
    // Covers our ML-KEM capability too — logged, so it can't be withheld.
    std::string kmsg = "AllineKT v1 keys|" + u + "|" + deviceId + "|" + ktKeyHash(pk, I->identSignB64, I->identDhB64, pqAvailable());
    full["ktSig"] = crypto::b64encode(crypto::rsaSignPkcs1Sha256(devicePriv, kmsg));
    return api.e2e3_publish(full.dump());
  };

  bool ok = true;
  if (!published) {
    ok = publish(kOpkBatch, true, kPqBatch);
  } else {
    auto st = ojson::parse(api.e2e3_prekey_status(), nullptr, false);
    int remaining = st.is_object() ? jint(st, "remaining") : -1;
    int pqRemaining = st.is_object() ? std::max(0, jint(st, "pqRemaining")) : 0;
    bool needPq = pqAvailable() && st.is_object() && (!st.value("pq", false) || pqRemaining < kPqLow);
    if (remaining >= 0 && (remaining < kOpkLow || needPq))
      publish(std::max(0, kOpkBatch - remaining), false, needPq ? kPqBatch - pqRemaining : 0);
    ojson fresh, prev;
    {
      std::lock_guard<std::mutex> lk(mx_);
      ojson spks = I->getJson("spks");
      if (spks.is_array() && !spks.empty() && spks[0].contains("at") && nowMs() - spks[0]["at"].get<long long>() > kSpkMaxAgeMs) {
        fresh = I->makeSpk();
        prev = spks[0];
      }
    }
    ojson rot{ { "spk", jstr(fresh, "pub") }, { "spkSig", jstr(fresh, "sig") } };
    if (fresh.is_object() && pqAvailable()) {
      std::lock_guard<std::mutex> lk(mx_);
      rot["pqLast"] = I->newPqLast();   // the ML-KEM last-resort key rotates with it
    }
    if (fresh.is_object() && api.e2e3_rotate(rot.dump())) {
      std::lock_guard<std::mutex> lk(mx_);
      I->putJson("spks", ojson::array({ fresh, prev }));   // keep the previous one for late senders
    }
  }
  std::lock_guard<std::mutex> lk(mx_);
  I->ready = ok;
  return ok;
}

void Manager::prepare(Api& api, const std::vector<std::pair<std::string, std::string>>& devices) {
  for (const auto& [owner, devId] : devices) {
    DeviceInfo info;
    {
      std::lock_guard<std::mutex> lk(mx_);
      if (!impl_ || !impl_->ready || devId == impl_->deviceId) continue;
      auto it = impl_->registry.find(devId);
      // Capability = identity keys (the key log commits to them), not the e2e flag.
      if (it == impl_->registry.end() || it->second.ikDh.empty() || it->second.ikSign.empty()) continue;
      info = it->second;
      std::string peer = peerKey(owner, devId);
      // A device now publishing a different identity has reset; the old
      // session can never be read again, so start over.
      std::string pinned = impl_->pin(peer);
      if (!pinned.empty() && pinned != info.ikDh) impl_->save(peer, {});
      auto states = impl_->load(peer);
      if (!states.empty() && !states[0].session.sendChain.empty()) continue;
    }
    ojson b = ojson::parse(api.e2e3_bundle(owner, devId), nullptr, false);
    if (!b.is_object() || jstr(b, "identityDhPub") != info.ikDh || jstr(b, "identitySignPub") != info.ikSign) continue;
    // Downgrade guard: a device that publishes ML-KEM prekeys — per its device
    // list, or because we've seen it do so before — gets a hybrid session or
    // none. A bundle without its ML-KEM key is the server withholding it.
    {
      std::string peer = peerKey(owner, devId);
      bool pinnedPq = false;
      {
        std::lock_guard<std::mutex> lk(mx_);
        ojson pins = impl_->getJson("pqpins");
        pinnedPq = pins.is_object() && pins.contains(peer);
        if (!jstr(b, "pqPreKeyPub").empty() && !pinnedPq) {
          if (!pins.is_object()) pins = ojson::object();
          pins[peer] = true;
          impl_->putJson("pqpins", pins);
        }
      }
      if (pqAvailable() && jstr(b, "pqPreKeyPub").empty() && (info.pq || pinnedPq)) continue;
    }
    std::lock_guard<std::mutex> lk(mx_);
    try {
      Bundle bundle{ unb64(info.ikSign), unb64(info.ikDh), unb64(jstr(b, "signedPreKeyPub")),
                     unb64(jstr(b, "signedPreKeySig")), unb64(jstr(b, "oneTimePreKeyPub")), jstr(b, "oneTimePreKeyId"),
                     unb64(jstr(b, "pqPreKeyPub")), unb64(jstr(b, "pqPreKeySig")), jstr(b, "pqPreKeyId") };
      Initiated in = initiateSession(impl_->ident, bundle);
      std::string peer = peerKey(owner, devId);
      auto states = impl_->load(peer);
      SessionState st; st.session = in.session; st.ek = in.handshake.ek; st.hasPending = true; st.pending = in.handshake;
      states.insert(states.begin(), st);
      if (states.size() > kMaxStates) states.resize(kMaxStates);
      impl_->save(peer, states);
      impl_->pinSave(peer, info.ikDh);
    } catch (...) { /* stay on E2E2 for this device */ }
  }
}

std::string Manager::tryEncrypt(const std::vector<std::string>& deviceIds, const std::string& plaintext) {
  if (plaintext.empty()) return {};
  std::lock_guard<std::mutex> lk(mx_);
  if (!impl_ || !impl_->ready) return {};
  std::vector<Target> targets;
  std::vector<std::string> seen;
  std::vector<std::string> owners;
  for (const auto& id : deviceIds) {
    if (id == impl_->deviceId || std::find(seen.begin(), seen.end(), id) != seen.end()) continue;
    seen.push_back(id);
    auto it = impl_->registry.find(id);
    if (it == impl_->registry.end() || it->second.ikDh.empty() || it->second.ikSign.empty()) return {};
    const std::string& owner = it->second.username;
    if (owner != impl_->username && std::find(owners.begin(), owners.end(), owner) == owners.end()) owners.push_back(owner);
    auto states = impl_->load(peerKey(owner, id));
    if (states.empty() || states[0].session.sendChain.empty()) return {};
    Target t; t.username = owner; t.deviceId = id;
    targets.push_back(t);
  }
  if (targets.empty() || owners.size() > 1) return {};   // 1:1 only; groups stay on E2E2
  try {
    std::string env = encryptMessage(*impl_, impl_->deviceId, targets, plaintext);
    impl_->cachePut(env, plaintext);
    return env;
  } catch (...) { return {}; }
}

bool Manager::decrypt(const std::string& text, std::string& out) {
  std::lock_guard<std::mutex> lk(mx_);
  if (!impl_ || !impl_->ready) return false;
  std::string key = hex(crypto::sha256(text));
  auto hit = impl_->ptMem.find(key);
  if (hit != impl_->ptMem.end()) { out = hit->second; return true; }
  Bytes cached;
  if (impl_->get("pt_" + key, cached)) { impl_->ptMem[key] = cached; out = cached; return true; }
  try {
    Parsed p;
    if (!parse(text, p)) return false;
    auto e = p.to.find(impl_->deviceId);
    if (e == p.to.end()) return false;
    std::string sender;
    PeerIdentity expected;
    bool haveExpected = false;
    if (p.from == impl_->deviceId) {
      sender = impl_->username;      // self-copy: no sender to authenticate
    } else {
      auto it = impl_->registry.find(p.from);
      if (it == impl_->registry.end()) return false;
      impl_->pinSave(peerKey(it->second.username, p.from), it->second.ikDh);
      sender = it->second.username;
      // LIMITATION — this client has no key-transparency verifier yet (no
      // ktReplay / ktVerifySth here, unlike web and Android), so the only
      // identity available is the SERVER-SERVED one in the registry. That
      // stops a network attacker forging a handshake, but NOT a hostile
      // server, which is the adversary key transparency exists for.
      //
      // Port the KT verifier, then source this from the verified log state.
      // The protocol below already demands it; only this line is weak.
      expected.dh = it->second.ikDh;
      expected.sign = it->second.ikSign;
      haveExpected = !expected.dh.empty();
    }
    out = decryptMessage(*impl_, impl_->deviceId, sender, text, haveExpected ? &expected : nullptr);
    impl_->cachePut(text, out);
    return true;
  } catch (...) { return false; }
}

bool Manager::securityInfo(Api& api, const std::string& me, const std::string& peer,
                           std::string& code, std::string& peerFp) {
  auto mine = api.devices_of(me), theirs = api.devices_of(peer);
  if (mine.empty() || theirs.empty()) return false;
  noteDevices(me, mine);
  noteDevices(peer, theirs);
  auto conv = [](const std::vector<e2e::Device>& l) {
    std::vector<AccountDevice> out;
    for (const auto& d : l) out.push_back({ d.deviceId, d.publicKey, d.ikSign, d.ikDh });
    return out;
  };
  std::string myFp = accountFingerprint(me, conv(mine));
  peerFp = accountFingerprint(peer, conv(theirs));
  code = securityCode(myFp, peerFp);
  return true;
}

}  // namespace alline::e2e3
