package com.alline.chat

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Live location — sharing where you are, for a while.
 *
 * ── The shape of it ──────────────────────────────────────────────────────────
 * Two halves, deliberately different:
 *
 *   The SESSION ("Pavel is sharing until 18:40") is an ordinary end-to-end
 *   encrypted message. It survives being offline, syncs to every device, and
 *   sits in the transcript like anything else.
 *
 *   The MOVEMENT is not. Each position is encrypted, relayed by the server and
 *   forgotten by everyone the moment a newer one arrives. Nothing keeps a
 *   trail. A chat app that stored where its users had been would be holding the
 *   single most sensitive thing it could hold, and the feature does not need it
 *   — a live location is only ever interesting while it is live.
 *
 * ── Why a foreground service ────────────────────────────────────────────────
 * Because the alternative does not work. Updates driven from the chat screen
 * stop the moment the user switches apps, which is precisely when someone is
 * walking somewhere and the other person is watching. Android requires a
 * visible notification to keep location running in the background, and that
 * notification is the honest thing anyway: while this is on, the user can see
 * it is on, and stop it from there.
 */
object LiveLocation {

    /** Durations offered when starting a share. */
    val DURATIONS: List<Pair<String, Long>> = listOf(
        "15 minutes" to 15 * 60_000L,
        "1 hour" to 60 * 60_000L,
        "8 hours" to 8 * 60 * 60_000L,
    )

    /** How often a position goes out while sharing. */
    private const val INTERVAL_MS = 12_000L
    /** Below this, a new fix is not worth a message — the dot would not move. */
    private const val MIN_MOVE_M = 15f

    const val TAG = "[LIVELOC]"

    data class Session(
        val id: String,
        val peer: String,
        val endsAt: Long,
    )

    /**
     * The share this device is broadcasting, if any.
     *
     * One at a time: sharing your location with two people at once is a
     * feature nobody asked for and a battery cost everybody would pay.
     */
    @Volatile
    var outgoing: Session? = null
        private set

    // ── The message that announces a session ────────────────────────────────

    fun encode(sessionId: String, endsAt: Long, label: String = ""): String =
        "$TAG$sessionId|$endsAt|${label.replace('|', ' ').trim()}"

    data class Announcement(val sessionId: String, val endsAt: Long, val label: String)

    fun parse(text: String): Announcement? {
        if (!text.startsWith(TAG)) return null
        val parts = text.removePrefix(TAG).split('|', limit = 3)
        val id = parts.getOrNull(0)?.trim().orEmpty()
        val endsAt = parts.getOrNull(1)?.trim()?.toLongOrNull() ?: return null
        if (id.isEmpty()) return null
        return Announcement(id, endsAt, parts.getOrNull(2)?.trim().orEmpty())
    }

    // ── Positions received from other people ────────────────────────────────

    data class Fix(val lat: Double, val lon: Double, val at: Long, val label: String)

    /** sessionId → newest known position. Memory only, by design. */
    private val incoming = androidx.compose.runtime.mutableStateMapOf<String, Fix>()

    fun fixFor(sessionId: String): Fix? = incoming[sessionId]

    fun onFix(sessionId: String, lat: Double, lon: Double, at: Long, label: String) {
        val prev = incoming[sessionId]
        // Out-of-order arrivals are normal on a flaky link; an older point must
        // never overwrite a newer one.
        if (prev != null && prev.at >= at) return
        incoming[sessionId] = Fix(lat, lon, at, label)
    }

    fun onStopped(sessionId: String) {
        incoming.remove(sessionId)
        endedSessions.add(sessionId)
    }

    /** Sessions we know have ended, so the bubble stops saying "live". */
    private val endedSessions = androidx.compose.runtime.mutableStateListOf<String>()

    fun hasEnded(sessionId: String): Boolean = endedSessions.contains(sessionId)

    /** True while a session should still be treated as live. */
    fun isLive(a: Announcement): Boolean =
        !hasEnded(a.sessionId) && System.currentTimeMillis() < a.endsAt

    // ── Sending ─────────────────────────────────────────────────────────────

