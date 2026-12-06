#include "alline/e2e.h"

#include <nlohmann/json.hpp>
#include <set>

using json = nlohmann::json;

namespace alline::e2e {
namespace {
std::vector<std::string> split(const std::string& s, char sep) {
  std::vector<std::string> out; size_t start = 0;
  for (size_t i = 0; i <= s.size(); ++i) {
    if (i == s.size() || s[i] == sep) { out.push_back(s.substr(start, i - start)); start = i + 1; }
  }
  return out;
}
}  // namespace

bool isEncrypted(const std::string& t) {
  return t.rfind("[E2E3]", 0) == 0 || t.rfind("[E2E2]", 0) == 0 || t.rfind("[E2E]", 0) == 0;
}

std::string encryptForDevices(const std::string& plaintext, const std::vector<Device>& devices) {
  if (devices.empty()) return {};
  std::string aesKey = crypto::randomBytes(32);
  std::string iv = crypto::randomBytes(12);
  std::string ct = crypto::aesGcmEncrypt(aesKey, iv, plaintext);   // ciphertext || tag
  if (ct.empty() || aesKey.size() != 32) return {};

  json wrapMap = json::object();
  std::set<std::string> seen;
  for (const auto& d : devices) {
    if (d.deviceId.empty() || seen.count(d.deviceId)) continue;
    seen.insert(d.deviceId);
    crypto::RsaKey pub;
    if (!crypto::rsaImportSpkiB64(d.publicKey, pub)) continue;      // skip unparseable peer key
    std::string wrapped = crypto::rsaOaepWrapSha256Mgf1Sha1(pub, aesKey);
    if (wrapped.empty()) continue;
    wrapMap[d.deviceId] = crypto::b64encode(wrapped);
  }
  if (wrapMap.empty()) return {};   // nobody we could wrap for → refuse (never plaintext)

  std::string wrapMapB64 = crypto::b64encode(wrapMap.dump());       // JSON is UTF-8
  return "[E2E2]" + crypto::b64encode(ct) + "|" + crypto::b64encode(iv) + "|" + wrapMapB64;
}

Decrypted decryptE2E2(const std::string& envelope, const std::string& myDeviceId, const crypto::RsaKey& priv) {
  Decrypted r;
  if (envelope.rfind("[E2E2]", 0) != 0 || !priv) return r;
  auto parts = split(envelope.substr(6), '|');
  if (parts.size() < 3) return r;
  std::string ct = crypto::b64decode(parts[0]);
  std::string iv = crypto::b64decode(parts[1]);
  std::string wrapMapJson = crypto::b64decode(parts[2]);
  json wm = json::parse(wrapMapJson, nullptr, false);
  if (!wm.is_object() || !wm.contains(myDeviceId) || !wm[myDeviceId].is_string()) return r;
  std::string wrapped = crypto::b64decode(wm[myDeviceId].get<std::string>());
  std::string aesKey = crypto::rsaOaepUnwrapSha256Mgf1Sha1(priv, wrapped);
  if (aesKey.size() != 32) return r;
  bool ok = false;
  std::string pt = crypto::aesGcmDecrypt(aesKey, iv, ct, ok);
  r.ok = ok; r.text = pt;
  return r;
}

}  // namespace alline::e2e
