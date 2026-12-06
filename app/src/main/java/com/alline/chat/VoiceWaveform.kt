package com.alline.chat

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.max

/**
 * The loudness of a voice message, drawn as bars.
 *
 * The heights are real: they come from amplitude sampled while recording (see
 * VoiceRecorder), not from a decorative pattern. That matters more than it
 * sounds — a waveform that does not match the audio is worse than no waveform,
 * because people use the shape to find the pause before the part they want.
 *
 * It doubles as the progress bar. Bars behind the playhead are solid, ahead of
 * it faded, so one control says both "how loud" and "how far in" instead of a
 * decorative wave sitting above a line that repeats it.
 */
@Composable
fun VoiceWaveform(
    waveform: String,
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    // Anything recorded before the waveform existed has no levels to draw. A
    // steady low bar reads honestly as "no data" — inventing a shape would be
    // claiming to know something about audio we never measured.
    val levels: List<Int> = remember(waveform) {
        if (waveform.isEmpty()) List(40) { 2 }
        else waveform.mapNotNull { c -> (c - '0').takeIf { it in 0..9 } }
    }

    Canvas(modifier = modifier) {
        if (levels.isEmpty()) return@Canvas
        val n = levels.size
        // Bars sized to the space available rather than a fixed width, so the
        // same clip fills a narrow bubble and a wide one identically.
        val slot = size.width / n
        // Narrower bars with more air between them: the shape of speech reads
        // better as a comb than as a solid block, and it leaves room on the row
        // for the duration.
        val barW = max(2f, slot * 0.42f)
        val gap = slot - barW
        val minH = barW                       // a silent moment is a dot, not a gap
        val playedX = size.width * progress.coerceIn(0f, 1f)

        for (i in 0 until n) {
            val level = levels[i]
            val h = max(minH, size.height * (0.18f + 0.82f * (level / 9f)))
            val x = i * slot + gap / 2f
            val y = (size.height - h) / 2f
            // A bar straddling the playhead is counted as played once past its
            // middle, so the boundary tracks the ear rather than jumping a
            // whole bar early.
            val played = x + barW / 2f <= playedX
            drawRoundRect(
                color = if (played) color else color.copy(alpha = 0.35f),
                topLeft = Offset(x, y),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

/**
 * Live loudness while recording, so the composer shows the voice going in.
 *
 * Takes raw MediaRecorder amplitudes and scales against a rolling peak: the
 * bars should react to the person speaking now, not to the loudest noise of the
 * whole session.
 */
@Composable
fun RecordingWaveform(
    amplitudes: List<Int>,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (amplitudes.isEmpty()) return@Canvas
        val peak = max(1, amplitudes.takeLast(60).maxOrNull() ?: 1)
        val n = amplitudes.size
        val slot = size.width / n
        val barW = max(2f, slot * 0.55f)
        for (i in 0 until n) {
            val v = abs(amplitudes[i]).toFloat() / peak
            val h = max(barW, size.height * (0.12f + 0.88f * kotlin.math.sqrt(v)))
            val x = i * slot + (slot - barW) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, (size.height - h) / 2f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}
