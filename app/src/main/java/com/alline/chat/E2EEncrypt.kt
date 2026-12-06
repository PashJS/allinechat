package com.alline.chat

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import java.security.spec.MGF1ParameterSpec

/**
 * Hybrid encryption helper for Alline Chat's multi-device E2E model.
 *
 * Each message is body-encrypted with a fresh AES-256-GCM key. The AES key
 * is RSA-OAEP-wrapped once per recipient device AND once per sender device,
 * keyed by deviceId, so any approved device on either end can decrypt while
 * the server only ever sees ciphertext.
 *
 * Two wire formats are supported:
 *
 *   Legacy [E2E]<aesCipherB64>|<keyForPeerB64>|<keyForSelfB64>|<ivB64>
 *     Pre-multi-device. Exactly two RSA-wrapped AES keys — peer and self.
 *     Decoded by [decryptLegacy] / [decrypt] when [isFromMe] is set.
 *
 *   Multi-wrap [E2E2]<aesCipherB64>|<ivB64>|<wrapMapB64>
 *     `wrapMapB64` is base64( JSON.stringify({ deviceId: wrappedKeyB64, ... }) )
 *     covering every trusted recipient + sender device at send-time. A
 *     decrypting device looks up its own deviceId in the map.
 *
 * Pure JDK only — no Bouncy Castle, no third-party crypto deps. The same
 * `RSA/ECB/OAEPWithSHA-256AndMGF1Padding` + `AES/GCM/NoPadding` transforms
 * are used in both formats so the upgrade is purely an envelope change.
 */
object E2EEncrypt {
    const val MARKER_LEGACY = "[E2E]"
    const val MARKER = "[E2E2]"
    // Use the provider-neutral transform name; the actual padding details
    // (SHA-256 content hash, MGF1-SHA1 mask) are pinned via the explicit
    // OAEPParameterSpec passed to every init() call. Without the explicit
    // spec, AndroidKeyStore would silently use MGF1-SHA256 (its default)
    // and software keys would use MGF1-SHA1, producing incompatible
    // ciphertexts between the two key backings.
    private const val RSA_TRANSFORM = "RSA/ECB/OAEPPadding"
    private val OAEP_SPEC = OAEPParameterSpec(
        "SHA-256",
        "MGF1",
        MGF1ParameterSpec.SHA1,
        PSource.PSpecified.DEFAULT
    )
    private const val AES_TRANSFORM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val AES_KEY_BYTES = 32     // AES-256
    private const val IV_BYTES = 12          // 96-bit IV per GCM spec
    private const val RSA_KEY_BITS = 2048

    fun generateKeypair(): KeyPair {
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(RSA_KEY_BITS)
        return gen.generateKeyPair()
    }

    fun encodePublicKey(key: PublicKey): String =
        Base64.encodeToString(key.encoded, Base64.NO_WRAP)

    fun encodePrivateKey(key: PrivateKey): String =
        Base64.encodeToString(key.encoded, Base64.NO_WRAP)

