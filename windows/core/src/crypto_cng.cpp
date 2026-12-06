// CNG-backed crypto for Alline's E2E. See crypto.h. The only hand-rolled part
// is OAEP padding (SHA-256 content hash + MGF1-SHA-1 mask), which CNG can't
// express; it wraps a raw (BCRYPT_PAD_NONE) RSA operation.
#include "alline/crypto.h"

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <bcrypt.h>
#include <vector>
#include <cstring>

#pragma comment(lib, "bcrypt.lib")

namespace alline::crypto {
namespace {

inline bool NT_OK(NTSTATUS s) { return s >= 0; }
constexpr NTSTATUS kAuthTagMismatch = static_cast<NTSTATUS>(0xC000A002);

BCRYPT_ALG_HANDLE rsaAlg() {
  static BCRYPT_ALG_HANDLE h = nullptr;
  if (!h) BCryptOpenAlgorithmProvider(&h, BCRYPT_RSA_ALGORITHM, nullptr, 0);
  return h;
}
BCRYPT_ALG_HANDLE aesAlg() {
  static BCRYPT_ALG_HANDLE h = nullptr;
  if (!h) {
    BCryptOpenAlgorithmProvider(&h, BCRYPT_AES_ALGORITHM, nullptr, 0);
    BCryptSetProperty(h, BCRYPT_CHAINING_MODE, (PUCHAR)BCRYPT_CHAIN_MODE_GCM,
                      sizeof(BCRYPT_CHAIN_MODE_GCM), 0);
  }
  return h;
}

RsaKey wrapKey(BCRYPT_KEY_HANDLE k) {
  RsaKey r;
  r.h = std::shared_ptr<void>(k, [](void* p) { if (p) BCryptDestroyKey((BCRYPT_KEY_HANDLE)p); });
  return r;
}
BCRYPT_KEY_HANDLE H(const RsaKey& k) { return (BCRYPT_KEY_HANDLE)k.h.get(); }

std::string hashWith(LPCWSTR alg, const std::string& data) {
  BCRYPT_ALG_HANDLE ha = nullptr;
  if (!NT_OK(BCryptOpenAlgorithmProvider(&ha, alg, nullptr, 0))) return {};
  DWORD objLen = 0, cb = 0, hashLen = 0;
  BCryptGetProperty(ha, BCRYPT_OBJECT_LENGTH, (PUCHAR)&objLen, sizeof(objLen), &cb, 0);
  BCryptGetProperty(ha, BCRYPT_HASH_LENGTH, (PUCHAR)&hashLen, sizeof(hashLen), &cb, 0);
  std::vector<UCHAR> obj(objLen);
  BCRYPT_HASH_HANDLE hh = nullptr;
  std::string out;
  if (NT_OK(BCryptCreateHash(ha, &hh, obj.data(), objLen, nullptr, 0, 0))) {
    BCryptHashData(hh, (PUCHAR)data.data(), (ULONG)data.size(), 0);
    out.resize(hashLen);
    BCryptFinishHash(hh, (PUCHAR)out.data(), hashLen, 0);
    BCryptDestroyHash(hh);
  }
  BCryptCloseAlgorithmProvider(ha, 0);
  return out;
}

// I2OSP(counter, 4) — big-endian 4-byte integer.
void be32(uint32_t v, unsigned char* p) { p[0] = v >> 24; p[1] = v >> 16; p[2] = v >> 8; p[3] = v; }

// MGF1 mask generation function using SHA-1.
std::string mgf1sha1(const std::string& seed, size_t len) {
  std::string out;
  uint32_t counter = 0;
  while (out.size() < len) {
    unsigned char c[4]; be32(counter++, c);
    out += sha1(seed + std::string((char*)c, 4));
  }
  out.resize(len);
  return out;
}

// ── minimal DER for SPKI (RSA public key) ──
void derLen(std::string& out, size_t n) {
  if (n < 0x80) { out += (char)n; return; }
  std::string tmp;
  while (n) { tmp += (char)(n & 0xFF); n >>= 8; }
  out += (char)(0x80 | tmp.size());
  for (auto it = tmp.rbegin(); it != tmp.rend(); ++it) out += *it;
}
std::string derTLV(unsigned char tag, const std::string& content) {
  std::string out; out += (char)tag; derLen(out, content.size()); out += content; return out;
}
// INTEGER from an unsigned big-endian magnitude (add 0x00 if the high bit is set).
std::string derUInt(const std::string& mag) {
  std::string m = mag;
  size_t i = 0; while (i + 1 < m.size() && (unsigned char)m[i] == 0) ++i;  // strip leading zeros
  m = m.substr(i);
  if (!m.empty() && ((unsigned char)m[0] & 0x80)) m = std::string(1, '\0') + m;
  return derTLV(0x02, m);
}

// Parse one DER TLV at pos; returns tag, sets contentStart/contentLen, advances pos past the value.
bool derRead(const std::string& d, size_t& pos, unsigned char& tag, size_t& cstart, size_t& clen) {
  if (pos + 2 > d.size()) return false;
  tag = (unsigned char)d[pos++];
  size_t n = (unsigned char)d[pos++];
  if (n & 0x80) {
    size_t k = n & 0x7F; n = 0;
    if (pos + k > d.size()) return false;
    for (size_t i = 0; i < k; ++i) n = (n << 8) | (unsigned char)d[pos++];
  }
  if (pos + n > d.size()) return false;
  cstart = pos; clen = n; pos += n;
  return true;
}

}  // namespace

// ── base64 ──
std::string b64encode(const std::string& raw) {
  static const char* T = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  std::string out; size_t i = 0; int n = (int)raw.size();
  while (i + 2 < (size_t)n) {
    unsigned x = ((unsigned char)raw[i] << 16) | ((unsigned char)raw[i+1] << 8) | (unsigned char)raw[i+2];
    out += T[(x>>18)&63]; out += T[(x>>12)&63]; out += T[(x>>6)&63]; out += T[x&63]; i += 3;
  }
  if ((size_t)n - i == 1) {
    unsigned x = (unsigned char)raw[i] << 16;
    out += T[(x>>18)&63]; out += T[(x>>12)&63]; out += "==";
  } else if ((size_t)n - i == 2) {
    unsigned x = ((unsigned char)raw[i] << 16) | ((unsigned char)raw[i+1] << 8);
    out += T[(x>>18)&63]; out += T[(x>>12)&63]; out += T[(x>>6)&63]; out += '=';
  }
  return out;
}
std::string b64decode(const std::string& b64) {
  auto val = [](unsigned char c) -> int {
    if (c >= 'A' && c <= 'Z') return c - 'A';
    if (c >= 'a' && c <= 'z') return c - 'a' + 26;
    if (c >= '0' && c <= '9') return c - '0' + 52;
    if (c == '+') return 62; if (c == '/') return 63; return -1;
  };
  std::string out; int buf = 0, bits = 0;
  for (unsigned char c : b64) {
    if (c == '=' || c == '\n' || c == '\r' || c == ' ') continue;
    int v = val(c); if (v < 0) return {};
    buf = (buf << 6) | v; bits += 6;
    if (bits >= 8) { bits -= 8; out += (char)((buf >> bits) & 0xFF); }
  }
  return out;
}

std::string randomBytes(size_t n) {
  std::string out(n, '\0');
  if (!NT_OK(BCryptGenRandom(nullptr, (PUCHAR)out.data(), (ULONG)n, BCRYPT_USE_SYSTEM_PREFERRED_RNG))) return {};
  return out;
}

std::string sha256(const std::string& data) { return hashWith(BCRYPT_SHA256_ALGORITHM, data); }
std::string sha1(const std::string& data) { return hashWith(BCRYPT_SHA1_ALGORITHM, data); }

bool rsaGenerate(RsaKey& out) {
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptGenerateKeyPair(rsaAlg(), &k, 2048, 0))) return false;
  if (!NT_OK(BCryptFinalizeKeyPair(k, 0))) { BCryptDestroyKey(k); return false; }
  out = wrapKey(k);
  return true;
}

