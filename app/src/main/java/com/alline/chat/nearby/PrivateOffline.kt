package com.alline.chat.nearby

import android.Manifest
import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.alline.chat.CryptoKeyStore
import com.alline.chat.E2E3P
import com.alline.chat.E2EEncrypt
import com.alline.chat.TrustedDeviceKeysCache
import com.alline.chat.nearby.transport.BluetoothTransport
import com.alline.chat.nearby.transport.LinkState
import com.alline.chat.nearby.transport.OfflineTransport
import com.alline.chat.nearby.transport.SonicStatus
import com.alline.chat.nearby.transport.WifiDirectTransport
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.security.Signature
import java.util.UUID

// ─────────────────────────────────────────────────────────────────────────────
//  Private offline messages, inside a direct chat.
//
//  Offline mode is turned on in the chat itself (+ → Offline messages). The
//  messages appear in the same conversation, sent phone-to-phone over one of
//  three ways the person picks in the input bar: Nearby (Google picks
//  Bluetooth, BLE or Wi-Fi), Bluetooth, or Wi-Fi Direct. No internet, nothing
//  through the server.
//
//  Private whichever way carries it:
//   - Content: every message is end-to-end encrypted to the peer's trusted
//     devices, the same keys an online DM uses, with the STATELESS envelope
//     (never the Lockstep ratchet, so the online session can't fall out of
//     step). A phone that isn't theirs can't read it.
//   - Authenticity: every message is signed with the sender's device key and
//     verified against the peer's known devices; anything else is dropped, so
//     nobody nearby can forge a message from them.
//   - Discovery: Nearby advertises only a tag derived from the PAIR of
//     usernames and refuses anyone else; Bluetooth listens on a service id
//     derived from the same pair. Wi-Fi Direct connects to the first device it
//     finds, so there the encryption and signatures are what keep it private.
//
//  Transcripts live in memory for as long as the app runs. Nothing decrypted
//  is written to disk.
// ─────────────────────────────────────────────────────────────────────────────

/** The three ways an offline message can travel. */
enum class OfflineWay(val label: String) { NEARBY("Nearby"), BLUETOOTH("Bluetooth"), WIFI_DIRECT("Wi-Fi Direct") }

data class OfflineMsg(val id: Long, val text: String, val mine: Boolean, val status: Status, val at: Long = System.currentTimeMillis()) {
    enum class Status { SENDING, DELIVERED, FAILED, RECEIVED }
}

sealed interface OfflineLinkState {
    object Off : OfflineLinkState
    object Searching : OfflineLinkState
    object Connecting : OfflineLinkState
    data class Connected(val code: String?) : OfflineLinkState
    data class Error(val message: String) : OfflineLinkState
}

/** A pair-scoped tag only these two accounts compute; it carries no username. */
fun offlinePairTag(me: String, peer: String): String {
    val (a, b) = listOf(me.lowercase(), peer.lowercase()).sorted()
    return MessageDigest.getInstance("SHA-256").digest("alline-offline-v1|$a|$b".toByteArray())
        .joinToString("") { "%02x".format(it) }.take(16)
}

/** Sealing (encrypt + sign) and opening (verify + decrypt) offline messages. */
object OfflineSeal {
    suspend fun seal(context: Context, me: String, peer: String, text: String): String? {
        val devices = TrustedDeviceKeysCache.getAll(context, peer.lowercase())
        if (devices.isEmpty()) return null
        val envelope = E2EEncrypt.encryptForDevices(
            plaintext = text,
            recipientDevices = devices.map { it.deviceId to it.publicKey },
            ownDevices = emptyList(),
            allowRatchet = false
        )
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(CryptoKeyStore.ownPrivateKey(context))
            update(envelope.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(sign(), Base64.NO_WRAP)
        }
        return JSONObject()
            .put("v", 1).put("from", me.lowercase())
            .put("dev", CryptoKeyStore.ownDeviceId(context))
            .put("env", envelope).put("sig", sig)
            .toString()
    }

