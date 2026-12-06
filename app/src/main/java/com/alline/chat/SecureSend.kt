package com.alline.chat

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The one policy for sealing an outgoing 1:1 message (secret chats and Saved
 * Messages included). Every send path goes through here.
 *
 *  1. Both device lists are fetched fresh and checked against the public key
 *     log. A list the log doesn't state is the server serving devices it hasn't
 *     published — refused.
 *  2. If every device holds E2E3 identity keys (which the log commits to), the
 *     message is E2E3 — forward-secret, post-quantum where the device publishes
 *     ML-KEM — or it is not sent. Sessions are set up right here, so "not ready
 *     yet" is never a reason to use anything older.
 *  3. Only when a device genuinely can't take E2E3 (an app that hasn't updated)
 *     is E2E2 used, because it is the only way to reach that device.
 *
 * Never plaintext. Call from a coroutine; it does network I/O.
 */
object SecureSend {
    sealed class Result {
        class Ok(val wire: String) : Result()
        class Refused(val reason: String) : Result()
    }

    private fun acct(list: List<NetworkModule.TrustedDeviceDTO>) =
        list.map { E2E3P.AccountDevice(it.deviceId, it.publicKey, it.ikSign, it.ikDh, it.pq) }

    suspend fun sealDirect(context: Context, me: String, peer: String, text: String, forceMax: Boolean): Result =
        withContext(Dispatchers.IO) { seal(context, me, peer, text, forceMax) }

    private suspend fun seal(context: Context, me: String, peer: String, text: String, forceMax: Boolean): Result {
        if (text.isEmpty()) return Result.Ok(text)
        val self = peer.equals(me, ignoreCase = true)
        var theirs = NetworkModule.getTrustedDeviceDtos(peer)
        var mine = if (self) theirs else NetworkModule.getTrustedDeviceDtos(me)
        DebugState.log("Send", "devices: $peer=${theirs.size} me=${mine.size} kt=${KeyTransparency.ready}")
        if (theirs.isEmpty() && mine.isEmpty()) return Result.Refused("keys")

        // 1. The public key log. One re-sync covers a change landing mid-send.
        val myId = CryptoKeyStore.ownDeviceId(context)
        fun logOk() = KeyTransparency.matches(peer, acct(theirs)) != false &&
            (self || KeyTransparency.matches(me, acct(mine)) != false)
        if (!logOk()) {
            KeyTransparency.sync(context, me, myId)
            theirs = NetworkModule.getTrustedDeviceDtos(peer)
            mine = if (self) theirs else NetworkModule.getTrustedDeviceDtos(me)
            if (!logOk()) return Result.Refused("kt")
        }

        val all = (theirs.map { peer to it } + mine.map { me to it }).distinctBy { it.second.deviceId }
        val others = all.filter { it.second.deviceId != myId }
        val allCapable = others.isNotEmpty() &&
            others.all { !it.second.ikDh.isNullOrEmpty() && !it.second.ikSign.isNullOrEmpty() }

        // 2. E2E3 or nothing.
        DebugState.log("Send", "others=${others.size} allCapable=$allCapable e2e3Ready=${E2E3Android.ready}")
        if (allCapable) {
            var waited = 0
            while (!E2E3Android.ready && waited < 10_000) { delay(250); waited += 250 }
            if (!E2E3Android.ready) return Result.Refused("e2e3")
            E2E3Android.prepare(all.map { it.first to it.second.deviceId })
            DebugState.log("Send", "prepared")
            val env = E2E3Android.tryEncrypt(all.map { it.second.deviceId }, text)
            DebugState.log("Send", "encrypted=${env != null}")
            return if (env != null) Result.Ok(env) else Result.Refused("e2e3")
        }

        // 3. Some device can't take E2E3: E2E2 is the only way to reach it.
        fun keys(list: List<NetworkModule.TrustedDeviceDTO>) = list.mapNotNull { d ->
            runCatching { d.deviceId to E2EEncrypt.decodePublicKey(d.publicKey) }.getOrNull()
        }
        return runCatching {
            E2EEncrypt.encryptForDevices(text, keys(theirs), if (self) emptyList() else keys(mine), forceMax)
        }.getOrNull()?.let { Result.Ok(it) } ?: Result.Refused("encrypt")
    }

    fun message(reason: String) = when (reason) {
        "kt" -> "Not sent — the devices don't match Alline's public key log. Check the security code."
        "e2e3" -> "Not sent — couldn't set up forward-secret encryption. Try again in a moment."
        else -> "Not sent — this chat's encryption keys aren't available yet. Try again in a moment."
    }

    /** Which protocol a 1:1 chat uses now, and what holds it back (for the security screen). */
    class Protocol(val e2e3: Boolean, val pq: Boolean, val blockers: List<String>)

    suspend fun protocol(context: Context, me: String, peer: String): Protocol? = withContext(Dispatchers.IO) {
        val theirs = NetworkModule.getTrustedDeviceDtos(peer)
        val mine = NetworkModule.getTrustedDeviceDtos(me)
        if (theirs.isEmpty() && mine.isEmpty()) return@withContext null
        val myId = CryptoKeyStore.ownDeviceId(context)
        val blockers = theirs.filter { it.ikDh.isNullOrEmpty() || it.ikSign.isNullOrEmpty() }.map { "$peer's ${it.label}" } +
            mine.filter { it.ikDh.isNullOrEmpty() || it.ikSign.isNullOrEmpty() }.map { "your ${it.label}" }
        val e3 = blockers.isEmpty()
        Protocol(e3, e3 && (theirs + mine).all { it.pq || it.deviceId == myId }, blockers)
    }
}
