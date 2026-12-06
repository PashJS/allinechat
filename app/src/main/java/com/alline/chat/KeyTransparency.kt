package com.alline.chat

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Key transparency — verifying Alline's public, append-only device log.
 *
 * A port of the client half of server/src/e2e3.ts (ktVerifySth / ktMerkleRoot /
 * ktReplay / ktMatches); the server half is server/src/kt.ts. What this buys:
 * the server can't quietly add a device to someone's account and serve it to
 * you, because every device list is checked against a log this phone keeps its
 * own copy of — a log whose history can't be rewritten under a phone that has
 * already synced it, and whose additions must be signed by one of the
 * account's own devices.
 *
 * Pure JDK in [KtVerify] (JVM-testable); Android storage + network in [KeyTransparency].
 */
object KtVerify {
    /** The log's signing key. Pinned here — never fetched and trusted. */
    const val PINNED = "BJg8tC1kNXMFfUooUnGo2NXWMcu90AC0pgX/G1APWVQkLt8vFTvbk4hBVvkK1aM/Ix/5NGa1BgQkfxoTLAwoWnA="
    private const val ADD = "AllineKT v1 add|"
    private const val KEYS = "AllineKT v1 keys|"

    /** pq: the device publishes ML-KEM prekeys — logged, so it can't be quietly withheld. */
    class Keys(val pk: String, val iks: String?, val ikd: String?, val pq: Boolean = false)
    class Problem(val seq: Int, val user: String, val dev: String, val kind: String)
    class Sth(val size: Int, val root: String)

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    fun leafHash(entry: String): ByteArray = sha256(byteArrayOf(0) + entry.toByteArray(Charsets.UTF_8))

    /** RFC 6962 Merkle tree hash — identical to the server's and the web's. */
    fun merkleRoot(leaves: List<ByteArray>): ByteArray {
        if (leaves.isEmpty()) return sha256(ByteArray(0))
        if (leaves.size == 1) return leaves[0]
        var k = 1
        while (k * 2 < leaves.size) k *= 2
        return sha256(byteArrayOf(1) + merkleRoot(leaves.subList(0, k)) + merkleRoot(leaves.subList(k, leaves.size)))
    }
    fun rootHex(leaves: List<ByteArray>) = hex(merkleRoot(leaves))

    @Suppress("UNCHECKED_CAST")
    fun verifySth(sth: String, sigB64: String, pinned: String = PINNED): Sth? = try {
        // Same raw r‖s ECDSA-P256-SHA256 check the protocol uses for prekeys.
        if (!E2E3P.verifySignedPreKey(E2E3P.unb64(pinned), sth.toByteArray(Charsets.UTF_8), E2E3P.unb64(sigB64))) null
        else {
            val h = E2E3P.Json.parse(sth) as Map<String, Any?>
            if ((h["v"] as? Number)?.toInt() != 1) null
            else Sth((h["size"] as Number).toInt(), h["root"] as String)
        }
    } catch (_: Exception) { null }

    // "|pq" only when set, so every pre-PQ signature still verifies.
    fun keyHash(k: Keys) = hex(sha256((k.pk + "|" + (k.iks ?: "") + "|" + (k.ikd ?: "") + (if (k.pq) "|pq" else "")).toByteArray(Charsets.UTF_8)))

