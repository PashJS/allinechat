package com.alline.chat.watch

import kotlin.math.abs

/**
 * What a player should do when the host's record changes. Pure — no Android,
 * no clock, no player — so every rule here is unit-tested (WatchSyncTest).
 *
 * The spec, and how it maps:
 *
 *  • Host pauses / resumes → everyone pauses / resumes.
 *  • Host skips ±10 s → everyone skips ±10 s.
 *  • A guest doing any of that → only that guest. They become INDEPENDENT.
 *  • "Sync with host" puts a guest back on the host's exact time → FOLLOWING.
 *
 * FOLLOWING guests are kept on the host's exact time: every host action snaps
 * them there, and the host's heartbeat corrects drift (a gentle speed nudge
 * for small drift on the native player, a seek for anything bigger).
 *
 * INDEPENDENT guests still obey the host's discrete actions — pause pauses
 * them, ±10 s moves them ±10 s from wherever THEY are — because that is what
 * "everyone's video gets paused / skipped" means. They are only pulled to the
 * host's exact time when the host JUMPS somewhere (a scrub), when a new
 * person joins and the session pauses for them, or when they tap Sync.
 */
object WatchSync {
    enum class Mode { FOLLOWING, INDEPENDENT }

    sealed class Step {
        data class Seek(val to: Double) : Step()
        object Play : Step()
        object Pause : Step()
        data class Rate(val rate: Float) : Step()
    }

    data class Decision(val steps: List<Step>, val mode: Mode)

    /** Beyond this, a following guest is re-seeked rather than nudged. */
    const val SEEK_THRESHOLD_NATIVE = 0.6
    /** YouTube seeks are coarser and slower, so it gets more slack. */
    const val SEEK_THRESHOLD_YOUTUBE = 1.2
    /** Below this, drift is noise and nothing is done. */
    const val IN_SYNC = 0.12
    /** Small drift is closed by playing 5 % faster or slower. */
    const val NUDGE = 0.05f
    /**
     * Up to this far off, a following guest CATCHES UP by speed instead of
     * seeking. A seek means buffering, and the host keeps playing through it,
     * so a seek always lands behind — and seeking again just repeats the stall.
     * Playing 25 % faster closes 4 s in 16 s with no pause at all.
     */
    const val CATCHUP_MAX = 4.0
    /** Beyond this (but within CATCHUP_MAX) the catch-up is the fast one. */
    const val CATCHUP_FAST = 1.0
    /** The fast catch-up speeds. YouTube only offers fixed rates; these are among them. */
    const val FAST_UP = 1.25f
    const val FAST_DOWN_NATIVE = 0.8f
    const val FAST_DOWN_YOUTUBE = 0.75f
    /** An action that lands this close to where you are needs no seek. */
    private const val SNAP_SLACK = 0.25

    /** A host action arrived (play, pause, seek, skip, first_join). */
    fun onHostAction(
        action: String,
        delta: Double?,
        hostPos: Double,
        hostPlaying: Boolean,
        localPos: Double,
        localPlaying: Boolean,
        mode: Mode,
        duration: Double? = null,
        /** How long this player takes to start again after a seek (measured). */
        lead: Double = 0.0,
    ): Decision {
        val steps = mutableListOf<Step>()
        fun clamp(x: Double) = x.coerceIn(0.0, duration?.takeIf { it > 0 } ?: Double.MAX_VALUE)
        fun playState() { if (hostPlaying && !localPlaying) steps += Step.Play; if (!hostPlaying && localPlaying) steps += Step.Pause }

        // These always put everyone on the host's exact frame.
        if (mode == Mode.FOLLOWING || action == "seek" || action == "first_join") {
            // Aim where the host will BE once this player has loaded, not where it is.
            if (abs(localPos - hostPos) > SNAP_SLACK) steps += Step.Seek(clamp(hostPos + if (hostPlaying) lead else 0.0))
            steps += Step.Rate(1f)
            playState()
            return Decision(steps, Mode.FOLLOWING)
        }

        // Independent: the action, applied where THEY are.
        when (action) {
            "pause" -> if (localPlaying) steps += Step.Pause
            "play" -> if (!localPlaying) steps += Step.Play
            "skip" -> {
                val d = delta ?: 0.0
                if (d != 0.0) steps += Step.Seek(clamp(localPos + d))
            }
        }
        return Decision(steps, Mode.INDEPENDENT)
    }

    /** The host's heartbeat. Only following guests are corrected. */
    fun onTick(
        hostPos: Double,
        hostPlaying: Boolean,
        localPos: Double,
        localPlaying: Boolean,
        localBuffering: Boolean,
        mode: Mode,
        youtube: Boolean,
        currentRate: Float,
        /** How long this player takes to start again after a seek (measured). */
        lead: Double = 0.0,
    ): List<Step> {
        if (mode != Mode.FOLLOWING) return emptyList()
        val steps = mutableListOf<Step>()
        if (hostPlaying && !localPlaying && !localBuffering) steps += Step.Play
        if (!hostPlaying && localPlaying) steps += Step.Pause
        // Ahead (+) or behind (−) the host.
        val drift = localPos - hostPos
        fun rate(want: Float) { if (currentRate != want) steps += Step.Rate(want) }
        when {
            // Don't fight a player that is still buffering — it will report a
            // stale position and we'd seek it back into the same stall.
            localBuffering -> Unit
            // The host is paused: land on the exact frame (no lead, nothing moves).
            !hostPlaying && abs(drift) > SNAP_SLACK -> {
                steps += Step.Seek(hostPos)
                if (currentRate != 1f) steps += Step.Rate(1f)
            }
            !hostPlaying -> if (currentRate != 1f) steps += Step.Rate(1f)
            // Too far to catch up smoothly: seek, aimed where the host will be
            // once this player has loaded.
            abs(drift) > CATCHUP_MAX -> {
                steps += Step.Seek(hostPos + lead)
                if (currentRate != 1f) steps += Step.Rate(1f)
            }
            // A second or more: catch up fast, with no pause.
            abs(drift) > CATCHUP_FAST -> rate(if (drift > 0) (if (youtube) FAST_DOWN_YOUTUBE else FAST_DOWN_NATIVE) else FAST_UP)
            // YouTube only has coarse speeds, so a small gap is left alone.
            youtube -> rate(1f)
            abs(drift) > IN_SYNC -> rate(if (drift > 0) 1f - NUDGE else 1f + NUDGE)
            else -> rate(1f)
        }
        return steps
    }

    /**
     * The little pill that names what the host just did. Null when the person
     * reading it is the one who did it.
     */
    fun pillFor(action: String, delta: Double?, by: String, me: String, hostPos: Double, isHost: Boolean): String? {
        if (by.equals(me, ignoreCase = true) && action != "first_join") return null
        return when (action) {
            "pause" -> "Host paused"
            "play" -> "Host resumed"
            "skip" -> {
                val d = (delta ?: 0.0).toInt()
                if (d >= 0) "Host skipped +${d}s" else "Host went back ${-d}s"
            }
            "seek" -> "Host jumped to ${formatClock(hostPos)}"
            "first_join" -> if (isHost) "@$by joined — paused so you start together" else "Paused so you start together"
            else -> null
        }
    }

    /** True when a guest is close enough to the host to call it "in sync". */
    fun inSync(localPos: Double, hostPos: Double, youtube: Boolean): Boolean =
        abs(localPos - hostPos) <= if (youtube) SEEK_THRESHOLD_YOUTUBE else SEEK_THRESHOLD_NATIVE
}