std::string rsaExportPrivateB64(const RsaKey& key) {
  if (!key) return {};
  ULONG cb = 0;
  if (!NT_OK(BCryptExportKey(H(key), nullptr, BCRYPT_RSAFULLPRIVATE_BLOB, nullptr, 0, &cb, 0))) return {};
  std::string blob(cb, '\0');
  if (!NT_OK(BCryptExportKey(H(key), nullptr, BCRYPT_RSAFULLPRIVATE_BLOB, (PUCHAR)blob.data(), cb, &cb, 0))) return {};
  return b64encode(blob);
}
bool rsaImportPrivateB64(const std::string& b64, RsaKey& out) {
  std::string blob = b64decode(b64);
  if (blob.empty()) return false;
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptImportKeyPair(rsaAlg(), nullptr, BCRYPT_RSAFULLPRIVATE_BLOB, &k,
                                 (PUCHAR)blob.data(), (ULONG)blob.size(), 0)))
    return false;
  out = wrapKey(k);
  return true;
}

std::string rsaExportSpkiB64(const RsaKey& key) {
  if (!key) return {};
  ULONG cb = 0;
  if (!NT_OK(BCryptExportKey(H(key), nullptr, BCRYPT_RSAPUBLIC_BLOB, nullptr, 0, &cb, 0))) return {};
  std::string blob(cb, '\0');
  if (!NT_OK(BCryptExportKey(H(key), nullptr, BCRYPT_RSAPUBLIC_BLOB, (PUCHAR)blob.data(), cb, &cb, 0))) return {};
  auto* hdr = (BCRYPT_RSAKEY_BLOB*)blob.data();
  const char* p = blob.data() + sizeof(BCRYPT_RSAKEY_BLOB);
  std::string exp(p, hdr->cbPublicExp);
  std::string mod(p + hdr->cbPublicExp, hdr->cbModulus);
  // RSAPublicKey ::= SEQUENCE { modulus INTEGER, publicExponent INTEGER }
  std::string rsaPub = derTLV(0x30, derUInt(mod) + derUInt(exp));
  // AlgorithmIdentifier ::= SEQUENCE { OID rsaEncryption, NULL }
  static const unsigned char kRsaOid[] = { 0x06,0x09,0x2A,0x86,0x48,0x86,0xF7,0x0D,0x01,0x01,0x01 };
  std::string algId = derTLV(0x30, std::string((const char*)kRsaOid, sizeof(kRsaOid)) + std::string("\x05\x00", 2));
  // subjectPublicKey BIT STRING wraps the RSAPublicKey (0x00 = unused bits).
  std::string bitStr = derTLV(0x03, std::string(1, '\0') + rsaPub);
  std::string spki = derTLV(0x30, algId + bitStr);
  return b64encode(spki);
}
bool rsaImportSpkiB64(const std::string& spkiB64, RsaKey& out) {
  std::string d = b64decode(spkiB64);
  if (d.empty()) return false;
  size_t pos = 0; unsigned char tag; size_t cs, cl;
  if (!derRead(d, pos, tag, cs, cl) || tag != 0x30) return false;  // outer SEQUENCE
  size_t inner = cs;
  // AlgorithmIdentifier (skip)
  if (!derRead(d, inner, tag, cs, cl) || tag != 0x30) return false;
  // BIT STRING
  if (!derRead(d, inner, tag, cs, cl) || tag != 0x03) return false;
  size_t bit = cs; if (cl == 0 || (unsigned char)d[bit] != 0x00) return false;
  bit += 1;  // skip unused-bits byte
  // RSAPublicKey SEQUENCE
  if (!derRead(d, bit, tag, cs, cl) || tag != 0x30) return false;
  size_t rp = cs;
  size_t ns, nl, es, el; unsigned char t2;
  if (!derRead(d, rp, t2, ns, nl) || t2 != 0x02) return false;  // modulus
  if (!derRead(d, rp, t2, es, el) || t2 != 0x02) return false;  // exponent
  auto strip = [&](size_t s, size_t l) {
    while (l > 1 && (unsigned char)d[s] == 0x00) { ++s; --l; }
    return d.substr(s, l);
  };
  std::string mod = strip(ns, nl), exp = strip(es, el);
  // Build a BCRYPT_RSAPUBLIC_BLOB.
  std::string blob(sizeof(BCRYPT_RSAKEY_BLOB) + exp.size() + mod.size(), '\0');
  auto* hdr = (BCRYPT_RSAKEY_BLOB*)blob.data();
  hdr->Magic = BCRYPT_RSAPUBLIC_MAGIC;
  hdr->BitLength = (ULONG)(mod.size() * 8);
  hdr->cbPublicExp = (ULONG)exp.size();
  hdr->cbModulus = (ULONG)mod.size();
  hdr->cbPrime1 = hdr->cbPrime2 = 0;
  char* p = blob.data() + sizeof(BCRYPT_RSAKEY_BLOB);
  memcpy(p, exp.data(), exp.size());
  memcpy(p + exp.size(), mod.data(), mod.size());
  BCRYPT_KEY_HANDLE k = nullptr;
  if (!NT_OK(BCryptImportKeyPair(rsaAlg(), nullptr, BCRYPT_RSAPUBLIC_BLOB, &k,
                                 (PUCHAR)blob.data(), (ULONG)blob.size(), 0)))
    return false;
  out = wrapKey(k);
  return true;
}

