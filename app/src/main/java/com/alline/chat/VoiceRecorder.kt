package com.alline.chat

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import java.io.File

/**
 * Thin wrapper around MediaRecorder for voice messages.
 *
 * Records AAC into an .m4a container — small, broadly supported by browsers for
 * future playback, and the codec MediaRecorder hardware-accelerates on basically every
 * modern Android device.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startElapsedRealtime: Long = 0
    private var pausedAtMs: Long = 0
    private var accumulatedPausedMs: Long = 0
    private var paused: Boolean = false

    /**
     * Loudness, sampled while recording.
     *
     * MediaRecorder will only tell you the peak since the LAST call, so the
     * amplitude has to be read on a clock while recording — it cannot be
     * recovered from the finished file without decoding it. The bars a listener
     * sees are therefore captured here or not at all.
     */
    private val amplitudes = mutableListOf<Int>()

    /** Call every ~100 ms while recording. Cheap, and the only way to get this. */
    fun sampleAmplitude() {
        val r = recorder ?: return
        if (paused) return
        runCatching { amplitudes.add(r.maxAmplitude) }
    }

    /**
     * The captured loudness as [count] levels of 0–9, one character each.
     *
     * Normalised against this clip's own peak rather than MediaRecorder's
     * theoretical 32767: a quiet message recorded at arm's length should still
     * draw a full waveform, because the shape is what carries meaning, not the
     * absolute volume.
     */
    fun waveform(count: Int = 40): String {
        if (amplitudes.isEmpty()) return ""
        val peak = (amplitudes.maxOrNull() ?: 0).coerceAtLeast(1)
        val step = amplitudes.size.toFloat() / count
        return buildString {
            for (i in 0 until count) {
                val from = (i * step).toInt()
                val to = ((i + 1) * step).toInt().coerceAtLeast(from + 1)
                val slice = amplitudes.subList(from.coerceAtMost(amplitudes.size - 1),
                                               to.coerceAtMost(amplitudes.size))
                val avg = if (slice.isEmpty()) 0 else slice.max()
                // sqrt: loudness is perceived roughly logarithmically, and a
                // linear mapping leaves speech as a row of near-flat stubs.
                val level = (kotlin.math.sqrt(avg.toFloat() / peak) * 9f).toInt().coerceIn(0, 9)
                append('0' + level)
            }
        }
    }

    fun isPaused(): Boolean = paused

    fun pause(): Boolean {
        val r = recorder ?: return false
        if (paused) return true
        return try {
            r.pause()
            pausedAtMs = SystemClock.elapsedRealtime()
            paused = true
            true
        } catch (t: Throwable) {
            DebugState.log("Voice", "pause failed: ${t.message}")
            false
        }
    }

    fun resume(): Boolean {
        val r = recorder ?: return false
        if (!paused) return true
        return try {
            r.resume()
            accumulatedPausedMs += SystemClock.elapsedRealtime() - pausedAtMs
            paused = false
            true
        } catch (t: Throwable) {
            DebugState.log("Voice", "resume failed: ${t.message}")
            false
        }
    }

    fun start(): File? {
        if (recorder != null) return outputFile
        amplitudes.clear()
        val file = File(context.cacheDir, "voice-${System.currentTimeMillis()}.m4a")
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            MediaRecorder()
        }
        return try {
            r.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000)
                setAudioSamplingRate(44_100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = r
            outputFile = file
            startElapsedRealtime = SystemClock.elapsedRealtime()
            accumulatedPausedMs = 0
            paused = false
            file
        } catch (t: Throwable) {
            DebugState.log("Voice", "start failed: ${t.message}")
            try { r.release() } catch (_: Throwable) {}
            null
        }
    }

    /** Current recording duration in milliseconds (0 if not recording, excludes paused time). */
    fun durationMs(): Long {
        if (recorder == null) return 0L
        val now = if (paused) pausedAtMs else SystemClock.elapsedRealtime()
        return now - startElapsedRealtime - accumulatedPausedMs
    }

    /** Stop and return (file, durationMs). File is null if recording wasn't active. */
    fun stop(): Pair<File, Long>? {
        val r = recorder ?: return null
        val f = outputFile ?: return null
        val duration = durationMs()
        recorder = null
        outputFile = null
        paused = false
        accumulatedPausedMs = 0
        return try {
            r.stop()
            r.release()
            f to duration
        } catch (t: Throwable) {
            DebugState.log("Voice", "stop failed: ${t.message}")
            try { r.release() } catch (_: Throwable) {}
            // File may still be valid even if stop() threw — return what we have.
            f to duration
        }
    }

    /** Stop and discard. Used when the user cancels mid-record. */
    fun cancel() {
        val r = recorder ?: return
        val f = outputFile
        recorder = null
        outputFile = null
        paused = false
        accumulatedPausedMs = 0
        try { r.stop() } catch (_: Throwable) {}
        try { r.release() } catch (_: Throwable) {}
        try { f?.delete() } catch (_: Throwable) {}
    }
}
