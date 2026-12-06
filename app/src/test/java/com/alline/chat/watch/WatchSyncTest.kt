package com.alline.chat.watch

import com.alline.chat.watch.WatchSync.Mode
import com.alline.chat.watch.WatchSync.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The WatchTogether sync rules, one behaviour from the spec per test. */
class WatchSyncTest {

    // ── Host actions reach everyone ─────────────────────────────────────────

    @Test fun hostPausePausesAFollowingGuestOnTheHostsFrame() {
        val d = WatchSync.onHostAction("pause", null, hostPos = 42.0, hostPlaying = false,
            localPos = 42.9, localPlaying = true, mode = Mode.FOLLOWING)
        assertTrue(Step.Pause in d.steps)
        assertTrue(d.steps.any { it is Step.Seek && it.to == 42.0 })
        assertEquals(Mode.FOLLOWING, d.mode)
    }

    @Test fun hostPausePausesAnIndependentGuestWhereTheyAre() {
        val d = WatchSync.onHostAction("pause", null, hostPos = 42.0, hostPlaying = false,
            localPos = 300.0, localPlaying = true, mode = Mode.INDEPENDENT)
        assertEquals(listOf<Step>(Step.Pause), d.steps)            // no seek: they stay at 300
        assertEquals(Mode.INDEPENDENT, d.mode)
    }

    @Test fun hostSkipMovesAnIndependentGuestByTheSameAmountFromTheirOwnPoint() {
        val d = WatchSync.onHostAction("skip", 10.0, hostPos = 52.0, hostPlaying = true,
            localPos = 300.0, localPlaying = true, mode = Mode.INDEPENDENT)
        assertEquals(listOf<Step>(Step.Seek(310.0)), d.steps)
    }

    @Test fun hostSkipBackNeverGoesBeforeZero() {
        val d = WatchSync.onHostAction("skip", -10.0, hostPos = 0.0, hostPlaying = true,
            localPos = 4.0, localPlaying = true, mode = Mode.INDEPENDENT)
        assertEquals(listOf<Step>(Step.Seek(0.0)), d.steps)
    }

    @Test fun hostSkipPastTheEndIsClampedToTheVideo() {
        val d = WatchSync.onHostAction("skip", 10.0, hostPos = 100.0, hostPlaying = true,
            localPos = 595.0, localPlaying = true, mode = Mode.INDEPENDENT, duration = 600.0)
        assertEquals(listOf<Step>(Step.Seek(600.0)), d.steps)
    }

    @Test fun hostSkipKeepsAFollowingGuestOnTheHostsExactTime() {
        val d = WatchSync.onHostAction("skip", 10.0, hostPos = 52.0, hostPlaying = true,
            localPos = 42.1, localPlaying = true, mode = Mode.FOLLOWING)
        assertTrue(d.steps.any { it is Step.Seek && it.to == 52.0 })
    }

    @Test fun hostJumpPullsEveryoneToTheHostEvenIndependentGuests() {
        val d = WatchSync.onHostAction("seek", null, hostPos = 750.0, hostPlaying = true,
            localPos = 10.0, localPlaying = false, mode = Mode.INDEPENDENT)
        assertTrue(d.steps.any { it is Step.Seek && it.to == 750.0 })
        assertTrue(Step.Play in d.steps)
        assertEquals(Mode.FOLLOWING, d.mode)
    }

    @Test fun aNewJoinPausesEveryoneOnTheSameFrame() {
        val d = WatchSync.onHostAction("first_join", null, hostPos = 20.0, hostPlaying = false,
            localPos = 0.0, localPlaying = true, mode = Mode.INDEPENDENT)
        assertTrue(d.steps.any { it is Step.Seek && it.to == 20.0 })
        assertTrue(Step.Pause in d.steps)
        assertEquals(Mode.FOLLOWING, d.mode)
    }

    @Test fun anActionThatLandsWhereYouAlreadyAreDoesNotSeek() {
        val d = WatchSync.onHostAction("play", null, hostPos = 30.0, hostPlaying = true,
            localPos = 30.1, localPlaying = false, mode = Mode.FOLLOWING)
        assertFalse(d.steps.any { it is Step.Seek })                // no pointless rebuffer
        assertTrue(Step.Play in d.steps)
    }

    // ── The heartbeat keeps followers honest ────────────────────────────────

    @Test fun smallDriftIsClosedWithASpeedNudgeNotASeek() {
        val ahead = WatchSync.onTick(100.0, true, 100.4, true, false, Mode.FOLLOWING, youtube = false, currentRate = 1f)
        assertEquals(listOf<Step>(Step.Rate(1f - WatchSync.NUDGE)), ahead)
        val behind = WatchSync.onTick(100.0, true, 99.6, true, false, Mode.FOLLOWING, youtube = false, currentRate = 1f)
        assertEquals(listOf<Step>(Step.Rate(1f + WatchSync.NUDGE)), behind)
    }

