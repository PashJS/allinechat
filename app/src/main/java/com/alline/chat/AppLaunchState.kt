package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the app has finished its first paint of real content.
 *
 * The launch screen sits over everything until this flips, so nobody watches
 * the inbox assemble itself row by row. It is set by whoever produced the first
 * usable screen — normally the chat list, from cache or from the server.
 *
 * The important property is that it can only ever be WRONG in the direction of
 * showing the app too early, never of hiding it forever: [armTimeout] fades the
 * launch screen regardless after a fixed wait, so a failed request, a missing
 * cache, or a screen that simply forgets to report ready can never leave a
 * person staring at a logo.
 */
object AppLaunchState {

    /** How long the launch screen may hold before it gives up and reveals the
     *  app anyway. Long enough for a cache read and a fast request; short
     *  enough that a stalled network never feels like a hang. */
    const val MAX_HOLD_MS = 2500L

    var ready by mutableStateOf(false)
        private set

    /** True once the launch screen has been shown at least once this process,
     *  so returning to the inbox later never re-triggers it. */
    private var consumed = false

    /** The inbox has content (or is genuinely empty): the first half of ready. */
    private var inboxReady = false

    /**
     * Every tab's page has been built, laid out and drawn once behind the launch
     * screen (RetainedTabs): the other half. True until a warm-up begins, so a
     * launch without the screen (already consumed) never waits on it.
     */
    private var tabsWarm = true

    /** The inbox is ready; the launch screen leaves once the tabs are warm too. */
    fun markReady() {
        inboxReady = true
        settle()
    }

    /** RetainedTabs is about to build every tab behind the launch screen. */
    fun beginWarm(): Boolean {
        if (!shouldShow()) return false
        tabsWarm = false
        return true
    }

    fun tabsWarmed() {
        tabsWarm = true
        settle()
    }

    /** The hold timer ran out: show the app whatever is still building. */
    fun forceReady() {
        inboxReady = true
        tabsWarm = true
        settle()
    }

    private fun settle() {
        if (ready || !inboxReady || !tabsWarm) return
        ready = true
        consumed = true
    }

    /** Never show the launch screen twice in one process. */
    fun shouldShow(): Boolean = !consumed && !ready

    /** Sign-out returns the app to a cold state, so the next sign-in gets the
     *  same first-run treatment rather than snapping straight to an inbox that
     *  has not loaded yet. */
    fun reset() {
        ready = false
        consumed = false
    }
}
