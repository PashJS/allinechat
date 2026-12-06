package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
// Cubic-bezier curve from the source SVG (0.4 0 0.2 1) — Material's
// "standard" easing. Used for the dot's rise, fall, and rest phases so
// the motion matches the reference exactly.
private val DotEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/**
 * Three-dot typing animation matching the reference SVG: each dot
 * rises (1/4 of the cycle), falls back (1/4), then holds at rest for
 * the remaining half. Opacity follows the same envelope (0.3 → 1 →
 * 0.3 → 0.3). Dots are staggered by 150 ms so the wave reads cleanly
 * even though each individual dot pauses between hops.
 *
 * Cycle length is 1400 ms by default. The visible "bob" amplitude is
 * 8 dp (the SVG goes from cy=40 to cy=32). Tweaks for the in-call
 * panel use smaller dots and a smaller bob via [bobAmplitudeDp].
 */
@Composable
fun TypingDots(
    modifier: Modifier = Modifier,
    dotColor: Color = Color.Black.copy(alpha = 0.42f),
    dotSize: Dp = 7.dp,
    spacing: Dp = 4.dp,
    // Lower amplitude than the SVG reference so the dots feel like
    // breathing rather than hopping. Period is also longer so the
    // overall motion reads as calm.
    bobAmplitudeDp: Float = 5f,
    periodMs: Int = 1800,
    staggerMs: Int = 200
) {
    val transition = rememberInfiniteTransition(label = "typingDots")
    // Both signals share the same keyframe schedule: rise to peak at
    // 25 % of the cycle, return to baseline at 50 %, then hold the
    // baseline for the second half. Phasing is per-dot via
    // StartOffset so we don't have to spin up one transition per dot.
    val translationFractions = (0..2).map { i ->
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = periodMs
                    0f at 0 using DotEasing
                    1f at periodMs / 4 using DotEasing
                    0f at periodMs / 2 using DotEasing
                    0f at periodMs
                },
                repeatMode = RepeatMode.Restart,
                initialStartOffset = StartOffset(staggerMs * i)
            ),
            label = "translationFraction$i"
        )
    }
    val opacityFractions = (0..2).map { i ->
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = periodMs
                    0f at 0 using DotEasing
                    1f at periodMs / 4 using DotEasing
                    0f at periodMs / 2 using DotEasing
                    0f at periodMs
                },
                repeatMode = RepeatMode.Restart,
                initialStartOffset = StartOffset(staggerMs * i)
            ),
            label = "opacityFraction$i"
        )
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { i ->
            val t = translationFractions[i].value
            val a = 0.3f + 0.7f * opacityFractions[i].value
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .graphicsLayer {
                        translationY = -t * bobAmplitudeDp * density
                        alpha = a
                    }
                    .background(dotColor, CircleShape)
            )
        }
    }
}

/**
 * Typing bubble for the main chat list. Distinct from a normal message
 * bubble in two ways:
 *  1. The "tail" is a single small circle floating below-left of the
 *     pill instead of the usual pointed tail.
 *  2. When [transformingTo] becomes non-null (the typing user has just
 *     sent a real message), the dots cross-fade into the message text
 *     in-place over 0.25 s. No size-spring — the bubble doesn't morph
 *     in size; it just swaps contents.
 *
 * The bubble itself fades in over 0.25 s on first composition and
 * fades out over 0.25 s when [isStopping] flips true (the parent
 * keeps the entry in `typingUsers` for the duration of the fade
 * before removing it, otherwise the LazyColumn would just yank the
 * row mid-animation).
 *
 * [avatarName] drives the leading avatar that mirrors what a regular
 * incoming message bubble shows on its bottom row. Null hides the
 * avatar entirely.
 */