    fun decodePublicKey(encoded: String): PublicKey {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes))
    }

    fun decodePrivateKey(encoded: String): PrivateKey {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    fun isEncrypted(text: String?): Boolean =
        text != null && (
            text.startsWith(MARKER) ||
                text.startsWith(MARKER_LEGACY) ||
                text.startsWith(MARKER_MAX)
            )

    /**
     * Sign [nonceB64] (a base64-encoded random server challenge) with the
     * device's private key using SHA-256 with PKCS#1 v1.5 padding. The
     * server-side counterpart is `crypto.createVerify('SHA256').verify(...)`
     * in index.ts; both are the Java/Node default for "SHA256withRSA".
     *
     * Used during /devices/register to prove possession of the matching
     * private key — without this, anyone holding a valid auth token could
     * register the victim's publicly-readable publicKey under their own
     * deviceId via the same-key adoption branch.
     */
    fun signChallenge(privateKey: PrivateKey, nonceB64: String): String {
        val nonceBytes = Base64.decode(nonceB64, Base64.NO_WRAP)
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(privateKey)
        sig.update(nonceBytes)
        return Base64.encodeToString(sig.sign(), Base64.NO_WRAP)
    }

    /**
     * 6-digit numeric SAS derived from SHA-256 of the SPKI bytes. Truncation
     * + modulo is fine for the "compare these two numbers out loud" UX —
     * 1-in-a-million collision per attacker-chosen pair. The full key bytes
     * are still what protect any data once trust is established; the SAS is
     * the visual verification aid. Matches the server's `fingerprintSAS`.
     */
    fun fingerprintSAS(spkiBase64: String): String {
        val raw = Base64.decode(spkiBase64, Base64.NO_WRAP)
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        // First 4 bytes as big-endian unsigned int, mod 10^6, zero-padded.
        val n = ((digest[0].toInt() and 0xff).toLong() shl 24) or
                ((digest[1].toInt() and 0xff).toLong() shl 16) or
                ((digest[2].toInt() and 0xff).toLong() shl 8) or
                (digest[3].toInt() and 0xff).toLong()
        return (n % 1_000_000L).toString().padStart(6, '0')
    }

    /** Convenience for "123 456" style display. */
    fun fingerprintGrouped(spkiBase64: String): String {
        val s = fingerprintSAS(spkiBase64)
        return "${s.substring(0, 3)} ${s.substring(3, 6)}"
    }

    // ─── Multi-wrap [E2E2] ────────────────────────────────────────────────

    /**
     * Encrypt [plaintext] for delivery to every device in [recipientDevices]
     * plus every device in [ownDevices] (so the sender's other trusted
     * installs can also read their own outgoing message from /messages
     * history). A single AES-256-GCM key + IV is used for the body; the key
     * is RSA-OAEP-wrapped once per (deviceId, publicKey) across the union.
     */
    fun encryptForDevices(
        plaintext: String,
        recipientDevices: List<Pair<String, PublicKey>>,
        ownDevices: List<Pair<String, PublicKey>>,
        /**
         * Set by secret chats, which always use the maximum envelope whether or
         * not the account-wide switch is on.
         */
        forceMax: Boolean = false,
        /**
         * False for paths that must never touch the Lockstep ratchet, such as
         * offline messages sent phone-to-phone: they get the stateless
         * envelope, so the online session can't be knocked out of step.
         */
        allowRatchet: Boolean = true
    ): String {
        // Security → "Maximum encryption" upgrades the envelope for EVERY send
        // path — chat, forward, Saved Messages, share-sheet, story reply. The
        // switch lives here rather than at the six call sites deliberately: a
        // cascade that silently doesn't apply on one forgotten path is worse
        // than not offering it, because the user believes it's on everywhere.
        // A secret chat gets the same upgrade whether or not the account-wide
        // switch is on — that's one of the things "secret" is promising — but
        // without turning the account-wide setting on, which would sign every
        // other device out.
        if ((SecuritySettings.maxEncryption || forceMax) && maxEncryptionSupported) {
            return encryptMaxForDevices(plaintext, recipientDevices + ownDevices)
        }
        // E2E3 (forward-secret ratchet) when every device can take it and a
        // session is already up; otherwise null and we carry on with E2E2.
        if (allowRatchet) {
            E2E3Android.tryEncrypt((recipientDevices + ownDevices).map { it.first }, plaintext)?.let { return it }
        }
        val rng = SecureRandom()
        val aesKey = ByteArray(AES_KEY_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }

        val aes = Cipher.getInstance(AES_TRANSFORM)
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = aes.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        // Build {deviceId: wrappedKeyB64} for the union of recipient + own
        // devices. Dedupe by deviceId in case a device shows up in both
        // sets (e.g. the user messaging themselves from one of their
        // approved devices).
        val rsa = Cipher.getInstance(RSA_TRANSFORM)
        val wrapMap = JSONObject()
        val seen = HashSet<String>()
        for ((deviceId, pub) in recipientDevices + ownDevices) {
            if (!seen.add(deviceId)) continue
            rsa.init(Cipher.ENCRYPT_MODE, pub, OAEP_SPEC)
            val wrapped = rsa.doFinal(aesKey)
            wrapMap.put(deviceId, Base64.encodeToString(wrapped, Base64.NO_WRAP))
        }
        val wrapMapB64 = Base64.encodeToString(
            wrapMap.toString().toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )

        return buildString {
            append(MARKER)
            append(Base64.encodeToString(ciphertext, Base64.NO_WRAP)).append('|')
            append(Base64.encodeToString(iv, Base64.NO_WRAP)).append('|')
            append(wrapMapB64)
        }
    }

    /**
     * Decrypt [E2E2] wire format using this device's own private key + its
     * [ownDeviceId] to look up the right wrapped AES key blob. Returns null
     * if this device isn't in the wrap map (it wasn't trusted at send time,
     * or it was added later) or any cryptographic step fails.
     */
    fun decryptE2E2(text: String, ownDeviceId: String, ownPrivateKey: PrivateKey): String? {
        if (!text.startsWith(MARKER)) return null
        val parts = text.substring(MARKER.length).split('|')
        if (parts.size < 3) return null
        return try {
            val ciphertext = Base64.decode(parts[0], Base64.NO_WRAP)
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val wrapMapBytes = Base64.decode(parts[2], Base64.NO_WRAP)
            val wrapMap = JSONObject(String(wrapMapBytes, Charsets.UTF_8))
            val wrappedB64 = wrapMap.optString(ownDeviceId, "")
            if (wrappedB64.isEmpty()) return null

            val rsa = Cipher.getInstance(RSA_TRANSFORM)
            rsa.init(Cipher.DECRYPT_MODE, ownPrivateKey, OAEP_SPEC)
            val aesKey = rsa.doFinal(Base64.decode(wrappedB64, Base64.NO_WRAP))

            val aes = Cipher.getInstance(AES_TRANSFORM)
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(aes.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    // ─── Maximum encryption [E2E3] ────────────────────────────────────────
    //
    // A CASCADE: the plaintext is encrypted twice, under two independent keys,
    // with two different cipher families —
    //
    //     padded plaintext → ChaCha20-Poly1305 → AES-256-GCM → wire
    //
    // The point of a cascade is cipher-agnostic safety: a break in AES alone,
    // or in ChaCha alone, still leaves the message protected by the other. The
    // two are deliberately unrelated designs (ARX stream cipher vs. an SPN
    // block cipher in counter mode), so a structural attack on one has no
    // reason to transfer. Both layers are AEAD, so each has its own integrity
    // tag and the outer tag is checked before the inner ciphertext is ever
    // parsed.
    //
    // On top of that, the plaintext is padded into fixed size BUCKETS before
    // encryption. Ciphertext length is metadata that E2E does not otherwise
    // hide: "yes"/"no" and a paragraph are trivially distinguishable by size
    // alone. Bucketing collapses every short message to one indistinguishable
    // length. Note the padding must be to fixed buckets and NOT proportional
    // to the input — padding a message to 5× its own length would still leak
    // the original length exactly, defeating the entire point.
    //
    // The size cost is real and intentional: a short message becomes several
    // kilobytes on the wire, well over 5× a normal [E2E2] envelope. That is
    // what buys the length-hiding.
    const val MARKER_MAX = "[E2E3]"
    private const val CHACHA_TRANSFORM = "ChaCha20-Poly1305"
    private const val CHACHA_KEY_BYTES = 32
    private const val CHACHA_NONCE_BYTES = 12
    /** Length-hiding buckets, in bytes. Everything rounds up to one of these. */
    private val PAD_BUCKETS = intArrayOf(1024, 4096, 16384, 65536, 262144)

    /**
     * ChaCha20-Poly1305 landed in the platform provider in API 28. Below that
     * there is no second cipher family available without pulling in a crypto
     * library, so Maximum encryption is offered only where the cascade can
     * actually be built — never approximated with AES twice, which would look
     * identical to the user while providing none of the cascade's benefit.
     */
    val maxEncryptionSupported: Boolean
        get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P

    /** [4-byte BE real length][plaintext][random filler] rounded to a bucket. */
    private fun padToBucket(plain: ByteArray): ByteArray {
        val needed = 4 + plain.size
        val size = PAD_BUCKETS.firstOrNull { it >= needed } ?: needed
        val out = ByteArray(size)
        out[0] = (plain.size ushr 24).toByte()
        out[1] = (plain.size ushr 16).toByte()
        out[2] = (plain.size ushr 8).toByte()
        out[3] = plain.size.toByte()
        System.arraycopy(plain, 0, out, 4, plain.size)
        // Filler is random, not zeroes: a compressed or zero-filled tail can
        // be distinguishable in some settings, and random costs nothing here.
        if (size > needed) {
            val filler = ByteArray(size - needed)
            SecureRandom().nextBytes(filler)
            System.arraycopy(filler, 0, out, needed, filler.size)
        }
        return out
    }

    private fun stripPadding(padded: ByteArray): ByteArray? {
        if (padded.size < 4) return null
        val len = ((padded[0].toInt() and 0xff) shl 24) or
            ((padded[1].toInt() and 0xff) shl 16) or
            ((padded[2].toInt() and 0xff) shl 8) or
            (padded[3].toInt() and 0xff)
        if (len < 0 || 4 + len > padded.size) return null
        return padded.copyOfRange(4, 4 + len)
    }

    /**
     * Encrypt under the cascade for every device in [devices].
     *
     * Both layer keys travel together in a single RSA-OAEP wrap per device
     * (64 bytes fits comfortably inside RSA-2048 OAEP's ~190-byte budget), so
     * a device either recovers both keys or neither — there is no state where
     * one layer is readable and the other isn't.
     */
    fun encryptMaxForDevices(
        plaintext: String,
        devices: List<Pair<String, PublicKey>>
    ): String {
        val rng = SecureRandom()
        val chachaKey = ByteArray(CHACHA_KEY_BYTES).also { rng.nextBytes(it) }
        val chachaNonce = ByteArray(CHACHA_NONCE_BYTES).also { rng.nextBytes(it) }
        val aesKey = ByteArray(AES_KEY_BYTES).also { rng.nextBytes(it) }
        val aesIv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }

        val padded = padToBucket(plaintext.toByteArray(Charsets.UTF_8))

        // Inner layer.
        val chacha = Cipher.getInstance(CHACHA_TRANSFORM)
        chacha.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(chachaKey, "ChaCha20"),
            javax.crypto.spec.IvParameterSpec(chachaNonce)
        )
        val inner = chacha.doFinal(padded)

        // Outer layer.
        val aes = Cipher.getInstance(AES_TRANSFORM)
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, aesIv))
        val outer = aes.doFinal(inner)

        val keyMaterial = chachaKey + aesKey
        val rsa = Cipher.getInstance(RSA_TRANSFORM)
        val wrapMap = JSONObject()
        val seen = HashSet<String>()
        for ((deviceId, pub) in devices) {
            if (!seen.add(deviceId)) continue
            rsa.init(Cipher.ENCRYPT_MODE, pub, OAEP_SPEC)
            wrapMap.put(deviceId, Base64.encodeToString(rsa.doFinal(keyMaterial), Base64.NO_WRAP))
        }

        return buildString {
            append(MARKER_MAX)
            append(Base64.encodeToString(outer, Base64.NO_WRAP)).append('|')
            append(Base64.encodeToString(aesIv, Base64.NO_WRAP)).append('|')
            append(Base64.encodeToString(chachaNonce, Base64.NO_WRAP)).append('|')
            append(
                Base64.encodeToString(
                    wrapMap.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP
                )
            )
        }
    }

    /** Reverse of [encryptMaxForDevices]. Null if this device can't read it. */
    fun decryptE2E3(text: String, ownDeviceId: String, ownPrivateKey: PrivateKey): String? {
        if (!text.startsWith(MARKER_MAX)) return null
        val parts = text.substring(MARKER_MAX.length).split('|')
        if (parts.size < 4) return null
        return try {
            val outer = Base64.decode(parts[0], Base64.NO_WRAP)
            val aesIv = Base64.decode(parts[1], Base64.NO_WRAP)
            val chachaNonce = Base64.decode(parts[2], Base64.NO_WRAP)
            val wrapMap = JSONObject(String(Base64.decode(parts[3], Base64.NO_WRAP), Charsets.UTF_8))
            val wrappedB64 = wrapMap.optString(ownDeviceId, "")
            if (wrappedB64.isEmpty()) return null

            val rsa = Cipher.getInstance(RSA_TRANSFORM)
            rsa.init(Cipher.DECRYPT_MODE, ownPrivateKey, OAEP_SPEC)
            val keyMaterial = rsa.doFinal(Base64.decode(wrappedB64, Base64.NO_WRAP))
            if (keyMaterial.size < CHACHA_KEY_BYTES + AES_KEY_BYTES) return null
            val chachaKey = keyMaterial.copyOfRange(0, CHACHA_KEY_BYTES)
            val aesKey = keyMaterial.copyOfRange(CHACHA_KEY_BYTES, CHACHA_KEY_BYTES + AES_KEY_BYTES)

            // Outer tag is verified here, before the inner blob is touched.
            val aes = Cipher.getInstance(AES_TRANSFORM)
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, aesIv))
            val inner = aes.doFinal(outer)

            val chacha = Cipher.getInstance(CHACHA_TRANSFORM)
            chacha.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(chachaKey, "ChaCha20"),
                javax.crypto.spec.IvParameterSpec(chachaNonce)
            )
            val padded = chacha.doFinal(inner)
            stripPadding(padded)?.let { String(it, Charsets.UTF_8) }
        } catch (_: Throwable) {
            null
        }
    }

    // ─── Legacy single-wrap [E2E] (back-compat) ───────────────────────────

    /**
     * Encrypt [plaintext] for delivery to [peerPublicKey], while also
     * wrapping a copy of the AES key for [ownPublicKey] so the sender's own
     * device can still decrypt this exact message later. This is the
     * pre-multi-device format kept only as a fallback when one side hasn't
     * upgraded yet.
     */
    fun encryptLegacy(
        plaintext: String,
        peerPublicKey: PublicKey,
        ownPublicKey: PublicKey
    ): String {
        val rng = SecureRandom()
        val aesKey = ByteArray(AES_KEY_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }

        val aes = Cipher.getInstance(AES_TRANSFORM)
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = aes.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val rsa = Cipher.getInstance(RSA_TRANSFORM)
        rsa.init(Cipher.ENCRYPT_MODE, peerPublicKey, OAEP_SPEC)
        val keyForPeer = rsa.doFinal(aesKey)
        rsa.init(Cipher.ENCRYPT_MODE, ownPublicKey, OAEP_SPEC)
        val keyForSelf = rsa.doFinal(aesKey)

        return buildString {
            append(MARKER_LEGACY)
            append(Base64.encodeToString(ciphertext, Base64.NO_WRAP)).append('|')
            append(Base64.encodeToString(keyForPeer, Base64.NO_WRAP)).append('|')
            append(Base64.encodeToString(keyForSelf, Base64.NO_WRAP)).append('|')
            append(Base64.encodeToString(iv, Base64.NO_WRAP))
        }
    }

    fun decryptLegacy(text: String, ownPrivateKey: PrivateKey, isFromMe: Boolean): String? {
        if (!text.startsWith(MARKER_LEGACY)) return null
        val parts = text.substring(MARKER_LEGACY.length).split('|')
        if (parts.size < 4) return null
        return try {
            val ciphertext = Base64.decode(parts[0], Base64.NO_WRAP)
            val keyBlob = Base64.decode(parts[if (isFromMe) 2 else 1], Base64.NO_WRAP)
            val iv = Base64.decode(parts[3], Base64.NO_WRAP)

            val rsa = Cipher.getInstance(RSA_TRANSFORM)
            rsa.init(Cipher.DECRYPT_MODE, ownPrivateKey, OAEP_SPEC)
            val aesKey = rsa.doFinal(keyBlob)

            val aes = Cipher.getInstance(AES_TRANSFORM)
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(aes.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    // ─── Unified decrypt ──────────────────────────────────────────────────

    /**
     * Decrypt a wire-formatted message regardless of version. [ownDeviceId]
     * is consulted for [E2E2]; [isFromMe] is consulted for legacy [E2E].
     * Returns null on any failure so callers can fall back to a placeholder.
     */
    fun decrypt(
        text: String,
        ownDeviceId: String,
        ownPrivateKey: PrivateKey,
        isFromMe: Boolean
    ): String? {
        if (!isEncrypted(text)) return null
        val memoKey = "$ownDeviceId|$isFromMe|$text"
        synchronized(plainMemo) { plainMemo.get(memoKey) }?.let { return it }
        val plain = when {
            // Both use the [E2E3] tag: the ratchet has 3 parts, the cascade 4.
            E2E3P.isRatchetEnvelope(text) -> E2E3Android.decrypt(text)
            text.startsWith(MARKER_MAX) -> decryptE2E3(text, ownDeviceId, ownPrivateKey)
            text.startsWith(MARKER) -> decryptE2E2(text, ownDeviceId, ownPrivateKey)
            else -> decryptLegacy(text, ownPrivateKey, isFromMe)
        }
        if (plain != null) synchronized(plainMemo) { plainMemo.put(memoKey, plain) }
        return plain
    }

    /**
     * What this process already decrypted, so a message is decrypted once, not
     * on every chat open. E2E2 / legacy decryption is an RSA operation per
     * message on the main thread; opening a group used to redo twenty of them
     * in the very frame the chat page starts sliding in. Memory only — the
     * same plaintext is already on screen; it never touches disk.
     */
    private val plainMemo = android.util.LruCache<String, String>(1500)

    /**
     * The plaintext of [text] if this process has already decrypted it (or the
     * text itself, when it isn't encrypted); null otherwise. Read-only: it
     * never decrypts and never moves a ratchet. Used by on-device search after
     * [warm] has done the decrypting off the main thread.
     */
    fun knownPlaintext(text: String, isFromMe: Boolean, ownDeviceId: String): String? {
        if (!isEncrypted(text)) return text
        return synchronized(plainMemo) { plainMemo.get("$ownDeviceId|$isFromMe|$text") }
    }

    /** A deleted conversation: forget the decrypted text of these messages. */
    fun forgetPlaintext(texts: Collection<String>) {
        if (texts.isEmpty()) return
        val set = texts.toHashSet()
        synchronized(plainMemo) {
            for (k in plainMemo.snapshot().keys) {
                // key = "<device>|<isFromMe>|<text>"
                val text = k.substringAfter('|').substringAfter('|')
                if (text in set) plainMemo.remove(k)
            }
        }
    }

    /**
     * Warm [plainMemo] for messages about to be shown, OFF the main thread.
     * Never advances an E2E3 ratchet: a ratchet message is only looked up in
     * the plaintext it already has (E2E3Android.peekPlaintext); the stateless
     * formats are simply decrypted.
     */
    fun warm(texts: List<Pair<String, Boolean>>, ownDeviceId: String, ownPrivateKey: PrivateKey) {
        for ((text, isFromMe) in texts) {
            if (!isEncrypted(text)) continue
            val memoKey = "$ownDeviceId|$isFromMe|$text"
            if (synchronized(plainMemo) { plainMemo.get(memoKey) } != null) continue
            val plain = runCatching {
                when {
                    E2E3P.isRatchetEnvelope(text) -> E2E3Android.peekPlaintext(text)
                    text.startsWith(MARKER_MAX) -> decryptE2E3(text, ownDeviceId, ownPrivateKey)
                    text.startsWith(MARKER) -> decryptE2E2(text, ownDeviceId, ownPrivateKey)
                    else -> decryptLegacy(text, ownPrivateKey, isFromMe)
                }
            }.getOrNull()
            if (plain != null) synchronized(plainMemo) { plainMemo.put(memoKey, plain) }
        }
    }

    /** Shown for a message this device should read but can't (yet). */
    const val UNREADABLE = "[unable to decrypt]"

    /**
     * Shown for a message that was never encrypted for this device: sent before it
     * was added (a reinstall is a new device, with new keys), or only to the
     * sender's other devices. No amount of waiting makes it readable here.
     */
    const val NOT_FOR_THIS_DEVICE = "🔒 Not encrypted for this device"

    /**
     * Whether [text] was encrypted for [deviceId] at all, sent from it or to it;
     * null when the envelope doesn't say (legacy [E2E]).
     */
    fun addressedTo(text: String, deviceId: String): Boolean? = try {
        fun wraps(b64: String?) = b64?.let { JSONObject(String(Base64.decode(it, Base64.NO_WRAP), Charsets.UTF_8)) }
        when {
            E2E3P.isRatchetEnvelope(text) -> E2E3P.parseEnvelope(text)?.let { it.from == deviceId || it.to.containsKey(deviceId) }
            text.startsWith(MARKER_MAX) -> wraps(text.substring(MARKER_MAX.length).split('|').getOrNull(3))?.has(deviceId)
            text.startsWith(MARKER) -> wraps(text.substring(MARKER.length).split('|').getOrNull(2))?.has(deviceId)
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    /** What a message this device couldn't open shows instead. */
    fun unreadable(text: String, deviceId: String): String =
        if (addressedTo(text, deviceId) == false) NOT_FOR_THIS_DEVICE else UNREADABLE

    /**
     * Try both directions of legacy [E2E] (and the [E2E2] lookup) so a
     * caller that doesn't know whether the message was sent or received
     * (e.g. inbox preview rows that just see message text) gets the right
     * plaintext without needing sender info.
     */
    fun tryDecryptAny(text: String, ownDeviceId: String, ownPrivateKey: PrivateKey): String? {
        if (!isEncrypted(text)) return null
        if (E2E3P.isRatchetEnvelope(text)) return E2E3Android.decrypt(text)
        if (text.startsWith(MARKER_MAX)) return decryptE2E3(text, ownDeviceId, ownPrivateKey)
        if (text.startsWith(MARKER)) return decryptE2E2(text, ownDeviceId, ownPrivateKey)
        return decryptLegacy(text, ownPrivateKey, isFromMe = false)
            ?: decryptLegacy(text, ownPrivateKey, isFromMe = true)
    }
}

/**
 * Owns this device's RSA keypair AND its stable per-install deviceId.
 *
 * Storage hierarchy, tried in order on each cold start:
 *   1. AndroidKeyStore — preferred. Private key never exits the secure
 *      hardware (or, on devices without StrongBox, never leaves the
 *      Android keystore process). Cipher/Signature ops are delegated; the
 *      key bytes are unreachable to malware, backup tools, and us.
 *   2. Legacy SharedPreferences — fallback for installs onboarded under
 *      the previous scheme. We keep using these as-is so existing trusted
 *      devices don't get kicked off the account by the storage swap.
 *   3. Fresh keypair into AndroidKeyStore — generated on first run, with
 *      both `PURPOSE_DECRYPT` (for the AES-key unwrap during decrypt)
 *      and `PURPOSE_SIGN` (for the /devices/challenge proof of
 *      possession).
 *
 * deviceId stays in plain SharedPreferences — it's a random UUID with no
 * confidentiality requirement; the trust property is "did the device
 * holding the matching private key sign the challenge nonce."
 */
object CryptoKeyStore {
    private const val PREFS = "alline_e2e"
    private const val KEY_PRIVATE = "private_key"
    private const val KEY_PUBLIC = "public_key"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "alline_e2e_device_key"

    @Volatile
    private var cached: KeyPair? = null

    fun ensureKeypair(context: Context): KeyPair {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }

            loadFromKeystore()?.let {
                cached = it
                return it
            }
            loadFromPrefs(context)?.let {
                cached = it
                return it
            }
            val fresh = generateInKeystore()
            cached = fresh
            return fresh
        }
    }

    private fun loadFromKeystore(): KeyPair? {
        return runCatching {
            val ks = java.security.KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (!ks.containsAlias(KEYSTORE_ALIAS)) return@runCatching null
            val priv = ks.getKey(KEYSTORE_ALIAS, null) as? PrivateKey
                ?: return@runCatching null
            val cert = ks.getCertificate(KEYSTORE_ALIAS) ?: return@runCatching null
            KeyPair(cert.publicKey, priv)
        }.getOrNull()
    }

    private fun loadFromPrefs(context: Context): KeyPair? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val priv = prefs.getString(KEY_PRIVATE, null) ?: return null
        val pub = prefs.getString(KEY_PUBLIC, null) ?: return null
        return runCatching {
            KeyPair(E2EEncrypt.decodePublicKey(pub), E2EEncrypt.decodePrivateKey(priv))
        }.getOrNull()
    }

    private fun generateInKeystore(): KeyPair {
        val spec = android.security.keystore.KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_DECRYPT or
                android.security.keystore.KeyProperties.PURPOSE_SIGN
        )
            .setAlgorithmParameterSpec(
                java.security.spec.RSAKeyGenParameterSpec(
                    2048,
                    java.security.spec.RSAKeyGenParameterSpec.F4
                )
            )
            .setDigests(
                android.security.keystore.KeyProperties.DIGEST_SHA256,
                android.security.keystore.KeyProperties.DIGEST_SHA1
            )
            .setEncryptionPaddings(
                android.security.keystore.KeyProperties.ENCRYPTION_PADDING_RSA_OAEP
            )
            .setSignaturePaddings(
                android.security.keystore.KeyProperties.SIGNATURE_PADDING_RSA_PKCS1
            )
            .build()
        val gen = java.security.KeyPairGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_RSA,
            KEYSTORE_PROVIDER
        )
        gen.initialize(spec)
        return gen.generateKeyPair()
    }

    /** Stable random UUID for this install. New per app data clear / reinstall. */
    fun ownDeviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_DEVICE_ID, null)?.let { return it }
        val fresh = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, fresh).apply()
        return fresh
    }

    fun ownPublicKeyBase64(context: Context): String =
        E2EEncrypt.encodePublicKey(ensureKeypair(context).public)

    fun ownPrivateKey(context: Context): PrivateKey = ensureKeypair(context).private
    fun ownPublicKey(context: Context): PublicKey = ensureKeypair(context).public

    /** Human-readable default device label — overridable later from the Devices UI. */
    fun defaultDeviceLabel(): String {
        val mfr = android.os.Build.MANUFACTURER?.takeIf { it.isNotBlank() }?.trim() ?: ""
        val model = android.os.Build.MODEL?.takeIf { it.isNotBlank() }?.trim() ?: ""
        return when {
            mfr.isEmpty() && model.isEmpty() -> "Android device"
            mfr.isEmpty() -> model
            model.startsWith(mfr, ignoreCase = true) -> model
            else -> "$mfr $model"
        }
    }
}

