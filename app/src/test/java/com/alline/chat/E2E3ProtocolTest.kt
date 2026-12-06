package com.alline.chat

import com.alline.chat.E2E3P.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.KeyPair
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The Android E2E3 core against the reference implementation.
 *
 *  • web → Android: replays server/src/e2e3-vectors.json (produced by the
 *    TypeScript that the web client ships).
 *  • Android → web: writes build/e2e3-android-out.json, which
 *    tools/verify-android-e2e3.js opens with the TypeScript core.
 *  • Android ↔ Android: full conversations through the session manager,
 *    including a save/reload of every session mid-conversation.
 */
@Suppress("UNCHECKED_CAST")
class E2E3ProtocolTest {

    private val vectors: Map<String, Any?> by lazy {
        val f = listOf("../server/src/e2e3-vectors.json", "server/src/e2e3-vectors.json").map { File(it) }.first { it.exists() }
        Json.parse(f.readText()) as Map<String, Any?>
    }
    private fun v(obj: String, key: String) = (vectors[obj] as Map<String, Any?>)[key] as String
    private fun kp(obj: String, name: String): KeyPair =
        E2E3P.keyPairFrom(E2E3P.unb64(v(obj, name + "Priv")), E2E3P.unb64(v(obj, name + "Pub")))

    // ── web → Android ──

    @Test fun vectorsDecrypt() {
        val bob = E2E3P.Identity(kp("bob", "identitySign"), kp("bob", "identityDh"))
        val spk = kp("bob", "signedPreKey")
        val opk = kp("bob", "oneTimePreKey")
        assertTrue("vector SPK signature verifies", E2E3P.verifySignedPreKey(
            E2E3P.unb64(v("bob", "identitySignPub")), E2E3P.unb64(v("bob", "signedPreKeyPub")),
            E2E3P.unb64(v("bob", "signedPreKeySig"))))

        val msgs = (vectors["messages"] as List<Map<String, Any?>>).filter { it["direction"] == "A->B" }
        val header = { m: Map<String, Any?> -> E2E3P.Header(m["header"] as LinkedHashMap<String, Any?>) }
        val s = E2E3P.receiveSession(bob, spk, opk, header(msgs[0]))
        for (m in msgs) {
            val pt = E2E3P.ratchetDecrypt(s, header(m), E2E3P.unb64(m["ciphertext"] as String), E2E3P.unb64(m["iv"] as String))
            assertEquals(m["plaintext"], pt)
        }
        val env = vectors["envelope"] as Map<String, Any?>
        val p = E2E3P.parseEnvelope(env["wire"] as String)!!
        assertEquals(env["from"], p.from)
        assertEquals(env["plaintext"], E2E3P.openEnvelope(p, env["to"] as String, s))
        assertFalse("the older envelope is unpadded", p.padded)
        val penv = vectors["paddedEnvelope"] as Map<String, Any?>
        val pp = E2E3P.parseEnvelope(penv["wire"] as String)!!
        assertTrue("the current envelope is padded", pp.padded)
        assertEquals(256 + 16, pp.body.size)
        assertEquals(penv["plaintext"], E2E3P.openEnvelope(pp, penv["to"] as String, s))

        val sn = E2E3P.safetyNumber(
            E2E3P.unb64(v("alice", "identitySignPub")), E2E3P.unb64(v("alice", "identityDhPub")),
            E2E3P.unb64(v("bob", "identitySignPub")), E2E3P.unb64(v("bob", "identityDhPub")))
        assertEquals(vectors["safetyNumber"], sn)
    }

