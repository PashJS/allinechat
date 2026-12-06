// Web E2E3 — the browser's key store and the glue between window.E2E3 (the
// protocol core, compiled from server/src/e2e3.ts and conformance-tested) and
// the E2E object in e2e.js.
//
// What lives where:
//   IndexedDB "alline-e2e3/<user>/<deviceId>", one object store "kv":
//     id        identity { sign, dh }                 non-extractable CryptoKeys
//     spks      [{ kp, pub, sig, at }] current first  non-extractable
//     opk:<id>  one-time prekey pair                  non-extractable
//     self      AES-GCM self-copy / cache key         non-extractable
//     s:<peer>  ratchet states for one peer device
//     pin:<peer> the identity key first seen for a peer device
//     pt:<hash> decrypted text, sealed under `self`
//
// Every private key here is a non-extractable CryptoKey: script on this page —
// including injected script — can USE it while the tab is open, but can never
// read the key bytes out and walk away with them. That is the thing the old
// localStorage PEM could not offer.
//
// The plaintext cache is not an optimisation. A ratchet message key is deleted
// the moment it is used (that is forward secrecy), so the same ciphertext can
// never be decrypted twice. Every reload re-renders history, so without the
// cache every message would read as unavailable after the first view. It is
// sealed under the same non-extractable key as the self-copy.

