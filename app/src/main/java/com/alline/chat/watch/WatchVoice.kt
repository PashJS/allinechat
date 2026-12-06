package com.alline.chat.watch

import android.content.Context
import com.twilio.audioswitch.AudioDevice
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * WatchTogether voice: one LiveKit room per session (`watch_<id>`), audio only.
 *
 * Voice is an addition to the session, never a condition of it — if LiveKit
 * can't be reached, the video stays perfectly in sync and the rail says
 * "voice unavailable" instead of the whole feature failing.
 */
class WatchVoice(private val appContext: Context, private val scope: CoroutineScope) {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private val _speaking = MutableStateFlow<Set<String>>(emptySet())
    /** Lower-case usernames of whoever is talking right now (the green ring). */
    val speaking: StateFlow<Set<String>> = _speaking
    private val _micOn = MutableStateFlow(false)
    val micOn: StateFlow<Boolean> = _micOn
    private val _failure = MutableStateFlow<String?>(null)
    val failure: StateFlow<String?> = _failure
    private val _loudspeaker = MutableStateFlow(true)
    /** True when sound comes out of a speaker (echo-prone), false on a headset. */
    val loudspeaker: StateFlow<Boolean> = _loudspeaker

    private var room: Room? = null
    private var job: Job? = null

    fun connect(creds: VoiceCreds, micAllowed: Boolean) {
        disconnect()
        val r = LiveKit.create(appContext)
        room = r
        r.audioSwitchHandler?.apply {
            // Watching is a speaker activity: prefer headsets when present,
            // otherwise the loudspeaker — never the earpiece by default.
            preferredDeviceList = listOf(
                AudioDevice.BluetoothHeadset::class.java,
                AudioDevice.WiredHeadset::class.java,
                AudioDevice.Speakerphone::class.java,
                AudioDevice.Earpiece::class.java,
            )
            audioDeviceChangeListener = { _, selected ->
                _loudspeaker.value = selected == null || selected is AudioDevice.Speakerphone || selected is AudioDevice.Earpiece
            }
        }
        job = scope.launch {
            launch {
                r.events.collect { e ->
                    when (e) {
                        is RoomEvent.ActiveSpeakersChanged ->
                            _speaking.value = e.speakers.mapNotNull { it.identity?.value?.lowercase() }.toSet()
                        is RoomEvent.Reconnected, is RoomEvent.Connected -> { _connected.value = true; _failure.value = null }
                        is RoomEvent.Reconnecting -> _connected.value = false
                        is RoomEvent.Disconnected -> { _connected.value = false; _speaking.value = emptySet() }
                        else -> Unit
                    }
                }
            }
            try {
                r.connect(creds.url, creds.token)
                _connected.value = true
                _failure.value = null
                if (micAllowed) setMicNow(true)
            } catch (e: Throwable) {
                android.util.Log.w("WatchTogether", "voice connect failed: ${e.message}")
                _connected.value = false
                _failure.value = "Voice unavailable"
            }
        }
    }

    private suspend fun setMicNow(on: Boolean) {
        val r = room ?: return
        try {
            r.localParticipant.setMicrophoneEnabled(on)
            _micOn.value = on
        } catch (_: Throwable) {
            _micOn.value = false
        }
    }

    fun setMic(on: Boolean) { scope.launch { setMicNow(on) } }

    fun disconnect() {
        job?.cancel(); job = null
        room?.let { r -> runCatching { r.disconnect() }; runCatching { r.release() } }
        room = null
        _connected.value = false
        _speaking.value = emptySet()
        _micOn.value = false
    }
}