    @Test fun postQuantumVectors() {
        val pq = vectors["pq"] as Map<String, Any?>
        val seed = E2E3P.unb64(pq["bobPqPreKeySeed"] as String)
        assertEquals("ML-KEM seed reproduces the published prekey",
            pq["bobPqPreKeyPub"], E2E3P.b64(E2E3P.Kem.publicFromSeed(seed)))
        assertTrue("ML-KEM prekey signature verifies", E2E3P.verifyPqPreKey(
            E2E3P.unb64(v("bob", "identitySignPub")), pq["bobPqPreKeyId"] as String,
            E2E3P.unb64(pq["bobPqPreKeyPub"] as String), E2E3P.unb64(pq["bobPqPreKeySig"] as String)))
        val bob = E2E3P.Identity(kp("bob", "identitySign"), kp("bob", "identityDh"))
        val msgs = pq["messages"] as List<Map<String, Any?>>
        val header = { m: Map<String, Any?> -> E2E3P.Header(m["header"] as LinkedHashMap<String, Any?>) }
        val s = E2E3P.receiveSession(bob, kp("bob", "signedPreKey"), null, header(msgs[0]), seed)
        for (m in msgs) {
            assertEquals(m["plaintext"], E2E3P.ratchetDecrypt(s, header(m), E2E3P.unb64(m["ciphertext"] as String), E2E3P.unb64(m["iv"] as String)))
        }
    }

    @Test fun postQuantumThroughManager() {
        val a = device(); val b = device()
        val pqOne = E2E3P.generatePqPreKey(b.id, "pq-ot")
        val pqLast = E2E3P.generatePqPreKey(b.id, "pq-last")
        b.pq[pqOne.id] = pqOne.seed; b.pq[pqLast.id] = pqLast.seed; b.pqLastId = pqLast.id
        val base = b.bundle()
        val hb = E2E3P.Bundle(base.identitySignPub, base.identityDhPub, base.signedPreKeyPub, base.signedPreKeySig,
            base.oneTimePreKeyPub, base.oneTimePreKeyId, pqOne.pub, pqOne.id, pqOne.sig)
        val m = E2E3P.encryptMessage(a, "A", listOf(E2E3P.Target("bob", "B") { hb }), "quantum-safe")
        val h = E2E3P.parseEnvelope(m)!!.to["B"]!!.h
        assertEquals("pq-ot", h.kid); assertTrue(h.kc != null && E2E3P.unb64(h.kc!!).size == 1088)
        assertEquals("quantum-safe", E2E3P.decryptMessage(b, "B", "alice", m, a.ik))
        assertFalse("one-time ML-KEM key deleted", b.pq.containsKey("pq-ot"))
        assertTrue("last-resort ML-KEM key kept", b.pq.containsKey("pq-last"))
        // Pending handshake (with kc) survives a save/reload and is re-sent.
        val m2 = E2E3P.encryptMessage(a, "A", listOf(E2E3P.Target("bob", "B") { hb }), "second")
        assertEquals("second", E2E3P.decryptMessage(b, "B", "alice", m2, a.ik))
        // A forged ML-KEM signature is refused.
        val forged = E2E3P.Bundle(base.identitySignPub, base.identityDhPub, base.signedPreKeyPub, base.signedPreKeySig,
            null, null, pqLast.pub, pqLast.id, ByteArray(64))
        try { E2E3P.initiateSession(E2E3P.generateIdentity(), forged); fail("forged pq signature accepted") } catch (_: IllegalArgumentException) {}
    }

    @Test fun writePostQuantumEnvelopeForWeb() {
        val pq = vectors["pq"] as Map<String, Any?>
        val carol = E2E3P.generateIdentity()
        val bundle = E2E3P.Bundle(
            E2E3P.unb64(v("bob", "identitySignPub")), E2E3P.unb64(v("bob", "identityDhPub")),
            E2E3P.unb64(v("bob", "signedPreKeyPub")), E2E3P.unb64(v("bob", "signedPreKeySig")),
            null, null,
            E2E3P.unb64(pq["bobPqPreKeyPub"] as String), pq["bobPqPreKeyId"] as String, E2E3P.unb64(pq["bobPqPreKeySig"] as String))
        val init = E2E3P.initiateSession(carol, bundle)
        val texts = listOf("android, post-quantum 1", "android, post-quantum 2")
        val wires = texts.map { E2E3P.sealEnvelope("carol-android-1", listOf(E2E3P.Recipient("bob-device-1", init.session, init.handshake)), it, null) }
        val out = linkedMapOf<String, Any?>(
            "from" to "carol-android-1", "to" to "bob-device-1", "pq" to true,
            "carolIdentityDhPub" to E2E3P.b64(E2E3P.rawPub(carol.dh.public)),
            "messages" to texts.indices.map { linkedMapOf("wire" to wires[it], "plaintext" to texts[it]) },
        )
        File("build").mkdirs()
        File("build/e2e3-android-pq-out.json").writeText(Json.stringify(out))
    }