std::string rsaSignPkcs1Sha256(const RsaKey& priv, const std::string& data) {
  if (!priv) return {};
  std::string hash = sha256(data);
  BCRYPT_PKCS1_PADDING_INFO pad{ BCRYPT_SHA256_ALGORITHM };
  ULONG cb = 0;
  if (!NT_OK(BCryptSignHash(H(priv), &pad, (PUCHAR)hash.data(), (ULONG)hash.size(), nullptr, 0, &cb, BCRYPT_PAD_PKCS1)))
    return {};
  std::string sig(cb, '\0');
  if (!NT_OK(BCryptSignHash(H(priv), &pad, (PUCHAR)hash.data(), (ULONG)hash.size(), (PUCHAR)sig.data(), cb, &cb, BCRYPT_PAD_PKCS1)))
    return {};
  return sig;
}

namespace {
// Raw (no-padding) RSA. Input length must equal the modulus size (256 bytes).
std::string rsaRawPublic(const RsaKey& pub, const std::string& in) {
  ULONG cb = 0;
  if (!NT_OK(BCryptEncrypt(H(pub), (PUCHAR)in.data(), (ULONG)in.size(), nullptr, nullptr, 0, nullptr, 0, &cb, BCRYPT_PAD_NONE)))
    return {};
  std::string out(cb, '\0');
  if (!NT_OK(BCryptEncrypt(H(pub), (PUCHAR)in.data(), (ULONG)in.size(), nullptr, nullptr, 0, (PUCHAR)out.data(), cb, &cb, BCRYPT_PAD_NONE)))
    return {};
  return out;
}
std::string rsaRawPrivate(const RsaKey& priv, const std::string& in) {
  ULONG cb = 0;
  if (!NT_OK(BCryptDecrypt(H(priv), (PUCHAR)in.data(), (ULONG)in.size(), nullptr, nullptr, 0, nullptr, 0, &cb, BCRYPT_PAD_NONE)))
    return {};
  std::string out(cb, '\0');
  if (!NT_OK(BCryptDecrypt(H(priv), (PUCHAR)in.data(), (ULONG)in.size(), nullptr, nullptr, 0, (PUCHAR)out.data(), cb, &cb, BCRYPT_PAD_NONE)))
    return {};
  out.resize(cb);
  return out;
}
constexpr size_t kK = 256;    // RSA-2048 modulus bytes
constexpr size_t kHLen = 32;  // SHA-256 output (OAEP content hash / seed length)

// EME-OAEP encode: SHA-256 lHash + MGF1-SHA-1, empty label.
std::string oaepEncode(const std::string& msg) {
  if (msg.size() > kK - 2 * kHLen - 2) return {};
  std::string lHash = sha256(std::string());               // empty-label hash
  std::string ps(kK - msg.size() - 2 * kHLen - 2, '\0');
  std::string db = lHash + ps + std::string(1, '\x01') + msg;   // len kK-kHLen-1
  std::string seed = randomBytes(kHLen);
  std::string dbMask = mgf1sha1(seed, kK - kHLen - 1);
  std::string maskedDB(db.size(), '\0');
  for (size_t i = 0; i < db.size(); ++i) maskedDB[i] = db[i] ^ dbMask[i];
  std::string seedMask = mgf1sha1(maskedDB, kHLen);
  std::string maskedSeed(kHLen, '\0');
  for (size_t i = 0; i < kHLen; ++i) maskedSeed[i] = seed[i] ^ seedMask[i];
  return std::string(1, '\0') + maskedSeed + maskedDB;      // EM, len kK
}
// EME-OAEP decode.
std::string oaepDecode(const std::string& em) {
  if (em.size() != kK || (unsigned char)em[0] != 0x00) return {};
  std::string maskedSeed = em.substr(1, kHLen);
  std::string maskedDB = em.substr(1 + kHLen);
  std::string seedMask = mgf1sha1(maskedDB, kHLen);
  std::string seed(kHLen, '\0');
  for (size_t i = 0; i < kHLen; ++i) seed[i] = maskedSeed[i] ^ seedMask[i];
  std::string dbMask = mgf1sha1(seed, kK - kHLen - 1);
  std::string db(maskedDB.size(), '\0');
  for (size_t i = 0; i < db.size(); ++i) db[i] = maskedDB[i] ^ dbMask[i];
  std::string lHash = sha256(std::string());
  if (db.compare(0, kHLen, lHash) != 0) return {};
  size_t i = kHLen;
  while (i < db.size() && db[i] == '\0') ++i;
  if (i >= db.size() || (unsigned char)db[i] != 0x01) return {};
  return db.substr(i + 1);
}
}  // namespace

