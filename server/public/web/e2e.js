// Web E2EE — wire-compatible with the Alline apps (E2EEncrypt.kt).
//
// Scheme: AES-256-GCM body + RSA-2048 key-wrap per device.
//   Envelope: [E2E2]<ciphertextB64>|<ivB64>|<wrapMapB64>
//   wrapMap  = base64(JSON({ deviceId: rsaWrappedAesKeyB64 }))
//   RSA wrap = OAEP, SHA-256 content hash, MGF1-SHA1 mask  ← WebCrypto can't do
//              this combo, so RSA goes through node-forge; AES-GCM uses WebCrypto.
//
// Device trust: generate an RSA-2048 keypair (stored in localStorage), register
// it via /devices/challenge + /devices/register (signed challenge). The first
// device on an account is TOFU-trusted; a later one is `pending` until approved
// from an already-trusted device (the phone's Settings → Devices).

(function () {
  // Kill switch: localStorage "alline_e2e3" = "off" keeps this browser on E2E2.
  function e2e3Disabled() {
    try { return localStorage.getItem("alline_e2e3") === "off"; } catch (_) { return false; }
  }
  const devCache = new Map();

  // ── byte / base64 helpers (forge uses latin1 binary strings) ──
  function bytesToBin(arr) {
    let s = "";
    const CH = 0x8000;
    for (let i = 0; i < arr.length; i += CH) {
      s += String.fromCharCode.apply(null, arr.subarray(i, i + CH));
    }
    return s;
  }
  function binToBytes(bin) {
    const a = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) a[i] = bin.charCodeAt(i) & 0xff;
    return a;
  }
  const OAEP = function () {
    return { md: forge.md.sha256.create(), mgf1: { md: forge.md.sha1.create() } };
  };

  function genKeypair() {
    return new Promise((resolve, reject) => {
      forge.pki.rsa.generateKeyPair({ bits: 2048, e: 0x10001 }, (err, kp) =>
        err ? reject(err) : resolve(kp)
      );
    });
  }
  function spkiB64(pub) {
    return forge.util.encode64(forge.asn1.toDer(forge.pki.publicKeyToAsn1(pub)).getBytes());
  }
  function importSpki(b64) {
    return forge.pki.publicKeyFromAsn1(forge.asn1.fromDer(forge.util.decode64(b64)));
  }
  function signChallenge(priv, nonceB64) {
    const md = forge.md.sha256.create();
    md.update(forge.util.decode64(nonceB64), "raw"); // sign the raw nonce bytes
    return forge.util.encode64(priv.sign(md)); // PKCS#1 v1.5 (SHA256withRSA)
  }
  function wrapKey(pub, keyBytes) {
    return forge.util.encode64(pub.encrypt(bytesToBin(keyBytes), "RSA-OAEP", OAEP()));
  }
  function unwrapKey(priv, wrappedB64) {
    return binToBytes(priv.decrypt(forge.util.decode64(wrappedB64), "RSA-OAEP", OAEP()));
  }

  /**
   * 6-digit safety number for a device key.
   *
   * SHA-256 the raw SPKI bytes, take the first 4 as a big-endian unsigned
   * 32-bit integer, mod 10^6, zero-pad. Deliberately identical to
   * E2EEncrypt.fingerprintSAS on Android and fingerprintSAS() on the server —
   * two people comparing numbers across platforms must see the same digits or
   * the check is worse than useless.
   *
   * This is a comparison aid, not an identifier: truncation gives a
   * 1-in-a-million collision per attacker-chosen pair, which is the right
   * ballpark for reading six digits aloud. The full key is what protects the
   * data once trust is established.
   */
  async function fingerprintSAS(spkiB64) {
    const raw = binToBytes(forge.util.decode64(spkiB64));
    const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", raw));
    const n = ((digest[0] << 24) >>> 0) + (digest[1] << 16) + (digest[2] << 8) + digest[3];
    return String(n % 1000000).padStart(6, "0");
  }
  const grouped = (s) => s.slice(0, 3) + " " + s.slice(3);

  async function aesEnc(keyBytes, plaintext) {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const k = await crypto.subtle.importKey("raw", keyBytes, { name: "AES-GCM" }, false, ["encrypt"]);
    const ct = new Uint8Array(
      await crypto.subtle.encrypt({ name: "AES-GCM", iv, tagLength: 128 }, k, new TextEncoder().encode(plaintext))
    );
    return { ct, iv };
  }
  async function aesDec(keyBytes, ct, iv) {
    const k = await crypto.subtle.importKey("raw", keyBytes, { name: "AES-GCM" }, false, ["decrypt"]);
    const pt = await crypto.subtle.decrypt({ name: "AES-GCM", iv, tagLength: 128 }, k, ct);
    return new TextDecoder().decode(pt);
  }

  async function encryptForDevices(plaintext, devices) {
    const aesKey = crypto.getRandomValues(new Uint8Array(32)); // AES-256
    const { ct, iv } = await aesEnc(aesKey, plaintext);
    const wrapMap = {};
    const seen = new Set();
    for (const d of devices) {
      if (!d.deviceId || seen.has(d.deviceId)) continue;
      seen.add(d.deviceId);
      try {
        wrapMap[d.deviceId] = wrapKey(importSpki(d.publicKey), aesKey);
      } catch (_) {
        /* skip an unparseable peer key rather than fail the whole send */
      }
    }
    const wrapMapB64 = forge.util.encode64(forge.util.encodeUtf8(JSON.stringify(wrapMap)));
    return (
      "[E2E2]" +
      forge.util.encode64(bytesToBin(ct)) +
      "|" +
      forge.util.encode64(bytesToBin(iv)) +
      "|" +
      wrapMapB64
    );
  }
  async function decryptE2E2(text, ownDeviceId, priv) {
    const parts = text.slice(6).split("|");
    if (parts.length < 3) {
      console.warn("[E2E] envelope has", parts.length, "parts (expected 3)");
      return null;
    }
    let wrapMap;
    try {
      wrapMap = JSON.parse(forge.util.decodeUtf8(forge.util.decode64(parts[2])));
    } catch (e) {
      console.warn("[E2E] wrap-map parse failed", e);
      return null;
    }
    const wb = wrapMap[ownDeviceId];
    if (!wb) {
      // This device wasn't a wrap target — the sender didn't (or couldn't)
      // wrap the AES key to our deviceId. Almost always a device-trust /
      // stale-device-list problem, NOT a crypto problem.
      console.warn(
        "[E2E] this device is NOT in the wrap map — sender didn't wrap for us.",
        "\n  ourDeviceId:", ownDeviceId,
        "\n  wrappedFor :", Object.keys(wrapMap)
      );
      return null;
    }
    try {
      const ct = binToBytes(forge.util.decode64(parts[0]));
      const iv = binToBytes(forge.util.decode64(parts[1]));
      const aesKey = unwrapKey(priv, wb);
      return await aesDec(aesKey, ct, iv);
    } catch (e) {
      // We WERE a wrap target but the unwrap/decrypt failed → a real crypto
      // interop problem (RSA-OAEP params or AES-GCM format mismatch).
      console.warn("[E2E] in wrap map but decrypt FAILED (crypto interop):", e);
      return null;
    }
  }
  async function decryptLegacy(text, priv, isMine) {
    const parts = text.slice(5).split("|");
    if (parts.length < 4) return null;
    try {
      const ct = binToBytes(forge.util.decode64(parts[0]));
      const iv = binToBytes(forge.util.decode64(parts[3]));
      const aesKey = unwrapKey(priv, parts[isMine ? 2 : 1]);
      return await aesDec(aesKey, ct, iv);
    } catch (_) {
      return null;
    }
  }

  // ── public object ──
  const E2E = {
    ready: false,
    status: "init", // init | generating | pending | trusted | error | revoked
    deviceId: null,
    username: null,
    revokeInfo: null, // { revokedBy, revokedAt, revokedLocation } when revoked
    _priv: null,
    _pubB64: null,
    _onChange: null,

    onChange(cb) {
      this._onChange = cb;
    },
    // A trusted device removed this browser. Terminal state — gate the UI.
    markRevoked(info) {
      this.revokeInfo = info || null;
      this._set("revoked", false);
    },
    _set(status, ready) {
      this.status = status;
      this.ready = ready;
      if (status === "trusted") { this._startE2E3(); this._startKT(); }
      if (this._onChange) this._onChange(status);
    },

    isEncrypted(t) {
      return !!t && (t.startsWith("[E2E3]") || t.startsWith("[E2E2]") || t.startsWith("[E2E]"));
    },

    // ── E2E3 (forward-secret ratchet; see e2e3-client.js) ──
    // Brought up once this device is trusted, because publishing its keys needs
    // the device proof. Until it is up — or if it fails — sending stays on E2E2,
    // so nothing ever stops working because of it.
    _e3start: null,
    _startE2E3() {
      const C = window.E2E3Client;
      if (!C || this._e3start || !this._priv || !this.deviceId) return;
      if (e2e3Disabled()) return;
      this._e3start = C.init(this.username, this.deviceId, (n) => signChallenge(this._priv, n), this._pubB64)
        .catch((e) => {
          console.warn("E2E3 unavailable, staying on E2E2:", e && e.message);
          this._e3start = null;
        });
    },
    // Key transparency: keep a verified copy of the public device log.
    _ktStarted: false,
    _startKT() {
      if (this._ktStarted || !window.KT) return;
      this._ktStarted = true;
      window.KT.start().catch((e) => console.warn("KT sync failed:", e && e.message));
      setInterval(() => { window.KT.sync().catch(() => {}); }, 10 * 60 * 1000);
    },
    _e3usable() {
      return !!(window.E2E3Client && window.E2E3Client.ready) && !e2e3Disabled();
    },

    async init(username) {
      this.username = (username || "").toLowerCase();
      const sk = "alline_e2e_" + this.username;
      let saved = null;
      try {
        saved = JSON.parse(localStorage.getItem(sk) || "null");
      } catch (_) {}
      try {
        if (saved && saved.priv && saved.pub && saved.deviceId) {
          this._priv = forge.pki.privateKeyFromPem(saved.priv);
          this._pubB64 = saved.pub;
          this.deviceId = saved.deviceId;
        } else {
          this._set("generating", false);
          const kp = await genKeypair();
          this._priv = kp.privateKey;
          this._pubB64 = spkiB64(kp.publicKey);
          this.deviceId = crypto.randomUUID();
          localStorage.setItem(
            sk,
            JSON.stringify({
              deviceId: this.deviceId,
              priv: forge.pki.privateKeyToPem(kp.privateKey),
              pub: this._pubB64,
            })
          );
        }
        await this._register();
      } catch (e) {
        console.error("E2E init failed", e);
        this._set("error", false);
      }
      return this.status;
    },

    async _register() {
      const ch = await API.postAuth("/devices/challenge", {});
      const sig = signChallenge(this._priv, ch.nonce);
      const label =
        "Web · " + ((navigator.userAgentData && navigator.userAgentData.platform) || navigator.platform || "Browser");
      const reg = await API.postAuth("/devices/register", {
        deviceId: this.deviceId,
        publicKey: this._pubB64,
        label,
        nonce: ch.nonce,
        signature: sig,
      });
      // A revoked device that reconnects re-registers and gets `revoked` back —
      // land straight on the removed-device screen (survives a reload too).
      if (reg.status === "revoked") {
        this.markRevoked({
          revokedBy: reg.revokedBy || "",
          revokedAt: reg.revokedAt || 0,
          revokedLocation: reg.revokedLocation || "",
        });
        return;
      }
      this._set(reg.status === "trusted" ? "trusted" : "pending", reg.status === "trusted");
    },

    // After a device:list-updated/approved event, see if we just got approved.
    async recheck() {
      if (this.ready) return;
      try {
        const r = await API.get("/devices/me");
        const mine = (r.devices || []).find((d) => d.deviceId === this.deviceId);
        if (mine && mine.status === "trusted") this._set("trusted", true);
      } catch (_) {}
    },

    async _devices(username) {
      const r = await API.get("/devices/" + encodeURIComponent(username));
      const u = (username || "").toLowerCase();
      const list = (r.devices || []).map((d) => ({
        username: u,
        deviceId: d.deviceId,
        publicKey: d.publicKey,
        e2e: d.e2e || 2,
        ikDh: d.ikDh,
        ikSign: d.ikSign,
        pq: !!d.pq,
        label: d.label,
      }));
      devCache.set(u, { at: Date.now(), list });
      return list;
    },
    // For DECRYPTING history only: rendering a chat would otherwise fetch the
    // device list once per message. Sending always fetches fresh.
    async _devicesCached(username) {
      const u = (username || "").toLowerCase();
      const hit = devCache.get(u);
      if (hit && Date.now() - hit.at < 60000) return hit.list;
      return this._devices(u);
    },

    /**
     * Safety numbers for every device on an account.
     *
     * This is the check the whole scheme rests on. The sender asks the server
     * which devices a person has and encrypts to whatever comes back, so a
     * server that appends a device of its own reads every later message and
     * nothing in the ciphertext looks wrong. Comparing these digits over a
     * channel the server does not control is what catches that — and it is
     * why the list must be fetched fresh rather than read from any cache the
     * same server populated.
     */
    async fingerprints(username) {
      const devs = await this._devices(username || this.username);
      const out = [];
      for (const d of devs) {
        try {
          const sas = await fingerprintSAS(d.publicKey);
          out.push({ deviceId: d.deviceId, sas, display: grouped(sas) });
        } catch (_) {
          // An unparseable key gets reported, not hidden — a device whose
          // fingerprint cannot be computed is exactly the one to look at.
          out.push({ deviceId: d.deviceId, sas: null, display: "unreadable" });
        }
      }
      return out;
    },

    /**
     * The 30-digit security code with `peer`, covering every trusted device on
     * both accounts (accountFingerprint in e2e3.ts — the same code Android
     * shows). Fetched fresh: a code computed from a cached list would verify
     * whatever the cache happened to hold. Null if either list is unavailable.
     */
    async securityInfo(peer) {
      const P = window.E2E3;
      if (!P || !P.accountFingerprint) return null;
      let [mine, theirs] = await Promise.all([this._devices(this.username), this._devices(peer)]);
      if (!mine.length || !theirs.length) return null;
      // Key transparency: both lists must be exactly what the public log says.
      // A mismatch may just be a change that landed between the two fetches, so
      // re-sync and re-fetch once before calling it.
      let logOk = window.KT ? window.KT.matches(peer, theirs) && window.KT.matches(this.username, mine) : null;
      if (logOk === false) {
        await window.KT.sync().catch(() => {});
        [mine, theirs] = await Promise.all([this._devices(this.username), this._devices(peer)]);
        logOk = window.KT.matches(peer, theirs) && window.KT.matches(this.username, mine);
      }
      const myFp = await P.accountFingerprint(this.username, mine);
      const peerFp = await P.accountFingerprint(peer, theirs);
      // Through the display switch (e2e3.ts): v1 until every client can compare
      // the 60-digit v2, so two people on different versions see the same code.
      const code = P.displaySecurityCode
        ? await P.displaySecurityCode(this.username, myFp, peer, peerFp)
        : await P.securityCode(myFp, peerFp);
      return {
        code, myFp, peerFp,
        myDevices: mine.length,
        peerDevices: theirs.length,
        qr: P.securityQr(this.username, peer, code),
        logOk,
      };
    },

    /**
     * Key transparency: sign "this device, with these keys, may join my
     * account". Goes into the public log; the owner's other devices check it.
     */
    async approvalSignature(d) {
      const P = window.E2E3;
      if (!P || !P.ktKeyHash || !this._priv || !d.publicKey) return undefined;
      const hash = await P.ktKeyHash({ pk: d.publicKey, iks: d.ikSign, ikd: d.ikDh });
      const msg = "AllineKT v1 add|" + this.username + "|" + d.deviceId + "|" + hash;
      return signChallenge(this._priv, P.b64(new TextEncoder().encode(msg)));
    },

    /** This browser's own safety number, to read out to the other person. */
    async myFingerprint() {
      if (!this._pubB64) return null;
      const sas = await fingerprintSAS(this._pubB64);
      return { deviceId: this.deviceId, sas, display: grouped(sas) };
    },

    // Encrypt a 1:1 message: wrap to the peer's + our own trusted devices.
    //
    // If there are no device keys at all this REFUSES rather than sending in
    // the clear. The old behaviour silently fell back to plaintext, which is
    // the worst possible failure mode for a messenger: the user is told the
    // conversation is encrypted, the UI looks identical, and the message lands
    // on the server readable. A send that fails loudly is recoverable; one that
    // succeeds insecurely is not.
    async encryptFor(peer, text) {
      let [recip, own] = await Promise.all([this._devices(peer), this._devices(this.username)]);
      // Key transparency: never encrypt to a device list the public log doesn't
      // state. One re-sync + re-fetch covers a change landing mid-send; after
      // that, a mismatch is the server serving devices it hasn't published.
      if (window.KT && (window.KT.matches(peer, recip) === false || window.KT.matches(this.username, own) === false)) {
        await window.KT.sync().catch(() => {});
        [recip, own] = await Promise.all([this._devices(peer), this._devices(this.username)]);
        if (window.KT.matches(peer, recip) === false || window.KT.matches(this.username, own) === false) {
          throw new Error("KT_MISMATCH");
        }
      }
      const all = recip.concat(own);
      if (all.length === 0) throw new Error("NO_DEVICE_KEYS");
      // E2E3 only when EVERY device on both sides can receive it. One E2E2-only
      // device (an app that hasn't updated yet) and the whole message goes E2E2
      // — mixing them is how a message goes missing on one of your devices.
      //
      // And when every device CAN take E2E3, it is E2E3 or nothing. E2E2 is
      // only for reaching a device that genuinely can't (per the key log) — never
      // a fallback because our own E2E3 is still starting, or a session failed.
      // (The per-browser kill switch is the one deliberate exception.)
      if (recip.length > 0 && window.E2E3Client && window.E2E3Client.allCapable(all) && !e2e3Disabled()) {
        if (this._e3start) await this._e3start;
        if (!this._e3usable()) throw new Error("E2E3_UNAVAILABLE");
        return await window.E2E3Client.encrypt(all, text);
      }
      return await encryptForDevices(text, all);
    },

    /**
     * Which protocol a 1:1 chat with `peer` uses right now, and why — for the
     * security sheet. { protocol: "E2E3"|"E2E2", pq, blockers: [labels] }.
     */
    async chatProtocol(peer) {
      const [recip, own] = await Promise.all([this._devices(peer), this._devices(this.username)]);
      const all = recip.concat(own);
      const blockers = all.filter((d) => !d.ikDh || !d.ikSign)
        .map((d) => (d.username === this.username ? "your " : peer + "'s ") + (d.label || "device"));
      const e3 = blockers.length === 0 && all.length > 0;
      return { protocol: e3 ? "E2E3" : "E2E2", pq: e3 && all.every((d) => d.pq || d.deviceId === this.deviceId), blockers };
    },

    // Group message: wrap to the union of EVERY member's trusted devices (plus
    // our own). Same envelope as 1:1 — recipients find their deviceId in the
    // wrap map. Mirrors the apps' group encryptForSend.
    async encryptForGroup(usernames, text) {
      const names = Array.isArray(usernames) ? usernames.slice() : [];
      if (!names.some((u) => (u || "").toLowerCase() === this.username)) names.push(this.username);
      const lists = await Promise.all(names.map((u) => this._devices(u).catch(() => [])));
      const all = [].concat.apply([], lists);
      // Same rule as 1:1 — never downgrade to plaintext silently.
      if (all.length === 0) throw new Error("NO_DEVICE_KEYS");
      return await encryptForDevices(text, all); // encryptForDevices dedupes by deviceId
    },

    // Returns plaintext, or null if it can't be decrypted by this device.
    //
    // `senders` — who could have sent it: the message's sender, or for a chat
    // preview where that isn't known, the peer. Only E2E3 needs it (sessions are
    // per sender device); we are always added as a candidate.
    /**
     * Sentinel meaning "the key log doesn't know the sending device yet".
     * Compare by identity: `d === E2E.PENDING`. Null when E2E3 isn't loaded,
     * which never matches a decrypt result, so the comparison stays safe.
     */
    get PENDING() {
      return window.E2E3Client ? window.E2E3Client.PENDING : null;
    },

    async decrypt(text, isMine, senders) {
      if (!this.isEncrypted(text)) return text;
      if (!this._priv || !this.deviceId) return null;
      if (text.startsWith("[E2E3]")) {
        if (this._e3start) await this._e3start;
        const C = window.E2E3Client;
        if (!C || !C.ready) return null;
        const list = [].concat(senders || []).map((x) => (x || "").toLowerCase());
        if (!list.includes(this.username)) list.push(this.username);
        // May be C.PENDING — passed through so the UI can show "waiting for the
        // key log" instead of "unavailable". See E2E.PENDING below.
        return await C.decrypt(text, list, (u) => this._devicesCached(u));
      }
      if (text.startsWith("[E2E2]")) return await decryptE2E2(text, this.deviceId, this._priv);
      return await decryptLegacy(text, this._priv, isMine);
    },

    // ── Session-hardening proofs (reuse the device key) ──
    // Sign an arbitrary server nonce (base64) with this device's private key.
    signNonce(nonceB64) {
      if (!this._priv) return null;
      return signChallenge(this._priv, nonceB64);
    },
    // Proof for the socket handshake / device_proof event: fetch a fresh nonce
    // from /socket/challenge, sign it, return { deviceId, nonce, signature }.
    async socketProof() {
      if (!this._priv || !this.deviceId) return null;
      const ch = await API.postAuth("/socket/challenge", {});
      const sig = signChallenge(this._priv, ch.nonce);
      return { deviceId: this.deviceId, nonce: ch.nonce, signature: sig };
    },
    // Proof for sensitive REST mutations (X-Device-Proof header): fetch a nonce
    // from /devices/challenge, sign it, return "nonce.signature".
    async mutationProof() {
      if (!this._priv || !this.deviceId) return null;
      const ch = await API.postAuth("/devices/challenge", {});
      const sig = signChallenge(this._priv, ch.nonce);
      return ch.nonce + "." + sig;
    },
  };

  window.E2E = E2E;
})();
