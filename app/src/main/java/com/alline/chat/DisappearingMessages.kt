package com.alline.chat

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop

/**
 * Disappearing messages — the shared vocabulary.
 *
 * The timer itself lives on the server (`chat.disappearing`); this is the
 * client's half: the units the picker offers, the label the UI writes, and the
 * sheet that turns a number and a unit into milliseconds.
 */
object Disappearing {

    /** One row of the unit wheel. Plural is decided at render time. */
    data class Unit(val singular: String, val ms: Long)

    /**
     * Ordered smallest-first so the wheel reads the way a duration is spoken.
     * Days sits between hours and weeks: the feature's own default is a day and
     * the system notice says "for 1 day", so leaving it out would make the most
     * ordinary setting the one you cannot pick.
     */
    val UNITS = listOf(
        Unit("second", 1_000L),
        Unit("minute", 60_000L),
        Unit("hour", 3_600_000L),
        Unit("day", 86_400_000L),
        Unit("week", 604_800_000L),
        Unit("month", 2_592_000_000L)      // 30 days, matching the server
    )

    /** The wheel offers 1..60 of whichever unit is chosen. */
    const val MAX_COUNT = 60

    val DEFAULT_TTL_MS = 86_400_000L       // one day

    /** "1 day" / "30 minutes" — the phrasing used in notices and settings. */
    fun label(ttlMs: Long): String {
        if (ttlMs <= 0L) return "Off"
        for (u in UNITS.reversed()) {
            if (ttlMs >= u.ms && ttlMs % u.ms == 0L) {
                val n = ttlMs / u.ms
                return "$n ${u.singular}${if (n == 1L) "" else "s"}"
            }
        }
        val secs = (ttlMs / 1000L).coerceAtLeast(1L)
        return "$secs second${if (secs == 1L) "" else "s"}"
    }

    /** Split a duration back into (count, unitIndex) so the wheel can seed. */
    fun split(ttlMs: Long): Pair<Int, Int> {
        if (ttlMs <= 0L) return 1 to 3   // 1 day
        for (i in UNITS.indices.reversed()) {
            val u = UNITS[i]
            if (ttlMs >= u.ms && ttlMs % u.ms == 0L) {
                val n = (ttlMs / u.ms).toInt().coerceIn(1, MAX_COUNT)
                return n to i
            }
        }
        return 1 to 3
    }
}

/**
 * Duration picker for the timer — the same drum the Quiet Hours builder uses,
 * with a count on the left and a unit on the right.
 *
 * Reuses [WheelColumn] rather than restyling a copy: the detent haptic, the
 * curvature, the snap fling and the looping are the wheel's whole character,
 * and a second implementation would drift away from the first.
 */
@Composable
fun DisappearingSheet(
    chatLabel: String,
    currentTtlMs: Long,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onPicked: (Long) -> Unit
) {
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    fun close() { visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) onDismiss()
    }

    val seed = remember(currentTtlMs) { Disappearing.split(currentTtlMs) }
    var countIdx by remember { mutableIntStateOf(seed.first - 1) }
    var unitIdx by remember { mutableIntStateOf(seed.second) }
    val ttl = (countIdx + 1).toLong() * Disappearing.UNITS[unitIdx].ms

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(180))
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { close() }
                    )
            )
        }
        AnimatedVisibility(
            visibleState = visibleState,
            enter = slideInVertically(tween(280)) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                    .clip(RoundedCornerShape(30.dp))
                    .background(AppTheme.screenBg)
                    .padding(20.dp)
            ) {
                Text(
                    "Disappearing messages",
                    fontSize = 20.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    // Says plainly that this is not a local setting: the peer
                    // sees the notice and the same countdown applies to both.
                    "New messages in your chat with $chatLabel will be deleted for everyone once they've been read and the timer runs out.",
                    fontSize = 14.sp,
                    fontFamily = SFFontFamily,
                    color = AppTheme.textPrimary.copy(alpha = 0.55f)
                )

                Spacer(Modifier.height(18.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppTheme.card)
                        .height(WHEEL_ITEM_HEIGHT * WHEEL_VISIBLE)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(WHEEL_ITEM_HEIGHT)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AppTheme.textPrimary.copy(0.07f))
                    )
                    Row(modifier = Modifier.fillMaxSize()) {
                        WheelColumn(
                            count = Disappearing.MAX_COUNT,
                            initialIndex = countIdx,
                            loop = true,
                            label = { "${it + 1}" },
                            onIndexChange = { countIdx = it },
                            align = TextAlign.End,
                            modifier = Modifier.width(96.dp)
                        )
                        WheelColumn(
                            count = Disappearing.UNITS.size,
                            initialIndex = unitIdx,
                            // Six entries is too few to loop: spinning past the
                            // ends would feel like a slot machine, not a picker.
                            loop = false,
                            label = { i ->
                                val u = Disappearing.UNITS[i]
                                if (countIdx == 0) u.singular else u.singular + "s"
                            },
                            onIndexChange = { unitIdx = it },
                            align = TextAlign.Start,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Off is only worth offering when there is something to
                    // turn off; on a fresh chat it would be a no-op button.
                    if (currentTtlMs > 0L) {
                        SheetButton(
                            label = "Turn off",
                            destructive = true,
                            modifier = Modifier.weight(1f)
                        ) { onPicked(0L); close() }
                    }
                    SheetButton(
                        label = "Set ${Disappearing.label(ttl)}",
                        modifier = Modifier.weight(1f)
                    ) { onPicked(ttl); close() }
                }
            }
        }
    }
}

@Composable
private fun SheetButton(
    label: String,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(if (destructive) Color(0xFFFF453A).copy(alpha = 0.14f) else AppTheme.accent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (destructive) Color(0xFFFF453A) else Color.White,
            fontSize = 16.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.Bold
        )
    }
}