    @Test fun paddingMatchesReference() {
        val sizes = (vectors["padding"] as Map<String, Any?>)["sizes"] as List<List<Number>>
        for (row in sizes) assertEquals("paddedSize(" + row[0] + ")", row[1].toInt(), E2E3P.paddedSize(row[0].toInt()))
        val rt = E2E3P.unpadBody(E2E3P.padBody("round trip ✓".toByteArray()))
        assertEquals("round trip ✓", String(rt))
        val dirty = E2E3P.padBody("x".toByteArray()).also { it[200] = 1 }
        try { E2E3P.unpadBody(dirty); fail("non-zero filler accepted") } catch (_: IllegalArgumentException) {}
        val lying = E2E3P.padBody("x".toByteArray()).also { it[2] = 1 }
        try { E2E3P.unpadBody(lying); fail("lying length accepted") } catch (_: IllegalArgumentException) {}

        // Stripping p from the meta must make the body fail, never mis-read.
        val a = device(); val b = device()
        val unpadded = E2E3P.encryptMessage(a, "A", listOf(E2E3P.Target("bob", "B") { b.bundle() }), "default")
        assertFalse("padding waits for the rollout switch", E2E3P.parseEnvelope(unpadded)!!.padded)
        assertEquals("default", E2E3P.decryptMessage(b, "B", "alice", unpadded, a.ik))
        E2E3P.padOutgoing = true
        val m = E2E3P.encryptMessage(a, "A", listOf(E2E3P.Target("bob", "B") { b.bundle() }), "yes")
        val m2 = E2E3P.encryptMessage(a, "A", listOf(E2E3P.Target("bob", "B") { b.bundle() }), "z".repeat(200))
        assertEquals(E2E3P.parseEnvelope(m)!!.body.size, E2E3P.parseEnvelope(m2)!!.body.size)
        val parts = m.substring(6).split('|')
        val meta = Json.parse(String(E2E3P.unb64(parts[0]))) as LinkedHashMap<String, Any?>
        meta.remove("p")
        val stripped = "[E2E3]" + E2E3P.b64(Json.stringify(meta).toByteArray()) + "|" + parts[1] + "|" + parts[2]
        try { E2E3P.decryptMessage(b, "B", "alice", stripped, a.ik); fail("stripped padding flag accepted") } catch (_: Exception) {}
        assertEquals("yes", E2E3P.decryptMessage(b, "B", "alice", m, a.ik))
        assertEquals("z".repeat(200), E2E3P.decryptMessage(b, "B", "alice", m2, a.ik))
        E2E3P.padOutgoing = false
    }

    @Test fun headerAadIsJsonStringifyExact() {
        // base64 has '/', which org.json would escape and JSON.stringify doesn't.
        val h = E2E3P.Header(Json.parse("""{"dh":"a/b+c=","pn":0,"n":12,"ek":"x/y"}""") as LinkedHashMap<String, Any?>)
        assertEquals("""{"dh":"a/b+c=","pn":0,"n":12,"ek":"x/y"}""", String(h.aad()))
        // Order is kept exactly as it arrived.
        val h2 = E2E3P.Header(Json.parse("""{"n":1,"dh":"q","pn":2}""") as LinkedHashMap<String, Any?>)
        assertEquals("""{"n":1,"dh":"q","pn":2}""", String(h2.aad()))
    }

    @Test fun base64MatchesJdk() {
        val r = java.util.Random(7)
        for (n in 0..70) {
            val b = ByteArray(n).also { r.nextBytes(it) }
            val s = java.util.Base64.getEncoder().encodeToString(b)
            assertEquals(s, E2E3P.b64(b))
            assertTrue(b.contentEquals(E2E3P.unb64(s)))
        }
    }