/**
 * One entry in a username's trusted device set, as returned by
 * GET /devices/:username.
 */
data class TrustedDevice(
    val deviceId: String,
    val publicKey: PublicKey,
    val label: String,
    val addedAt: Long,
    val fingerprint: String
)

/**
 * In-memory + SharedPreferences cache of every username's trusted devices.
 * Senders fetch the whole list before encrypting so they can wrap each
 * message's AES key once per device. Refreshes on `peer:device-list-updated`
 * (or a manual [invalidate] call when decryption fails).
 *
 * Falls back to the legacy `PublicKeyCache` shape for peers running an old
 * client that only published a single key — those return as a single-element
 * list with a synthesised deviceId (the server's `<userId>-legacy` form),
 * which keeps `encryptForDevices` working uniformly.
 */
object TrustedDeviceKeysCache {
    private const val PREFS = "alline_devices"
    private val mem = mutableMapOf<String, List<TrustedDevice>>()

    suspend fun getAll(context: Context, username: String): List<TrustedDevice> {
        val key = username.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        synchronized(mem) { mem[key]?.let { return it } }
        // Disk cache
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(key, null)
        if (stored != null) {
            decodeListJson(stored)?.let { list ->
                synchronized(mem) { mem[key] = list }
                return list
            }
        }
        // Network
        val fresh = NetworkModule.getTrustedDevices(key)
        if (fresh.isEmpty()) return emptyList()
        prefs.edit().putString(key, encodeListJson(fresh)).apply()
        synchronized(mem) { mem[key] = fresh }
        return fresh
    }