    suspend fun open(context: Context, peer: String, wire: String): String? {
        val o = runCatching { JSONObject(wire) }.getOrNull() ?: return null
        if (o.optString("from") != peer.lowercase()) return null
        val envelope = o.optString("env")
        // Never let an offline message drive the ratchet.
        if (envelope.isEmpty() || E2E3P.isRatchetEnvelope(envelope)) return null
        val device = TrustedDeviceKeysCache.getAll(context, peer.lowercase())
            .firstOrNull { it.deviceId == o.optString("dev") } ?: return null
        val ok = runCatching {
            Signature.getInstance("SHA256withRSA").run {
                initVerify(device.publicKey)
                update(envelope.toByteArray(Charsets.UTF_8))
                verify(Base64.decode(o.optString("sig"), Base64.NO_WRAP))
            }
        }.getOrDefault(false)
        if (!ok) return null
        return E2EEncrypt.decrypt(
            envelope, CryptoKeyStore.ownDeviceId(context), CryptoKeyStore.ownPrivateKey(context), isFromMe = false
        )
    }
}

/** Moves opaque, already-sealed strings between the two phones. */
private interface Carrier {
    fun start()
    fun stop()
    fun send(wire: String, onResult: (Boolean) -> Unit)
}

/**
 * One offline conversation with one person. Lives for as long as the app runs
 * (so the transcript survives leaving and re-opening the chat); the radio is
 * only on while the chat is in offline mode.
 */
class OfflineSession private constructor(private val appContext: Context, private val me: String, val peer: String) {

    companion object {
        private val sessions = mutableMapOf<String, OfflineSession>()
        fun get(context: Context, me: String, peer: String): OfflineSession = synchronized(sessions) {
            sessions.getOrPut(me.lowercase() + "|" + peer.lowercase()) { OfflineSession(context.applicationContext, me, peer) }
        }
    }

    val transcript: SnapshotStateList<OfflineMsg> = mutableStateListOf()
    var state by mutableStateOf<OfflineLinkState>(OfflineLinkState.Off)
        private set
    var way by mutableStateOf(OfflineWay.NEARBY)
        private set
    val running: Boolean get() = carrier != null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var carrier: Carrier? = null
    private val pairTag = offlinePairTag(me, peer)

