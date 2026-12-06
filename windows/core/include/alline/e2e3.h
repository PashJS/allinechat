// Alline Chat — Windows native core: E2E3 (X3DH + Double Ratchet on P-256).
//
// A port of server/src/e2e3.ts, the reference implementation that generates
// the frozen test vectors and ships to the web; Android (E2E3Protocol.kt) and
// iOS (E2E3Protocol.swift) are the other ports. tests/e2e3_test.cpp replays the
// shared vectors and writes an envelope the TypeScript core must open.
//
// CNG only (bcrypt) — no OpenSSL, same as the E2E2 layer. Where CNG could
// silently disagree with WebCrypto:
//   • BCRYPT_KDF_RAW_SECRET returns the ECDH secret LITTLE-endian; WebCrypto's
//     deriveBits is big-endian. We reverse it.
//   • ECDSA signatures are raw r‖s (64 bytes) on both sides — no DER.
//   • Public keys travel as SEC1 uncompressed points (65 bytes); CNG wants
//     BCRYPT_ECCKEY_BLOB, so we convert. CNG validates the point on import.
//   • The ratchet AAD is JSON.stringify(header): nlohmann::ordered_json keeps
//     key order and doesn't escape '/', which is exactly that.
#pragma once

#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include "alline/e2e.h"

namespace alline { class Api; }