    private const val PREFS = "alline_live_location"

    /**
     * Remember the running share across process death.
     *
     * `outgoing` lives in memory, and Android kills app processes routinely —
     * a phone in a pocket for ten minutes is the NORMAL case for a live share.
     * Without this the service never came back, no positions were sent, and
     * both sides sat on "Waiting for location…" with nothing to explain it.
     */
    private fun remember(context: Context, session: Session?) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (session == null) p.clear() else {
            p.putString("id", session.id)
                .putString("peer", session.peer)
                .putLong("endsAt", session.endsAt)
        }
        p.apply()
    }

    /** Restart a share that was running when the process died. */
    fun restoreIfNeeded(context: Context) {
        if (outgoing != null) return
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = p.getString("id", null) ?: return
        val peer = p.getString("peer", null) ?: return
        val endsAt = p.getLong("endsAt", 0L)
        if (endsAt <= System.currentTimeMillis()) { remember(context, null); return }
        if (!LocationShare.hasPermission(context)) { remember(context, null); return }

        val session = Session(id, peer, endsAt)
        outgoing = session
        DebugState.log("LiveLoc", "restoring share sid=${id.take(6)} to=$peer")
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, LiveLocationService::class.java).apply {
                    putExtra("peer", peer)
                    putExtra("sessionId", id)
                    putExtra("endsAt", endsAt)
                }
            )
        }.onFailure {
            // Android forbids starting a foreground service from the
            // background in some states; the share is over rather than
            // silently half-alive.
            DebugState.log("LiveLoc", "restore failed: ${it.message}")
            outgoing = null
            remember(context, null)
        }
    }

    fun start(context: Context, peer: String, durationMs: Long): Session {
        val session = Session(
            id = java.util.UUID.randomUUID().toString().take(16),
            peer = peer,
            endsAt = System.currentTimeMillis() + durationMs,
        )
        outgoing = session
        remember(context, session)
        DebugState.log("LiveLoc", "start sid=${session.id.take(6)} to=$peer for ${durationMs / 60000}m")
        val intent = Intent(context, LiveLocationService::class.java).apply {
            putExtra("peer", peer)
            putExtra("sessionId", session.id)
            putExtra("endsAt", session.endsAt)
        }
        ContextCompat.startForegroundService(context, intent)
        return session
    }

    fun stop(context: Context) {
        val session = outgoing ?: return
        outgoing = null
        remember(context, null)
        runCatching { context.stopService(Intent(context, LiveLocationService::class.java)) }
        NetworkModule.sendLiveLocationStop(session.peer, session.id)
        onStopped(session.id)
    }

    /** One tick of the loop the service runs. Extracted so it can be reasoned about. */
    internal suspend fun pushOnce(context: Context, session: Session, last: Location?): Location? {
        val loc = LocationShare.current(context, maxAgeMs = 20_000L)
        if (loc == null) {
            DebugState.log("LiveLoc", "no fix available; will retry")
            return last
        }
        if (last != null && last.distanceTo(loc) < MIN_MOVE_M &&
            System.currentTimeMillis() - last.time < 60_000L
        ) {
            // Standing still: skip the send, but keep the fix so the next
            // comparison is against something real.
            return loc
        }
        val label = withContext(Dispatchers.IO) {
            PlaceNames.describe(context, loc.latitude, loc.longitude)
        }
        val sent = NetworkModule.sendLiveLocation(
            context = context,
            peer = session.peer,
            sessionId = session.id,
            endsAt = session.endsAt,
            lat = loc.latitude,
            lon = loc.longitude,
            label = label,
        )
        // Record it locally as well as sending it.
        //
        // The sender used to learn its own position only by waiting for the
        // server to echo the relay back — so if the socket was down, or the
        // echo was missed, the person doing the sharing sat on "Waiting for
        // location…" while everyone else could see them fine. We already know
        // where we are; there is no reason to ask the network.
        onFix(session.id, loc.latitude, loc.longitude, System.currentTimeMillis(), label)
        DebugState.log(
            "LiveLoc",
            "push sid=${session.id.take(6)} to=${session.peer} sent=$sent label='${label.take(24)}'"
        )
        return loc
    }

    internal const val INTERVAL = INTERVAL_MS
}

