package com.alline.chat

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * E2E3 — forward-secret messaging (X3DH + Double Ratchet on P-256).
 *
 * A port of server/src/e2e3.ts, which is the reference implementation: it
 * generates the frozen test vectors and is what the web client ships. This file
 * is checked against those vectors (E2E3ProtocolTest), and the reverse direction
 * — web reading what this file writes — is checked too. Where the two could
 * silently disagree, the TypeScript wins and this file follows it:
 *
 *  • The ratchet AAD is `JSON.stringify(header)`. That is BYTE-exact: key order
 *    as it appeared on the wire, no `\/` escaping. Android's org.json escapes
 *    `/` (every base64 string has them), so this file carries its own small
 *    ordered JSON reader/writer instead.
 *  • WebCrypto ECDSA signatures are raw r‖s (64 bytes); Java's are DER.
 *  • Public keys travel as SEC1 uncompressed points (65 bytes).
 *
 * Pure JDK — no android.* imports — so the whole protocol runs in a plain JVM
 * unit test. The Android key store and networking live in E2E3Android.kt.
 *
 * NOTE: "[E2E3]" is also the tag of the older Maximum-encryption cascade
 * (E2EEncrypt.MARKER_MAX). The two never collide: a ratchet envelope has
 * exactly THREE '|'-separated parts, the cascade has four. [isRatchetEnvelope]
 * is the one place that decides.
 */
object E2E3P {
    const val TAG = "[E2E3]"
    const val SELF_MARK = "self"
    private const val INFO_ROOT = "AllineE2E3 v1 root"
    /** Hybrid handshakes derive the root under a different label (see e2e3.ts). */
    private const val INFO_ROOT_PQ = "AllineE2E3 v1 root pq"
    private const val PQ_SIG_PREFIX = "AllineE2E3 v1 pqkem|"
    private const val INFO_CHAIN = "AllineE2E3 v1 chain"
    private const val MAX_SKIP = 1000
    private const val MAX_STATES = 3

    private val rng = SecureRandom()

    fun isRatchetEnvelope(text: String?): Boolean {
        if (text == null || !text.startsWith(TAG)) return false
        return text.substring(TAG.length).split('|').size == 3
    }

    // ─── base64 (standard alphabet, padded — same as btoa) ──────────────────

    private const val ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val REV = IntArray(128) { -1 }.also { for (i in ALPHA.indices) it[ALPHA[i].code] = i }