    private fun rsaVerify(spkiB64: String, message: String, sigB64: String): Boolean = try {
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(E2E3P.unb64(spkiB64)))
        Signature.getInstance("SHA256withRSA").run {
            initVerify(key); update(message.toByteArray(Charsets.UTF_8)); verify(E2E3P.unb64(sigB64))
        }
    } catch (_: Exception) { false }

    private fun fingerprint(user: String, devs: Map<String, Keys>) =
        E2E3P.accountFingerprint(user, devs.map { (id, k) -> E2E3P.AccountDevice(id, k.pk, k.iks, k.ikd) })

    class State {
        val accounts = LinkedHashMap<String, LinkedHashMap<String, Keys>>()
        var nextSeq = 0
        var genesisOpen = true
    }

    /** Apply entries; see ktReplay in e2e3.ts for the rules (same rules, same kinds). */
    @Suppress("UNCHECKED_CAST")
    fun replay(entries: List<String>, st: State): List<Problem> {
        val problems = ArrayList<Problem>()
        for (line in entries) {
            val seq = st.nextSeq
            val e = runCatching { E2E3P.Json.parse(line) as Map<String, Any?> }.getOrNull()
            val user = e?.get("user") as? String
            val dev = e?.get("dev") as? String
            if (e == null || (e["seq"] as? Number)?.toInt() != seq || user == null || dev == null) {
                problems += Problem(seq, user ?: "", dev ?: "", "bad-entry"); st.nextSeq++; continue
            }
            val signer = e["signer"] as? String
            val sig = e["sig"] as? String
            if (signer != "genesis") st.genesisOpen = false
            val seenBefore = st.accounts.containsKey(user)
            val devs = st.accounts.getOrPut(user) { LinkedHashMap() }
            val before = LinkedHashMap(devs)
            if (e["op"] == "remove") {
                devs.remove(dev)
            } else {
                val k = Keys(e["pk"] as? String ?: "", e["iks"] as? String, e["ikd"] as? String, (e["pq"] as? Number)?.toInt() == 1)
                val had = devs.containsKey(dev)
                devs[dev] = k
                if (e["op"] == "add" || !had) {
                    when {
                        signer == "genesis" -> if (!st.genesisOpen) problems += Problem(seq, user, dev, "unknown-signer")
                        signer == "tofu" -> if (seenBefore) problems += Problem(seq, user, dev, "unknown-signer")
                        signer == null || sig == null -> problems += Problem(seq, user, dev, "unsigned-add")
                        else -> {
                            val s = before[signer]
                            if (s == null) problems += Problem(seq, user, dev, "unknown-signer")
                            else if (!rsaVerify(s.pk, ADD + user + "|" + dev + "|" + keyHash(k), sig))
                                problems += Problem(seq, user, dev, "bad-signature")
                        }
                    }
                } else {
                    // Gaining post-quantum capability can only make senders
                    // stricter, so it needs no signature; losing it does.
                    val self = before[dev]
                    val onlyGainedPq = self != null && self.pk == k.pk && (self.iks ?: "") == (k.iks ?: "") &&
                        (self.ikd ?: "") == (k.ikd ?: "") && !self.pq && k.pq
                    val ok = onlyGainedPq || (signer == dev && sig != null && self != null &&
                        rsaVerify(self.pk, KEYS + user + "|" + dev + "|" + keyHash(k), sig))
                    if (!ok) problems += Problem(seq, user, dev, "unsigned-keys")
                }
            }
            if (fingerprint(user, devs) != e["fp"]) problems += Problem(seq, user, dev, "fp-mismatch")
            st.nextSeq++
        }
        return problems
    }

    fun matches(st: State, user: String, devices: List<E2E3P.AccountDevice>): Boolean {
        val logged = st.accounts[user.lowercase()] ?: LinkedHashMap()
        if (logged.size != devices.size) return false
        return devices.all { d ->
            val k = logged[d.deviceId] ?: return false
            k.pk == (d.publicKey ?: "") && (k.iks ?: "") == (d.ikSign ?: "") && (k.ikd ?: "") == (d.ikDh ?: "") &&
                k.pq == d.pq
        }
    }

    fun devicePq(st: State, user: String, deviceId: String) = st.accounts[user.lowercase()]?.get(deviceId)?.pq == true
}

/** Android side: the stored copy, syncing, and alerts about our own account. */
object KeyTransparency {
    private const val TAG = "KT"
    private val lock = Any()
    private var entries: MutableList<String> = ArrayList()
    private var state = KtVerify.State()
    private var problems: MutableList<KtVerify.Problem> = ArrayList()
    @Volatile var ready = false
        private set
    @Volatile var failure: String? = null
        private set
    private var file: File? = null
    private var appContext: Context? = null

    /** A security event to put in front of the user (MainActivity shows it). */
    var alert by mutableStateOf<String?>(null)

    private fun loadLocked(context: Context) {
        if (ready) return
        appContext = context.applicationContext
        val f = File(context.noBackupFilesDir, "kt/entries.json").also { it.parentFile?.mkdirs() }
        file = f
        @Suppress("UNCHECKED_CAST")
        val stored = if (f.exists()) runCatching { E2E3P.Json.parse(f.readText()) as List<String> }.getOrNull() ?: emptyList() else emptyList()
        state = KtVerify.State()
        problems = KtVerify.replay(stored, state).toMutableList()
        entries = stored.toMutableList()
        ready = true
    }