    /**
     * Always hit the network for the current trusted-device set and refresh the
     * cache, rather than trusting a possibly-stale disk copy. Critical for
     * correctness: [getAll] never re-fetches once a list is cached, so a device
     * that was offline when a NEW device was added (or approved) would keep
     * wrapping to the OLD set forever and the new device could never decrypt.
     * Call this on chat open. Falls back to the cached list when the network
     * fails so we never regress to plaintext mid-conversation.
     */
    suspend fun getAllFresh(context: Context, username: String): List<TrustedDevice> {
        val key = username.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        val fresh = NetworkModule.getTrustedDevices(key)
        if (fresh.isNotEmpty()) {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(key, encodeListJson(fresh)).apply()
            synchronized(mem) { mem[key] = fresh }
            return fresh
        }
        // Network failed / empty — fall back to whatever we already have.
        return getAll(context, key)
    }

    fun invalidate(context: Context, username: String) {
        val key = username.trim().lowercase()
        synchronized(mem) { mem.remove(key) }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(key).apply()
    }

    private fun encodeListJson(list: List<TrustedDevice>): String {
        val arr = org.json.JSONArray()
        for (d in list) {
            arr.put(JSONObject().apply {
                put("deviceId", d.deviceId)
                put("publicKey", E2EEncrypt.encodePublicKey(d.publicKey))
                put("label", d.label)
                put("addedAt", d.addedAt)
                put("fingerprint", d.fingerprint)
            })
        }
        return arr.toString()
    }

