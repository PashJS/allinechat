package com.alline.chat

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState

/**
 * Slide to answer — the lock-screen form of the incoming-call control.
 *
 * A locked phone is in a pocket or on a table, and a tap target is exactly the
 * wrong affordance there: the reason every phone answers by slide is that a
 * pocket cannot slide. Buttons stay for the unlocked case, where the user is
 * already looking at the screen and holding it.
 */

// ─── Is the device locked? ─────────────────────────────────────────────────

/**
 * Tracks the keyguard, live.
 *
 * A one-shot read is not enough: the ringing screen can be composed while
 * locked and then unlocked underneath it, and the control has to change with
 * it. USER_PRESENT and SCREEN_OFF are the two moments that can flip it while
 * this screen is on top.
 */
@Composable
fun rememberDeviceLocked(): Boolean {
    val context = LocalContext.current
    val km = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    }
    var locked by remember { mutableStateOf(km?.isKeyguardLocked == true) }

    DisposableEffect(km) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                locked = km?.isKeyguardLocked == true
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return locked
}

// ─── The control ───────────────────────────────────────────────────────────

/** Matches CallColors.Green in CallScreen.kt, which is private to that file. */
private val AnswerGreen = Color(0xFF23C965)

private val PILL_HEIGHT = 72.dp
private val KNOB_INSET = 6.dp

/** Matches CallColors.Red in CallScreen.kt, which is private to that file. */
private val DeclineRed = Color(0xFFE5484D)

/**
 * How far the THUMB travels left to decline.
 *
 * Deliberately unmarked. Answering is what the screen is asking for, so it gets
 * the full width and a label; declining is something you do TO the prompt, so
 * it is a quieter gesture that reveals itself only once a thumb is already
 * moving the wrong way.
 *
 * The ceiling on this number is the screen, not taste. The knob sits 28dp in
 * from the edge and is 60dp across, so a thumb landing on its centre has about
 * 58dp of room before it runs out of glass — and a touch cannot travel past
 * the edge. At 96dp (the first attempt) the 80% threshold was 77dp and the
 * gesture could not be completed at all: the knob reddened, rotated, and always
 * sprang back. 44dp puts the threshold at 35dp — roughly four times the
 * system's drag slop, so nothing reaches it by accident, and comfortably inside
 * what the hand can actually do.
 */
private val DECLINE_TRAVEL = 44.dp

/**
 * How much of that the knob actually moves.
 *
 * Tracking the thumb 1:1 would push the knob off the left edge, so the travel
 * is damped: the knob leans about 22dp at full pull and stays on screen, while
 * the colour and the rotation carry the meaning instead of the distance.
 */
private const val DECLINE_DAMPING = 0.5f

/**
 * A liquid-glass pill with the answer knob at its start.
 *
 * Drag it to the far end to answer. It commits at 75% of the travel rather than
 * demanding the full width — the last few percent are where a thumb runs out of
 * reach, and an answer gesture that fails at the finish line is worse than one
 * that is slightly generous.
 *
 * Pulling it the OTHER way declines. That direction is unlabelled on purpose:
 * a lock screen should offer one obvious thing to do, and the escape hatch is
 * for the person who already knows they want it.
 *
 * @param onAnswer fired once, when the slide completes.
 * @param onDecline fired once, on a deliberate pull the other way. Null leaves
 *   the knob unable to move left at all.
 */