std::string rsaOaepWrapSha256Mgf1Sha1(const RsaKey& pub, const std::string& keyBytes) {
  std::string em = oaepEncode(keyBytes);
  if (em.empty()) return {};
  return rsaRawPublic(pub, em);
}
std::string rsaOaepUnwrapSha256Mgf1Sha1(const RsaKey& priv, const std::string& wrapped) {
  if (wrapped.size() != kK) return {};
  std::string em = rsaRawPrivate(priv, wrapped);
  if (em.size() < kK) em = std::string(kK - em.size(), '\0') + em;  // left-pad to k
  return oaepDecode(em);
}

std::string aesGcmEncrypt(const std::string& key32, const std::string& iv12, const std::string& plaintext) {
  BCRYPT_KEY_HANDLE hKey = nullptr;
  if (!NT_OK(BCryptGenerateSymmetricKey(aesAlg(), &hKey, nullptr, 0, (PUCHAR)key32.data(), (ULONG)key32.size(), 0)))
    return {};
  std::string tag(16, '\0'), iv = iv12;
  BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO info;
  BCRYPT_INIT_AUTH_MODE_INFO(info);
  info.pbNonce = (PUCHAR)iv.data(); info.cbNonce = (ULONG)iv.size();
  info.pbTag = (PUCHAR)tag.data(); info.cbTag = (ULONG)tag.size();
  ULONG cb = 0;
  std::string ct(plaintext.size(), '\0');
  NTSTATUS s = BCryptEncrypt(hKey, (PUCHAR)plaintext.data(), (ULONG)plaintext.size(), &info,
                             nullptr, 0, (PUCHAR)ct.data(), (ULONG)ct.size(), &cb, 0);
  BCryptDestroyKey(hKey);
  if (!NT_OK(s)) return {};
  ct.resize(cb);
  return ct + tag;   // ciphertext || tag (matches WebCrypto)
}
std::string aesGcmDecrypt(const std::string& key32, const std::string& iv12, const std::string& ctWithTag, bool& ok) {
  ok = false;
  if (ctWithTag.size() < 16) return {};
  std::string ct = ctWithTag.substr(0, ctWithTag.size() - 16);
  std::string tag = ctWithTag.substr(ctWithTag.size() - 16);
  BCRYPT_KEY_HANDLE hKey = nullptr;
  if (!NT_OK(BCryptGenerateSymmetricKey(aesAlg(), &hKey, nullptr, 0, (PUCHAR)key32.data(), (ULONG)key32.size(), 0)))
    return {};
  std::string iv = iv12;
  BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO info;
  BCRYPT_INIT_AUTH_MODE_INFO(info);
  info.pbNonce = (PUCHAR)iv.data(); info.cbNonce = (ULONG)iv.size();
  info.pbTag = (PUCHAR)tag.data(); info.cbTag = (ULONG)tag.size();
  ULONG cb = 0;
  std::string pt(ct.size(), '\0');
  NTSTATUS s = BCryptDecrypt(hKey, (PUCHAR)ct.data(), (ULONG)ct.size(), &info,
                             nullptr, 0, (PUCHAR)pt.data(), (ULONG)pt.size(), &cb, 0);
  BCryptDestroyKey(hKey);
  if (!NT_OK(s)) return {};
  pt.resize(cb); ok = true;
  return pt;
}

}  // namespace alline::crypto