    private fun decodeListJson(json: String): List<TrustedDevice>? {
        return runCatching {
            val arr = org.json.JSONArray(json)
            val out = ArrayList<TrustedDevice>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out += TrustedDevice(
                    deviceId = o.getString("deviceId"),
                    publicKey = E2EEncrypt.decodePublicKey(o.getString("publicKey")),
                    label = o.optString("label", "Unnamed device"),
                    addedAt = o.optLong("addedAt", 0L),
                    fingerprint = o.optString("fingerprint", "")
                )
            }
            out
        }.getOrNull()
    }
}

/**
 * Pre-multi-device single-key-per-user cache. Kept for the inbox preview
 * code path and any other caller that hasn't been migrated to the multi-
 * device flow yet. New code should use [TrustedDeviceKeysCache].
 *
 * Behavior: returns the first trusted device's public key for `username`,
 * via the back-compat `/keys/:username` shim on the server.
 */
object PublicKeyCache {
    private const val PREFS = "alline_pubkeys"
    private val mem = mutableMapOf<String, PublicKey>()

    suspend fun get(context: Context, username: String): PublicKey? {
        val key = username.trim().lowercase()
        if (key.isEmpty()) return null
        synchronized(mem) { mem[key]?.let { return it } }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(key, null)
        if (stored != null) {
            runCatching { E2EEncrypt.decodePublicKey(stored) }.getOrNull()?.let {
                synchronized(mem) { mem[key] = it }
                return it
            }
        }
        val fetched = NetworkModule.getPublicKey(key) ?: return null
        return runCatching {
            val pk = E2EEncrypt.decodePublicKey(fetched)
            prefs.edit().putString(key, fetched).apply()
            synchronized(mem) { mem[key] = pk }
            pk
        }.getOrNull()
    }

    fun invalidate(context: Context, username: String) {
        val key = username.trim().lowercase()
        synchronized(mem) { mem.remove(key) }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(key).apply()
    }
}