@Composable
fun SlideToAnswer(
    onAnswer: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    onDecline: (() -> Unit)? = null,
    label: String = "Slide to answer"
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // One latch for both outcomes: once either has fired the gesture is spent,
    // and a second drag must not fire the other one.
    var committed by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(PILL_HEIGHT)) {
        val trackPx = with(density) { (maxWidth - PILL_HEIGHT).toPx() }
        val declinePx = with(density) { DECLINE_TRAVEL.toPx() }
        val offsetX = remember { Animatable(0f) }
        val answerProgress = if (trackPx > 0f) (offsetX.value / trackPx).coerceIn(0f, 1f) else 0f
        val declineProgress = (-offsetX.value / declinePx).coerceIn(0f, 1f)
        // offsetX follows the THUMB. Rightward the knob follows it exactly;
        // leftward it is damped, because there is no room over there.
        val visualOffset =
            if (offsetX.value >= 0f) offsetX.value else offsetX.value * DECLINE_DAMPING

        val pillShape = RoundedCornerShape(PILL_HEIGHT / 2)
        // The pill is a BACKDROP now, drawn behind the knob rather than
        // containing it. It clips its own contents, and a knob inside it could
        // not travel past the left edge — which is exactly where declining
        // has to go.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(PILL_HEIGHT)
                // The same glass the call controls use, so the pill belongs to
                // the same surface rather than looking bolted on.
                .glass(backdrop, rememberGlassState(backdrop))
                .clip(pillShape)
        ) {
            // The hint sits in the CENTRE of the pill, not beside the knob, and
            // fades as the knob travels EITHER way — once a gesture is underway
            // the instruction is just something in the way. It never mentions
            // declining: that one is meant to be found, not advertised.
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 15.sp,
                // Regular SF Pro: this is a hint, not a call to action. Anything
                // heavier competes with the caller's name above it.
                fontWeight = FontWeight.Normal,
                fontFamily = SFFontFamily,
                modifier = Modifier
                    .align(Alignment.Center)
                    .alpha(
                        (1f - maxOf(answerProgress * 1.6f, declineProgress * 2.2f))
                            .coerceIn(0f, 1f)
                    )
            )
        }

        // The knob, OUTSIDE the pill so it can be pulled past the left edge.
        //
        // Dragging the wrong way turns it into what it would do: the handset
        // rotates to the hang-up angle and the green bleeds to red, both tied
        // to how far it has been pulled. Nothing is written anywhere — the
        // control explains itself by becoming the other thing.
        val knobColor = lerp(AnswerGreen, DeclineRed, declineProgress)
        Box(
            modifier = Modifier
                .offset { IntOffset(visualOffset.roundToInt(), 0) }
                .padding(KNOB_INSET)
                .size(PILL_HEIGHT - KNOB_INSET * 2)
                .clip(CircleShape)
                .background(knobColor)
                .pointerInput(trackPx, declinePx, committed) {
                    if (committed) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (committed) return@detectHorizontalDragGestures
                            when {
                                offsetX.value >= trackPx * 0.75f -> {
                                    committed = true
                                    scope.launch {
                                        // Finish the travel first, so the gesture
                                        // visibly completes instead of the screen
                                        // changing under a half-slid knob.
                                        offsetX.animateTo(trackPx, tween(110))
                                        onAnswer()
                                    }
                                }
                                onDecline != null && -offsetX.value >= declinePx * 0.8f -> {
                                    committed = true
                                    scope.launch {
                                        offsetX.animateTo(-declinePx, tween(110))
                                        onDecline()
                                    }
                                }
                                else -> {
                                    // Neither threshold: spring home, so a brush
                                    // against the screen can do nothing at all.
                                    scope.launch {
                                        offsetX.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 700f))
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            if (!committed) scope.launch { offsetX.animateTo(0f, tween(160)) }
                        }
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            val lowerBound = if (onDecline != null) -declinePx else 0f
                            offsetX.snapTo((offsetX.value + dragAmount).coerceIn(lowerBound, trackPx))
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                AppIcons.Call,
                // The label follows the meaning, so a screen reader announces
                // whichever action the knob has become.
                contentDescription = if (declineProgress > 0.5f) "Decline" else label,
                tint = Color.White,
                modifier = Modifier
                    .size(28.dp)
                    // 135 degrees is the handset-down angle every phone uses;
                    // the same glyph rotated IS the hang-up icon.
                    .rotate(declineProgress * 135f)
            )
        }
    }
}