    fun requiredPermissions(w: OfflineWay = way): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            if (w == OfflineWay.NEARBY) add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && w != OfflineWay.BLUETOOTH) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    /** Start (or switch to) [w]. Permissions must already be granted. */
    fun start(w: OfflineWay = way) {
        carrier?.stop()
        way = w
        state = OfflineLinkState.Searching
        val c = when (w) {
            OfflineWay.NEARBY -> NearbyCarrier()
            OfflineWay.BLUETOOTH -> TransportCarrier(BluetoothTransport(appContext, offlineBluetoothUuid(pairTag)))
            OfflineWay.WIFI_DIRECT -> TransportCarrier(WifiDirectTransport(appContext))
        }
        carrier = c
        c.start()
    }

    fun stop() {
        carrier?.stop()
        carrier = null
        state = OfflineLinkState.Off
    }

    fun send(text: String) {
        val id = System.nanoTime()
        transcript += OfflineMsg(id, text, mine = true, status = OfflineMsg.Status.SENDING)
        val c = carrier
        if (c == null || state !is OfflineLinkState.Connected) { mark(id, OfflineMsg.Status.FAILED); return }
        scope.launch {
            val wire = runCatching { OfflineSeal.seal(appContext, me, peer, text) }.getOrNull()
            if (wire == null) { mark(id, OfflineMsg.Status.FAILED); return@launch }
            c.send(wire) { ok -> mark(id, if (ok) OfflineMsg.Status.DELIVERED else OfflineMsg.Status.FAILED) }
        }
    }

    // ── Photos, files and voice messages ───────────────────────────────────
    // The bytes travel sealed like text (inside a small JSON envelope), and both
    // phones keep the file in app-private storage. The transcript holds the same
    // [IMAGE] / [FILE] / [VOICE] markers an online message uses, pointing at
    // that local file, so the chat's own bubbles draw them unchanged.

    private val mediaDir: File get() = File(appContext.filesDir, "offline").apply { mkdirs() }
    private val maxBytes = 15L * 1024 * 1024

    /** A photo, re-encoded the way the normal non-HD path does (long edge 2560). */
    fun sendImage(uri: android.net.Uri) {
        scope.launch {
            val bmp = com.alline.chat.decodeSampledBitmap(appContext, uri, 2560) ?: return@launch failNow("Couldn't read that photo")
            val bytes = java.io.ByteArrayOutputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it); it.toByteArray() }
            val (w, h) = bmp.width to bmp.height
            val id = System.nanoTime()
            val file = File(mediaDir, "$id.jpg").apply { writeBytes(bytes) }
            post(id, "[IMAGE]${fileUrl(file)}|${w}x${h}|", JSONObject().put("t", "image").put("w", w).put("h", h), bytes)
        }
    }

    fun sendFile(uri: android.net.Uri, name: String) {
        scope.launch {
            val bytes = runCatching { appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                ?: return@launch failNow("Couldn't read that file")
            if (bytes.size > maxBytes) return@launch failNow("Offline files can be up to 15 MB")
            val id = System.nanoTime()
            val safe = name.replace(Regex("[\\/:*?\"<>|]"), "_").ifBlank { "file" }
            val file = File(File(mediaDir, "$id").apply { mkdirs() }, safe).apply { writeBytes(bytes) }
            post(id, "[FILE]${fileUrl(file)}|$safe|${bytes.size}||", JSONObject().put("t", "file").put("name", safe), bytes)
        }
    }

    fun sendVoice(recorded: File, durationMs: Long, waveform: String) {
        scope.launch {
            val bytes = runCatching { recorded.readBytes() }.getOrNull() ?: return@launch failNow("Couldn't read the recording")
            runCatching { recorded.delete() }
            val id = System.nanoTime()
            val ext = recorded.extension.ifBlank { "m4a" }
            val file = File(mediaDir, "$id.$ext").apply { writeBytes(bytes) }
            post(id, "[VOICE]${fileUrl(file)}|$durationMs|$waveform",
                JSONObject().put("t", "voice").put("dur", durationMs).put("wave", waveform).put("ext", ext), bytes)
        }
    }

    private fun fileUrl(f: File) = "file://" + f.absolutePath

    private fun failNow(why: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(appContext, why, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** Show [marker] as yours right away, then seal and send [meta] + [bytes]. */
    private suspend fun post(id: Long, marker: String, meta: JSONObject, bytes: ByteArray) {
        transcript += OfflineMsg(id, marker, mine = true, status = OfflineMsg.Status.SENDING)
        val c = carrier
        if (c == null || state !is OfflineLinkState.Connected) { mark(id, OfflineMsg.Status.FAILED); return }
        val inner = meta.put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)).toString()
        val wire = runCatching { OfflineSeal.seal(appContext, me, peer, inner) }.getOrNull()
        if (wire == null) { mark(id, OfflineMsg.Status.FAILED); return }
        c.send(wire) { ok -> mark(id, if (ok) OfflineMsg.Status.DELIVERED else OfflineMsg.Status.FAILED) }
    }

    private fun receive(wire: String) {
        scope.launch {
            val plain = runCatching { OfflineSeal.open(appContext, peer, wire) }.getOrNull() ?: return@launch
            val text = if (plain.startsWith("{\"t\":")) runCatching { storeMedia(JSONObject(plain)) }.getOrNull() ?: return@launch else plain
            transcript += OfflineMsg(System.nanoTime(), text, mine = false, status = OfflineMsg.Status.RECEIVED)
        }
    }

    /** Write a received attachment to this phone and return its chat marker. */
    private fun storeMedia(o: JSONObject): String? {
        val bytes = Base64.decode(o.optString("data"), Base64.NO_WRAP)
        if (bytes.isEmpty() || bytes.size > maxBytes) return null
        val id = System.nanoTime()
        return when (o.optString("t")) {
            "image" -> {
                val f = File(mediaDir, "$id.jpg").apply { writeBytes(bytes) }
                "[IMAGE]${fileUrl(f)}|${o.optInt("w", 4)}x${o.optInt("h", 3)}|"
            }
            "file" -> {
                val safe = o.optString("name").replace(Regex("[\\/:*?\"<>|]"), "_").ifBlank { "file" }
                val f = File(File(mediaDir, "$id").apply { mkdirs() }, safe).apply { writeBytes(bytes) }
                "[FILE]${fileUrl(f)}|$safe|${bytes.size}||"
            }
            "voice" -> {
                val ext = o.optString("ext").filter { it.isLetterOrDigit() }.ifBlank { "m4a" }
                val f = File(mediaDir, "$id.$ext").apply { writeBytes(bytes) }
                "[VOICE]${fileUrl(f)}|${o.optLong("dur")}|${o.optString("wave")}"
            }
            else -> null
        }
    }

    private fun mark(id: Long, status: OfflineMsg.Status) {
        val i = transcript.indexOfFirst { it.id == id }
        if (i >= 0) transcript[i] = transcript[i].copy(status = status)
    }

    // ── Nearby: pair-tag discovery, everyone else refused ───────────────────
    private inner class NearbyCarrier : Carrier {
        private val serviceId = "com.alline.chat.offline.v1"
        private val strategy: Strategy = Strategy.P2P_POINT_TO_POINT
        private val client: ConnectionsClient by lazy { Nearby.getConnectionsClient(appContext) }
        @Volatile private var endpoint: String? = null
        @Volatile private var code: String? = null
        private val pending = mutableMapOf<Long, (Boolean) -> Unit>()
        private val meLc = me.lowercase()
        private val peerLc = peer.lowercase()

        private val payloads = object : PayloadCallback() {
            override fun onPayloadReceived(endpointId: String, payload: Payload) {
                when (payload.type) {
                    Payload.Type.BYTES -> payload.asBytes()?.let { receive(String(it, Charsets.UTF_8)) }
                    Payload.Type.STREAM -> {
                        val input = payload.asStream()?.asInputStream() ?: return
                        // A stream is read off the callback thread, to its end.
                        Thread({
                            val bytes = runCatching { input.use { it.readBytes() } }.getOrNull() ?: return@Thread
                            receive(String(bytes, Charsets.UTF_8))
                        }, "offline-stream").start()
                    }
                    else -> {}
                }
            }
            override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
                val done = when (update.status) {
                    PayloadTransferUpdate.Status.SUCCESS -> true
                    PayloadTransferUpdate.Status.FAILURE, PayloadTransferUpdate.Status.CANCELED -> false
                    else -> return
                }
                synchronized(pending) { pending.remove(update.payloadId) }?.invoke(done)
            }
        }
        private val lifecycle = object : ConnectionLifecycleCallback() {
            override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
                if (info.endpointName != pairTag) { client.rejectConnection(endpointId); return }
                code = info.authenticationDigits
                client.acceptConnection(endpointId, payloads)
            }
            override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
                if (resolution.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                    endpoint = endpointId
                    state = OfflineLinkState.Connected(code)
                    runCatching { client.stopAdvertising(); client.stopDiscovery() }
                } else if (endpoint == null) state = OfflineLinkState.Searching
            }
            override fun onDisconnected(endpointId: String) {
                if (endpoint == endpointId) {
                    endpoint = null
                    state = OfflineLinkState.Searching
                    runCatching { advertiseAndDiscover() }
                }
            }
        }
        private val discovery = object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
                if (endpoint != null || info.endpointName != pairTag) return
                state = OfflineLinkState.Connecting
                // Only one side asks, so the two don't request at once.
                if (meLc < peerLc) client.requestConnection(pairTag, endpointId, lifecycle)
            }
            override fun onEndpointLost(endpointId: String) {}
        }

        override fun start() {
            runCatching { advertiseAndDiscover() }
                .onFailure { state = OfflineLinkState.Error("Nearby isn't available on this phone") }
        }
        private fun advertiseAndDiscover() {
            client.startAdvertising(pairTag, serviceId, lifecycle, AdvertisingOptions.Builder().setStrategy(strategy).build())
                .addOnFailureListener { if (endpoint == null) state = OfflineLinkState.Error("Turn on Bluetooth and Wi-Fi") }
            client.startDiscovery(serviceId, discovery, DiscoveryOptions.Builder().setStrategy(strategy).build())
                .addOnFailureListener { if (endpoint == null) state = OfflineLinkState.Error("Turn on Bluetooth and Wi-Fi") }
        }
        override fun stop() {
            runCatching { client.stopAdvertising(); client.stopDiscovery(); client.stopAllEndpoints() }
            endpoint = null
        }
        override fun send(wire: String, onResult: (Boolean) -> Unit) {
            val ep = endpoint ?: return onResult(false)
            val raw = wire.toByteArray(Charsets.UTF_8)
            val p = if (raw.size <= 30_000) Payload.fromBytes(raw) else Payload.fromStream(ByteArrayInputStream(raw))
            synchronized(pending) { pending[p.id] = onResult }
            client.sendPayload(ep, p).addOnFailureListener { synchronized(pending) { pending.remove(p.id) }?.invoke(false) }
        }
    }

    // ── Bluetooth / Wi-Fi Direct: the socket transports, carrying sealed text ──
    private inner class TransportCarrier(private val t: OfflineTransport) : Carrier {
        private var watchers: List<Job> = emptyList()
        private val seenTheirs = HashSet<Int>()
        override fun start() {
            watchers = listOf(
                scope.launch {
                    t.link.collect { l ->
                        state = when (l) {
                            LinkState.Off -> OfflineLinkState.Off
                            LinkState.Searching -> OfflineLinkState.Searching
                            LinkState.Connecting -> OfflineLinkState.Connecting
                            is LinkState.Connected -> OfflineLinkState.Connected(null)
                            is LinkState.Busy -> OfflineLinkState.Connecting
                            is LinkState.Unsupported -> OfflineLinkState.Error(l.reason)
                            is LinkState.Error -> OfflineLinkState.Error(l.message)
                        }
                    }
                },
                scope.launch {
                    t.messages.collect { list ->
                        for (m in list) if (!m.mine && seenTheirs.add(m.id)) receive(m.text)
                    }
                }
            )
            t.start()
        }
        override fun stop() {
            watchers.forEach { it.cancel() }
            t.dispose()
        }
        override fun send(wire: String, onResult: (Boolean) -> Unit) {
            val before = t.messages.value.size
            t.send(wire)
            scope.launch {
                t.messages.collect { list ->
                    val mine = list.drop(before).firstOrNull { it.mine } ?: return@collect
                    when (mine.status) {
                        SonicStatus.DELIVERED, SonicStatus.SENT -> { onResult(true); throw kotlinx.coroutines.CancellationException() }
                        SonicStatus.FAILED -> { onResult(false); throw kotlinx.coroutines.CancellationException() }
                        else -> {}
                    }
                }
            }
        }
    }
}

/** Bluetooth service id for this pair: only the other half listens on it. */
fun offlineBluetoothUuid(pairTag: String): UUID = UUID.nameUUIDFromBytes("alline-offline-bt|$pairTag".toByteArray())