/**
 * Keeps a live share running while the app is not on screen.
 *
 * Stops itself when the session expires, so a forgotten share cannot run for
 * ever — the duration the user picked is a hard stop, not a suggestion.
 */
class LiveLocationService : Service() {

    private var scope: CoroutineScope? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val peer = intent?.getStringExtra("peer").orEmpty()
        val sessionId = intent?.getStringExtra("sessionId").orEmpty()
        val endsAt = intent?.getLongExtra("endsAt", 0L) ?: 0L
        if (peer.isEmpty() || sessionId.isEmpty() || endsAt <= System.currentTimeMillis()) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification(peer, endsAt))

        scope?.cancel()
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        val session = LiveLocation.Session(sessionId, peer, endsAt)
        s.launch {
            var last: android.location.Location? = null
            while (System.currentTimeMillis() < endsAt && LiveLocation.outgoing?.id == sessionId) {
                last = runCatching { LiveLocation.pushOnce(applicationContext, session, last) }
                    .getOrDefault(last)
                delay(LiveLocation.INTERVAL)
            }
            // Ran to the end of its time: tell the other side and tidy up.
            if (LiveLocation.outgoing?.id == sessionId) {
                LiveLocation.stop(applicationContext)
            }
            stopSelf()
        }
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    private fun buildNotification(peer: String, endsAt: Long): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm.getNotificationChannel(CHANNEL_ID) == null
        ) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Live location",
                    // Low: this is a status, not an event. It must be visible —
                    // Android requires it — but it should never buzz.
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "Shown while you are sharing your live location." }
            )
        }
        val until = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(endsAt))
        val open = android.app.PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE
        )
        return androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sharing live location")
            .setContentText("With $peer until $until")
            .setSmallIcon(R.drawable.ic_sf_location)
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "live_location"
        private const val NOTIFICATION_ID = 4711
    }
}

/**
 * Turning coordinates into "Erebuni Mall".
 *
 * Uses Android's own Geocoder, which costs nothing, needs no API key and no
 * account, and — the reason that matters here — keeps the lookup on the
 * device's own terms rather than sending every shared position to a third-party
 * geocoding service Alline would then be responsible for.
 *
 * Results are cached by rounded coordinate: the same place looked up twice a
 * minute apart should not be two network calls.
 */
object PlaceNames {

    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun key(lat: Double, lon: Double) =
        "%.4f,%.4f".format(java.util.Locale.US, lat, lon)   // ~11 m, plenty for a name

    /** Blocking. Call it off the main thread. */
    fun describe(context: Context, lat: Double, lon: Double): String {
        val k = key(lat, lon)
        cache[k]?.let { return it }
        val name = runCatching {
            @Suppress("DEPRECATION")
            val list = android.location.Geocoder(context, java.util.Locale.getDefault())
                .getFromLocation(lat, lon, 1)
            val a = list?.firstOrNull() ?: return@runCatching ""
            // featureName is the venue ("Erebuni Mall") when there is one;
            // otherwise fall back to street, then locality. A bare house number
            // is worse than nothing, so it is skipped.
            val feature = a.featureName?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
            val street = a.thoroughfare?.takeIf { it.isNotBlank() }
            val locality = a.locality ?: a.subAdminArea ?: a.adminArea
            listOfNotNull(feature ?: street, locality)
                .distinct()
                .joinToString(", ")
                .take(80)
        }.getOrDefault("")
        if (name.isNotBlank()) cache[k] = name
        return name
    }
}

/** "3 minutes ago", for the freshness line under a live pin. */
fun relativeAgo(millis: Long): String {
    val s = ((System.currentTimeMillis() - millis) / 1000L).coerceAtLeast(0L)
    return when {
        s < 15 -> "just now"
        s < 60 -> "$s seconds ago"
        s < 120 -> "1 minute ago"
        s < 3600 -> "${s / 60} minutes ago"
        s < 7200 -> "1 hour ago"
        else -> "${s / 3600} hours ago"
    }
}