    /** Sync with the server's log. Network; call off the main thread. */
    suspend fun sync(context: Context, me: String?, myDeviceId: String?) {
        synchronized(lock) { loadLocked(context) }
        val head = NetworkModule.ktSignedHead() ?: return
        val sth = KtVerify.verifySth(head.first, head.second) ?: return fail("bad-sth")
        val have = synchronized(lock) { entries.size }
        if (sth.size < have) return fail("rollback")
        val fresh = ArrayList<String>()
        while (have + fresh.size < sth.size) {
            val page = NetworkModule.ktEntries(have + fresh.size, sth.size - have - fresh.size) ?: return
            if (page.isEmpty()) break
            fresh += page
        }
        val newOnes = fresh.take(sth.size - have)
        synchronized(lock) {
            if (entries.size != have) return   // another sync got there first
            val all = entries + newOnes
            if (KtVerify.rootHex(all.map { KtVerify.leafHash(it) }) != sth.root) return fail("rewritten")
            val found = KtVerify.replay(newOnes, state)
            problems.addAll(found)
            entries = all.toMutableList()
            failure = null
            runCatching { file?.writeText(E2E3P.Json.stringify(all)) }
        }
        reportOwn(me, myDeviceId)
    }

    private fun fail(kind: String) {
        failure = kind
        Log.w(TAG, "log verification failed: $kind")
        alert = message(kind)
    }

    /** Only OUR account's problems, each shown once. */
    private fun reportOwn(me: String?, myDeviceId: String?) {
        val ctx = appContext ?: return
        val u = me?.lowercase() ?: return
        val prefs = ctx.getSharedPreferences("alline_kt", Context.MODE_PRIVATE)
        val acked = prefs.getInt("acked:$u", -1)
        var max = acked
        val fresh = synchronized(lock) { problems.filter { it.user == u && it.seq > acked } }
        for (p in fresh) {
            max = maxOf(max, p.seq)
            // A key change on ANOTHER of our devices that it didn't sign is what
            // apps that don't sign yet produce; on THIS device it's never us.
            if (p.kind == "unsigned-keys" && p.dev != myDeviceId) continue
            // THIS device joining with nobody there to approve it (the account's
            // other install was deleted) is the user signing in here. Their
            // other devices, if any, still see it.
            if (p.kind == "unsigned-add" && p.dev == myDeviceId) continue
            alert = message(p.kind)
        }
        if (max > acked) prefs.edit().putInt("acked:$u", max).apply()
    }

    private fun message(kind: String) = when (kind) {
        "unsigned-add" -> "A device was added to your account without approval from one of your devices."
        "unknown-signer" -> "A device was added to your account with an approval from a device that isn't yours."
        "bad-signature" -> "A device was added to your account with a forged approval."
        "unsigned-keys" -> "This phone's encryption keys were replaced on the server — not by this phone."
        "fp-mismatch" -> "Alline's public key log is inconsistent about your account."
        "bad-sth" -> "Alline's public key log failed its signature check."
        "rollback" -> "Alline's public key log got shorter — history was removed."
        "rewritten" -> "Alline's public key log no longer matches what this phone saw before — history was changed."
        else -> "Alline's public key log reported a problem with your account."
    }

    /**
     * The log says this device publishes ML-KEM prekeys: a session to it must be
     * hybrid, and a bundle without its ML-KEM key is the server withholding it.
     */
    fun devicePq(user: String, deviceId: String): Boolean {
        if (!ready || failure != null) return false
        return synchronized(lock) { KtVerify.devicePq(state, user, deviceId) }
    }

    /**
     * The identity keys the VERIFIED log states for one device, or null.
     *
     * The only acceptable source for decryptMessage's `expected`. The served
     * device list is not: it is exactly what a hostile server controls, so
     * checking a handshake against it authenticates nothing.
     */
    fun identity(user: String, deviceId: String): E2E3P.PeerIdentity? {
        if (!ready || failure != null) return null
        return synchronized(lock) {
            val k = state.accounts[user.lowercase()]?.get(deviceId)
            val d = k?.ikd
            if (k == null || d.isNullOrEmpty()) null else E2E3P.PeerIdentity(d, k.iks)
        }
    }

    /** Does a served device list say exactly what the log says? null = no verified log yet. */
    fun matches(user: String, devices: List<E2E3P.AccountDevice>): Boolean? {
        if (!ready || failure != null) return null
        return synchronized(lock) { KtVerify.matches(state, user, devices) }
    }
}
