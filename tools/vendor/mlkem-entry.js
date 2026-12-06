// Entry point for the vendored ML-KEM bundle. See tools/vendor/build-mlkem.js.
import { ml_kem768 } from '@noble/post-quantum/ml-kem.js';

// One global, frozen, three functions — the whole surface E2E3 uses.
//   keygen(seed64)            → { publicKey (1184 B), secretKey (2400 B) }
//   encapsulate(pub, msg32?)  → { cipherText (1088 B), sharedSecret (32 B) }
//   decapsulate(ct, secret)   → sharedSecret (32 B)
globalThis.AllineMLKEM = Object.freeze({
  name: 'ML-KEM-768 (FIPS 203) via @noble/post-quantum 0.7.1',
  keygen: (seed) => ml_kem768.keygen(seed),
  encapsulate: (pub, msg) => ml_kem768.encapsulate(pub, msg),
  decapsulate: (ct, secretKey) => ml_kem768.decapsulate(ct, secretKey),
});
