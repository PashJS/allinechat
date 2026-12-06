// Alline Chat — Windows native core: E2E envelope (wire-compatible with the
// apps/web). Scheme: AES-256-GCM body + RSA-OAEP key-wrap per device, format
// "[E2E2]<ctB64>|<ivB64>|<wrapMapB64>". See server/public/web/e2e.js.
#pragma once

#include <string>
#include <vector>
#include "alline/crypto.h"

namespace alline::e2e {

struct Device {
  std::string deviceId;
  std::string publicKey;   // SPKI DER b64 (E2E2)
  // E2E3: 3 once the device has published keys. Chats use E2E3 only when
  // EVERY device on both sides is at 3.
  int e2e = 2;
  std::string ikDh, ikSign;
  bool pq = false;   // publishes ML-KEM prekeys (and the key log says so)
};

bool isEncrypted(const std::string& t);

// Encrypt to the given devices → "[E2E2]..." envelope, or "" if it can't
// (no devices, or no key it could wrap to). NEVER the plaintext: a send that
// fails loudly is recoverable, one that goes out readable is not.
std::string encryptForDevices(const std::string& plaintext, const std::vector<Device>& devices);

struct Decrypted { bool ok = false; std::string text; };
// Decrypt a "[E2E2]..." envelope addressed to our deviceId with our private key.
Decrypted decryptE2E2(const std::string& envelope, const std::string& myDeviceId, const crypto::RsaKey& priv);

}  // namespace alline::e2e
