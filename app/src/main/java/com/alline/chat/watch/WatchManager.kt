package com.alline.chat.watch

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.socket.client.Ack
import io.socket.client.Socket
import io.socket.emitter.Emitter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * WatchTogether on this device: one session at a time, one place that owns it.
 *
 *   Idle ──start()──▶ Outgoing ──a guest joins──▶ Active ──leave/end/kick──▶ Idle
 *   Idle ──wt_incoming──▶ Incoming ──accept()──▶ Active
 *
 * The server (server/src/watch.ts) is the source of truth for what is playing
 * and where the host is; this object keeps the local player in step with it
 * through [WatchSync], keeps the voice room (via [WatchVoice]) alive, and
 * re-asks the server for the whole picture after any reconnect, so a dropped
 * socket can never leave two people watching different minutes.
 *
 * Every server call uses an acknowledgement — the app always learns whether an
 * action took, so there are no "I think I paused" states to drift.
 */
object WatchManager {
    private const val TAG = "WatchTogether"
    /** The host's heartbeat — keeps everyone's "host is here" marker live. */
    private const val TICK_MS = 2_000L
    /** How often a following guest re-checks drift between heartbeats. */
    private const val FOLLOW_MS = 1_000L
    const val SKIP = 10.0
    /** How far the video steps back while a friend talks. */
    private const val DUCK_TO = 0.3f

    sealed class Phase {
        object Idle : Phase()
        /** Ringing someone. [status] is what to say under their name. */
        data class Outgoing(val peer: String, val media: WatchMedia, val status: String, val failed: Boolean = false) : Phase()
        data class Incoming(val id: String, val from: String, val title: String, val poster: String?, val youtube: Boolean) : Phase()
        data class Active(val id: String) : Phase()
    }

    /** The session as the UI needs it. */
    data class Live(
        val id: String,
        val host: String,
        val media: WatchMedia,
        val playback: Playback,
        val members: List<WatchMember>,
        val invites: List<WatchInvite>,
        val queue: List<WatchMedia> = emptyList(),
        val started: Boolean = true,
    )

    /** A small pill over the video ("Host paused"). [seq] re-triggers equal text. */
    data class Pill(val text: String, val seq: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())

    private val _phase = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = _phase
    private val _live = MutableStateFlow<Live?>(null)
    val live: StateFlow<Live?> = _live
    private val _mode = MutableStateFlow(WatchSync.Mode.FOLLOWING)
    val mode: StateFlow<WatchSync.Mode> = _mode
    private val _pill = MutableStateFlow<Pill?>(null)
    val pill: StateFlow<Pill?> = _pill
    private val _player = MutableStateFlow<WatchPlayer?>(null)
    val player: StateFlow<WatchPlayer?> = _player
    /** One-shot messages for a toast ("The host removed you"). */
    private val _notice = MutableStateFlow<Pill?>(null)
    val notice: StateFlow<Pill?> = _notice
    /** Whose profile the video picker was opened from, while it is open. */
    private val _picker = MutableStateFlow<String?>(null)
    val picker: StateFlow<String?> = _picker

    fun openPicker(peer: String) {
        if (_phase.value is Phase.Idle) _picker.value = peer.lowercase()
        else toast("Finish your current WatchTogether first")
    }
    fun closePicker() { _picker.value = null }

    private var appContext: Context? = null
    var voice: WatchVoice? = null
        private set
    private var socket: Socket? = null
    private var me: String = ""
    private var voiceCreds: VoiceCreds? = null
    private var micAllowed = false
    /** server time − local time, in ms. Refined by wt_time pings. */
    @Volatile private var clockOffset = 0L
    private var bestRtt = Long.MAX_VALUE
    private var tickJob: Job? = null
    private var followJob: Job? = null
    private var echoJob: Job? = null
    private var duckJob: Job? = null
    private var seq = 0L
    /** An accept tapped on a notification before the socket was ready. */
    private var pendingAccept: String? = null
    /**
     * Host only: whether the host MEANS the video to be playing. Kept apart from
     * the player's own state, because a player can be stopped by something
     * other than the host (audio focus taken by the voice room, a WebView
     * quirk). Guests are pulled back by [followStep] every second; this is the
     * host's equivalent — without it a stalled host player stayed stopped while
     * every guest kept watching.
     */
    private var hostWantsPlaying = false
    /** When the host's player was last put back into play, to avoid a play() storm. */
    private var lastHostRepair = 0L

