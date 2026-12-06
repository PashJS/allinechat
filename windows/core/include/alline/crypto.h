// Alline Chat — Windows native core: crypto primitives (CNG-backed).
//
// Everything the E2E layer needs, implemented on Windows CNG (bcrypt) with the
// one exception the wire format forces: RSA-OAEP with a SHA-256 content hash
// but an MGF1-SHA-1 mask. CNG can't split those, so the OAEP padding is done by
// hand (MGF1 = hashing + XOR) around a raw, no-padding RSA operation. No
// external dependency (no OpenSSL).
#pragma once

#include <string>
#include <memory>

namespace alline::crypto {

// Bytes are carried in std::string (binary-safe container).

std::string b64encode(const std::string& raw);
std::string b64decode(const std::string& b64);  // "" on malformed input

std::string randomBytes(size_t n);

std::string sha256(const std::string& data);
std::string sha1(const std::string& data);

// An RSA key (public-only or full). Handle is shared + auto-freed.
struct RsaKey {
  std::shared_ptr<void> h;  // BCRYPT_KEY_HANDLE
  explicit operator bool() const { return static_cast<bool>(h); }
};

// Generate a fresh 2048-bit key (e = 65537).
bool rsaGenerate(RsaKey& out);

// Full private key ↔ opaque base64 blob, for local persistence.
std::string rsaExportPrivateB64(const RsaKey& key);
bool rsaImportPrivateB64(const std::string& b64, RsaKey& out);

// Public key as SPKI DER base64 (the wire format for device public keys).
std::string rsaExportSpkiB64(const RsaKey& key);
bool rsaImportSpkiB64(const std::string& spkiB64, RsaKey& out);

// RSASSA-PKCS1-v1.5 over SHA-256(data). Returns raw signature bytes.
std::string rsaSignPkcs1Sha256(const RsaKey& priv, const std::string& data);

// RSA-OAEP (content hash SHA-256, MGF1 hash SHA-1, empty label) key wrap.
std::string rsaOaepWrapSha256Mgf1Sha1(const RsaKey& pub, const std::string& keyBytes);
std::string rsaOaepUnwrapSha256Mgf1Sha1(const RsaKey& priv, const std::string& wrapped);

// AES-256-GCM. Encrypt returns ciphertext||tag (16-byte tag appended, matching
// WebCrypto). Decrypt takes ciphertext||tag and verifies the tag.
std::string aesGcmEncrypt(const std::string& key32, const std::string& iv12, const std::string& plaintext);
std::string aesGcmDecrypt(const std::string& key32, const std::string& iv12, const std::string& ctWithTag, bool& ok);

}  // namespace alline::crypto
