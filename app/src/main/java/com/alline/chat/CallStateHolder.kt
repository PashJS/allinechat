package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lightweight bridge between MainApp (Compose) and MainActivity (Android lifecycle).
 *
 * - `hasActiveCall` is set from Compose so MainActivity's `onUserLeaveHint` knows whether
 *   to slip into Picture-in-Picture when the user presses Home or Recents.
 * - `inPipMode` is set from MainActivity's `onPictureInPictureModeChanged` so Compose can
 *   collapse the UI down to a bare video tile while the system shows the PiP window.
 */
object CallStateHolder {
    /** A 1:1 call is ringing out or connected. */
    @Volatile var hasActiveCall: Boolean = false
        set(v) { if (field != v) { field = v; changed() } }
    /** A group call is running (GroupCall.kt). */
    @Volatile var hasGroupCall: Boolean = false
        set(v) { if (field != v) { field = v; changed() } }
    /** Any call that should keep going in a PiP window when Alline is left. */
    val inCall: Boolean get() = hasActiveCall || hasGroupCall

    // ── The PiP window's buttons ──
    /** Whether my mic is on, for the PiP mute button's icon. */
    @Volatile var micOn: Boolean = true
        set(v) { if (field != v) { field = v; changed() } }
    /** Set by the call on screen: what the PiP mute button does. */
    @Volatile var toggleMic: (() -> Unit)? = null
    /** Who a 1:1 call is with, for the PiP hang-up button. */
    @Volatile var peer: String = ""
    /** MainActivity: rebuild the PiP parameters (auto-enter, buttons). */
    @Volatile var onChanged: (() -> Unit)? = null
    private fun changed() { onChanged?.invoke() }
    // True while a call is in INCOMING state — gates the notification's Decline action so
    // it can't fire reject_call against an already-accepted/ended call.
    @Volatile var hasIncomingCall: Boolean = false

    private val _inPipMode = MutableStateFlow(false)
    val inPipMode: StateFlow<Boolean> = _inPipMode
    fun setInPipMode(value: Boolean) { _inPipMode.value = value }

    // True once CallScreen has attached its webrtc_offer/answer/ice socket
    // listeners. A cold-start answer (app launched straight from the call
    // notification) must wait for this before emitting accept_call — otherwise
    // the caller's offer can arrive before we're listening and get dropped,
    // leaving both sides stuck on "Connecting".
    private val _signalingReady = MutableStateFlow(false)
    val signalingReady: StateFlow<Boolean> = _signalingReady
    fun setSignalingReady(value: Boolean) { _signalingReady.value = value }

    // True while the user is on the top-level home screen (chats list). HomeScreen
    // flips this to false when it pushes ChatScreen/SearchView so the "On call" banner
    // can hide and let the OS notification own the call indicator on other surfaces.
    var isOnHomeRoot by mutableStateOf(true)
}
