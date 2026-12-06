// E2E3 conformance for the Windows core, against the reference (server/src/e2e3.ts).
//
//   powershell -File windows\build-e2e3-test.ps1
//
//   • web → Windows: replays server/src/e2e3-vectors.json
//   • Windows → web: writes windows/build/e2e3-win-out.json, then
//       node tools/verify-android-e2e3.js windows/build/e2e3-win-out.json
//   • security code: server/src/security-code-vectors.json, digit for digit
//   • Windows ↔ Windows through the session manager, sessions serialised on
//     every save
#include "alline/e2e3.h"
#include "alline/crypto.h"

#include <cstdio>
#include <filesystem>
#include <fstream>
#include <functional>
#include <map>
#include <sstream>
#include <nlohmann/json.hpp>

using namespace alline;
using namespace alline::e2e3;
using ojson = nlohmann::ordered_json;

static int g_pass = 0, g_fail = 0;
static void check(const char* name, bool ok, const std::string& detail = {}) {
  if (ok) { ++g_pass; printf("  PASS  %s\n", name); }
  else { ++g_fail; printf("  FAIL  %s%s%s\n", name, detail.empty() ? "" : "  — ", detail.c_str()); }
}

static std::string readAll(const std::string& path) {
  std::ifstream f(path, std::ios::binary);
  std::ostringstream ss; ss << f.rdbuf();
  return ss.str();
}
static Bytes b(const ojson& j, const char* k) { return crypto::b64decode(j[k].get<std::string>()); }

class MemStore : public Store {
 public:
  Identity id;
  std::vector<DhKey> spks;
  Bytes spkSig;
  std::vector<std::pair<std::string, DhKey>> opks;
  std::map<std::string, std::string> sessions;   // stored SERIALISED
  Bytes self = crypto::randomBytes(32);

  MemStore() {
    id.sign = signGenerate(); id.dh = dhGenerate();
    DhKey spk = dhGenerate();
    spks.push_back(spk);
    spkSig = sign(id.sign, spk.pub);
    for (int i = 0; i < 5; ++i) opks.emplace_back("o" + std::to_string(i), dhGenerate());
  }
  Identity identity() override { return id; }
  std::vector<DhKey> signedPreKeys() override { return spks; }
  bool oneTimePreKey(const std::string& k, DhKey& out) override {
    for (auto& o : opks) if (o.first == k) { out = o.second; return true; }
    return false;
  }
  void deleteOneTimePreKey(const std::string& k) override {
    for (auto it = opks.begin(); it != opks.end(); ++it) if (it->first == k) { opks.erase(it); return; }
  }
  std::vector<SessionState> load(const std::string& peer) override {
    auto it = sessions.find(peer);
    return it == sessions.end() ? std::vector<SessionState>() : sessionsFromJson(it->second);
  }
  void save(const std::string& peer, const std::vector<SessionState>& s) override { sessions[peer] = sessionsToJson(s); }
  Bytes selfKey() override { return self; }
  std::map<std::string, Bytes> pq;
  std::string pqLastId;
  Bytes pqPreKey(const std::string& k) override { auto it = pq.find(k); return it == pq.end() ? Bytes() : it->second; }
  void deletePqPreKey(const std::string& k) override { if (k != pqLastId) pq.erase(k); }
  Bundle bundle() {
    Bundle bu{ id.sign.pub, id.dh.pub, spks[0].pub, spkSig, {}, {} };
    if (!opks.empty()) { bu.oneTimePreKeyPub = opks[0].second.pub; bu.oneTimePreKeyId = opks[0].first; }
    return bu;
  }
};

static Target to(const std::string& user, const std::string& dev, MemStore& s) {
  Target t; t.username = user; t.deviceId = dev; t.bundle = s.bundle(); t.hasBundle = true;
  return t;
}
static bool throws(const std::function<void()>& f) { try { f(); } catch (...) { return true; } return false; }

