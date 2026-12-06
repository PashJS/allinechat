package com.alline.chat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.KeyPair
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.launch

/**
 * E2E3 on Android: the key store, key publication, and the two entry points the
 * rest of the app uses — [tryEncrypt] (from E2EEncrypt.encryptForDevices) and
 * [decrypt] (from E2EEncrypt.decrypt / tryDecryptAny). The protocol itself is
 * E2E3Protocol.kt, which is tested against the web reference in both directions.
 *
 * At rest: every file under noBackupFilesDir/e2e3/<account>_<device>/ is
 * AES-GCM sealed under a random data key, and that data key is itself sealed by
 * a non-exportable AndroidKeyStore key. Pulling the files off the phone gets an
 * attacker nothing without the phone's keystore. (Keystore can't hold the EC
 * keys themselves: ECDH in AndroidKeyStore needs API 31 and minSdk is 24.)
 * noBackup, because a restored ratchet is a stale ratchet — worse than none.
 *
 * Why decrypt is SYNCHRONOUS: E2EEncrypt.decrypt is called from composition.
 * A ratchet step is a few ECDH/HMAC operations — cheap — and each message is
 * decrypted once; after that the plaintext cache answers. The one thing that
 * would need the network — who owns the sending device — comes from a local
 * registry filled whenever a device list is fetched.
 *
 * Nothing here can break messaging: every failure leaves the app on E2E2.
 */
object E2E3Android {
    private const val TAG = "E2E3"
    private const val WRAP_ALIAS = "alline_e2e3_wrap_v1"
    private const val OPK_BATCH = 100
    // Post-quantum (ML-KEM-768) prekeys: 1.2 KB each, so fewer of them.
    private const val PQ_BATCH = 50
    private const val PQ_LOW = 10
    private const val OPK_LOW = 20
    private const val SPK_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    private val lock = Any()

    @Volatile var ready = false
        private set

    /**
     * This device's keys and what it has read are loaded: enough to read messages,
     * with or without the network. Snapshot state, so what was drawn unreadable
     * before draws again once it can be read.
     */
    private val openedState = androidx.compose.runtime.mutableStateOf(false)
    val opened: Boolean get() = openedState.value
    private var dir: File? = null
    private var dataKey: SecretKey? = null
    private var username = ""
    private var deviceId = ""
    private var appContext: Context? = null

    private var identity: E2E3P.Identity? = null
    private var identityPub: Pair<String, String>? = null // ikSign, ikDh (b64)

    // ── device registry: deviceId → owner + protocol + identity ──

    class DeviceInfo(val username: String, val e2e: Int, val ikDh: String?, val ikSign: String?, val pq: Boolean = false)
    private val registry = HashMap<String, DeviceInfo>()
    private const val REG_PREFS = "alline_e2e3_registry"

    /** Called with every fetched trusted-device list. Public data only. */
    fun noteDevices(context: Context, owner: String, devices: List<NetworkModule.TrustedDeviceDTO>) {
        val u = owner.trim().lowercase()
        val prefs = context.applicationContext.getSharedPreferences(REG_PREFS, Context.MODE_PRIVATE)
        val ed = prefs.edit()
        synchronized(registry) {
            for (d in devices) {
                val info = DeviceInfo(u, d.e2e, d.ikDh, d.ikSign, d.pq)
                registry[d.deviceId] = info
                ed.putString(d.deviceId, E2E3P.Json.stringify(linkedMapOf(
                    "u" to u, "e" to d.e2e, "d" to d.ikDh, "s" to d.ikSign, "q" to d.pq)))
            }
        }
        ed.apply()
    }

    // A key-log sync asked for from a decrypt that found no record. Coalesced:
    // a burst of undecryptable messages must not become a burst of fetches.
    private val ktScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
    @Volatile private var ktSyncAt = 0L