namespace alline::e2e3 {

using Bytes = std::string;   // binary-safe container, same as crypto.h

extern const char* const kTag;       // "[E2E3]"
extern const char* const kSelfMark;  // "self"

// "[E2E3]" is also Android's Maximum-encryption tag (4 parts). The ratchet
// envelope always has exactly 3.
bool isRatchetEnvelope(const std::string& text);

// ── P-256 keys ──────────────────────────────────────────────────────────────

struct DhKey {                  // ECDH P-256
  std::shared_ptr<void> h;      // BCRYPT_KEY_HANDLE
  Bytes pub;                    // SEC1 uncompressed, 65 bytes
  explicit operator bool() const { return static_cast<bool>(h); }
};
struct SignKey {                // ECDSA P-256
  std::shared_ptr<void> h;
  Bytes pub;
  explicit operator bool() const { return static_cast<bool>(h); }
};

DhKey dhGenerate();
SignKey signGenerate();
// Private keys ↔ opaque base64 (BCRYPT_ECCPRIVATE_BLOB) for local storage.
std::string dhExport(const DhKey& k);
bool dhImport(const std::string& b64, DhKey& out);
std::string signExport(const SignKey& k);
bool signImport(const std::string& b64, SignKey& out);
// From the 32-byte scalar + SEC1 public point (test vectors carry PKCS#8).
bool dhFromScalar(const Bytes& d, const Bytes& pub, DhKey& out);
bool signFromScalar(const Bytes& d, const Bytes& pub, SignKey& out);
// PKCS#8 (as WebCrypto exports it) → scalar + public point. Test support.
bool pkcs8P256(const Bytes& der, Bytes& d, Bytes& pub);

Bytes ecdh(const DhKey& mine, const Bytes& theirPub);       // throws on a bad point
Bytes sign(const SignKey& k, const Bytes& data);            // raw r‖s, 64 bytes
bool verifySignedPreKey(const Bytes& identitySignPub, const Bytes& spkPub, const Bytes& sig);

// ── Protocol ────────────────────────────────────────────────────────────────

struct Identity { SignKey sign; DhKey dh; };

struct Bundle {
  Bytes identitySignPub, identityDhPub, signedPreKeyPub, signedPreKeySig;
  Bytes oneTimePreKeyPub;        // empty when the server had none left
  std::string oneTimePreKeyId;
  // Post-quantum: ML-KEM-768 prekey (one-time or last-resort), signed by the identity.
  Bytes pqPreKeyPub, pqPreKeySig;
  std::string pqPreKeyId;
};

// ── Post-quantum: ML-KEM-768 (FIPS 203) via CNG ─────────────────────────────
// Resolved at RUNTIME (Windows 11 24H2+): importing BCryptEncapsulate directly
// would stop the exe loading on older Windows. There, PQ is simply off and
// sessions are classical. Private KEM keys are the 64-byte FIPS 203 seed.
bool pqAvailable();
Bytes pqPublicFromSeed(const Bytes& seed);
struct PqPreKey { std::string id; Bytes seed, pub, sig; };
PqPreKey generatePqPreKey(const Identity& me, const std::string& id);
bool verifyPqPreKey(const Bytes& identitySignPub, const std::string& id, const Bytes& pub, const Bytes& sig);

struct Session {
  Bytes rootKey, sendChain, recvChain;   // empty chain = none yet
  DhKey ratchet;
  Bytes theirRatchetPub;                 // empty until they reply
  int sendN = 0, recvN = 0, prevSendN = 0;
  std::vector<std::pair<std::string, Bytes>> skipped;   // oldest first
};

struct Handshake { std::string ek, ik, ok, kid, kc; };   // ok/kid/kc empty = absent

struct SessionState {
  Session session;
  std::string ek;            // base key of the prekey message that created it
  bool hasPending = false;   // attach `pending` until the peer replies
  Handshake pending;
};

// Where a device keeps keys and sessions. Called with the manager's lock held.
class Store {
 public:
  virtual ~Store() = default;
  virtual Identity identity() = 0;
  virtual std::vector<DhKey> signedPreKeys() = 0;    // current first
  virtual bool oneTimePreKey(const std::string& id, DhKey& out) = 0;
  virtual void deleteOneTimePreKey(const std::string& id) = 0;
  virtual std::vector<SessionState> load(const std::string& peer) = 0;
  virtual void save(const std::string& peer, const std::vector<SessionState>& states) = 0;
  virtual Bytes selfKey() = 0;                       // 32 bytes, or empty
  // Post-quantum: the 64-byte seed of an ML-KEM prekey (empty if not held).
  virtual Bytes pqPreKey(const std::string& id) { (void)id; return {}; }
  // After a handshake using it succeeds. One-time keys go; the last-resort key stays.
  virtual void deletePqPreKey(const std::string& id) { (void)id; }
};

std::string peerKey(const std::string& username, const std::string& deviceId);

struct Target {
  std::string username, deviceId;
  Bundle bundle;             // used only when no session exists yet
  bool hasBundle = false;
};

// The identity keys the KEY TRANSPARENCY LOG states for one device (base64,
// the `ikd` / `iks` of a log entry). `dh` is what a prekey header's `ik` must
// equal. `sign` is carried for completeness and is NOT compared — nothing in
// the handshake transmits a signing key.
struct PeerIdentity { std::string dh; std::string sign; };

// No verified log record for the sending device: sync and retry, don't fail
// the message.
struct IdentityUnknown : std::runtime_error { using std::runtime_error::runtime_error; };
// The handshake names an identity the log does not state for that device.
struct IdentityMismatch : std::runtime_error { using std::runtime_error::runtime_error; };

// Throw std::runtime_error on failure.
std::string encryptMessage(Store& store, const std::string& myDeviceId,
                           const std::vector<Target>& targets, const std::string& plaintext);
// `expected` is what the VERIFIED key-transparency state says the sending
// device's identity keys are; nullptr throws IdentityUnknown. It MUST NOT come
// from the server-served device list — that list is what a hostile server
// controls, so checking against it authenticates nothing.
std::string decryptMessage(Store& store, const std::string& myDeviceId,
                           const std::string& senderUsername, const std::string& text,
                           const PeerIdentity* expected);

// Lower level, exposed for the vector tests.
struct Initiated { Session session; Handshake handshake; };
Initiated initiateSession(const Identity& me, const Bundle& b);
Session receiveSession(const Identity& me, const DhKey& spk, const DhKey* opk,
                       const std::string& headerJson, const Bytes& pqSeed = {});
std::string ratchetDecrypt(Session& s, const std::string& headerJson, const Bytes& ct, const Bytes& iv);
struct Recipient { std::string deviceId; Session session; bool hasHandshake = false; Handshake handshake; };
// pad = false only to produce the older, unpadded format (tests).
std::string sealEnvelope(const std::string& from, std::vector<Recipient>& recipients,
                         const std::string& plaintext, const Bytes& selfKey, bool pad = true);
// Length padding: [4-byte BE length][plaintext][zeros] to a size bucket.
size_t paddedSize(size_t n);
void setPadOutgoing(bool on);           // off until every client can read padded bodies
Bytes padBody(const Bytes& plain);
Bytes unpadBody(const Bytes& padded);   // throws on anything but exact, zero-filled padding
std::string openEnvelopeFor(const std::string& text, const std::string& myDeviceId, Session& s);
std::string envelopeFrom(const std::string& text);   // "" if not an envelope

std::string sessionsToJson(const std::vector<SessionState>& states);
std::vector<SessionState> sessionsFromJson(const std::string& json);

// ── Key transparency signatures (see server/src/kt.ts) ──────────────────────
// sha256 hex of "pk|ikSign|ikDh" — the commitment an approver signs.
// "|pq" is appended only when the device publishes ML-KEM prekeys.
std::string ktKeyHash(const std::string& pk, const std::string& ikSign, const std::string& ikDh, bool pq = false);
// "This device, with these keys, may join my account" — signed with the
// approving device's RSA key; recorded in the public log.
std::string approvalSignature(const crypto::RsaKey& approverPriv, const std::string& user, const std::string& deviceId,
                              const std::string& pk, const std::string& ikSign, const std::string& ikDh, bool pq = false);

// ── Security code (account level; see securityCode in e2e3.ts) ─────────────

struct AccountDevice { std::string deviceId, publicKey, ikSign, ikDh; };
std::string accountFingerprint(const std::string& username, const std::vector<AccountDevice>& devices);
std::string securityCode(const std::string& fpA, const std::string& fpB);
std::string securityQr(const std::string& from, const std::string& to, const std::string& code);

// ── The device manager: keys at rest, publishing, sessions ─────────────────
//
// Files under %LOCALAPPDATA%\AllineChat\e2e3\<account>_<device>\, each
// AES-GCM sealed under a random data key that is itself DPAPI-protected to
// this Windows user. Nothing here can break messaging: every failure leaves
// the app on E2E2.
class Manager {
 public:
  static Manager& instance();