    @Test fun offCurvePointRefused() {
        val good = E2E3P.rawPub(E2E3P.generateKeyPair().public)
        val bad = good.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }
        try { E2E3P.pubFromRaw(bad); fail("off-curve point accepted") } catch (_: IllegalArgumentException) {}
    }

    @Test fun maxCascadeIsNotARatchetEnvelope() {
        assertFalse(E2E3P.isRatchetEnvelope("[E2E3]a|b|c|d"))
        assertTrue(E2E3P.isRatchetEnvelope("[E2E3]a|b|c"))
    }

    // ── Android → web ──

    @Test fun writeEnvelopeForWeb() {
        val carol = E2E3P.generateIdentity()
        val bundle = E2E3P.Bundle(
            E2E3P.unb64(v("bob", "identitySignPub")), E2E3P.unb64(v("bob", "identityDhPub")),
            E2E3P.unb64(v("bob", "signedPreKeyPub")), E2E3P.unb64(v("bob", "signedPreKeySig")),
            E2E3P.unb64(v("bob", "oneTimePreKeyPub")), v("bob", "oneTimePreKeyId"))
        val init = E2E3P.initiateSession(carol, bundle)
        val texts = listOf("from android, 1", "from android — ünïcödé ✓ 2", "3/3 + slashes/and=pad", "long ".repeat(1100))
        val wires = texts.map {
            E2E3P.sealEnvelope("carol-android-1",
                listOf(E2E3P.Recipient("bob-device-1", init.session, init.handshake)), it, null)
        }
        val out = linkedMapOf<String, Any?>(
            "from" to "carol-android-1", "to" to "bob-device-1",
            "carolIdentityDhPub" to E2E3P.b64(E2E3P.rawPub(carol.dh.public)),
            "messages" to texts.indices.map { linkedMapOf("wire" to wires[it], "plaintext" to texts[it]) },
        )
        File("build").mkdirs()
        File("build/e2e3-android-out.json").writeText(Json.stringify(out))
    }

    // ── Android ↔ Android through the manager ──

    private class MemStore(val id: E2E3P.Identity, spk: E2E3P.SignedPreKey) : E2E3P.Store {
        val spks = mutableListOf(spk.keyPair)
        val spkSig = spk.signature
        val opks = LinkedHashMap<String, KeyPair>()
        // Stored SERIALISED, so every load exercises the persistence format.
        val sessions = HashMap<String, String>()
        val self: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val pq = HashMap<String, ByteArray>()
        var pqLastId: String? = null
        override fun pqPreKey(id: String) = pq[id]
        override fun deletePqPreKey(id: String) { if (id != pqLastId) pq.remove(id) }
        override fun identity() = id
        override fun signedPreKeys() = spks.toList()
        override fun oneTimePreKey(id: String) = opks[id]
        override fun deleteOneTimePreKey(id: String) { opks.remove(id) }
        override fun load(peer: String) = sessions[peer]?.let { E2E3P.sessionStatesFromJson(it) } ?: mutableListOf()
        override fun save(peer: String, states: List<E2E3P.SessionState>) { sessions[peer] = E2E3P.sessionStatesToJson(states) }
        override fun selfKey() = self
        /** What the key log states for this device — what a receiver must be given. */
        val ik: E2E3P.PeerIdentity
            get() = E2E3P.PeerIdentity(E2E3P.b64(E2E3P.rawPub(id.dh.public)), E2E3P.b64(E2E3P.rawPub(id.sign.public)))

        fun bundle(): E2E3P.Bundle {
            val (oid, o) = opks.entries.first().let { it.key to it.value }
            return E2E3P.Bundle(E2E3P.rawPub(id.sign.public), E2E3P.rawPub(id.dh.public),
                E2E3P.rawPub(spks[0].public), spkSig, E2E3P.rawPub(o.public), oid)
        }
    }
    private fun device(): MemStore {
        val id = E2E3P.generateIdentity()
        return MemStore(id, E2E3P.generateSignedPreKey(id)).also { s ->
            repeat(5) { s.opks["o$it"] = E2E3P.generateKeyPair() }
        }
    }

    @Test fun conversationThroughManager() {
        val a = device(); val b = device()
        val toB = listOf(E2E3P.Target("bob", "B", { b.bundle() }))
        val toA = listOf(E2E3P.Target("alice", "A", { a.bundle() }))

        val m1 = E2E3P.encryptMessage(a, "A", toB, "hello")
        assertEquals("hello", E2E3P.decryptMessage(b, "B", "alice", m1, a.ik))
        assertEquals("sender reads own message via self-copy", "hello", E2E3P.decryptMessage(a, "A", "alice", m1, null))
        assertEquals(4, b.opks.size)

        // Ping-pong turns the DH ratchet repeatedly.
        for (i in 0 until 4) {
            val r = E2E3P.encryptMessage(b, "B", toA, "b$i")
            assertEquals("b$i", E2E3P.decryptMessage(a, "A", "bob", r, b.ik))
            val s = E2E3P.encryptMessage(a, "A", toB, "a$i")
            assertEquals("a$i", E2E3P.decryptMessage(b, "B", "alice", s, a.ik))
        }

        // Out of order.
        val burst = (0 until 4).map { E2E3P.encryptMessage(a, "A", toB, "x$it") }
        for (i in listOf(2, 0, 3, 1)) assertEquals("x$i", E2E3P.decryptMessage(b, "B", "alice", burst[i], a.ik))

        // Replaying a consumed message fails and does not corrupt the session.
        try { E2E3P.decryptMessage(b, "B", "alice", burst[0], a.ik); fail("replay accepted") } catch (_: Exception) {}
        val after = E2E3P.encryptMessage(a, "A", toB, "still fine")
        assertEquals("still fine", E2E3P.decryptMessage(b, "B", "alice", after, a.ik))

        // Forward secrecy: a stolen CURRENT session can't open an old message.
        val stolen = b.load("alice/A")
        val thief = device().also { it.sessions["alice/A"] = E2E3P.sessionStatesToJson(stolen) }
        try { E2E3P.decryptMessage(thief, "B", "alice", m1, a.ik); fail("old message readable from stolen state") } catch (_: Exception) {}
    }

    /**
     * A prekey message creates a session out of the identity it names. If that
     * identity is never checked, anyone who can place bytes on the wire — the
     * server included — forges a handshake "from" any device, and the forged
     * session is promoted and used for every reply. Mirrors section 8b of the
     * reference suite (server/src/e2e3.test.ts).
     */
    @Test fun forgedSenderIdentityRejected() {
        val alice = device(); val bob = device(); val mallory = device()

        // Mallory runs a genuine handshake under HER identity against Bob's
        // public bundle, then labels the envelope as coming from Alice's device.
        val init = E2E3P.initiateSession(mallory.id, bob.bundle())
        val forged = E2E3P.sealEnvelope("A", listOf(E2E3P.Recipient("B", init.session, init.handshake)), "I am Alice", null)

        val opksBefore = bob.opks.size
        try {
            E2E3P.decryptMessage(bob, "B", "alice", forged, alice.ik)
            fail("a forged handshake claiming another device was accepted")
        } catch (_: E2E3P.IdentityMismatch) { /* expected */ }
        assertTrue("no session state saved for the impersonated device", bob.sessions["alice/A"] == null)
        assertEquals("no one-time prekey consumed", opksBefore, bob.opks.size)

        // The genuine Alice still gets through, on a clean session.
        val real = E2E3P.encryptMessage(alice, "A", listOf(E2E3P.Target("bob", "B", { bob.bundle() })), "the real Alice")
        assertEquals("the real Alice", E2E3P.decryptMessage(bob, "B", "alice", real, alice.ik))

        // No verified record is a DIFFERENT condition from a mismatch.
        val c = device(); val d = device()
        val env = E2E3P.encryptMessage(c, "C", listOf(E2E3P.Target("dave", "D", { d.bundle() })), "before the log synced")
        try {
            E2E3P.decryptMessage(d, "D", "carol", env, null)
            fail("an unknown device was accepted")
        } catch (_: E2E3P.IdentityUnknown) { /* expected */ }
        assertEquals("nothing consumed while unknown", 5, d.opks.size)
        assertEquals("the same ciphertext opens once the log is known",
            "before the log synced", E2E3P.decryptMessage(d, "D", "carol", env, c.ik))
    }

    /**
     * The forged-identity vector from the reference. The whole envelope is
     * cryptographically valid, so without the sender check this DECRYPTS —
     * which is why the vector exists rather than only a locally built case.
     */
    @Test fun forgedIdentityVectorRefused() {
        val f = vectors["forgedIdentity"] as Map<String, Any?>
        val bob = E2E3P.Identity(kp("bob", "identitySign"), kp("bob", "identityDh"))
        val store = MemStore(bob, E2E3P.SignedPreKey(kp("bob", "signedPreKey"), E2E3P.unb64(v("bob", "signedPreKeySig"))))
        store.opks[v("bob", "oneTimePreKeyId")] = kp("bob", "oneTimePreKey")
        val wire = f["wire"] as String
        val me = f["recipientDeviceId"] as String
        val sender = f["senderUsername"] as String
        val expected = E2E3P.PeerIdentity(f["expectedIdentityDh"] as String)

        try {
            val got = E2E3P.decryptMessage(store, me, sender, wire, expected)
            fail("forged handshake DECRYPTED to: " + got)
        } catch (e: E2E3P.IdentityMismatch) { /* the only acceptable outcome */ }
        assertTrue("no session stored for the forged sender", store.sessions.isEmpty())
        assertEquals("no one-time prekey consumed", 1, store.opks.size)

        // With no verified identity the refusal must be a DIFFERENT one, so a
        // caller can tell "sync the key log and retry" from "this is an attack".
        try {
            E2E3P.decryptMessage(store, me, sender, wire, null)
            fail("an unknown identity must still refuse")
        } catch (e: E2E3P.IdentityUnknown) { /* expected */ }
        assertEquals(1, store.opks.size)
        assertTrue(store.sessions.isEmpty())
    }

    @Test fun tamperedHeaderRejected() {
        val a = device(); val b = device()
        val m = E2E3P.encryptMessage(a, "A", listOf(E2E3P.Target("bob", "B", { b.bundle() })), "secret")
        val p = E2E3P.parseEnvelope(m)!!
        val h = p.to["B"]!!.h.fields
        h["n"] = 5L
        val meta = linkedMapOf<String, Any?>("v" to 1, "from" to p.from, "to" to linkedMapOf("B" to linkedMapOf(
            "h" to h, "k" to p.to["B"]!!.k, "i" to p.to["B"]!!.i)))
        val parts = m.substring(6).split('|')
        val forged = "[E2E3]" + E2E3P.b64(Json.stringify(meta).toByteArray()) + "|" + parts[1] + "|" + parts[2]
        try { E2E3P.decryptMessage(b, "B", "alice", forged, a.ik); fail("tampered header accepted") } catch (_: Exception) {}
        assertEquals("secret", E2E3P.decryptMessage(b, "B", "alice", m, a.ik))
    }

    @Test fun securityCodeMatchesReference() {
        val f = listOf("../server/src/security-code-vectors.json", "server/src/security-code-vectors.json")
            .map { File(it) }.first { it.exists() }
        val v = Json.parse(f.readText()) as Map<String, Any?>
        fun account(key: String): Pair<String, List<E2E3P.AccountDevice>> {
            val a = v[key] as Map<String, Any?>
            return (a["username"] as String) to (a["devices"] as List<Map<String, Any?>>).map {
                E2E3P.AccountDevice(it["deviceId"] as String, it["publicKey"] as String?, it["ikSign"] as String?, it["ikDh"] as String?)
            }
        }
        val (au, ad) = account("alice")
        val (bu, bd) = account("bob")
        val fpA = E2E3P.accountFingerprint(au, ad)
        val fpB = E2E3P.accountFingerprint(bu, bd)
        assertEquals(v["aliceFingerprint"], fpA)
        assertEquals(v["bobFingerprint"], fpB)
        assertEquals(v["code"], E2E3P.securityCode(fpA, fpB))
        assertEquals(v["code"], E2E3P.securityCode(fpB, fpA))
        val extra = ad + E2E3P.AccountDevice("evil", "X", null, null)
        assertEquals(v["aliceWithExtraDevice"], E2E3P.accountFingerprint(au, extra))
        assertEquals(v["codeWithExtraDevice"], E2E3P.securityCode(E2E3P.accountFingerprint(au, extra), fpB))
        assertEquals(v["qr"], E2E3P.securityQr(au, bu, v["code"] as String))
        val scanned = E2E3P.parseSecurityQr(v["qr"] as String)!!
        assertEquals("alice", scanned.from); assertEquals("bob", scanned.to); assertEquals(v["code"], scanned.code)
        assertEquals(null, E2E3P.parseSecurityQr("alline-verify:1:a:b:123"))

        // v2 — 60 digits, no 16-bit ceiling, read before it is ever displayed.
        val v2 = v["v2"] as Map<String, Any?>
        assertEquals(v2["code"], E2E3P.securityCodeV2(au, fpA, bu, fpB))
        assertEquals(v2["code"], E2E3P.securityCodeV2(bu, fpB, au, fpA))
        assertEquals(v2["codeWithExtraDevice"], E2E3P.securityCodeV2(au, E2E3P.accountFingerprint(au, extra), bu, fpB))
        assertEquals(v2["qr"], E2E3P.securityQr(au, bu, v2["code"] as String))
        val s2 = E2E3P.parseSecurityQr(v2["qr"] as String)!!
        assertEquals(2, s2.version); assertEquals(v2["code"], s2.code)
        assertEquals(1, E2E3P.parseSecurityQr(v["qr"] as String)!!.version)
        assertEquals(v2["code"], E2E3P.securityCodeFor(2, au, fpA, bu, fpB))
        assertEquals(v["code"], E2E3P.securityCodeFor(1, au, fpA, bu, fpB))
        assertEquals(null, E2E3P.parseSecurityQr("alline-verify:2:a:b:" + v["code"]))
        assertFalse("display stays v1 until the rollout switch", E2E3P.securityCodeV2Displayed())
        assertEquals(v["code"], E2E3P.displaySecurityCode(au, fpA, bu, fpB))
    }

    @Test fun keyTransparencyMatchesReference() {
        val f = listOf("../server/src/kt-vectors.json", "server/src/kt-vectors.json").map { File(it) }.first { it.exists() }
        val v = Json.parse(f.readText()) as Map<String, Any?>
        val sth = KtVerify.verifySth(v["sth"] as String, v["sig"] as String, v["pinned"] as String)
        assertTrue("signed head verifies under the pinned key", sth != null)
        assertEquals(null, KtVerify.verifySth(v["sth"] as String, v["sig"] as String, KtVerify.PINNED.takeIf { it != v["pinned"] } ?: "AAAA"))
        val entries = v["entries"] as List<String>
        assertEquals("root recomputed from entries", v["root"], KtVerify.rootHex(entries.map { KtVerify.leafHash(it) }))
        val st = KtVerify.State()
        val got = KtVerify.replay(entries, st).map { "${it.seq}:${it.kind}:${it.dev}" }
        val want = (v["problems"] as List<Map<String, Any?>>).map { "${(it["seq"] as Number).toInt()}:${it["kind"]}:${it["dev"]}" }
        assertEquals("same problems as the reference verifier", want, got)
        val bob = (v["bobDevices"] as List<Map<String, Any?>>).map {
            E2E3P.AccountDevice(it["deviceId"] as String, it["publicKey"] as String?, it["ikSign"] as String?, it["ikDh"] as String?, it["pq"] == true)
        }
        assertEquals(v["bobMatches"], KtVerify.matches(st, "bob", bob))
        assertEquals(v["bobWithGhostMatches"], KtVerify.matches(st, "bob", bob + E2E3P.AccountDevice("GHOST", "x", null, null)))
    }

    @Test fun signatureRoundTrip() {
        val id = E2E3P.generateIdentity()
        val spk = E2E3P.generateSignedPreKey(id)
        assertEquals(64, spk.signature.size)
        assertTrue(E2E3P.verifySignedPreKey(E2E3P.rawPub(id.sign.public), E2E3P.rawPub(spk.keyPair.public), spk.signature))
        val other = E2E3P.generateIdentity()
        assertFalse(E2E3P.verifySignedPreKey(E2E3P.rawPub(other.sign.public), E2E3P.rawPub(spk.keyPair.public), spk.signature))
        assertNotEquals(0, spk.signature.size)
    }
}