@Composable
fun ChatTypingBubble(
    isFromMe: Boolean = false,
    transformingTo: String? = null,
    isStopping: Boolean = false,
    avatarName: String? = null,
    modifier: Modifier = Modifier
) {
    val bubbleColor = if (isFromMe) AppTheme.accent else Color(0xFFE9E9EB)
    val textColor = if (isFromMe) Color.White else Color.Black.copy(alpha = 0.88f)
    val dotColor = if (isFromMe) Color.White.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.42f)
    // Tail circle fades out in lockstep with the dots cross-fade so
    // the typing bubble's "signature" disappears together with the
    // dots, not after them.
    val tailAlpha by animateFloatAsState(
        targetValue = if (transformingTo == null) 1f else 0f,
        animationSpec = tween(250),
        label = "tailAlpha"
    )

    // Bubble-level fade. Starts at 0 on first composition (so the
    // arrival is a smooth fade-in) and ramps to 0 again whenever the
    // parent flags `isStopping` (the typing peer just stopped). The
    // parent must delay actually removing the entry from its
    // typingUsers map for at least 250 ms so the fade can play out.
    var hasEntered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasEntered = true }
    val bubbleAlpha by animateFloatAsState(
        targetValue = when {
            !hasEntered -> 0f
            isStopping -> 0f
            else -> 1f
        },
        animationSpec = tween(250),
        label = "bubbleAlpha"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = bubbleAlpha },
        horizontalArrangement = if (isFromMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isFromMe && avatarName != null) {
            LiquidAvatar(
                name = avatarName,
                modifier = Modifier.size(32.dp),
                fontSize = 14.sp
            )
            Spacer(Modifier.width(8.dp))
        }
        // No extra horizontal padding on the bubble container — earlier
        // versions reserved 10 dp of "tail-room" on the leading edge,
        // which left the typing pill misaligned 10 dp to the right of
        // where a normal incoming bubble would sit. The tail circle's
        // own negative offset takes it slightly outside the Box bounds;
        // Compose doesn't clip the overflow so it still renders.
        Box(
            modifier = Modifier.padding(bottom = 10.dp)
        ) {
            // Bubble pill — content morphs between dots and text.
            // Bigger + rounder than before so it sits in the list at
            // the same visual weight as a regular message bubble.
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(bubbleColor)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                AnimatedContent(
                    targetState = transformingTo,
                    transitionSpec = {
                        // Symmetric cross-fade: dots fade OUT as the
                        // text fades IN, in place. `SizeTransform {
                        // snap() }` kills AnimatedContent's default
                        // width spring so the pill doesn't visibly
                        // resize during the swap — the only animation
                        // is the alpha cross-fade.
                        (fadeIn(tween(250)) togetherWith fadeOut(tween(250)))
                            .using(SizeTransform(clip = false) { _, _ -> snap() })
                    },
                    label = "typingMorph"
                ) { msg ->
                    if (msg == null) {
                        TypingDots(dotColor = dotColor, dotSize = 8.dp)
                    } else {
                        Text(
                            text = msg,
                            color = textColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Normal
                        )
                    }
                }
            }
            // One floating tail circle below-left of the pill. The
            // smaller, lower-offset one from the previous two-circle
            // tail. Fades with the dot→text morph so the result reads
            // like a plain bubble once the text arrives.
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .align(Alignment.BottomStart)
                    .offset(
                        x = if (isFromMe) 0.dp else (-4).dp,
                        y = 4.dp
                    )
                    .background(bubbleColor, CircleShape)
            )
        }
    }
}

/**
 * Compact typing bubble for the in-call mini-chat panel. Same visual
 * grammar (pill + two floating circles + dots/text morph) but at the
 * panel's smaller scale, in dark theme.
 */
@Composable
fun CallPanelTypingBubble(
    transformingTo: String? = null,
    modifier: Modifier = Modifier
) {
    val bubbleColor = Color.White.copy(alpha = 0.12f)
    val textColor = Color.White
    val dotColor = Color.White.copy(alpha = 0.7f)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Box(
            modifier = Modifier.padding(start = 10.dp, bottom = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(bubbleColor)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                AnimatedContent(
                    targetState = transformingTo,
                    transitionSpec = {
                        // Same cross-fade rule as the main chat bubble.
                        (fadeIn(tween(250)) togetherWith fadeOut(tween(250)))
                            .using(SizeTransform(clip = false) { _, _ -> snap() })
                    },
                    label = "panelTypingMorph"
                ) { msg ->
                    if (msg == null) {
                        TypingDots(
                            dotColor = dotColor,
                            dotSize = 6.dp,
                            spacing = 3.dp,
                            bobAmplitudeDp = 6f
                        )
                    } else {
                        Text(
                            text = msg,
                            color = textColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .align(Alignment.BottomStart)
                    .offset(x = (-4).dp, y = 3.dp)
                    .background(bubbleColor, CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(3.dp)
                    .align(Alignment.BottomStart)
                    .offset(x = (-9).dp, y = 9.dp)
                    .background(bubbleColor, CircleShape)
            )
        }
    }
}