  // Open or create keys; publish (with the device's RSA proof) if the server
  // doesn't hold them; top up / rotate otherwise. Blocking — call off the UI
  // thread, once the device is trusted.
  bool start(Api& api, const std::string& username, const std::string& deviceId,
             const crypto::RsaKey& devicePriv);
  bool ready();

  // Every fetched device list goes through here (owner, protocol, identity).
  void noteDevices(const std::string& owner, const std::vector<e2e::Device>& devices);

  // Establish sessions with every E2E3-capable device in the list. Network.
  void prepare(Api& api, const std::vector<std::pair<std::string, std::string>>& devices);

  // An E2E3 envelope, or "" meaning "use E2E2": every other device must be
  // E2E3-capable with a ready session, all belonging to one other account.
  std::string tryEncrypt(const std::vector<std::string>& deviceIds, const std::string& plaintext);

  // Plaintext of a ratchet envelope, or false if this device can't read it.
  bool decrypt(const std::string& text, std::string& out);

  // 30-digit security code with `peer`, from fresh device lists. False on failure.
  bool securityInfo(Api& api, const std::string& me, const std::string& peer,
                    std::string& code, std::string& peerFp);

 private:
  Manager() = default;
  struct Impl;
  std::shared_ptr<Impl> impl_;
  std::mutex mx_;
};

}  // namespace alline::e2e3