    fun b64(b: ByteArray): String {
        val sb = StringBuilder((b.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < b.size) {
            val n = ((b[i].toInt() and 0xff) shl 16) or ((b[i + 1].toInt() and 0xff) shl 8) or (b[i + 2].toInt() and 0xff)
            sb.append(ALPHA[n ushr 18]).append(ALPHA[(n ushr 12) and 63]).append(ALPHA[(n ushr 6) and 63]).append(ALPHA[n and 63])
            i += 3
        }
        val rem = b.size - i
        if (rem == 1) {
            val n = (b[i].toInt() and 0xff) shl 16
            sb.append(ALPHA[n ushr 18]).append(ALPHA[(n ushr 12) and 63]).append("==")
        } else if (rem == 2) {
            val n = ((b[i].toInt() and 0xff) shl 16) or ((b[i + 1].toInt() and 0xff) shl 8)
            sb.append(ALPHA[n ushr 18]).append(ALPHA[(n ushr 12) and 63]).append(ALPHA[(n ushr 6) and 63]).append('=')
        }
        return sb.toString()
    }

    fun unb64(s: String): ByteArray {
        val clean = s.trimEnd('=')
        val out = java.io.ByteArrayOutputStream(clean.length * 3 / 4)
        var buf = 0
        var bits = 0
        for (c in clean) {
            val v = if (c.code < 128) REV[c.code] else -1
            require(v >= 0) { "invalid base64" }
            buf = (buf shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buf ushr bits) and 0xff)
            }
        }
        return out.toByteArray()
    }

    // ─── ordered JSON (just enough for envelopes and stored state) ──────────

    object Json {
        fun parse(s: String): Any? {
            val p = Parser(s)
            val v = p.value()
            p.ws()
            require(p.i == s.length) { "trailing data" }
            return v
        }

        fun stringify(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

        private fun write(sb: StringBuilder, v: Any?) {
            when (v) {
                null -> sb.append("null")
                is String -> str(sb, v)
                is Boolean -> sb.append(v)
                is Int, is Long -> sb.append(v.toString())
                is Double -> if (v == Math.floor(v) && !v.isInfinite() && Math.abs(v) < 1e15) sb.append(v.toLong()) else sb.append(v)
                is Map<*, *> -> {
                    sb.append('{')
                    var first = true
                    for ((k, x) in v) {
                        if (x == null) continue          // JSON.stringify drops undefined
                        if (!first) sb.append(',')
                        first = false
                        str(sb, k as String); sb.append(':'); write(sb, x)
                    }
                    sb.append('}')
                }
                is List<*> -> {
                    sb.append('[')
                    v.forEachIndexed { i, x -> if (i > 0) sb.append(','); write(sb, x) }
                    sb.append(']')
                }
                else -> throw IllegalArgumentException("unsupported JSON value")
            }
        }

        // Exactly JSON.stringify's escaping: quote, backslash, the named control
        // escapes, \u00XX for the rest below 0x20. Nothing else — not '/'.
        private fun str(sb: StringBuilder, s: String) {
            sb.append('"')
            for (c in s) {
                when (c) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\b' -> sb.append("\\b")
                    '\u000C' -> sb.append("\\f")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
                }
            }
            sb.append('"')
        }

        private class Parser(val s: String) {
            var i = 0
            fun ws() { while (i < s.length && s[i] in " \t\r\n") i++ }
            fun value(): Any? {
                ws()
                require(i < s.length) { "unexpected end" }
                return when (val c = s[i]) {
                    '{' -> obj()
                    '[' -> arr()
                    '"' -> string()
                    't' -> { expect("true"); true }
                    'f' -> { expect("false"); false }
                    'n' -> { expect("null"); null }
                    else -> if (c == '-' || c.isDigit()) num() else throw IllegalArgumentException("bad JSON")
                }
            }
            fun expect(w: String) { require(s.startsWith(w, i)) { "bad literal" }; i += w.length }
            fun obj(): LinkedHashMap<String, Any?> {
                val m = LinkedHashMap<String, Any?>()
                i++; ws()
                if (s[i] == '}') { i++; return m }
                while (true) {
                    ws(); val k = string(); ws()
                    require(s[i] == ':'); i++
                    m[k] = value(); ws()
                    if (s[i] == ',') { i++; continue }
                    require(s[i] == '}'); i++; return m
                }
            }
            fun arr(): ArrayList<Any?> {
                val a = ArrayList<Any?>()
                i++; ws()
                if (s[i] == ']') { i++; return a }
                while (true) {
                    a.add(value()); ws()
                    if (s[i] == ',') { i++; continue }
                    require(s[i] == ']'); i++; return a
                }
            }
            fun string(): String {
                require(s[i] == '"'); i++
                val sb = StringBuilder()
                while (true) {
                    val c = s[i++]
                    when {
                        c == '"' -> return sb.toString()
                        c == '\\' -> {
                            when (val e = s[i++]) {
                                '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                                'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                                'r' -> sb.append('\r'); 't' -> sb.append('\t')
                                'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                                else -> throw IllegalArgumentException("bad escape $e")
                            }
                        }
                        else -> sb.append(c)
                    }
                }
            }
            fun num(): Any {
                val start = i
                if (s[i] == '-') i++
                while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
                val t = s.substring(start, i)
                return t.toLongOrNull() ?: t.toDouble()
            }
        }
    }

    // ─── P-256 ──────────────────────────────────────────────────────────────

    private val P256: ECParameterSpec by lazy {
        val g = KeyPairGenerator.getInstance("EC")
        g.initialize(ECGenParameterSpec("secp256r1"))
        (g.generateKeyPair().public as ECPublicKey).params
    }
    private val CURVE_P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    private val CURVE_B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)

    fun generateKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), rng) }.generateKeyPair()

    private fun fixed32(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return when {
            b.size == 32 -> b
            b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
            else -> ByteArray(32 - b.size) + b
        }
    }

    /** SEC1 uncompressed point: 0x04 ‖ X ‖ Y. */
    fun rawPub(k: PublicKey): ByteArray {
        val w = (k as ECPublicKey).w
        return byteArrayOf(4) + fixed32(w.affineX) + fixed32(w.affineY)
    }

    /**
     * Import a peer's public point, refusing anything not on P-256. Every
     * public key here comes from the network; an off-curve point is the
     * classic invalid-curve attack on ECDH, so this is checked explicitly
     * rather than trusted to whichever provider the phone happens to have.
     */
    fun pubFromRaw(raw: ByteArray): PublicKey {
        require(raw.size == 65 && raw[0] == 4.toByte()) { "E2E3: not an uncompressed P-256 point" }
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        require(x < CURVE_P && y < CURVE_P) { "E2E3: point out of range" }
        val lhs = y.multiply(y).mod(CURVE_P)
        val rhs = x.pow(3).subtract(x.multiply(BigInteger.valueOf(3))).add(CURVE_B).mod(CURVE_P)
        require(lhs == rhs) { "E2E3: point is not on P-256" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), P256))
    }

    fun privFromPkcs8(der: ByteArray): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(der))

    fun keyPairFrom(pkcs8: ByteArray, raw: ByteArray): KeyPair = KeyPair(pubFromRaw(raw), privFromPkcs8(pkcs8))

    private fun ecdh(priv: PrivateKey, theirRaw: ByteArray): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pubFromRaw(theirRaw), true)
        val s = ka.generateSecret()
        return if (s.size == 32) s else fixed32(BigInteger(1, s))
    }

    // ECDSA: WebCrypto speaks raw r‖s, Java speaks DER.
    private fun derToRaw(der: ByteArray): ByteArray {
        var i = 2
        if (der[1].toInt() and 0x80 != 0) i = 2 + (der[1].toInt() and 0x7f)
        require(der[i] == 0x02.toByte())
        val rLen = der[i + 1].toInt() and 0xff
        val r = BigInteger(1, der.copyOfRange(i + 2, i + 2 + rLen))
        i += 2 + rLen
        require(der[i] == 0x02.toByte())
        val sLen = der[i + 1].toInt() and 0xff
        val s = BigInteger(1, der.copyOfRange(i + 2, i + 2 + sLen))
        return fixed32(r) + fixed32(s)
    }
    private fun rawToDer(raw: ByteArray): ByteArray {
        require(raw.size == 64) { "E2E3: signature must be 64 bytes" }
        fun int(b: ByteArray): ByteArray {
            val v = BigInteger(1, b).toByteArray()      // minimal, with a sign byte if needed
            return byteArrayOf(0x02, v.size.toByte()) + v
        }
        val body = int(raw.copyOfRange(0, 32)) + int(raw.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    fun sign(priv: PrivateKey, data: ByteArray): ByteArray {
        val s = Signature.getInstance("SHA256withECDSA")
        s.initSign(priv)
        s.update(data)
        return derToRaw(s.sign())
    }

    fun verifySignedPreKey(identitySignPub: ByteArray, spkPub: ByteArray, sig: ByteArray): Boolean = try {
        val s = Signature.getInstance("SHA256withECDSA")
        s.initVerify(pubFromRaw(identitySignPub))
        s.update(spkPub)
        s.verify(rawToDer(sig))
    } catch (_: Exception) { false }

    // ─── KDFs / AEAD ────────────────────────────────────────────────────────

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, len: Int): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var c = 1
        while (out.size() < len) {
            t = hmac(prk, t + info.toByteArray(Charsets.UTF_8) + byteArrayOf(c.toByte()))
            out.write(t)
            c++
        }
        return out.toByteArray().copyOf(len)
    }

    private class Step(val messageKey: ByteArray, val nextChain: ByteArray)
    private fun chainStep(ck: ByteArray) = Step(hmac(ck, byteArrayOf(1)), hmac(ck, byteArrayOf(2)))

    fun randomBytes(n: Int) = ByteArray(n).also { rng.nextBytes(it) }

    fun gcmEncrypt(key: SecretKey, iv: ByteArray, aad: ByteArray, pt: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)); updateAAD(aad); doFinal(pt)
        }
    fun gcmDecrypt(key: SecretKey, iv: ByteArray, aad: ByteArray, ct: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)); updateAAD(aad); doFinal(ct)
        }
    private fun aes(k: ByteArray): SecretKey = SecretKeySpec(k, "AES")

    // ─── Types ──────────────────────────────────────────────────────────────

    class Identity(val sign: KeyPair, val dh: KeyPair)

    class Bundle(
        val identitySignPub: ByteArray,
        val identityDhPub: ByteArray,
        val signedPreKeyPub: ByteArray,
        val signedPreKeySig: ByteArray,
        val oneTimePreKeyPub: ByteArray? = null,
        val oneTimePreKeyId: String? = null,
        /** ML-KEM-768 prekey (one-time or last-resort), signed by the identity. */
        val pqPreKeyPub: ByteArray? = null,
        val pqPreKeyId: String? = null,
        val pqPreKeySig: ByteArray? = null,
    )

    // ─── Post-quantum: ML-KEM-768 (FIPS 203) via BouncyCastle ───────────────
    // Private KEM keys travel as their 64-byte seed (d‖z) — the form the web
    // (noble), iOS (CryptoKit) and Windows (CNG) all share.

    object Kem {
        private val params = org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters.ml_kem_768
        fun publicFromSeed(seed: ByteArray): ByteArray =
            org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters(params, seed).publicKey
        /** (ciphertext, shared secret) */
        fun encapsulate(pub: ByteArray): Pair<ByteArray, ByteArray> {
            val pk = org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters(params, pub)
            val r = org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator(rng).generateEncapsulated(pk)
            return r.encapsulation to r.secret
        }
        fun decapsulate(ct: ByteArray, seed: ByteArray): ByteArray =
            org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor(
                org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters(params, seed)
            ).extractSecret(ct)
    }

    class PqPreKey(val id: String, val seed: ByteArray, val pub: ByteArray, val sig: ByteArray)

    private fun pqSigMessage(id: String, pub: ByteArray) = (PQ_SIG_PREFIX + id + "|").toByteArray(Charsets.UTF_8) + pub

    fun generatePqPreKey(identity: Identity, id: String): PqPreKey {
        val seed = randomBytes(64)
        val pub = Kem.publicFromSeed(seed)
        return PqPreKey(id, seed, pub, sign(identity.sign.private, pqSigMessage(id, pub)))
    }

    fun verifyPqPreKey(identitySignPub: ByteArray, id: String, pub: ByteArray, sig: ByteArray): Boolean =
        verifySignedPreKey(identitySignPub, pqSigMessage(id, pub), sig)

    class Session(
        var rootKey: ByteArray,
        var sendChain: ByteArray?,
        var recvChain: ByteArray?,
        var ratchet: KeyPair,
        var theirRatchetPub: ByteArray?,
        var sendN: Int = 0,
        var recvN: Int = 0,
        var prevSendN: Int = 0,
        val skipped: LinkedHashMap<String, ByteArray> = LinkedHashMap(),
    ) {
        fun copy() = Session(
            rootKey.copyOf(), sendChain?.copyOf(), recvChain?.copyOf(), ratchet,
            theirRatchetPub?.copyOf(), sendN, recvN, prevSendN,
            LinkedHashMap<String, ByteArray>().also { m -> skipped.forEach { (k, v) -> m[k] = v.copyOf() } },
        )
    }

    /**
     * A message header, kept as an ORDERED map. The AAD is its exact JSON, so a
     * header parsed off the wire must be re-serialised in the order it arrived.
     */
    class Header(val fields: LinkedHashMap<String, Any?>) {
        val dh: String get() = fields["dh"] as String
        val pn: Int get() = (fields["pn"] as Number).toInt()
        val n: Int get() = (fields["n"] as Number).toInt()
        val ek: String? get() = fields["ek"] as String?
        val ik: String? get() = fields["ik"] as String?
        val ok: String? get() = fields["ok"] as String?
        val kid: String? get() = fields["kid"] as String?
        val kc: String? get() = fields["kc"] as String?
        fun aad(): ByteArray = Json.stringify(fields).toByteArray(Charsets.UTF_8)
    }

    /** Handshake fields carried until the peer replies: ek, ik, ok, kid, kc (the last three optional). */
    class Handshake(val ek: String, val ik: String, val ok: String?, val kid: String? = null, val kc: String? = null)

    class SessionState(var session: Session, val ek: String? = null, var pending: Handshake? = null)

    interface Store {
        fun identity(): Identity
        /** Current signed prekey first, then the previous one. */
        fun signedPreKeys(): List<KeyPair>
        fun oneTimePreKey(id: String): KeyPair?
        fun deleteOneTimePreKey(id: String)
        fun load(peer: String): MutableList<SessionState>
        fun save(peer: String, states: List<SessionState>)
        fun selfKey(): SecretKey?
        /** Post-quantum: the 64-byte seed of an ML-KEM prekey, by id. */
        fun pqPreKey(id: String): ByteArray? = null
        /** After a handshake using it succeeds. One-time keys go; the last-resort key stays. */
        fun deletePqPreKey(id: String) {}
    }

    fun peerKey(username: String, deviceId: String) = username.lowercase() + "/" + deviceId

    // ─── Key material ───────────────────────────────────────────────────────

    fun generateIdentity() = Identity(generateKeyPair(), generateKeyPair())

    class SignedPreKey(val keyPair: KeyPair, val signature: ByteArray)
    fun generateSignedPreKey(id: Identity): SignedPreKey {
        val kp = generateKeyPair()
        return SignedPreKey(kp, sign(id.sign.private, rawPub(kp.public)))
    }

    // ─── X3DH ───────────────────────────────────────────────────────────────

    class Initiated(val session: Session, val handshake: Handshake)

    fun initiateSession(me: Identity, b: Bundle): Initiated {
        require(verifySignedPreKey(b.identitySignPub, b.signedPreKeyPub, b.signedPreKeySig)) {
            "E2E3: signed prekey signature does not verify — refusing session"
        }
        val ek = generateKeyPair()
        val parts = mutableListOf(
            ecdh(me.dh.private, b.signedPreKeyPub),
            ecdh(ek.private, b.identityDhPub),
            ecdh(ek.private, b.signedPreKeyPub),
        )
        b.oneTimePreKeyPub?.let { parts += ecdh(ek.private, it) }
        // Hybrid: encapsulate to their ML-KEM prekey and mix the secret in, so
        // breaking this session needs P-256 AND ML-KEM-768 broken. A prekey
        // whose signature fails is refused, never quietly skipped.
        var rootInfo = INFO_ROOT
        var kid: String? = null
        var kc: String? = null
        val pqPub = b.pqPreKeyPub
        val pqId = b.pqPreKeyId
        val pqSig = b.pqPreKeySig
        if (pqPub != null && pqId != null && pqSig != null) {
            require(verifyPqPreKey(b.identitySignPub, pqId, pqPub, pqSig)) {
                "E2E3: post-quantum prekey signature does not verify — refusing session"
            }
            val (ct, ss) = Kem.encapsulate(pqPub)
            parts += ss
            rootInfo = INFO_ROOT_PQ
            kid = pqId
            kc = b64(ct)
        }
        val sk = hkdf(parts.reduce { a, x -> a + x }, ByteArray(32), rootInfo, 32)

        val ratchet = generateKeyPair()
        val derived = hkdf(ecdh(ratchet.private, b.signedPreKeyPub), sk, INFO_CHAIN, 64)
        val s = Session(
            rootKey = derived.copyOfRange(0, 32),
            sendChain = derived.copyOfRange(32, 64),
            recvChain = null,
            ratchet = ratchet,
            theirRatchetPub = b.signedPreKeyPub,
        )
        return Initiated(s, Handshake(b64(rawPub(ek.public)), b64(rawPub(me.dh.public)), b.oneTimePreKeyId, kid, kc))
    }

    fun receiveSession(me: Identity, spk: KeyPair, opk: KeyPair?, h: Header, pqSeed: ByteArray? = null): Session {
        val ekB64 = h.ek ?: throw IllegalStateException("E2E3: first message is missing handshake keys")
        val ikB64 = h.ik ?: throw IllegalStateException("E2E3: first message is missing handshake keys")
        val ekPub = unb64(ekB64)
        val parts = mutableListOf(
            ecdh(spk.private, unb64(ikB64)),
            ecdh(me.dh.private, ekPub),
            ecdh(spk.private, ekPub),
        )
        opk?.let { parts += ecdh(it.private, ekPub) }
        var rootInfo = INFO_ROOT
        h.kc?.let { kc ->
            val seed = pqSeed ?: throw IllegalStateException("E2E3: post-quantum handshake, but no matching ML-KEM key here")
            parts += Kem.decapsulate(unb64(kc), seed)
            rootInfo = INFO_ROOT_PQ
        }
        val sk = hkdf(parts.reduce { a, x -> a + x }, ByteArray(32), rootInfo, 32)
        return Session(rootKey = sk, sendChain = null, recvChain = null, ratchet = spk, theirRatchetPub = null)
    }

    // ─── Double Ratchet ─────────────────────────────────────────────────────

    private fun dhRatchet(s: Session, theirPub: ByteArray) {
        s.prevSendN = s.sendN
        s.sendN = 0
        s.recvN = 0
        s.theirRatchetPub = theirPub
        var d = hkdf(ecdh(s.ratchet.private, theirPub), s.rootKey, INFO_CHAIN, 64)
        s.rootKey = d.copyOfRange(0, 32)
        s.recvChain = d.copyOfRange(32, 64)
        s.ratchet = generateKeyPair()
        d = hkdf(ecdh(s.ratchet.private, theirPub), s.rootKey, INFO_CHAIN, 64)
        s.rootKey = d.copyOfRange(0, 32)
        s.sendChain = d.copyOfRange(32, 64)
    }

    private fun skipTo(s: Session, until: Int) {
        val rc0 = s.recvChain ?: return
        require(until - s.recvN <= MAX_SKIP) { "E2E3: refusing to skip ${until - s.recvN} messages" }
        val pub = s.theirRatchetPub?.let { b64(it) } ?: ""
        var rc = rc0
        while (s.recvN < until) {
            val st = chainStep(rc)
            s.skipped["$pub:${s.recvN}"] = st.messageKey
            rc = st.nextChain
            s.recvN++
        }
        s.recvChain = rc
        while (s.skipped.size > MAX_SKIP) s.skipped.remove(s.skipped.keys.first())
    }

    class Sealed(val header: Header, val ciphertext: ByteArray, val iv: ByteArray)

    fun ratchetEncrypt(s: Session, plaintext: String, hs: Handshake?): Sealed {
        val sc = s.sendChain ?: throw IllegalStateException("E2E3: no sending chain — session not established")
        val st = chainStep(sc)
        s.sendChain = st.nextChain
        // Field order is the reference's: dh, pn, n, then ek, ik, ok.
        val f = LinkedHashMap<String, Any?>()
        f["dh"] = b64(rawPub(s.ratchet.public))
        f["pn"] = s.prevSendN
        f["n"] = s.sendN
        if (hs != null) {
            f["ek"] = hs.ek
            f["ik"] = hs.ik
            if (hs.ok != null) f["ok"] = hs.ok
            if (hs.kid != null) f["kid"] = hs.kid
            if (hs.kc != null) f["kc"] = hs.kc
        }
        val header = Header(f)
        s.sendN++
        val iv = randomBytes(12)
        val ct = gcmEncrypt(aes(st.messageKey), iv, header.aad(), plaintext.toByteArray(Charsets.UTF_8))
        st.messageKey.fill(0)
        return Sealed(header, ct, iv)
    }

    fun ratchetDecrypt(s: Session, h: Header, ct: ByteArray, iv: ByteArray): String {
        val theirPub = unb64(h.dh)
        val cacheKey = h.dh + ":" + h.n
        s.skipped.remove(cacheKey)?.let { return openMessage(it, h, ct, iv) }
        val cur = s.theirRatchetPub
        if (cur == null || !java.security.MessageDigest.isEqual(theirPub, cur)) {
            if (s.recvChain != null) skipTo(s, h.pn)
            dhRatchet(s, theirPub)
        }
        skipTo(s, h.n)
        val rc = s.recvChain ?: throw IllegalStateException("E2E3: no receiving chain")
        val st = chainStep(rc)
        s.recvChain = st.nextChain
        s.recvN++
        return openMessage(st.messageKey, h, ct, iv)
    }

    private fun openMessage(mk: ByteArray, h: Header, ct: ByteArray, iv: ByteArray): String {
        try {
            return String(gcmDecrypt(aes(mk), iv, h.aad(), ct), Charsets.UTF_8)
        } finally { mk.fill(0) }
    }

    // ─── Envelope ───────────────────────────────────────────────────────────
    //   [E2E3]<b64(JSON meta)>|<bodyCt>|<bodyIv>
    //   meta = { v: 1, from: <deviceId>, p: 1, to: { <deviceId>: { h, k, i } } }
    //   p = 1: the body is length-padded (padBody) and uses the padded AAD, so
    //   the flag can't be stripped or added without the body failing to open.

    class Entry(val h: Header, val k: String, val i: String)
    class Parsed(val from: String, val to: Map<String, Entry>, val body: ByteArray, val bodyIv: ByteArray, val padded: Boolean = false)

    private fun bodyAad(from: String, padded: Boolean = false) =
        ((if (padded) "AllineE2E3 padded body|" else "AllineE2E3 body|") + from).toByteArray(Charsets.UTF_8)

    // ─── Length padding (same rule as the reference; see e2e3.ts) ───────────
    //   [4-byte BE length][plaintext][zeros], total = paddedSize(4 + length):
    //   ≤256 → 256; ≤4096 → next power of two; above → Padmé.

    const val PAD_MIN = 256
    const val PAD_POW2_MAX = 4096

    /** Rollout switch (see e2e3.ts): every client reads padded bodies before any sends them. */
    @Volatile var padOutgoing = false

    fun paddedSize(n: Int): Int {
        if (n <= PAD_MIN) return PAD_MIN
        if (n <= PAD_POW2_MAX) { var s = PAD_MIN; while (s < n) s *= 2; return s }
        val e = 31 - Integer.numberOfLeadingZeros(n)
        val sBits = (31 - Integer.numberOfLeadingZeros(e)) + 1
        val mask = (1L shl (e - sBits)) - 1
        return (((n + mask) / (mask + 1)) * (mask + 1)).toInt()
    }

    fun padBody(plain: ByteArray): ByteArray {
        val out = ByteArray(paddedSize(4 + plain.size))
        out[0] = (plain.size ushr 24).toByte()
        out[1] = (plain.size ushr 16).toByte()
        out[2] = (plain.size ushr 8).toByte()
        out[3] = plain.size.toByte()
        System.arraycopy(plain, 0, out, 4, plain.size)
        return out
    }

    fun unpadBody(padded: ByteArray): ByteArray {
        require(padded.size >= 4) { "E2E3: padded body too short" }
        val n = ((padded[0].toLong() and 0xff) shl 24) or ((padded[1].toLong() and 0xff) shl 16) or
            ((padded[2].toLong() and 0xff) shl 8) or (padded[3].toLong() and 0xff)
        require(n <= padded.size - 4) { "E2E3: padded length out of range" }
        require(padded.size == paddedSize(4 + n.toInt())) { "E2E3: padded size is not the bucket for its length" }
        for (i in 4 + n.toInt() until padded.size) require(padded[i].toInt() == 0) { "E2E3: padding is not zeros" }
        return padded.copyOfRange(4, 4 + n.toInt())
    }

    @Suppress("UNCHECKED_CAST")
    fun parseEnvelope(text: String): Parsed? {
        if (!isRatchetEnvelope(text)) return null
        val parts = text.substring(TAG.length).split('|')
        return try {
            val meta = Json.parse(String(unb64(parts[0]), Charsets.UTF_8)) as Map<String, Any?>
            if ((meta["v"] as? Number)?.toInt() != 1) return null
            val from = meta["from"] as? String ?: return null
            val pRaw = meta["p"]
            if (pRaw != null && (pRaw as? Number)?.toInt() != 1) return null
            val toRaw = meta["to"] as? Map<String, Any?> ?: return null
            val to = LinkedHashMap<String, Entry>()
            for ((dev, e) in toRaw) {
                val m = e as Map<String, Any?>
                to[dev] = Entry(Header(m["h"] as LinkedHashMap<String, Any?>), m["k"] as String, m["i"] as String)
            }
            Parsed(from, to, unb64(parts[1]), unb64(parts[2]), pRaw != null)
        } catch (_: Exception) { null }
    }

    class Recipient(val deviceId: String, val session: Session, val handshake: Handshake?)

    fun sealEnvelope(from: String, recipients: List<Recipient>, plaintext: String, selfKey: SecretKey?, pad: Boolean = true): String {
        require(recipients.isNotEmpty()) { "E2E3: no recipients" }
        val k = randomBytes(32)
        val bodyIv = randomBytes(12)
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        val body = gcmEncrypt(aes(k), bodyIv, bodyAad(from, pad), if (pad) padBody(plainBytes) else plainBytes)
        val kB64 = b64(k)
        val to = LinkedHashMap<String, Any?>()
        for (r in recipients) {
            val s = ratchetEncrypt(r.session, kB64, r.handshake)
            to[r.deviceId] = linkedMapOf("h" to s.header.fields, "k" to b64(s.ciphertext), "i" to b64(s.iv))
        }
        if (selfKey != null) {
            val iv = randomBytes(12)
            val ct = gcmEncrypt(selfKey, iv, bodyAad(from), k)
            to[from] = linkedMapOf(
                "h" to linkedMapOf<String, Any?>("dh" to SELF_MARK, "pn" to 0, "n" to 0),
                "k" to b64(ct), "i" to b64(iv),
            )
        }
        k.fill(0)
        val meta = linkedMapOf<String, Any?>("v" to 1, "from" to from)
        if (pad) meta["p"] = 1
        meta["to"] = to
        return TAG + b64(Json.stringify(meta).toByteArray(Charsets.UTF_8)) + "|" + b64(body) + "|" + b64(bodyIv)
    }

    private fun openBody(p: Parsed, k: ByteArray): String = try {
        val pt = gcmDecrypt(aes(k), p.bodyIv, bodyAad(p.from, p.padded), p.body)
        String(if (p.padded) unpadBody(pt) else pt, Charsets.UTF_8)
    } finally { k.fill(0) }

    fun openSelfCopy(p: Parsed, myDeviceId: String, selfKey: SecretKey): String {
        val e = p.to[myDeviceId]
        require(e != null && e.h.dh == SELF_MARK && p.from == myDeviceId) { "E2E3: no self-copy for this device" }
        return openBody(p, gcmDecrypt(selfKey, unb64(e.i), bodyAad(myDeviceId), unb64(e.k)))
    }

    fun openEnvelope(p: Parsed, myDeviceId: String, s: Session): String {
        val e = p.to[myDeviceId] ?: throw IllegalStateException("E2E3: message is not addressed to this device")
        val kB64 = ratchetDecrypt(s, e.h, unb64(e.k), unb64(e.i))
        return openBody(p, unb64(kB64))
    }

    // ─── Session manager (same rules as the reference; see e2e3.ts) ─────────

    class Target(val username: String, val deviceId: String, val bundle: () -> Bundle)

    fun encryptMessage(store: Store, myDeviceId: String, targets: List<Target>, plaintext: String): String {
        val me = store.identity()
        val recipients = ArrayList<Recipient>()
        val commits = ArrayList<Pair<String, MutableList<SessionState>>>()
        for (t in targets) {
            if (t.deviceId == myDeviceId) continue
            val peer = peerKey(t.username, t.deviceId)
            val states = store.load(peer)
            var state = states.firstOrNull()
            if (state == null || state.session.sendChain == null) {
                val init = initiateSession(me, t.bundle())
                state = SessionState(init.session, init.handshake.ek, init.handshake)
                states.add(0, state)
            }
            recipients += Recipient(t.deviceId, state.session, state.pending)
            commits += peer to states
        }
        val env = sealEnvelope(myDeviceId, recipients, plaintext, store.selfKey(), padOutgoing)
        for ((peer, states) in commits) store.save(peer, states.take(MAX_STATES))
        return env
    }

    /**
     * The identity keys the KEY TRANSPARENCY LOG states for one device (base64,
     * the `ikd` / `iks` of a log entry). [dh] is what a prekey header's `ik`
     * must equal. [sign] is carried for completeness and is NOT compared —
     * nothing in the handshake transmits a signing key.
     */
    class PeerIdentity(val dh: String, val sign: String? = null)

    /** No verified log record for the sending device: sync and retry, don't fail the message. */
    class IdentityUnknown(message: String) : IllegalStateException(message)
    /** The handshake names an identity the log does not state for that device. Hostile. */
    class IdentityMismatch(message: String) : IllegalStateException(message)

    /**
     * Authenticate the device a prekey message claims to come from.
     *
     * Without this, decryptMessage builds a session out of whatever identity
     * the header names, so anyone who can place bytes on the wire — the server
     * included — forges a handshake "from" any device, and that forged session
     * is promoted to states[0] and used for every reply. Nothing that mutates
     * state may run before this returns.
     */
    private fun assertSenderIdentity(expected: PeerIdentity?, headerIk: String, user: String, deviceId: String) {
        val who = user.lowercase() + "/" + deviceId
        if (expected == null || expected.dh.isEmpty()) {
            throw IdentityUnknown("E2E3: no verified identity for $who — sync the key log and retry")
        }
        val got = try { unb64(headerIk) } catch (_: Exception) {
            throw IdentityMismatch("E2E3: identity key for $who is malformed")
        }
        val want = try { unb64(expected.dh) } catch (_: Exception) {
            throw IdentityMismatch("E2E3: identity key for $who is malformed")
        }
        if (!java.security.MessageDigest.isEqual(got, want)) {
            throw IdentityMismatch("E2E3: handshake identity for $who is not the one the key log states")
        }
    }

    /**
     * @param expected what the VERIFIED key-transparency state says the sending
     *   device's identity keys are. Required: a prekey message creates a session
     *   out of the identity it names. Null throws [IdentityUnknown], which the
     *   caller treats as "sync the log and retry", keeping the message pending.
     *
     *   MUST NOT come from the server-served device list — that list is exactly
     *   what a hostile server controls.
     */
    fun decryptMessage(
        store: Store, myDeviceId: String, senderUsername: String, text: String, expected: PeerIdentity?
    ): String {
        val p = parseEnvelope(text) ?: throw IllegalStateException("E2E3: not an E2E3 envelope")
        val entry = p.to[myDeviceId] ?: throw IllegalStateException("E2E3: message is not addressed to this device")

        if (p.from == myDeviceId && entry.h.dh == SELF_MARK) {
            val sk = store.selfKey() ?: throw IllegalStateException("E2E3: this device has lost its self-copy key")
            return openSelfCopy(p, myDeviceId, sk)
        }

        val peer = peerKey(senderUsername, p.from)
        val states = store.load(peer)
        for (i in states.indices) {
            val trial = states[i].session.copy()
            try {
                val pt = openEnvelope(p, myDeviceId, trial)
                val hit = SessionState(trial, states[i].ek, null)
                states.removeAt(i)
                states.add(0, hit)
                store.save(peer, states.take(MAX_STATES))
                return pt
            } catch (_: Exception) { /* not this one */ }
        }

        val h = entry.h
        val ek = h.ek
        val ik = h.ik
        if (ek == null || ik == null) throw IllegalStateException("E2E3: no session can decrypt this message")

        // Authenticate the sender BEFORE anything is built from their handshake.
        // Everything below is state-changing — a session, a saved state, a
        // consumed one-time or ML-KEM prekey — and none of it may happen for an
        // identity the key log does not state.
        assertSenderIdentity(expected, ik, senderUsername, p.from)

        if (states.any { it.ek == ek }) throw IllegalStateException("E2E3: duplicate of a message this device has already consumed")

        val me = store.identity()
        val okId = h.ok
        val opk = okId?.let { store.oneTimePreKey(it) }
        if (okId != null && opk == null) throw IllegalStateException("E2E3: one-time prekey $okId is no longer held")
        var pqSeed: ByteArray? = null
        if (h.kc != null) {
            pqSeed = h.kid?.let { store.pqPreKey(it) }
                ?: throw IllegalStateException("E2E3: post-quantum prekey ${h.kid} is not held")
        }

        for (spk in store.signedPreKeys()) {
            val s = receiveSession(me, spk, opk, h, pqSeed)
            try {
                val pt = openEnvelope(p, myDeviceId, s)
                if (okId != null) store.deleteOneTimePreKey(okId)
                h.kid?.let { store.deletePqPreKey(it) }
                states.add(0, SessionState(s, ek, null))
                store.save(peer, states.take(MAX_STATES))
                return pt
            } catch (_: Exception) { /* try the previous signed prekey */ }
        }
        throw IllegalStateException("E2E3: could not establish a session from this message")
    }

    // ─── Safety number ──────────────────────────────────────────────────────

    /**
     * Deprecated: no client displays it (the E2E3Android wrapper has no caller;
     * people compare the ACCOUNT security code). Kept unchanged only because its
     * output is frozen in e2e3-vectors.json. Same 16-bit-per-block weakness that
     * securityCodeV2 fixes.
     */
    fun safetyNumber(mineSign: ByteArray, mineDh: ByteArray, theirSign: ByteArray, theirDh: ByteArray): String {
        val a = b64(mineSign + mineDh)
        val b = b64(theirSign + theirDh)
        val joined = if (a < b) a + b else b + a
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(joined.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder()
        for (i in 0 until 6) {
            val n = (((d[i * 2].toInt() and 0xff) shl 8) or (d[i * 2 + 1].toInt() and 0xff)) % 100000
            sb.append(n.toString().padStart(5, '0'))
        }
        return sb.toString()
    }

    // ─── Security code (account level; see securityCode in e2e3.ts) ─────────
    //
    // Covers every trusted device on both accounts — id, RSA key, E2E3 keys —
    // so a device the server slips onto either account changes the code.

    /** pq: publishes ML-KEM prekeys (checked against the key log; not part of the security code). */
    class AccountDevice(val deviceId: String, val publicKey: String?, val ikSign: String?, val ikDh: String?, val pq: Boolean = false)

    private fun sha256(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
    private fun thirtyDigits(d: ByteArray): String {
        val sb = StringBuilder()
        for (i in 0 until 6) {
            val n = (((d[i * 2].toInt() and 0xff) shl 8) or (d[i * 2 + 1].toInt() and 0xff)) % 100000
            sb.append(n.toString().padStart(5, '0'))
        }
        return sb.toString()
    }

    /** SHA-256 hex over the account's sorted device lines. */
    fun accountFingerprint(username: String, devices: List<AccountDevice>): String {
        val lines = devices.map {
            listOf(it.deviceId, it.publicKey ?: "", it.ikSign ?: "", it.ikDh ?: "").joinToString("|")
        }.sorted()
        val text = "AllineSafety v1|" + username.lowercase() + "\n" + lines.joinToString("\n")
        return sha256(text).joinToString("") { "%02x".format(it) }
    }

    /** v1: the 30-digit code for two account fingerprints. Symmetric. Each block
     *  comes from 16 bits, so it never exceeds 65535 — see securityCodeV2. */
    fun securityCode(fpA: String, fpB: String): String =
        thirtyDigits(sha256(if (fpA < fpB) fpA + fpB else fpB + fpA))

    /** Thirty digits belonging to ONE account; each block is 40 bits mod 100000. */
    private fun accountDigits(fp: String): String {
        val d = sha256("AllineSafety v2|" + fp)
        val sb = StringBuilder()
        for (i in 0 until 6) {
            var n = 0L
            for (j in 0 until 5) n = n * 256 + (d[i * 5 + j].toInt() and 0xff)
            sb.append((n % 100000).toString().padStart(5, '0'))
        }
        return sb.toString()
    }

    /** v2: 60 digits, 30 per account, halves ordered by lowercase username (so a
     *  change on one side changes exactly one half, and it stays in place). */
    fun securityCodeV2(userA: String, fpA: String, userB: String, fpB: String): String {
        val first = userA.lowercase() < userB.lowercase()
        return accountDigits(if (first) fpA else fpB) + accountDigits(if (first) fpB else fpA)
    }

    /**
     * Which code is DISPLAYED. Reading both is always on; showing v2 waits until
     * every client can compare it, or two people on different versions would see
     * different digits. Same rollout as setPadOutgoing.
     */
    @Volatile private var displayCodeV2 = false
    fun setSecurityCodeV2(on: Boolean) { displayCodeV2 = on }
    fun securityCodeV2Displayed() = displayCodeV2

    fun displaySecurityCode(userA: String, fpA: String, userB: String, fpB: String): String =
        if (displayCodeV2) securityCodeV2(userA, fpA, userB, fpB) else securityCode(fpA, fpB)

    /** The same version of the code a scanned QR carries, for comparison. */
    fun securityCodeFor(version: Int, userA: String, fpA: String, userB: String, fpB: String): String =
        if (version == 2) securityCodeV2(userA, fpA, userB, fpB) else securityCode(fpA, fpB)

    private const val QR_PREFIX = "alline-verify:1:"
    private const val QR_PREFIX_V2 = "alline-verify:2:"

    /** The QR's version follows the code's length: 30 digits v1, 60 digits v2. */
    fun securityQr(from: String, to: String, code: String) =
        (if (code.length == 60) QR_PREFIX_V2 else QR_PREFIX) + from.lowercase() + ":" + to.lowercase() + ":" + code

    class ScannedCode(val from: String, val to: String, val code: String, val version: Int = 1)

    fun parseSecurityQr(text: String): ScannedCode? {
        val version = when {
            text.startsWith(QR_PREFIX_V2) -> 2
            text.startsWith(QR_PREFIX) -> 1
            else -> return null
        }
        val p = text.substring((if (version == 2) QR_PREFIX_V2 else QR_PREFIX).length).split(':')
        val digits = if (version == 2) 60 else 30
        if (p.size != 3 || p[2].length != digits || !p[2].all { it in '0'..'9' }) return null
        return ScannedCode(p[0], p[1], p[2], version)
    }

    // ─── Persistence of a session (the Android store encrypts this at rest) ──

    fun sessionStatesToJson(states: List<SessionState>): String = Json.stringify(states.map { st ->
        val s = st.session
        linkedMapOf<String, Any?>(
            "rk" to b64(s.rootKey),
            "sc" to s.sendChain?.let { b64(it) },
            "rc" to s.recvChain?.let { b64(it) },
            "rpriv" to b64(s.ratchet.private.encoded),
            "rpub" to b64(rawPub(s.ratchet.public)),
            "trp" to s.theirRatchetPub?.let { b64(it) },
            "sn" to s.sendN, "rn" to s.recvN, "psn" to s.prevSendN,
            "sk" to s.skipped.map { (k, v) -> listOf(k, b64(v)) },
            "ek" to st.ek,
            "pend" to st.pending?.let { linkedMapOf<String, Any?>("ek" to it.ek, "ik" to it.ik, "ok" to it.ok, "kid" to it.kid, "kc" to it.kc) },
        )
    })

    @Suppress("UNCHECKED_CAST")
    fun sessionStatesFromJson(json: String): MutableList<SessionState> {
        val out = ArrayList<SessionState>()
        for (o in Json.parse(json) as List<Map<String, Any?>>) {
            val skipped = LinkedHashMap<String, ByteArray>()
            for (e in (o["sk"] as List<List<String>>)) skipped[e[0]] = unb64(e[1])
            val s = Session(
                rootKey = unb64(o["rk"] as String),
                sendChain = (o["sc"] as String?)?.let { unb64(it) },
                recvChain = (o["rc"] as String?)?.let { unb64(it) },
                ratchet = keyPairFrom(unb64(o["rpriv"] as String), unb64(o["rpub"] as String)),
                theirRatchetPub = (o["trp"] as String?)?.let { unb64(it) },
                sendN = (o["sn"] as Number).toInt(),
                recvN = (o["rn"] as Number).toInt(),
                prevSendN = (o["psn"] as Number).toInt(),
                skipped = skipped,
            )
            val pend = (o["pend"] as Map<String, Any?>?)?.let {
                Handshake(it["ek"] as String, it["ik"] as String, it["ok"] as String?, it["kid"] as String?, it["kc"] as String?)
            }
            out += SessionState(s, o["ek"] as String?, pend)
        }
        return out
    }
}