int main(int argc, char** argv) {
  std::string root = argc > 1 ? argv[1] : ".";
  printf("\nE2E3 — Windows core vs reference\n\n");

  // ── web → Windows ──
  ojson v = ojson::parse(readAll(root + "/server/src/e2e3-vectors.json"));
  const ojson& bob = v["bob"];
  Identity bobId;
  DhKey spk, opk;
  {
    Bytes d, pub;
    bool ok = pkcs8P256(b(bob, "identitySignPriv"), d, pub) && signFromScalar(d, pub, bobId.sign);
    ok = ok && pkcs8P256(b(bob, "identityDhPriv"), d, pub) && dhFromScalar(d, pub, bobId.dh);
    ok = ok && pkcs8P256(b(bob, "signedPreKeyPriv"), d, pub) && dhFromScalar(d, pub, spk);
    ok = ok && pkcs8P256(b(bob, "oneTimePreKeyPriv"), d, pub) && dhFromScalar(d, pub, opk);
    check("vector private keys import", ok);
    check("imported keys match the vector public keys",
          bobId.dh.pub == b(bob, "identityDhPub") && spk.pub == b(bob, "signedPreKeyPub"));
  }
  check("vector signed prekey verifies",
        verifySignedPreKey(b(bob, "identitySignPub"), b(bob, "signedPreKeyPub"), b(bob, "signedPreKeySig")));

  std::vector<ojson> fromA;
  for (const auto& m : v["messages"]) if (m["direction"] == "A->B") fromA.push_back(m);
  Session s;
  try {
    s = receiveSession(bobId, spk, &opk, fromA[0]["header"].dump());
    for (size_t i = 0; i < fromA.size(); ++i) {
      std::string pt = ratchetDecrypt(s, fromA[i]["header"].dump(), b(fromA[i], "ciphertext"), b(fromA[i], "iv"));
      check(("message " + std::to_string(i + 1) + " decrypts").c_str(), pt == fromA[i]["plaintext"].get<std::string>(), pt);
    }
    const ojson& env = v["envelope"];
    check("envelope names the sending device", envelopeFrom(env["wire"].get<std::string>()) == env["from"].get<std::string>());
    std::string opened = openEnvelopeFor(env["wire"].get<std::string>(), env["to"].get<std::string>(), s);
    check("envelope opens", opened == env["plaintext"].get<std::string>(), opened);
    const ojson& penv = v["paddedEnvelope"];
    std::string popened = openEnvelopeFor(penv["wire"].get<std::string>(), penv["to"].get<std::string>(), s);
    check("padded envelope opens", popened == penv["plaintext"].get<std::string>(), popened);
  } catch (const std::exception& e) {
    check("vector replay", false, e.what());
  }

  // ── the forged-identity vector: the one envelope that must NOT open ──
  // Built by the reference against THESE prekeys, so it is the same bytes every
  // port is judged on. Without the sender check it decrypts cleanly.
  {
    const ojson& f = v["forgedIdentity"];
    MemStore st;
    st.id = bobId;
    st.spks = { spk };
    st.spkSig = b(bob, "signedPreKeySig");
    st.opks.clear();
    st.opks.emplace_back(bob["oneTimePreKeyId"].get<std::string>(), opk);
    PeerIdentity expected{ f["expectedIdentityDh"].get<std::string>(), "" };
    std::string wire = f["wire"].get<std::string>();
    std::string me = f["recipientDeviceId"].get<std::string>();
    std::string sender = f["senderUsername"].get<std::string>();

    bool mismatch = false; std::string got;
    try { got = decryptMessage(st, me, sender, wire, &expected); }
    catch (const IdentityMismatch&) { mismatch = true; }
    catch (...) { /* wrong type */ }
    check("forged-identity vector is refused", mismatch, got);
    check("...no session is stored for the forged sender", st.sessions.empty());
    check("...no one-time prekey is consumed", st.opks.size() == 1);
    bool unknown = false;
    try { decryptMessage(st, me, sender, wire, nullptr); }
    catch (const IdentityUnknown&) { unknown = true; }
    catch (...) { /* wrong type */ }
    check("...with no verified identity the refusal is the retryable one", unknown);
    check("...and still nothing was consumed", st.opks.size() == 1 && st.sessions.empty());
  }

  // ── security code ──
  {
    ojson sv = ojson::parse(readAll(root + "/server/src/security-code-vectors.json"));
    auto acct = [&](const char* k) {
      std::vector<AccountDevice> out;
      for (const auto& d : sv[k]["devices"])
        out.push_back({ d.value("deviceId", ""), d.value("publicKey", ""), d.value("ikSign", ""), d.value("ikDh", "") });
      return out;
    };
    std::string fpA = accountFingerprint(sv["alice"]["username"].get<std::string>(), acct("alice"));
    std::string fpB = accountFingerprint(sv["bob"]["username"].get<std::string>(), acct("bob"));
    check("account fingerprints match", fpA == sv["aliceFingerprint"].get<std::string>() && fpB == sv["bobFingerprint"].get<std::string>(), fpA);
    std::string code = securityCode(fpA, fpB);
    check("security code matches", code == sv["code"].get<std::string>() && securityCode(fpB, fpA) == code, code);
    auto extra = acct("alice"); extra.push_back({ "evil", "X", "", "" });
    check("an extra device changes the fingerprint",
          accountFingerprint("Alice", extra) == sv["aliceWithExtraDevice"].get<std::string>());
    check("QR payload matches", securityQr("Alice", "bob", code) == sv["qr"].get<std::string>());
  }

  // ── length padding ──
  {
    bool sizes = true;
    for (const auto& row : v["padding"]["sizes"])
      sizes = sizes && paddedSize(row[0].get<size_t>()) == row[1].get<size_t>();
    check("padding sizes match the reference table", sizes);
    check("pad -> unpad round-trips", unpadBody(padBody("round trip")) == "round trip");
    Bytes dirty = padBody("x"); dirty[200] = 1;
    check("non-zero filler refused", throws([&] { unpadBody(dirty); }));
    Bytes lying = padBody("x"); lying[2] = 1;
    check("lying length refused", throws([&] { unpadBody(lying); }));
  }

  // ── Windows → web ──
  try {
    Identity carol{ signGenerate(), dhGenerate() };
    Bundle bu{ b(bob, "identitySignPub"), b(bob, "identityDhPub"), b(bob, "signedPreKeyPub"), b(bob, "signedPreKeySig"),
               b(bob, "oneTimePreKeyPub"), bob["oneTimePreKeyId"].get<std::string>() };
    Initiated in = initiateSession(carol, bu);
    std::vector<Recipient> rs(1);
    rs[0].deviceId = "bob-device-1"; rs[0].session = in.session; rs[0].hasHandshake = true; rs[0].handshake = in.handshake;
    ojson out; out["from"] = "carol-win-1"; out["to"] = "bob-device-1";
    out["carolIdentityDhPub"] = crypto::b64encode(carol.dh.pub);
    out["messages"] = ojson::array();
    std::string longText;
    for (int i = 0; i < 1100; ++i) longText += "long ";
    for (std::string t : { std::string("from windows, 1"), std::string("from windows — ünïcödé ✓ 2"),
                           std::string("3/3 + slashes/and=pad"), longText }) {
      std::string wire = sealEnvelope("carol-win-1", rs, t, {});
      out["messages"].push_back(ojson{ { "wire", wire }, { "plaintext", t } });
    }
    std::filesystem::create_directories(root + "/windows/build");
    std::ofstream(root + "/windows/build/e2e3-win-out.json", std::ios::binary) << out.dump();
    check("wrote windows/build/e2e3-win-out.json for the web check", true);
  } catch (const std::exception& e) { check("Windows → web envelopes", false, e.what()); }

  // ── Windows ↔ Windows ──
  try {
    MemStore a, bb;
    // What the key log states for each device — what a receiver must be given.
    PeerIdentity ikA{ crypto::b64encode(a.id.dh.pub), crypto::b64encode(a.id.sign.pub) };
    PeerIdentity ikB{ crypto::b64encode(bb.id.dh.pub), crypto::b64encode(bb.id.sign.pub) };
    std::string m1 = encryptMessage(a, "A", { to("bob", "B", bb) }, "hello");
    check("bob reads it", decryptMessage(bb, "B", "alice", m1, &ikA) == "hello");
    check("sender reads own message via self-copy", decryptMessage(a, "A", "alice", m1, nullptr) == "hello");
    check("one-time prekey consumed", bb.opks.size() == 4);
    bool pp = true;
    for (int i = 0; i < 4; ++i) {
      std::string r = encryptMessage(bb, "B", { to("alice", "A", a) }, "b" + std::to_string(i));
      pp = pp && decryptMessage(a, "A", "bob", r, &ikB) == "b" + std::to_string(i);
      std::string q = encryptMessage(a, "A", { to("bob", "B", bb) }, "a" + std::to_string(i));
      pp = pp && decryptMessage(bb, "B", "alice", q, &ikA) == "a" + std::to_string(i);
    }
    check("ping-pong turns the DH ratchet", pp);
    std::vector<std::string> burst;
    for (int i = 0; i < 4; ++i) burst.push_back(encryptMessage(a, "A", { to("bob", "B", bb) }, "x" + std::to_string(i)));
    std::string got;
    for (int i : { 2, 0, 3, 1 }) got += decryptMessage(bb, "B", "alice", burst[i], &ikA) + ",";
    check("out-of-order burst", got == "x2,x0,x3,x1,", got);
    check("replay refused", throws([&] { decryptMessage(bb, "B", "alice", burst[0], &ikA); }));
    std::string after = encryptMessage(a, "A", { to("bob", "B", bb) }, "still fine");
    check("session intact after a refused replay", decryptMessage(bb, "B", "alice", after, &ikA) == "still fine");
    MemStore thief;
    thief.sessions["alice/A"] = bb.sessions["alice/A"];
    check("forward secrecy: stolen current state can't open an old message",
          throws([&] { decryptMessage(thief, "B", "alice", m1, &ikA); }));

    // Sender authentication. Mallory runs a genuine handshake under HER
    // identity against Bob's public bundle, then labels the envelope as coming
    // from Alice's device. Every byte is valid; only the name is a lie.
    {
      MemStore mallory;
      Initiated init = initiateSession(mallory.id, bb.bundle());
      std::vector<Recipient> rs{ { "B", init.session, true, init.handshake } };
      std::string forged = sealEnvelope("A", rs, "I am Alice", Bytes{});
      size_t opksBefore = bb.opks.size();
      bool mismatch = false;
      try { decryptMessage(bb, "B", "alice", forged, &ikA); }
      catch (const IdentityMismatch&) { mismatch = true; }
      catch (...) { /* wrong type */ }
      check("a forged handshake claiming another device is rejected", mismatch);
      check("...no one-time prekey is consumed", bb.opks.size() == opksBefore);
      bool unknown = false;
      try { decryptMessage(bb, "B", "alice", forged, nullptr); }
      catch (const IdentityUnknown&) { unknown = true; }
      catch (...) { /* wrong type */ }
      check("...an unknown device is reported as UNKNOWN, not as a mismatch", unknown);
      std::string real = encryptMessage(a, "A", { to("bob", "B", bb) }, "the real Alice");
      check("...and the genuine sender still gets through",
            decryptMessage(bb, "B", "alice", real, &ikA) == "the real Alice");
    }

    // Tampered header.
    std::string m = encryptMessage(a, "A", { to("bob", "B", bb) }, "secret");
    size_t bar = m.find('|');
    ojson meta = ojson::parse(crypto::b64decode(m.substr(6, bar - 6)));
    meta["to"]["B"]["h"]["n"] = 50;
    std::string forged = "[E2E3]" + crypto::b64encode(meta.dump()) + m.substr(bar);
    check("tampered header refused", throws([&] { decryptMessage(bb, "B", "alice", forged, &ikA); }));
    check("original still opens", decryptMessage(bb, "B", "alice", m, &ikA) == "secret");

    // Padding: "yes" is the same size as 200 characters, and the flag
    // saying "padded" can't be stripped without the body failing.
    std::string y0 = encryptMessage(a, "A", { to("bob", "B", bb) }, "default");
    check("padding waits for the rollout switch", ojson::parse(crypto::b64decode(y0.substr(6, y0.find('|') - 6))).value("p", 0) == 0 &&
                                                  decryptMessage(bb, "B", "alice", y0, &ikA) == "default");
    setPadOutgoing(true);
    std::string y1 = encryptMessage(a, "A", { to("bob", "B", bb) }, "yes");
    std::string y2 = encryptMessage(a, "A", { to("bob", "B", bb) }, std::string(200, 'z'));
    auto bodyLen = [](const std::string& w) { size_t b1 = w.find('|'), b2 = w.find('|', b1 + 1); return crypto::b64decode(w.substr(b1 + 1, b2 - b1 - 1)).size(); };
    check("\"yes\" and 200 characters are the same size", bodyLen(y1) == bodyLen(y2) && bodyLen(y1) == 256 + 16);
    size_t yb = y1.find('|');
    ojson ym = ojson::parse(crypto::b64decode(y1.substr(6, yb - 6)));
    check("messages are flagged padded", ym.value("p", 0) == 1);
    ym.erase("p");
    std::string stripped = "[E2E3]" + crypto::b64encode(ym.dump()) + y1.substr(yb);
    check("stripping the padding flag is refused", throws([&] { decryptMessage(bb, "B", "alice", stripped, &ikA); }));
    check("both still open", decryptMessage(bb, "B", "alice", y1, &ikA) == "yes" &&
                             decryptMessage(bb, "B", "alice", y2, &ikA) == std::string(200, 'z'));
    setPadOutgoing(false);
  } catch (const std::exception& e) { check("conversation", false, e.what()); }

  // ── post-quantum (ML-KEM-768 via CNG) ──
  check("CNG ML-KEM is available on this Windows", pqAvailable());
  if (pqAvailable()) {
    try {
      const ojson& pq = v["pq"];
      Bytes seed = b(pq, "bobPqPreKeySeed");
      check("ML-KEM seed reproduces the published prekey", pqPublicFromSeed(seed) == b(pq, "bobPqPreKeyPub"));
      check("ML-KEM prekey signature verifies",
            verifyPqPreKey(b(bob, "identitySignPub"), pq["bobPqPreKeyId"].get<std::string>(), b(pq, "bobPqPreKeyPub"), b(pq, "bobPqPreKeySig")));
      std::vector<ojson> pm(pq["messages"].begin(), pq["messages"].end());
      Session ps = receiveSession(bobId, spk, nullptr, pm[0]["header"].dump(), seed);
      bool all = true;
      for (auto& m : pm) all = all && ratchetDecrypt(ps, m["header"].dump(), b(m, "ciphertext"), b(m, "iv")) == m["plaintext"].get<std::string>();
      check("hybrid vector messages decrypt", all);

      // Windows -> web, hybrid.
      Identity carol{ signGenerate(), dhGenerate() };
      Bundle hb{ b(bob, "identitySignPub"), b(bob, "identityDhPub"), b(bob, "signedPreKeyPub"), b(bob, "signedPreKeySig"),
                 {}, {}, b(pq, "bobPqPreKeyPub"), b(pq, "bobPqPreKeySig"), pq["bobPqPreKeyId"].get<std::string>() };
      Initiated in = initiateSession(carol, hb);
      check("hybrid handshake carries kid + kc", !in.handshake.kc.empty() && in.handshake.kid == pq["bobPqPreKeyId"].get<std::string>());
      std::vector<Recipient> rs(1);
      rs[0].deviceId = "bob-device-1"; rs[0].session = in.session; rs[0].hasHandshake = true; rs[0].handshake = in.handshake;
      ojson out; out["from"] = "carol-win-1"; out["to"] = "bob-device-1"; out["pq"] = true;
      out["carolIdentityDhPub"] = crypto::b64encode(carol.dh.pub);
      out["messages"] = ojson::array();
      for (const char* t : { "windows, post-quantum 1", "windows, post-quantum 2" })
        out["messages"].push_back(ojson{ { "wire", sealEnvelope("carol-win-1", rs, t, {}) }, { "plaintext", t } });
      std::ofstream(root + "/windows/build/e2e3-win-pq-out.json", std::ios::binary) << out.dump();

      // Through the manager, with a one-time and a last-resort ML-KEM key.
      MemStore a, bb;
      PeerIdentity ikA{ crypto::b64encode(a.id.dh.pub), crypto::b64encode(a.id.sign.pub) };
      PqPreKey one = generatePqPreKey(bb.id, "pq-ot"), last = generatePqPreKey(bb.id, "pq-last");
      bb.pq[one.id] = one.seed; bb.pq[last.id] = last.seed; bb.pqLastId = last.id;
      Target t = to("bob", "B", bb);
      t.bundle.pqPreKeyPub = one.pub; t.bundle.pqPreKeySig = one.sig; t.bundle.pqPreKeyId = one.id;
      std::string env = encryptMessage(a, "A", { t }, "quantum-safe");
      check("manager decrypts a hybrid first message", decryptMessage(bb, "B", "alice", env, &ikA) == "quantum-safe");
      check("one-time ML-KEM key deleted, last-resort kept", !bb.pq.count("pq-ot") && bb.pq.count("pq-last"));
      Bundle forged = hb; forged.pqPreKeySig = Bytes(64, '\0');
      check("a forged ML-KEM prekey signature is refused", throws([&] { initiateSession(carol, forged); }));
    } catch (const std::exception& e) { check("post-quantum", false, e.what()); }
  }

  // ── edges ──
  {
    DhKey k = dhGenerate();
    Bytes bad = k.pub; bad[64] ^= 1;
    check("off-curve point refused", throws([&] { ecdh(k, bad); }));
    check("Max cascade (4 parts) is not a ratchet envelope",
          !isRatchetEnvelope("[E2E3]a|b|c|d") && isRatchetEnvelope("[E2E3]a|b|c"));
    Bytes d, pub;
    check("signature is raw r||s", sign(signGenerate(), "x").size() == 64);
  }

  printf("\n%d passed, %d failed\n", g_pass, g_fail);
  return g_fail ? 1 : 0;
}