    private fun requestKtSync() {
        val ctx = appContext ?: return
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now - ktSyncAt < 15_000L) return
            ktSyncAt = now
        }
        ktScope.launch { runCatching { KeyTransparency.sync(ctx, username, deviceId) } }
    }

    private fun device(id: String): DeviceInfo? {
        synchronized(registry) {
            registry[id]?.let { return it }
            val ctx = appContext ?: return null
            val raw = ctx.getSharedPreferences(REG_PREFS, Context.MODE_PRIVATE).getString(id, null) ?: return null
            return runCatching {
                @Suppress("UNCHECKED_CAST")
                val m = E2E3P.Json.parse(raw) as Map<String, Any?>
                DeviceInfo(m["u"] as String, (m["e"] as Number).toInt(), m["d"] as String?, m["s"] as String?, m["q"] == true)
                    .also { registry[id] = it }
            }.getOrNull()
        }
    }

    // ── sealed files ──

    private fun wrapKey(): SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return g.generateKey()
    }

    private fun loadDataKey(d: File): SecretKey {
        val f = File(d, "dk")
        val wk = wrapKey()
        if (f.exists()) {
            val b = f.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, wk, GCMParameterSpec(128, b.copyOfRange(0, 12)))
            return SecretKeySpec(c.doFinal(b.copyOfRange(12, b.size)), "AES")
        }
        val raw = E2E3P.randomBytes(32)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wk)
        atomicWrite(f, c.iv + c.doFinal(raw))
        return SecretKeySpec(raw, "AES")
    }

    private fun atomicWrite(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    private fun put(name: String, data: ByteArray) {
        val d = dir ?: throw IllegalStateException("E2E3 store not open")
        val iv = E2E3P.randomBytes(12)
        val f = File(d, name)
        f.parentFile?.mkdirs()
        atomicWrite(f, iv + E2E3P.gcmEncrypt(dataKey!!, iv, name.toByteArray(), data))
    }
    private fun get(name: String): ByteArray? {
        val f = File(dir ?: return null, name)
        if (!f.exists()) return null
        return runCatching {
            val b = f.readBytes()
            E2E3P.gcmDecrypt(dataKey!!, b.copyOfRange(0, 12), name.toByteArray(), b.copyOfRange(12, b.size))
        }.getOrNull()
    }
    private fun putJson(name: String, v: Any?) = put(name, E2E3P.Json.stringify(v).toByteArray(Charsets.UTF_8))
    @Suppress("UNCHECKED_CAST")
    private fun <T> getJson(name: String): T? = get(name)?.let { E2E3P.Json.parse(String(it, Charsets.UTF_8)) as T }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sha(s: String) = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)))

    // ── the protocol's store ──

    private val sessionMem = HashMap<String, String>()

    private val store = object : E2E3P.Store {
        override fun identity() = identity ?: throw IllegalStateException("E2E3: no identity")
        @Suppress("UNCHECKED_CAST")
        override fun signedPreKeys(): List<KeyPair> =
            (getJson<List<Map<String, Any?>>>("spks") ?: emptyList()).map {
                E2E3P.keyPairFrom(E2E3P.unb64(it["priv"] as String), E2E3P.unb64(it["pub"] as String))
            }
        @Suppress("UNCHECKED_CAST")
        override fun oneTimePreKey(id: String): KeyPair? {
            val m = getJson<Map<String, Map<String, Any?>>>("opks") ?: return null
            val o = m[id] ?: return null
            return E2E3P.keyPairFrom(E2E3P.unb64(o["priv"] as String), E2E3P.unb64(o["pub"] as String))
        }
        override fun deleteOneTimePreKey(id: String) {
            val m = LinkedHashMap(getJson<Map<String, Any?>>("opks") ?: return)
            m.remove(id)
            putJson("opks", m)
        }
        override fun load(peer: String): MutableList<E2E3P.SessionState> {
            val json = sessionMem[peer] ?: get("s/" + sha(peer))?.let { String(it, Charsets.UTF_8) }?.also { sessionMem[peer] = it }
            return json?.let { runCatching { E2E3P.sessionStatesFromJson(it) }.getOrNull() } ?: mutableListOf()
        }
        override fun save(peer: String, states: List<E2E3P.SessionState>) {
            val json = E2E3P.sessionStatesToJson(states)
            put("s/" + sha(peer), json.toByteArray(Charsets.UTF_8))
            sessionMem[peer] = json
        }
        override fun selfKey(): SecretKey? = get("self")?.let { SecretKeySpec(it, "AES") }
        // ML-KEM prekeys, kept as their 64-byte seed.
        override fun pqPreKey(id: String): ByteArray? =
            getJson<Map<String, String>>("pq")?.get(id)?.let { E2E3P.unb64(it) }
        override fun deletePqPreKey(id: String) {
            if (pqLastIds().contains(id)) return   // last-resort keys stay
            val m = LinkedHashMap(getJson<Map<String, String>>("pq") ?: return)
            if (m.remove(id) != null) putJson("pq", m)
        }
    }

    // ── bring-up ──

    /**
     * Open (or create) this device's E2E3 keys from its own storage, with no
     * network: from then on [decrypt] reads what this device sent (its plaintext
     * cache) and what was sent to it. Reading never waited on the server before
     * by design, only by accident: it waited for [start]'s round trips, so a chat
     * opened in the first seconds after launch, or with the server unreachable,
     * showed every message unreadable. Call off the main thread once signed in.
     */
    fun open(context: Context, account: String, device: String) {
        synchronized(lock) {
            val u = account.trim().lowercase()
            if (opened && u == username && device == deviceId) return
            ready = false
            openedState.value = false
            appContext = context.applicationContext
            username = u
            deviceId = device
            sessionMem.clear()
            ptMem.clear()
            val safe = u.replace(Regex("[^a-z0-9_.-]"), "_")
            val d = File(context.noBackupFilesDir, "e2e3/${safe}_$device").apply { mkdirs() }
            dir = d
            dataKey = loadDataKey(d)
            if (get("id") == null) {
                val id = E2E3P.generateIdentity()
                putJson("id", linkedMapOf(
                    "sp" to E2E3P.b64(id.sign.private.encoded), "su" to E2E3P.b64(E2E3P.rawPub(id.sign.public)),
                    "dp" to E2E3P.b64(id.dh.private.encoded), "du" to E2E3P.b64(E2E3P.rawPub(id.dh.public)),
                ))
                val spk = E2E3P.generateSignedPreKey(id)
                putJson("spks", listOf(spkJson(spk)))
                putJson("opks", linkedMapOf<String, Any?>())
                put("self", E2E3P.randomBytes(32))
            }
            @Suppress("UNCHECKED_CAST")
            val m = getJson<Map<String, String>>("id")!!
            identity = E2E3P.Identity(
                E2E3P.keyPairFrom(E2E3P.unb64(m["sp"]!!), E2E3P.unb64(m["su"]!!)),
                E2E3P.keyPairFrom(E2E3P.unb64(m["dp"]!!), E2E3P.unb64(m["du"]!!)),
            )
            identityPub = m["su"]!! to m["du"]!!
            openedState.value = true
        }
    }

    /**
     * [open], then make sure the server holds the public half. Call once the
     * device is TRUSTED, off the main thread. [signNonce] is the device's RSA
     * proof — the server won't take E2E3 keys without it.
     */
    suspend fun start(context: Context, account: String, device: String, signNonce: (String) -> String) {
        try {
            val already = synchronized(lock) {
                ready && account.trim().lowercase() == username && device == deviceId
            }
            if (already) return
            open(context, account, device)

            // Does the server hold OUR identity for this device?
            val mine = NetworkModule.getTrustedDeviceDtos(username).firstOrNull { it.deviceId == deviceId }
            val published = mine != null && mine.e2e == 3 &&
                mine.ikSign == identityPub!!.first && mine.ikDh == identityPub!!.second
            if (!published) publish(OPK_BATCH, replaceAll = true, signNonce) else maintain(signNonce)
            ready = true
            Log.i(TAG, "E2E3 ready for $username/$deviceId")
        } catch (t: Throwable) {
            ready = false
            Log.w(TAG, "E2E3 unavailable, staying on E2E2: ${t.message}")
        }
    }

    private fun spkJson(spk: E2E3P.SignedPreKey) = linkedMapOf<String, Any?>(
        "priv" to E2E3P.b64(spk.keyPair.private.encoded),
        "pub" to E2E3P.b64(E2E3P.rawPub(spk.keyPair.public)),
        "sig" to E2E3P.b64(spk.signature),
        "at" to System.currentTimeMillis(),
    )

    @Suppress("UNCHECKED_CAST")
    private fun pqLastIds(): List<String> = getJson<List<String>>("pqLastIds") ?: emptyList()

    /** A new signed ML-KEM last-resort key; the previous one is kept for late senders. Lock held. */
    private fun newPqLastLocked(): Map<String, Any?> {
        val k = E2E3P.generatePqPreKey(identity!!, "pql-" + hex(E2E3P.randomBytes(12)))
        val seeds = LinkedHashMap(getJson<Map<String, String>>("pq") ?: emptyMap())
        seeds[k.id] = E2E3P.b64(k.seed)
        putJson("pq", seeds)
        putJson("pqLastIds", (pqLastIds() + k.id).takeLast(2))
        val pub = linkedMapOf<String, Any?>("id" to k.id, "pub" to E2E3P.b64(k.pub), "sig" to E2E3P.b64(k.sig))
        putJson("pqLast", pub)
        return pub
    }

    private suspend fun publish(count: Int, replaceAll: Boolean, signNonce: (String) -> String, pqCount: Int = PQ_BATCH) {
        val upload = ArrayList<Map<String, Any?>>()
        val pqUpload = ArrayList<Map<String, Any?>>()
        var pqLast: Map<String, Any?>? = null
        val spkPub: String
        val spkSig: String
        synchronized(lock) {
            // Post-quantum: a last-resort key always, plus one-time keys.
            @Suppress("UNCHECKED_CAST")
            pqLast = if (replaceAll || getJson<Map<String, Any?>>("pqLast") == null) newPqLastLocked()
                     else getJson<Map<String, Any?>>("pqLast")
            val seeds = LinkedHashMap(getJson<Map<String, String>>("pq") ?: emptyMap())
            if (replaceAll) seeds.keys.retainAll(pqLastIds().toSet())
            repeat(pqCount) {
                val k = E2E3P.generatePqPreKey(identity!!, "pq-" + hex(E2E3P.randomBytes(12)))
                seeds[k.id] = E2E3P.b64(k.seed)
                pqUpload += linkedMapOf("id" to k.id, "pub" to E2E3P.b64(k.pub), "sig" to E2E3P.b64(k.sig))
            }
            // The server holds at most 60; keep a margin, drop the oldest seeds.
            val lasts = pqLastIds().toSet()
            while (seeds.size > 120) {
                val oldest = seeds.keys.firstOrNull { it !in lasts } ?: break
                seeds.remove(oldest)
            }
            putJson("pq", seeds)
            @Suppress("UNCHECKED_CAST")
            val opks = LinkedHashMap<String, Any?>()
            if (!replaceAll) getJson<Map<String, Any?>>("opks")?.let { opks.putAll(it) }
            repeat(count) {
                val kp = E2E3P.generateKeyPair()
                val id = hex(E2E3P.randomBytes(12))
                val pub = E2E3P.b64(E2E3P.rawPub(kp.public))
                opks[id] = linkedMapOf("priv" to E2E3P.b64(kp.private.encoded), "pub" to pub)
                upload += linkedMapOf("id" to id, "pub" to pub)
            }
            // Keep private halves for at most 240; the server never holds more than 120.
            while (opks.size > 240) opks.remove(opks.keys.first())
            putJson("opks", opks)
            @Suppress("UNCHECKED_CAST")
            val cur = (getJson<List<Map<String, Any?>>>("spks") ?: emptyList()).first()
            spkPub = cur["pub"] as String
            spkSig = cur["sig"] as String
        }
        val body = linkedMapOf<String, Any?>(
            "ikSign" to identityPub!!.first, "ikDh" to identityPub!!.second,
            "spk" to spkPub, "spkSig" to spkSig, "opks" to upload,
            "pqLast" to pqLast, "pqOpks" to pqUpload,
        )
        // Key transparency: sign our own new keys, so the public log shows they
        // came from this phone (our other devices check exactly that).
        appContext?.let { ctx ->
            runCatching {
                val pk = CryptoKeyStore.ownPublicKeyBase64(ctx)
                // Covers our ML-KEM capability too — logged, so it can't be withheld.
                val hash = KtVerify.keyHash(KtVerify.Keys(pk, identityPub!!.first, identityPub!!.second, pq = true))
                val msg = "AllineKT v1 keys|$username|$deviceId|$hash"
                body["ktSig"] = signNonce(E2E3P.b64(msg.toByteArray(Charsets.UTF_8)))
            }
        }
        check(NetworkModule.e2e3PublishPrekeys(body, signNonce)) { "prekey publish refused" }
    }

    private suspend fun maintain(signNonce: (String) -> String) {
        val st = NetworkModule.e2e3PrekeyStatus() ?: return
        val remaining = (st["remaining"] as? Number)?.toInt() ?: return
        val pqRemaining = (st["pqRemaining"] as? Number)?.toInt() ?: 0
        val needPq = st["pq"] != true || pqRemaining < PQ_LOW
        if (remaining < OPK_LOW || needPq) {
            publish(maxOf(0, OPK_BATCH - remaining), replaceAll = false, signNonce,
                pqCount = if (needPq) PQ_BATCH - pqRemaining else 0)
        }
        var rotate: LinkedHashMap<String, Any?>? = null
        var prev: Map<String, Any?>? = null
        synchronized(lock) {
            @Suppress("UNCHECKED_CAST")
            val spks = getJson<List<Map<String, Any?>>>("spks") ?: return
            val at = (spks.first()["at"] as Number).toLong()
            if (System.currentTimeMillis() - at > SPK_MAX_AGE_MS) {
                rotate = spkJson(E2E3P.generateSignedPreKey(identity!!))
                prev = spks.first()
            }
        }
        val r = rotate ?: return
        // The ML-KEM last-resort key rotates with the signed prekey.
        val pqLast = synchronized(lock) { newPqLastLocked() }
        if (NetworkModule.e2e3RotateSignedPreKey(r["pub"] as String, r["sig"] as String, pqLast)) {
            // Keep the previous one: a sender may still hold a bundle naming it.
            synchronized(lock) { putJson("spks", listOf(r, prev)) }
        }
    }

    // ── sending ──

    /**
     * Establish sessions with every E2E3-capable device in [devices] that we
     * don't have one with yet. Suspends on the network; call on chat open.
     * After this, [tryEncrypt] can send to them synchronously.
     */
    suspend fun prepare(devices: List<Pair<String, String>>) { // (username, deviceId)
        if (!ready) return
        for ((owner, devId) in devices) {
            if (devId == deviceId) continue
            val info = device(devId) ?: continue
            // Capability = identity keys (the key log commits to them), not the e2e flag.
            if (info.ikDh == null || info.ikSign == null) continue
            val peer = E2E3P.peerKey(owner, devId)
            val need = synchronized(lock) {
                // A device now publishing a different identity has reset; the
                // old session can never be read again, so start over.
                val pins = pinsLoad()
                if (pins[peer] != null && pins[peer] != info.ikDh) store.save(peer, emptyList())
                store.load(peer).firstOrNull()?.session?.sendChain == null
            }
            if (!need) continue
            val b = NetworkModule.e2e3Bundle(owner, devId) ?: continue
            if (b["identityDhPub"] != info.ikDh || b["identitySignPub"] != info.ikSign) {
                Log.w(TAG, "bundle identity for $peer does not match its device list; not starting a session")
                continue
            }
            // Downgrade guard: a device that publishes ML-KEM prekeys (per its
            // list or the public key log) gets a hybrid session or none.
            if (b["pqPreKeyPub"] == null && (info.pq || KeyTransparency.devicePq(owner, devId))) {
                Log.w(TAG, "server withheld the post-quantum prekey for $peer; not starting a classical session")
                continue
            }
            runCatching {
                synchronized(lock) {
                    val bundle = E2E3P.Bundle(
                        E2E3P.unb64(b["identitySignPub"] as String), E2E3P.unb64(b["identityDhPub"] as String),
                        E2E3P.unb64(b["signedPreKeyPub"] as String), E2E3P.unb64(b["signedPreKeySig"] as String),
                        (b["oneTimePreKeyPub"] as String?)?.let { E2E3P.unb64(it) }, b["oneTimePreKeyId"] as String?,
                        (b["pqPreKeyPub"] as String?)?.let { E2E3P.unb64(it) }, b["pqPreKeyId"] as String?,
                        (b["pqPreKeySig"] as String?)?.let { E2E3P.unb64(it) },
                    )
                    val init = E2E3P.initiateSession(identity!!, bundle)
                    val states = store.load(peer)
                    states.add(0, E2E3P.SessionState(init.session, init.handshake.ek, init.handshake))
                    store.save(peer, states.take(3))
                    pinSave(peer, info.ikDh)
                }
            }.onFailure { Log.w(TAG, "session with $peer failed: ${it.message}") }
        }
    }

    /**
     * An E2E3 envelope for [deviceIds], or null to mean "use E2E2". Only when
     * every device other than this one is E2E3-capable, already has a ready
     * session, and all of them belong to a single other account (plus ours) —
     * i.e. a 1:1 chat or Saved Messages. Groups stay on E2E2 for now.
     */
    fun tryEncrypt(deviceIds: List<String>, plaintext: String): String? {
        if (!ready || plaintext.isEmpty()) return null
        return try {
            synchronized(lock) {
                val others = deviceIds.distinct().filter { it != deviceId }
                if (others.isEmpty()) return null
                val infos = others.map { device(it) ?: return null }
                if (infos.any { it.ikDh == null || it.ikSign == null }) return null
                if (infos.map { it.username }.filter { it != username }.toSet().size > 1) return null
                val targets = others.mapIndexed { i, id ->
                    val peer = E2E3P.peerKey(infos[i].username, id)
                    if (store.load(peer).firstOrNull()?.session?.sendChain == null) return null
                    E2E3P.Target(infos[i].username, id) { throw IllegalStateException("no session") }
                }
                val env = E2E3P.encryptMessage(store, deviceId, targets, plaintext)
                cachePut(env, plaintext)
                env
            }
        } catch (t: Throwable) {
            Log.w(TAG, "E2E3 send fell back to E2E2: ${t.message}")
            null
        }
    }

    // ── receiving ──

    private val ptMem = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 500
    }

    /** Plaintext of a ratchet envelope, or null if this device can't read it. */
    /**
     * The plaintext of a message this device has ALREADY decrypted, from memory
     * or the sealed plaintext store — or null. Never parses a header or touches
     * a ratchet, so it is safe to call ahead of time from any thread.
     */
    fun peekPlaintext(text: String): String? {
        if (!opened) return null
        return try {
            synchronized(lock) {
                val key = sha(text)
                ptMem[key] ?: get("pt/$key")?.let { String(it, Charsets.UTF_8).also { s -> ptMem[key] = s } }
            }
        } catch (_: Throwable) { null }
    }

    fun decrypt(text: String): String? {
        if (!opened) return null
        return try {
            synchronized(lock) {
                val key = sha(text)
                ptMem[key]?.let { return it }
                get("pt/$key")?.let { return String(it, Charsets.UTF_8).also { s -> ptMem[key] = s } }

                val p = E2E3P.parseEnvelope(text) ?: return null
                p.to[deviceId] ?: return null

                // Our own message via the self-copy: no sender to authenticate.
                if (p.from == deviceId) {
                    val self = E2E3P.decryptMessage(store, deviceId, username, text, null)
                    cachePut(text, self)
                    return@synchronized self
                }

                // The registry only supplies the username HINT. The identity
                // itself comes from the verified key-transparency log: a served
                // device list is what a hostile server controls, so checking a
                // handshake against it authenticates nothing. A wrong username
                // simply yields no log record, and we fail closed.
                val owner = device(p.from)?.username ?: return null
                val expected = KeyTransparency.identity(owner, p.from)
                if (expected == null) {
                    // The log may simply be behind — a device added since our
                    // last sync. Kick a sync off WITHOUT blocking: this runs
                    // under the global E2E3 lock and may be on the main thread,
                    // so waiting here would stall every other decrypt and risk
                    // an ANR. Nothing is cached, so the next render retries and
                    // the message stays pending rather than being marked failed.
                    requestKtSync()
                    DebugState.log(TAG, "no key-log record for $owner/${p.from} yet — leaving pending")
                    return@synchronized null
                }

                pinSave(E2E3P.peerKey(owner, p.from), expected.dh)
                val pt = E2E3P.decryptMessage(store, deviceId, owner, text, expected)
                cachePut(text, pt)
                pt
            }
        } catch (t: Throwable) {
            Log.w(TAG, "decrypt: ${t.message}")
            null
        }
    }

    /**
     * A deleted conversation: forget the decrypted text of these envelopes,
     * in memory and in the sealed store. The ratchet itself is untouched, so
     * new messages with the same person still work.
     */
    fun forgetPlaintext(texts: Collection<String>) {
        if (!opened || texts.isEmpty()) return
        try {
            synchronized(lock) {
                val d = dir ?: return
                for (t in texts) {
                    val key = sha(t)
                    ptMem.remove(key)
                    runCatching { File(d, "pt/$key").delete() }
                }
            }
        } catch (_: Throwable) { }
    }

    // Needed because a message key is single-use: without this, every message
    // would be unreadable the second time it is drawn.
    private fun cachePut(text: String, pt: String) {
        val key = sha(text)
        put("pt/$key", pt.toByteArray(Charsets.UTF_8))
        ptMem[key] = pt
    }

    // ── identity pins ──

    private fun pinsLoad(): MutableMap<String, String> =
        LinkedHashMap(getJson<Map<String, String>>("pins") ?: emptyMap())
    private fun pinSave(peer: String, ikDh: String) {
        val m = pinsLoad()
        if (m[peer] != ikDh) { m[peer] = ikDh; putJson("pins", m) }
    }

    /** 30-digit safety number with a device, or null if either side lacks E2E3. */
    fun safetyNumber(devId: String): String? {
        val me = identityPub ?: return null
        val d = device(devId) ?: return null
        val s = d.ikSign ?: return null
        val h = d.ikDh ?: return null
        return E2E3P.safetyNumber(E2E3P.unb64(me.first), E2E3P.unb64(me.second), E2E3P.unb64(s), E2E3P.unb64(h))
    }
}