(function () {
  const P = window.E2E3;
  if (!P || !window.indexedDB || !window.crypto || !crypto.subtle) return;

  const OPK_BATCH = 100;
  // Post-quantum (ML-KEM-768) prekeys: 1.2 KB each, so fewer of them.
  const PQ_BATCH = 50;
  const PQ_LOW = 10;
  const OPK_LOW = 20;
  const SPK_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;
  const subtle = crypto.subtle;
  const enc = new TextEncoder();
  const dec = new TextDecoder();

  // ── IndexedDB, one tiny kv store ──
  function openDb(name) {
    return new Promise((resolve, reject) => {
      const r = indexedDB.open(name, 1);
      r.onupgradeneeded = () => r.result.createObjectStore("kv");
      r.onsuccess = () => resolve(r.result);
      r.onerror = () => reject(r.error);
    });
  }
  function tx(db, mode, fn) {
    return new Promise((resolve, reject) => {
      const t = db.transaction("kv", mode);
      const out = fn(t.objectStore("kv"));
      t.oncomplete = () => resolve(out && "result" in out ? out.result : undefined);
      t.onerror = () => reject(t.error);
      t.onabort = () => reject(t.error);
    });
  }
  const kvGet = (db, k) => tx(db, "readonly", (s) => s.get(k));
  const kvPut = (db, k, v) => tx(db, "readwrite", (s) => s.put(v, k));
  const kvDel = (db, k) => tx(db, "readwrite", (s) => s.delete(k));

  async function rawPub(k) {
    return P.b64(new Uint8Array(await subtle.exportKey("raw", k)));
  }
  function randomId() {
    const b = crypto.getRandomValues(new Uint8Array(12));
    return Array.from(b, (x) => x.toString(16).padStart(2, "0")).join("");
  }
  async function hashHex(text) {
    const d = new Uint8Array(await subtle.digest("SHA-256", enc.encode(text)));
    return Array.from(d, (x) => x.toString(16).padStart(2, "0")).join("");
  }

  // Every session read-modify-write goes through one queue. Two decrypts of
  // the same peer running interleaved would each advance a copy of the ratchet
  // and the second save would throw away the first one's keys.
  //
  // The queue spans every copy of the app on this origin, not just this page:
  // the ratchet lives in shared IndexedDB, so a second tab, or a multitasking
  // pane (an embedded copy of the app), is the same hazard. A Web Lock is held
  // across all of them; each operation re-reads its session from storage inside
  // it, so whoever goes next sees the previous one's save.
  const SESSION_LOCK = "alline-e2e3-sessions";
  let chain = Promise.resolve();
  function serial(fn) {
    const task = () => (navigator.locks && navigator.locks.request)
      ? navigator.locks.request(SESSION_LOCK, () => fn())
      : fn();
    const run = chain.then(task, task);
    chain = run.catch(() => {});
    return run;
  }

  const C = {
    /**
     * Returned by decrypt() when the key log has no record of the sending
     * device yet. The message is PENDING, not failed: showing "unavailable"
     * would be wrong (it may well arrive once the log syncs) and showing the
     * ciphertext would be worse. Callers render a waiting state and retry.
     */
    PENDING: { pending: true },
    ready: false,
    db: null,
    username: null,
    deviceId: null,
    _signNonce: null,
    _identityPub: null, // { ikSign, ikDh } b64

    /** The E2E3 store interface the protocol core expects. */
    store: {
      identity: () => kvGet(C.db, "id"),
      signedPreKeys: async () => ((await kvGet(C.db, "spks")) || []).map((s) => s.kp),
      oneTimePreKey: async (id) => (await kvGet(C.db, "opk:" + id)) || null,
      deleteOneTimePreKey: (id) => kvDel(C.db, "opk:" + id),
      load: async (peer) => (await kvGet(C.db, "s:" + peer)) || [],
      save: (peer, states) => kvPut(C.db, "s:" + peer, states),
      selfKey: async () => (await kvGet(C.db, "self")) || null,
      // ML-KEM prekeys are kept as their 64-byte seed. (WebCrypto has no ML-KEM,
      // so unlike the EC keys these can't be non-extractable CryptoKeys.)
      pqPreKey: async (id) => (await kvGet(C.db, "pqk:" + id)) || null,
      deletePqPreKey: async (id) => {
        const lasts = (await kvGet(C.db, "pqLastIds")) || [];
        if (!lasts.includes(id)) await kvDel(C.db, "pqk:" + id);   // last-resort keys stay
      },
    },

    /**
     * Open this device's store, create keys if there are none, and make sure the
     * server holds the matching public half. Called once the device is trusted.
     * `signNonce` signs a /devices/challenge nonce with the device's RSA key —
     * the server refuses to publish E2E3 keys without that proof.
     */
    async init(username, deviceId, signNonce, rsaPubB64) {
      this.username = (username || "").toLowerCase();
      this.deviceId = deviceId;
      this._signNonce = signNonce;
      this._rsaPub = rsaPubB64 || "";
      this.db = await openDb("alline-e2e3/" + this.username + "/" + deviceId);

      let fresh = false;
      if (!(await kvGet(this.db, "id"))) {
        const id = await P.generateIdentity(false);
        const spk = await P.generateSignedPreKey(id, false);
        await kvPut(this.db, "id", id);
        await kvPut(this.db, "spks", [{
          kp: spk.keyPair, pub: await rawPub(spk.keyPair.publicKey), sig: P.b64(spk.signature), at: Date.now(),
        }]);
        await kvPut(this.db, "self", await P.generateSelfKey());
        await kvPut(this.db, "opkIds", []);
        fresh = true;
      }
      const id = await kvGet(this.db, "id");
      this._identityPub = { ikSign: await rawPub(id.sign.publicKey), ikDh: await rawPub(id.dh.publicKey) };

      // Does the server hold OUR identity for this device? It won't if this is
      // a fresh store, or if browser storage was cleared and we just made one.
      let published = false;
      if (!fresh) {
        try {
          const r = await API.get("/devices/" + encodeURIComponent(this.username));
          const mine = (r.devices || []).find((d) => d.deviceId === deviceId);
          published = !!mine && mine.e2e === 3 && mine.ikDh === this._identityPub.ikDh &&
            mine.ikSign === this._identityPub.ikSign;
        } catch (_) {}
      }
      if (!published) await this._publish(OPK_BATCH, true);
      else await this._maintain();
      this.ready = true;
      return true;
    },

    async _proof() {
      const ch = await API.postAuth("/devices/challenge", {});
      return { nonce: ch.nonce, signature: this._signNonce(ch.nonce) };
    },

    // A new signed ML-KEM last-resort key (kept, with the previous one, for late senders).
    async _newPqLast() {
      const id = await kvGet(this.db, "id");
      const k = await P.generatePqPreKey(id, "pql-" + randomId());
      await kvPut(this.db, "pqk:" + k.id, k.seed);
      const lasts = ((await kvGet(this.db, "pqLastIds")) || []).concat([k.id]).slice(-2);
      await kvPut(this.db, "pqLastIds", lasts);
      await kvPut(this.db, "pqLast", { id: k.id, pub: P.b64(k.pub), sig: P.b64(k.sig) });
      return k;
    },

    /** Upload identity + current SPK + `count` new one-time prekeys (+ `pqCount` ML-KEM ones). */
    async _publish(count, replaceAll, pqCount) {
      const pqOn = P.pqAvailable && P.pqAvailable();
      if (pqCount === undefined) pqCount = pqOn ? PQ_BATCH : 0;
      const spks = (await kvGet(this.db, "spks")) || [];
      let ids = replaceAll ? [] : ((await kvGet(this.db, "opkIds")) || []);
      if (replaceAll) {
        // A new identity voids every old prekey on the server; drop ours too.
        for (const old of (await kvGet(this.db, "opkIds")) || []) await kvDel(this.db, "opk:" + old);
      }
      const opks = [];
      for (let i = 0; i < count; i++) {
        const kp = await P.generateDhKeyPair(false);
        const oid = randomId();
        await kvPut(this.db, "opk:" + oid, kp);
        ids.push(oid);
        opks.push({ id: oid, pub: await rawPub(kp.publicKey) });
      }
      // Remember only the most recent ids; the server keeps at most 120.
      ids = ids.slice(-240);
      await kvPut(this.db, "opkIds", ids);

      // Post-quantum: a last-resort key always, plus one-time keys.
      let pqLast;
      const pqOpks = [];
      if (pqOn) {
        if (replaceAll || !(await kvGet(this.db, "pqLast"))) await this._newPqLast();
        pqLast = await kvGet(this.db, "pqLast");
        const id = await kvGet(this.db, "id");
        let pqIds = replaceAll ? [] : ((await kvGet(this.db, "pqIds")) || []);
        for (let i = 0; i < pqCount; i++) {
          const k = await P.generatePqPreKey(id, "pq-" + randomId());
          await kvPut(this.db, "pqk:" + k.id, k.seed);
          pqIds.push(k.id);
          pqOpks.push({ id: k.id, pub: P.b64(k.pub), sig: P.b64(k.sig) });
        }
        // Seeds for keys the server no longer holds are just dead weight.
        const drop = pqIds.slice(0, Math.max(0, pqIds.length - 120));
        for (const d of drop) await kvDel(this.db, "pqk:" + d);
        await kvPut(this.db, "pqIds", pqIds.slice(-120));
      }
      const proof = await this._proof();
      // Key transparency: sign our own new keys so the public log shows they
      // came from this device (its other devices check exactly that).
      let ktSig;
      if (this._rsaPub) {
        // Covers whether we publish ML-KEM prekeys: that is logged too, so it
        // can't be quietly withheld from senders.
        const hash = await P.ktKeyHash({ pk: this._rsaPub, iks: this._identityPub.ikSign, ikd: this._identityPub.ikDh, pq: !!pqOn });
        const msg = "AllineKT v1 keys|" + this.username + "|" + this.deviceId + "|" + hash;
        ktSig = this._signNonce(P.b64(enc.encode(msg)));
      }
      await API.postAuth("/devices/prekeys", {
        ikSign: this._identityPub.ikSign,
        ikDh: this._identityPub.ikDh,
        spk: spks[0].pub,
        spkSig: spks[0].sig,
        opks,
        pqLast,
        pqOpks: pqOn ? pqOpks : undefined,
        nonce: proof.nonce,
        signature: proof.signature,
        ktSig,
      });
    },

    /** Top up one-time prekeys and rotate the signed prekey on schedule. */
    async _maintain() {
      let st = null;
      try { st = await API.get("/devices/prekeys/count"); } catch (_) { return; }
      const pqOn = P.pqAvailable && P.pqAvailable();
      const needPq = pqOn && st && (!st.pq || (st.pqRemaining || 0) < PQ_LOW);
      if (st && (st.remaining < OPK_LOW || needPq)) {
        await this._publish(Math.max(0, OPK_BATCH - st.remaining), false,
          needPq ? PQ_BATCH - (st.pqRemaining || 0) : 0);
      }
      const spks = (await kvGet(this.db, "spks")) || [];
      if (spks.length && Date.now() - spks[0].at > SPK_MAX_AGE_MS) {
        const id = await kvGet(this.db, "id");
        const spk = await P.generateSignedPreKey(id, false);
        const entry = {
          kp: spk.keyPair, pub: await rawPub(spk.keyPair.publicKey), sig: P.b64(spk.signature), at: Date.now(),
        };
        // The ML-KEM last-resort key rotates with it.
        let pqLast;
        if (P.pqAvailable && P.pqAvailable()) { await this._newPqLast(); pqLast = await kvGet(this.db, "pqLast"); }
        await API.postAuth("/devices/prekeys/rotate", { spk: entry.pub, spkSig: entry.sig, pqLast });
        // Keep the previous one: a sender may still hold a bundle naming it.
        await kvPut(this.db, "spks", [entry, spks[0]]);
      }
    },

    maintainSoon() {
      if (!this.ready) return;
      serial(() => this._maintain()).catch(() => {});
    },

    /** Every device in the list can receive E2E3. */
    /**
     * Every device can take E2E3. Decided by the identity keys — which the
     * public key log commits to — not by the `e2e` flag, which it doesn't: a
     * server flipping that flag to 2 must not be able to force the older
     * protocol on devices the log shows are E2E3-capable.
     */
    allCapable(devices) {
      return devices.length > 0 && devices.every((d) => !!d.ikDh && !!d.ikSign);
    },

    async _bundle(username, deviceId, expect) {
      const b = await API.get(
        "/devices/" + encodeURIComponent(username) + "/" + encodeURIComponent(deviceId) + "/bundle"
      );
      // The bundle and the device list must agree; a mismatch is the server
      // offering a different identity than the one it lists.
      if (expect && (b.identityDhPub !== expect.ikDh || b.identitySignPub !== expect.ikSign)) {
        throw new Error("E2E3: bundle identity does not match the device list");
      }
      // Downgrade guard: a device that publishes ML-KEM prekeys (per its device
      // list, or per the public key log) must get a hybrid session. A bundle
      // without its ML-KEM key is the server withholding it — refuse rather
      // than quietly start a classical session.
      if (P.pqAvailable && P.pqAvailable() && !b.pqPreKeyPub &&
          ((expect && expect.pq) || (window.KT && window.KT.devicePq(username, deviceId)))) {
        throw new Error("E2E3: the server withheld this device's post-quantum prekey");
      }
      await this._pin(username, deviceId, b.identityDhPub);
      return {
        identitySignPub: P.unb64(b.identitySignPub),
        identityDhPub: P.unb64(b.identityDhPub),
        signedPreKeyPub: P.unb64(b.signedPreKeyPub),
        signedPreKeySig: P.unb64(b.signedPreKeySig),
        oneTimePreKeyPub: b.oneTimePreKeyPub ? P.unb64(b.oneTimePreKeyPub) : undefined,
        oneTimePreKeyId: b.oneTimePreKeyId || undefined,
        pqPreKeyPub: b.pqPreKeyPub ? P.unb64(b.pqPreKeyPub) : undefined,
        pqPreKeyId: b.pqPreKeyId || undefined,
        pqPreKeySig: b.pqPreKeySig ? P.unb64(b.pqPreKeySig) : undefined,
      };
    },

    // First-seen identity per peer device. A change is allowed — it is what a
    // cleared browser or a reinstall looks like — but it is recorded, so the
    // UI can say "security code changed" instead of it passing silently.
    async _pin(username, deviceId, ikDh) {
      const k = "pin:" + P.peerKey(username, deviceId);
      const prev = await kvGet(this.db, k);
      if (prev && prev.ikDh !== ikDh) {
        const log = (await kvGet(this.db, "pinChanges")) || [];
        log.push({ peer: P.peerKey(username, deviceId), at: Date.now() });
        await kvPut(this.db, "pinChanges", log.slice(-50));
      }
      if (!prev || prev.ikDh !== ikDh) await kvPut(this.db, k, { ikDh, at: Date.now() });
    },

    /**
     * Encrypt to `devices` ([{ username, deviceId, ikDh, ikSign }], this device
     * excluded by the core). Caches our own plaintext so we never need to
     * decrypt what we sent.
     */
    encrypt(devices, text) {
      return serial(async () => {
        // A device that now publishes a different identity has reset (cleared
        // storage, reinstall). Our session with its old identity can never be
        // read again, so drop it and handshake afresh — otherwise every message
        // to that device would silently be unreadable from here on.
        for (const d of devices) {
          if (d.deviceId === this.deviceId || !d.ikDh) continue;
          const peer = P.peerKey(d.username, d.deviceId);
          const pin = await kvGet(this.db, "pin:" + peer);
          if (pin && pin.ikDh !== d.ikDh) await kvPut(this.db, "s:" + peer, []);
        }
        const targets = devices.map((d) => ({
          username: d.username,
          deviceId: d.deviceId,
          bundle: () => this._bundle(d.username, d.deviceId, d),
        }));
        const env = await P.encryptMessage(this.store, this.deviceId, targets, text);
        await this._cachePut(env, text);
        return env;
      });
    },

    /**
     * Decrypt an [E2E3] envelope. `candidates` are the usernames the sender
     * could be (the message's sender; for a chat preview, the peer and us).
     *
     * Returns the plaintext, `C.PENDING` when the key log has nothing for the
     * sending device yet (sync and show it as pending — NOT as failed, and
     * never as plaintext), or null if this device genuinely cannot read it.
     *
     * `lookup(username)` is accepted for API compatibility and is deliberately
     * NOT used to authenticate the handshake: the served device list is what a
     * hostile server controls, so checking against it proves nothing. The
     * sender's identity comes from the verified key-transparency log only.
     */
    decrypt(text, candidates, lookup) {
      return serial(async () => {
        const cached = await this._cacheGet(text);
        if (cached != null) return cached;
        const p = P.parseEnvelope(text);
        if (!p) return null;
        const entry = p.meta.to[this.deviceId];
        if (!entry) return null;

        // Our own message, read back from the self-copy: no sender to
        // authenticate, and no session involved.
        if (p.meta.from === this.deviceId) {
          try {
            const pt = await P.decryptMessage(this.store, this.deviceId, this.username, text, null);
            await this._cachePut(text, pt);
            return pt;
          } catch (e) {
            console.warn("E2E3 decrypt (self):", e && e.message);
            return null;
          }
        }

        // Which candidate owns the sending device, and what identity does the
        // LOG state for it? Both answers come from verified state.
        const resolve = () => {
          for (const u of candidates) {
            if (!u) continue;
            const ik = window.KT && window.KT.identity(u, p.meta.from);
            if (ik) return { sender: u, expected: ik };
          }
          return null;
        };

        let hit = resolve();
        if (!hit) {
          // The log may simply be behind — a device added since our last sync.
          // Sync once and look again before deciding anything.
          try { if (window.KT) await window.KT.sync(); } catch (_) { /* offline */ }
          hit = resolve();
        }
        if (!hit) return C.PENDING;

        if (hit.expected.dh) await this._pin(hit.sender, p.meta.from, hit.expected.dh);
        try {
          const pt = await P.decryptMessage(this.store, this.deviceId, hit.sender, text, hit.expected);
          await this._cachePut(text, pt);
          return pt;
        } catch (e) {
          // A log that moved on between resolve() and here: sync and retry once
          // rather than burning the message.
          if (P.errorCode && P.errorCode(e) === P.E2E3_IDENTITY_UNKNOWN) {
            try { if (window.KT) await window.KT.sync(); } catch (_) { /* offline */ }
            const again = resolve();
            if (!again) return C.PENDING;
            try {
              const pt = await P.decryptMessage(this.store, this.deviceId, again.sender, text, again.expected);
              await this._cachePut(text, pt);
              return pt;
            } catch (e2) {
              console.warn("E2E3 decrypt:", e2 && e2.message);
              return null;
            }
          }
          console.warn("E2E3 decrypt:", e && e.message);
          return null;
        }
      });
    },

    async _cachePut(text, pt) {
      const key = await kvGet(this.db, "self");
      if (!key) return;
      const iv = crypto.getRandomValues(new Uint8Array(12));
      const ct = new Uint8Array(await subtle.encrypt({ name: "AES-GCM", iv }, key, enc.encode(pt)));
      await kvPut(this.db, "pt:" + (await hashHex(text)), { iv, ct });
    },
    async _cacheGet(text) {
      const row = await kvGet(this.db, "pt:" + (await hashHex(text)));
      if (!row) return null;
      const key = await kvGet(this.db, "self");
      if (!key) return null;
      try {
        return dec.decode(await subtle.decrypt({ name: "AES-GCM", iv: row.iv }, key, row.ct));
      } catch (_) {
        return null;
      }
    },

    /** 30-digit safety number with one of a peer's devices. */
    async safetyNumber(device) {
      if (!this._identityPub || !device.ikDh || !device.ikSign) return null;
      return P.safetyNumber(
        { sign: P.unb64(this._identityPub.ikSign), dh: P.unb64(this._identityPub.ikDh) },
        { sign: P.unb64(device.ikSign), dh: P.unb64(device.ikDh) }
      );
    },
  };

  window.E2E3Client = C;

  // ═══ Key transparency (see server/src/kt.ts) ═══════════════════════════════
  //
  // This browser keeps its own copy of the public device log. Every sync:
  //   • the signed head must verify under the key pinned below,
  //   • the Merkle root is re-derived from the entries this browser already
  //     holds plus the new ones — so history can't be rewritten under us,
  //   • new entries are replayed: approvals must be signed by a device already
  //     on the account; fingerprints must add up.
  // Then contacts' served device lists are checked against it, and anything
  // odd about OUR OWN account is reported to us.
  const KT_PINNED = "BJg8tC1kNXMFfUooUnGo2NXWMcu90AC0pgX/G1APWVQkLt8vFTvbk4hBVvkK1aM/Ix/5NGa1BgQkfxoTLAwoWnA=";
  let ktChain = Promise.resolve();
  const ktSerial = (fn) => { const r = ktChain.then(fn, fn); ktChain = r.catch(() => {}); return r; };

  const KT = {
    ready: false,
    failure: null,        // "bad-sth" | "rollback" | "rewritten" — the log itself failed
    entries: [],
    state: new Map(),
    genesisOpen: true,
    problems: [],
    db: null,
    onAlert: null,        // (kind, detail) → UI

    async _open() {
      if (!this.db) this.db = await openDb("alline-kt");
      return this.db;
    },

    /** Load the stored copy (re-verified by replay), then sync. */
    start() {
      return ktSerial(async () => {
        if (this.ready) return;
        const db = await this._open();
        const stored = (await kvGet(db, "entries")) || [];
        this.state = new Map();
        const r = await P.ktReplay(stored, this.state, 0, true);
        this.entries = stored;
        this.genesisOpen = r.genesisOpen;
        this.problems = r.problems;
        this.ready = true;
      }).then(() => this.sync());
    },

    sync() {
      return ktSerial(async () => {
        const head = await (await fetch("/kt/sth", { cache: "no-store" })).json();
        const sth = await P.ktVerifySth(head.sth, head.sig, KT_PINNED);
        if (!sth) return this._fail("bad-sth");
        if (sth.size < this.entries.length) return this._fail("rollback");
        let fresh = [];
        while (this.entries.length + fresh.length < sth.size) {
          const from = this.entries.length + fresh.length;
          const r = await (await fetch("/kt/entries?from=" + from + "&limit=" + (sth.size - from), { cache: "no-store" })).json();
          if (!r.entries || !r.entries.length) break;
          fresh = fresh.concat(r.entries);
        }
        fresh = fresh.slice(0, sth.size - this.entries.length);
        const all = this.entries.concat(fresh);
        const leaves = [];
        for (const e of all) leaves.push(await P.ktLeafHash(e));
        if (P.ktHex(await P.ktMerkleRoot(leaves)) !== sth.root) return this._fail("rewritten");
        const r = await P.ktReplay(fresh, this.state, this.entries.length, this.genesisOpen);
        this.genesisOpen = r.genesisOpen;
        this.problems = this.problems.concat(r.problems);
        this.entries = all;
        this.failure = null;
        await kvPut(await this._open(), "entries", all);
        this._reportOwn();
      });
    },

    _fail(kind) {
      this.failure = kind;
      if (this.onAlert) this.onAlert(kind, null);
    },

    /**
     * Problems on OUR account we haven't shown yet. Scoped deliberately: an
     * unsigned approval on someone else's account is theirs to see, and older
     * app versions that don't sign yet would make it noise here.
     */
    async _reportOwn() {
      const me = C.username;
      if (!me || !this.onAlert) return;
      const db = await this._open();
      const acked = (await kvGet(db, "acked:" + me)) || -1;
      let maxSeq = acked;
      for (const p of this.problems) {
        if (p.user !== me || p.seq <= acked) continue;
        // A key change on another of our devices that it didn't sign is
        // expected from apps that don't sign yet; on THIS device it isn't.
        if (p.kind === "unsigned-keys" && p.dev !== C.deviceId) continue;
        // THIS device joining with nobody there to approve it (the account's
        // other install was deleted) is the user signing in here. Their other
        // devices, if any, still see it.
        if (p.kind === "unsigned-add" && p.dev === C.deviceId) continue;
        this.onAlert(p.kind, p);
        maxSeq = Math.max(maxSeq, p.seq);
      }
      if (maxSeq > acked) await kvPut(db, "acked:" + me, maxSeq);
    },

    /** Does a served device list say exactly what the log says? null = no log yet. */
    matches(user, devices) {
      if (!this.ready || this.failure) return null;
      return P.ktMatches(this.state, user, devices.map((d) => ({
        deviceId: d.deviceId, publicKey: d.publicKey, ikSign: d.ikSign, ikDh: d.ikDh, pq: !!d.pq,
      })));
    },

    /** The log says this device publishes ML-KEM prekeys. */
    devicePq(user, deviceId) {
      if (!this.ready || this.failure) return false;
      return P.ktDevicePq(this.state, user, deviceId);
    },

    /**
     * The identity keys the VERIFIED log states for one device, or null.
     *
     * This is the only acceptable source for decryptMessage's `expected`. The
     * served device list is not: it is exactly what a hostile server controls,
     * so checking a handshake against it authenticates nothing.
     */
    identity(user, deviceId) {
      if (!this.ready || this.failure) return null;
      const k = this.state.get(String(user).toLowerCase());
      const d = k && k.get(deviceId);
      if (!d || !d.ikd) return null;
      return { dh: d.ikd, sign: d.iks };
    },
  };
  window.KT = KT;
})();