    // ── Wiring ──────────────────────────────────────────────────────────────

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            voice = WatchVoice(context.applicationContext, scope)
        }
    }

    private val listeners = mapOf<String, Emitter.Listener>(
        "wt_incoming" to Emitter.Listener { a -> onMain { onIncoming(a.json()) } },
        "wt_incoming_cancelled" to Emitter.Listener { a -> onMain { onIncomingCancelled(a.json()) } },
        "wt_state" to Emitter.Listener { a -> onMain { onState(a.json()) } },
        "wt_tick" to Emitter.Listener { a -> onMain { onTick(a.json()) } },
        "wt_members" to Emitter.Listener { a -> onMain { onMembers(a.json()) } },
        "wt_all_declined" to Emitter.Listener { a -> onMain { onAllDeclined(a.json()) } },
        "wt_kicked" to Emitter.Listener { a -> onMain { onKicked(a.json()) } },
        "wt_ended" to Emitter.Listener { a -> onMain { onEnded(a.json()) } },
        "wt_force_mute" to Emitter.Listener { _ -> onMain { onForceMute() } },
        "wt_queue" to Emitter.Listener { a -> onMain { onQueue(a.json()) } },
        "wt_started" to Emitter.Listener { a -> onMain { onStarted(a.json()) } },
        "wt_media" to Emitter.Listener { a -> onMain { onMedia(a.json()) } },
        Socket.EVENT_CONNECT to Emitter.Listener { _ -> onMain { onReconnected() } },
    )

    /** Called by MainApp whenever the signed-in socket changes. */
    fun bind(s: Socket?, username: String) {
        if (socket === s && me == username.lowercase()) return
        socket?.let { old -> listeners.forEach { (e, l) -> old.off(e, l) } }
        socket = s
        me = username.lowercase()
        s?.let { new -> listeners.forEach { (e, l) -> new.on(e, l) } }
        if (s?.connected() == true) onReconnected()
    }

    fun me(): String = me

    // ── Starting ────────────────────────────────────────────────────────────

    fun start(peer: String, media: WatchMedia, canUseMic: Boolean) {
        val to = peer.lowercase()
        micAllowed = canUseMic
        if (_phase.value !is Phase.Idle) cleanup(sendLeave = true)
        _phase.value = Phase.Outgoing(to, media, "Ringing…")
        emit("wt_create", JSONObject().put("to", to).put("media", media.toJson())) { r ->
            val o = _phase.value as? Phase.Outgoing ?: return@emit
            if (r?.optBoolean("ok") != true) {
                _phase.value = o.copy(status = outgoingError(r?.optString("error")), failed = true)
                return@emit
            }
            val snap = SessionSnapshot.from(r.optJSONObject("session"))
            voiceCreds = voiceFrom(r.optJSONObject("voice"))
            snap?.let { adoptClock(it.serverNow); _live.value = it.toLive() }
        }
    }

    private fun outgoingError(e: String?) = when (e) {
        "busy" -> "Already watching something"
        "unavailable" -> "Not available right now"
        null, "" -> "Couldn’t reach Alline — check your connection"
        else -> e
    }

    fun cancelOutgoing() {
        val o = _phase.value as? Phase.Outgoing ?: return
        _live.value?.let { l -> emit("wt_cancel_invite", JSONObject().put("id", l.id).put("to", o.peer)) }
        cleanup(sendLeave = true)
    }

    // ── Being invited ───────────────────────────────────────────────────────

    private fun onIncoming(o: JSONObject?) {
        o ?: return
        val id = o.optString("id").ifBlank { return }
        if (_phase.value !is Phase.Idle) return            // busy with something else: let it ring out
        val m = o.optJSONObject("media")
        o.optLong("serverNow").takeIf { it > 0 }?.let { adoptClock(it) }
        _phase.value = Phase.Incoming(
            id = id,
            from = o.optString("from").lowercase(),
            title = m?.optString("title").orEmpty().ifBlank { "a video" },
            poster = m?.optString("poster")?.takeIf { it.startsWith("http") },
            youtube = m?.optString("type") == "youtube",
        )
        appContext?.let { WatchRingtone.start(it) }
    }

    /** From a push or notification tap on a cold start — the socket missed the ring. */
    fun showIncomingFromPush(id: String, from: String, title: String) {
        if (_phase.value is Phase.Idle) {
            _phase.value = Phase.Incoming(id, from.lowercase(), title.ifBlank { "a video" }, null, false)
            appContext?.let { WatchRingtone.start(it) }
        }
    }

    private fun onIncomingCancelled(o: JSONObject?) {
        val id = o?.optString("id") ?: return
        val inc = _phase.value as? Phase.Incoming ?: return
        if (inc.id != id) return
        WatchRingtone.stop()
        appContext?.let { WatchNotifications.cancelInvite(it) }
        _phase.value = Phase.Idle
        if (o.optString("reason") == "missed") toast("Missed WatchTogether from @${inc.from}")
    }

    fun accept(id: String, canUseMic: Boolean) {
        micAllowed = canUseMic
        WatchRingtone.stop()
        appContext?.let { WatchNotifications.cancelInvite(it) }
        if (socket?.connected() != true) { pendingAccept = id; return }
        emit("wt_accept", JSONObject().put("id", id)) { r ->
            if (r?.optBoolean("ok") != true) {
                _phase.value = Phase.Idle
                toast(r?.optString("error")?.ifBlank { null } ?: "Couldn’t join — check your connection")
                return@emit
            }
            val snap = SessionSnapshot.from(r.optJSONObject("session")) ?: run { _phase.value = Phase.Idle; return@emit }
            voiceCreds = voiceFrom(r.optJSONObject("voice"))
            activate(snap)
        }
    }

    fun decline(id: String) {
        WatchRingtone.stop()
        appContext?.let { WatchNotifications.cancelInvite(it) }
        _phase.value = Phase.Idle
        if (socket?.connected() == true) emit("wt_decline", JSONObject().put("id", id))
        else scope.launch(Dispatchers.IO) { com.alline.chat.NetworkModule.watchDecline(id) }
    }

    // ── The session ─────────────────────────────────────────────────────────

    private fun activate(snap: SessionSnapshot) {
        Log.i(TAG, "active ${snap.id} host=${snap.host} me=$me media=${snap.media.type} playing=${snap.playback.playing}")
        hostWantsPlaying = snap.playback.playing
        adoptClock(snap.serverNow)
        _live.value = snap.toLive()
        _mode.value = WatchSync.Mode.FOLLOWING
        _phase.value = Phase.Active(snap.id)
        measureClock()
        voiceCreds?.let { voice?.connect(it, micAllowed) }
        appContext?.let { WatchSessionService.start(it, snap.media.title) }
        startLoops()
        // The player itself is created by the screen (it needs a window);
        // [attachPlayer] snaps it to the host the moment it exists.
    }

    /** WatchScreen hands over the player it created; this syncs it to the session. */
    fun attachPlayer(p: WatchPlayer) {
        if (_player.value === p) return
        _player.value?.release()
        _player.value = p
        val l = _live.value ?: return
        val hostPos = l.playback.positionAt(serverNow(), l.media.duration)
        Log.i(TAG, "attach ${p.javaClass.simpleName} host=${l.host == me} pos=$hostPos playing=${l.playback.playing}")
        if (hostPos > 0.5) syncSeek(p, hostPos + if (l.playback.playing && l.host != me) leadFor(p) else 0.0)
        if (l.playback.playing) p.play() else p.pause()
    }

    fun isHost(): Boolean = _live.value?.host == me

    fun hostPosition(): Double {
        val l = _live.value ?: return 0.0
        return l.playback.positionAt(serverNow(), l.media.duration ?: _player.value?.state?.value?.durationSec?.takeIf { it > 0 })
    }

    // ── Controls (host: everyone; guest: only themselves) ───────────────────

    fun togglePlay() {
        val p = _player.value ?: return
        if (p.state.value.playing) pause() else play()
    }

    fun play() = act("play") { it.play() }
    fun pause() = act("pause") { it.pause() }

    fun skip(by: Double) {
        val p = _player.value ?: return
        val dur = p.state.value.durationSec.takeIf { it > 0 }
        val to = (p.positionNow() + by).coerceIn(0.0, dur ?: Double.MAX_VALUE)
        act("skip", pos = to, delta = by) { it.seekTo(to) }
    }

    fun seekTo(seconds: Double) = act("seek", pos = seconds) { it.seekTo(seconds) }

    /** Apply locally, then — only if we are the host — tell everyone. */
    private fun act(action: String, pos: Double? = null, delta: Double? = null, local: (WatchPlayer) -> Unit) {
        val p = _player.value ?: return
        val l = _live.value ?: return
        Log.i(TAG, "act $action host=${l.host == me} player=${p.state.value}")
        if (l.host == me) when (action) { "play" -> hostWantsPlaying = true; "pause" -> hostWantsPlaying = false }
        local(p)
        if (l.host != me) {
            _mode.value = WatchSync.Mode.INDEPENDENT
            return
        }
        val now = pos ?: p.positionNow()
        val playing = when (action) { "play" -> true; "pause" -> false; else -> p.state.value.playing }
        // Optimistic: the host's own record moves now, not one round trip later.
        _live.value = l.copy(playback = Playback(playing, now, serverNow(), l.playback.rate))
        val body = JSONObject().put("id", l.id).put("action", action).put("pos", now).put("playing", playing)
        delta?.let { body.put("delta", it) }
        emit("wt_control", body) { r ->
            if (r?.optBoolean("ok") != true) toast(r?.optString("error")?.ifBlank { null } ?: "That didn’t reach everyone")
        }
    }

    // ── Seek latency: how long THIS player takes to play again after a seek ───
    // Measured on every sync seek and smoothed. Guests seek to where the host
    // will be after that long, so they land in step instead of behind.
    private var seekLead = 0.8                   // seconds; a first guess until measured
    private var seekStartedAt = 0L
    private var seekHostWasPlaying = false
    private fun leadFor(p: WatchPlayer): Double = seekLead.coerceIn(0.2, if (p is YouTubeWatchPlayer) 4.0 else 3.0)
    private fun syncSeek(p: WatchPlayer, to: Double) {
        seekStartedAt = System.currentTimeMillis()
        seekHostWasPlaying = _live.value?.playback?.playing == true
        p.seekTo(to)
    }
    /** Called on every follow tick: closes a pending measurement once playback is back. */
    private fun noteSeekSettled(p: WatchPlayer) {
        if (seekStartedAt == 0L) return
        val st = p.state.value
        if (st.buffering || !st.ready) return
        val took = (System.currentTimeMillis() - seekStartedAt) / 1000.0
        seekStartedAt = 0L
        // Only seeks made while the host played tell us how far ahead to aim.
        if (seekHostWasPlaying && took in 0.05..10.0) seekLead = seekLead * 0.5 + took * 0.5
        Log.i(TAG, "seek settled in ${"%.2f".format(took)}s, lead now ${"%.2f".format(seekLead)}s")
    }

    /** The "sync with host" marker: back onto the host's exact frame. */
    fun syncToHost() {
        val p = _player.value ?: return
        val l = _live.value ?: return
        syncSeek(p, hostPosition() + if (l.playback.playing) leadFor(p) else 0.0)
        p.setRate(1f)
        if (l.playback.playing) p.play() else p.pause()
        _mode.value = WatchSync.Mode.FOLLOWING
    }

    // ── The lobby: a voice call until the host starts the video ────────────

    /** Host: leave the lobby — the video starts for everyone. */
    fun startWatching(onFailed: () -> Unit = {}) {
        val l = _live.value ?: return onFailed()
        if (l.host != me) return onFailed()
        emit("wt_start", JSONObject().put("id", l.id)) { r ->
            if (r?.optBoolean("ok") != true) {
                toast(r?.optString("error")?.ifBlank { null } ?: "Couldn’t start — try again")
                onFailed()
            }
        }
    }

    private fun onStarted(o: JSONObject?) {
        o ?: return
        val l = _live.value ?: return
        if (o.optString("id") != l.id) return
        val pb = Playback.from(o.optJSONObject("playback")) ?: return
        o.optLong("serverNow").takeIf { it > 0 }?.let { adoptClock(it) }
        if (l.host == me) hostWantsPlaying = true
        _mode.value = WatchSync.Mode.FOLLOWING
        // The watch screen mounts now and builds the player at the host's position.
        _live.value = l.copy(started = true, playback = pb)
    }

    // ── The queue (host adds and removes; "next" moves everyone on) ─────────

    fun queueAdd(media: WatchMedia, onResult: (String?) -> Unit = {}) {
        val l = _live.value ?: return onResult("Still starting — try again in a moment")
        emit("wt_queue_add", JSONObject().put("id", l.id).put("media", media.toJson())) { r ->
            onResult(if (r?.optBoolean("ok") == true) null else r?.optString("error")?.ifBlank { null } ?: "Couldn’t add that")
        }
    }

    fun queueRemove(index: Int) {
        val l = _live.value ?: return
        emit("wt_queue_remove", JSONObject().put("id", l.id).put("index", index)) { r ->
            if (r?.optBoolean("ok") != true) toast(r?.optString("error")?.ifBlank { null } ?: "Couldn’t change the queue")
        }
    }

    private var advancing = false
    /** Host: everyone moves on to the next video in the queue. */
    fun playNext() {
        val l = _live.value ?: return
        if (l.host != me || l.queue.isEmpty() || advancing) return
        advancing = true
        emit("wt_next", JSONObject().put("id", l.id)) { r ->
            if (r?.optBoolean("ok") != true) advancing = false
        }
    }

    private fun onQueue(o: JSONObject?) {
        o ?: return
        val l = _live.value ?: return
        if (o.optString("id") != l.id) return
        _live.value = l.copy(queue = SessionSnapshot.queueFrom(o.optJSONArray("queue")))
    }

    /** A new video for everyone: drop the old player; the screen builds the next one. */
    private fun onMedia(o: JSONObject?) {
        o ?: return
        val l = _live.value ?: return
        if (o.optString("id") != l.id) return
        val media = WatchMedia.from(o.optJSONObject("media")) ?: return
        val pb = Playback.from(o.optJSONObject("playback")) ?: return
        o.optLong("serverNow").takeIf { it > 0 }?.let { adoptClock(it) }
        advancing = false
        if (l.host == me) hostWantsPlaying = pb.playing
        _player.value?.release()
        _player.value = null
        _mode.value = WatchSync.Mode.FOLLOWING
        _live.value = l.copy(media = media, playback = pb, queue = SessionSnapshot.queueFrom(o.optJSONArray("queue")))
        showPill("Up next: ${media.title}")
    }

    // ── People ──────────────────────────────────────────────────────────────

    fun invite(user: String, onResult: (String?) -> Unit = {}) {
        val l = _live.value ?: return
        emit("wt_invite", JSONObject().put("id", l.id).put("to", user.lowercase())) { r ->
            onResult(if (r?.optBoolean("ok") == true) null else outgoingError(r?.optString("error")))
        }
    }

    fun kick(user: String) {
        val l = _live.value ?: return
        emit("wt_kick", JSONObject().put("id", l.id).put("user", user)) { r ->
            if (r?.optBoolean("ok") != true) toast(r?.optString("error") ?: "Couldn’t remove them")
        }
    }

    fun hostMute(user: String, muted: Boolean) {
        val l = _live.value ?: return
        emit("wt_mute", JSONObject().put("id", l.id).put("user", user).put("muted", muted))
    }

    fun setMic(on: Boolean) {
        if (on && !micAllowed) return
        voice?.setMic(on)
    }

    fun micPermissionGranted() {
        micAllowed = true
        if (voice?.connected?.value == true) voice?.setMic(true)
    }

    /** A guest leaves; a host ending it for everyone uses [endForEveryone]. */
    fun leave() {
        val id = _live.value?.id ?: return cleanup(sendLeave = false)
        emit("wt_leave", JSONObject().put("id", id))
        cleanup(sendLeave = false)
    }

    fun endForEveryone() {
        val id = _live.value?.id ?: return cleanup(sendLeave = false)
        emit("wt_end", JSONObject().put("id", id))
        cleanup(sendLeave = false)
    }

    // ── Server events ───────────────────────────────────────────────────────

    private fun onState(o: JSONObject?) {
        o ?: return
        val l = _live.value ?: return
        if (o.optString("id") != l.id) return
        val pb = Playback.from(o.optJSONObject("playback")) ?: return
        o.optLong("serverNow").takeIf { it > 0 }?.let { adoptClock(it) }
        _live.value = l.copy(playback = pb)
        val action = o.optString("action")
        val by = o.optString("by").lowercase()
        Log.i(TAG, "state $action by=$by playing=${pb.playing} pos=${pb.pos}")
        if (action == "first_join") hostWantsPlaying = pb.playing
        val delta = if (o.has("delta")) o.optDouble("delta") else null
        val hostPos = pb.positionAt(serverNow(), l.media.duration)

        // The host's own actions were applied locally already; only a join
        // (which the server performs for them) needs applying here.
        val p = _player.value
        if (p != null && (l.host != me || action == "first_join")) {
            val d = WatchSync.onHostAction(action, delta, hostPos, pb.playing, p.positionNow(), p.state.value.playing, _mode.value, l.media.duration,
                lead = if (l.host != me) leadFor(p) else 0.0)
            apply(p, d.steps)
            _mode.value = d.mode
        }
        WatchSync.pillFor(action, delta, by, me, hostPos, l.host == me)?.let { showPill(it) }
    }

    private fun onTick(o: JSONObject?) {
        o ?: return
        val l = _live.value ?: return
        if (o.optString("id") != l.id) return
        val pb = Playback.from(o.optJSONObject("playback")) ?: return
        o.optLong("serverNow").takeIf { it > 0 }?.let { adoptClock(it) }
        _live.value = l.copy(playback = pb)
        followStep()
    }

    private fun onMembers(o: JSONObject?) {
        o ?: return
        val l = _live.value ?: return
        if (o.optString("id") != l.id) return
        val members = SessionSnapshot.membersFrom(o.optJSONArray("members"))
        val invites = SessionSnapshot.invitesFrom(o.optJSONArray("invites"))
        val prev = l.members.map { it.user }.toSet()
        _live.value = l.copy(members = members, invites = invites)

        when (val ph = _phase.value) {
            is Phase.Outgoing -> {
                // First guest in: the session begins for the host.
                if (members.any { !it.isHost }) {
                    _live.value?.let { live ->
                        activate(SessionSnapshot(live.id, live.host, live.media, live.playback, members, invites, serverNow(),
                            queue = live.queue, started = live.started))
                    }
                } else {
                    when (invites.firstOrNull { it.user == ph.peer }?.state) {
                        "missed" -> _phase.value = ph.copy(status = "No answer", failed = true)
                        "declined" -> _phase.value = ph.copy(status = "Declined", failed = true)
                        "busy" -> _phase.value = ph.copy(status = "Already watching something", failed = true)
                    }
                }
            }
            is Phase.Active -> {
                // Name arrivals and departures for everyone already watching.
                val now = members.map { it.user }.toSet()
                (now - prev).filter { it != me }.forEach { showPill("@$it joined") }
                (prev - now).filter { it != me }.forEach { showPill("@$it left") }
            }
            else -> Unit
        }
    }

    private fun onAllDeclined(o: JSONObject?) {
        val ph = _phase.value as? Phase.Outgoing ?: return
        if (o?.optString("id") != _live.value?.id) return
        _phase.value = ph.copy(status = "Declined", failed = true)
    }

    private fun onKicked(o: JSONObject?) {
        if (o?.optString("id") != _live.value?.id) return
        cleanup(sendLeave = false)
        toast("The host removed you from WatchTogether")
    }

    private fun onEnded(o: JSONObject?) {
        val l = _live.value
        if (o?.optString("id") != l?.id) return
        val host = l?.host.orEmpty()
        val wasHost = host == me
        val wasOutgoing = _phase.value is Phase.Outgoing
        cleanup(sendLeave = false)
        if (!wasHost && !wasOutgoing) toast(when (o?.optString("reason")) {
            "host_lost" -> "@$host lost connection — WatchTogether ended"
            "host_left", "ended" -> "@$host ended WatchTogether"
            else -> "WatchTogether ended"
        })
    }

    private fun onForceMute() {
        voice?.setMic(false)
        showPill("The host muted you")
    }

    /** Back online: re-ask for the whole session rather than trusting what we had. */
    private fun onReconnected() {
        pendingAccept?.let { id -> pendingAccept = null; accept(id, micAllowed); return }
        val l = _live.value ?: return
        if (_phase.value !is Phase.Active && _phase.value !is Phase.Outgoing) return
        emit("wt_rejoin", JSONObject().put("id", l.id)) { r ->
            if (r?.optBoolean("ok") != true) {
                cleanup(sendLeave = false)
                toast(r?.optString("error")?.ifBlank { null } ?: "WatchTogether ended while you were offline")
                return@emit
            }
            val snap = SessionSnapshot.from(r.optJSONObject("session")) ?: return@emit
            adoptClock(snap.serverNow)
            _live.value = snap.toLive()
            if (voice?.connected?.value != true) voiceFrom(r.optJSONObject("voice"))?.let { voiceCreds = it; voice?.connect(it, micAllowed) }
            followStep(force = true)
        }
    }

    // ── Loops ───────────────────────────────────────────────────────────────

    private fun startLoops() {
        tickJob?.cancel(); followJob?.cancel(); echoJob?.cancel(); duckJob?.cancel()
        // Ducking — the same on the web (watch.js): while someone else is
        // talking the video eases down to 30 %, so you hear them over the
        // film, and it eases back up a moment after they stop. Down fast so
        // the first word isn't lost, up gently.
        duckJob = scope.launch {
            val v = voice ?: return@launch
            var level = 1f
            var lastOther = 0L
            while (isActive) {
                val now = System.currentTimeMillis()
                if (v.speaking.value.any { it != me }) lastOther = now
                val target = if (now - lastOther < 700) DUCK_TO else 1f
                val step = if (target < level) 0.12f else 0.04f
                val next = if (kotlin.math.abs(target - level) <= step) target else level + kotlin.math.sign(target - level) * step
                if (next != level) { level = next; _player.value?.setVolume(level) }
                delay(50)
            }
        }
        tickJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                val l = _live.value ?: continue
                val p = _player.value ?: continue
                if (l.host != me) continue
                val st = p.state.value
                if (!st.ready) { Log.i(TAG, "host tick skipped: player not ready $st"); continue }
                if (st.ended) {
                    // The video finished: the queue takes over, for everyone.
                    if (l.queue.isNotEmpty()) { playNext(); continue }
                    hostWantsPlaying = false
                }
                var playing = st.playing
                if (hostWantsPlaying && !st.playing && !st.buffering && st.error == null) {
                    // Stopped without the host asking: put it back, and keep
                    // telling everyone it plays — it is about to again.
                    val now = System.currentTimeMillis()
                    if (now - lastHostRepair > 1_500) {
                        lastHostRepair = now
                        Log.w(TAG, "host player stopped on its own ($st) — resuming")
                        p.play()
                    }
                    playing = true
                }
                val body = JSONObject().put("id", l.id).put("pos", p.positionNow()).put("playing", playing)
                if (st.durationSec > 0) body.put("duration", st.durationSec)
                socket?.emit("wt_tick", body)
                // Keep our own record honest too (buffering, end of video).
                _live.value = l.copy(playback = Playback(playing, p.positionNow(), serverNow(), l.playback.rate))
            }
        }
        followJob = scope.launch {
            while (isActive) { delay(FOLLOW_MS); followStep() }
        }
        // Echo safety follows the audio route: loudspeaker → the video's sound
        // goes through the echo canceller; headphones → plain media.
        echoJob = scope.launch {
            val v = voice ?: return@launch
            kotlinx.coroutines.flow.combine(v.connected, v.loudspeaker, _player) { c, loud, p -> Triple(c, loud, p) }
                .collect { (c, loud, p) -> p?.setEchoSafe(c && loud) }
        }
    }

    private fun followStep(force: Boolean = false) {
        val l = _live.value ?: return
        val p = _player.value ?: return
        if (l.host == me) return
        if (force) _mode.value = WatchSync.Mode.FOLLOWING
        val st = p.state.value
        noteSeekSettled(p)
        if (!st.ready && !force) return
        val steps = WatchSync.onTick(hostPosition(), l.playback.playing, p.positionNow(), st.playing, st.buffering,
            _mode.value, l.media.isYouTube, st.rate, lead = leadFor(p))
        apply(p, steps)
    }

    private fun apply(p: WatchPlayer, steps: List<WatchSync.Step>) {
        for (s in steps) when (s) {
            is WatchSync.Step.Seek -> syncSeek(p, s.to)
            WatchSync.Step.Play -> p.play()
            WatchSync.Step.Pause -> p.pause()
            is WatchSync.Step.Rate -> p.setRate(s.rate)
        }
    }

    // ── Clock ───────────────────────────────────────────────────────────────

    fun serverNow(): Long = System.currentTimeMillis() + clockOffset

    /** A rough offset from any message, until a proper ping refines it. */
    private fun adoptClock(server: Long) {
        if (bestRtt == Long.MAX_VALUE) clockOffset = server - System.currentTimeMillis()
    }

    /** Three round trips; keep the fastest — its half-RTT error is smallest. */
    private fun measureClock() {
        bestRtt = Long.MAX_VALUE
        scope.launch {
            repeat(3) {
                val t0 = System.currentTimeMillis()
                emit("wt_time", JSONObject()) { r ->
                    val t1 = System.currentTimeMillis()
                    val server = r?.optLong("serverNow") ?: return@emit
                    val rtt = t1 - t0
                    if (rtt < bestRtt) { bestRtt = rtt; clockOffset = server - (t0 + t1) / 2 }
                }
                delay(400)
            }
        }
    }

    // ── Plumbing ────────────────────────────────────────────────────────────

    private fun cleanup(sendLeave: Boolean) {
        if (sendLeave) _live.value?.id?.let { emit("wt_leave", JSONObject().put("id", it)) }
        tickJob?.cancel(); followJob?.cancel(); echoJob?.cancel(); duckJob?.cancel()
        tickJob = null; followJob = null; echoJob = null; duckJob = null
        _player.value?.release()
        _player.value = null
        voice?.disconnect()
        appContext?.let { WatchSessionService.stop(it); WatchNotifications.cancelInvite(it) }
        WatchRingtone.stop()
        voiceCreds = null
        hostWantsPlaying = false
        _live.value = null
        _mode.value = WatchSync.Mode.FOLLOWING
        _phase.value = Phase.Idle
    }

    private fun showPill(text: String) { _pill.value = Pill(text, ++seq) }
    private fun toast(text: String) { _notice.value = Pill(text, ++seq) }

    /**
     * As [emitRaw], but an "untrusted device" refusal is retried once. The
     * server sends `device_untrusted` with that refusal and NetworkModule
     * re-proves the device key on it; a second later the same request goes
     * through, and the person never sees an error that was only a race.
     */
    private fun emit(event: String, body: JSONObject, onAck: ((JSONObject?) -> Unit)? = null) {
        if (onAck == null) return emitRaw(event, body, null)
        emitRaw(event, body) { r ->
            if (r?.optString("error") != "untrusted device") return@emitRaw onAck(r)
            com.alline.chat.NetworkModule.reproveSocket()
            scope.launch {
                delay(1_500)
                emitRaw(event, body, onAck)
            }
        }
    }

    private fun emitRaw(event: String, body: JSONObject, onAck: ((JSONObject?) -> Unit)? = null) {
        val s = socket
        if (s == null || !s.connected()) {
            onAck?.let { cb -> onMain { cb(null) } }
            return
        }
        try {
            if (onAck == null) s.emit(event, body)
            else s.emit(event, body, Ack { args -> onMain { onAck(args.json()) } })
        } catch (e: Throwable) {
            Log.w(TAG, "emit $event failed", e)
            onAck?.let { cb -> onMain { cb(null) } }
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun Array<out Any?>.json(): JSONObject? = firstOrNull() as? JSONObject

    private fun SessionSnapshot.toLive() = Live(id, host, media, playback, members, invites, queue, started)
}