    @Test fun aFewSecondsOffIsCaughtUpBySpeedNotBySeekingIntoAStall() {
        val behind = WatchSync.onTick(100.0, true, 97.0, true, false, Mode.FOLLOWING, youtube = false, currentRate = 1f)
        assertEquals(listOf<Step>(Step.Rate(WatchSync.FAST_UP)), behind)
        val ahead = WatchSync.onTick(100.0, true, 102.0, true, false, Mode.FOLLOWING, youtube = false, currentRate = 1f)
        assertEquals(listOf<Step>(Step.Rate(WatchSync.FAST_DOWN_NATIVE)), ahead)
    }

    @Test fun bigDriftIsSeekedToWhereTheHostWillBeOnceLoaded() {
        val s = WatchSync.onTick(100.0, true, 110.0, true, false, Mode.FOLLOWING, youtube = false, currentRate = 0.95f, lead = 1.5)
        assertTrue(Step.Seek(101.5) in s)
        assertTrue(Step.Rate(1f) in s)                              // and the nudge is undone
    }

    @Test fun aPausedHostIsMatchedExactlyWithNoLead() {
        val s = WatchSync.onTick(100.0, false, 101.0, false, false, Mode.FOLLOWING, youtube = false, currentRate = 1f, lead = 1.5)
        assertTrue(Step.Seek(100.0) in s)
    }

    @Test fun aHostJumpIsFollowedToWhereTheHostWillBe() {
        val d = WatchSync.onHostAction("seek", null, hostPos = 750.0, hostPlaying = true,
            localPos = 10.0, localPlaying = true, mode = Mode.FOLLOWING, lead = 1.2)
        assertTrue(Step.Seek(751.2) in d.steps)
    }

    @Test fun backInSyncRestoresNormalSpeed() {
        val s = WatchSync.onTick(100.0, true, 100.05, true, false, Mode.FOLLOWING, youtube = false, currentRate = 1.05f)
        assertEquals(listOf<Step>(Step.Rate(1f)), s)
    }

    @Test fun youtubeLeavesSmallGapsAloneAndCatchesUpOnItsOwnSpeeds() {
        assertTrue(WatchSync.onTick(100.0, true, 100.8, true, false, Mode.FOLLOWING, youtube = true, currentRate = 1f).isEmpty())
        assertEquals(listOf<Step>(Step.Rate(WatchSync.FAST_DOWN_YOUTUBE)),
            WatchSync.onTick(100.0, true, 102.0, true, false, Mode.FOLLOWING, youtube = true, currentRate = 1f))
        assertTrue(WatchSync.onTick(100.0, true, 106.0, true, false, Mode.FOLLOWING, youtube = true, currentRate = 1f).any { it is Step.Seek })
    }

    @Test fun aBufferingPlayerIsLeftAloneRatherThanSeekedBackIntoTheStall() {
        val s = WatchSync.onTick(100.0, true, 90.0, false, true, Mode.FOLLOWING, youtube = false, currentRate = 1f)
        assertFalse(s.any { it is Step.Seek })
        assertFalse(Step.Play in s)
    }

    @Test fun independentGuestsAreNeverCorrectedByTheHeartbeat() {
        assertTrue(WatchSync.onTick(100.0, true, 500.0, false, false, Mode.INDEPENDENT, youtube = false, currentRate = 1f).isEmpty())
    }

    @Test fun aFollowerWhoStoppedIsRestartedWhenTheHostIsPlaying() {
        assertTrue(Step.Play in WatchSync.onTick(100.0, true, 100.0, false, false, Mode.FOLLOWING, youtube = false, currentRate = 1f))
    }

    // ── The pill ────────────────────────────────────────────────────────────

    @Test fun pillsNameWhatTheHostDid() {
        assertEquals("Host paused", WatchSync.pillFor("pause", null, "pash", "kristine", 0.0, false))
        assertEquals("Host resumed", WatchSync.pillFor("play", null, "pash", "kristine", 0.0, false))
        assertEquals("Host skipped +10s", WatchSync.pillFor("skip", 10.0, "pash", "kristine", 0.0, false))
        assertEquals("Host went back 10s", WatchSync.pillFor("skip", -10.0, "pash", "kristine", 0.0, false))
        assertEquals("Host jumped to 12:30", WatchSync.pillFor("seek", null, "pash", "kristine", 750.0, false))
    }

    @Test fun theHostIsNotToldWhatTheyJustDid() {
        assertNull(WatchSync.pillFor("pause", null, "pash", "PASH", 0.0, true))
    }

    @Test fun theHostIsToldWhoJoined() {
        assertEquals("@kristine joined — paused so you start together",
            WatchSync.pillFor("first_join", null, "kristine", "pash", 0.0, true))
    }

    // ── Clock and math ──────────────────────────────────────────────────────

    @Test fun hostPositionAdvancesOnlyWhilePlaying() {
        assertEquals(15.0, Playback(true, 5.0, 0L).positionAt(10_000), 1e-9)
        assertEquals(5.0, Playback(false, 5.0, 0L).positionAt(10_000), 1e-9)
        assertEquals(600.0, Playback(true, 595.0, 0L).positionAt(10_000, 600.0), 1e-9)
    }

    @Test fun clocksFormatLikeAPlayer() {
        assertEquals("0:00", formatClock(0.0))
        assertEquals("12:30", formatClock(750.4))
        assertEquals("1:02:05", formatClock(3725.0))
    }
}
