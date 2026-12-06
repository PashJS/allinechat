package com.alline.chat

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlin.math.abs
import kotlin.math.cos
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassToggle

/**
 * Notifications -> Quiet hours schedule.
 *
 * The page itself is a list of windows: four shipped ones plus whatever the
 * user has built on [QuietHoursAddScreen]. The spinning wheels live only on
 * that builder page, so this screen stays a quick "pick a window" list.
 *
 * Nothing needs scheduling to un-silence the app. [NotificationSettings.inQuietHours]
 * is evaluated when a notification is about to be posted, so alerts resume by
 * themselves the minute the clock leaves the window.
 */
@Composable
fun QuietHoursScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit, onAdd: () -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    val contentBackdrop = rememberGlassBackdrop()
    val context = LocalContext.current

    // The master switch lives on the parent page; mirror it here so setting a
    // schedule while Quiet hours is off doesn't silently do nothing.
    var enabled by remember { mutableIntStateOf(if (NotificationSettings.on(context, "Quiet hours")) 1 else 0) }

    val start = NotificationSettings.quietStart
    val end = NotificationSettings.quietEnd

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            // Summary
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(AppTheme.card)
                    .padding(vertical = 22.dp, horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        NotificationSettings.quietLabel(),
                        fontSize = 26.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.6).sp,
                        color = if (enabled == 1) AppTheme.textPrimary else AppTheme.textPrimary.copy(0.35f),
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (enabled == 1) "Silenced for " + NotificationSettings.quietDurationLabel()
                        else "Quiet hours is off",
                        fontSize = 13.sp,
                        color = AppTheme.textPrimary.copy(0.45f)
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            // Master switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(AppTheme.card)
                    .padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Quiet hours", fontSize = 16.sp, color = AppTheme.textPrimary)
                    Text(
                        "Silence notifications on this schedule",
                        fontSize = 12.sp,
                        color = AppTheme.textPrimary.copy(0.45f),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                GlassToggle(
                    checked = enabled == 1,
                    onCheckedChange = { v ->
                        enabled = if (v) 1 else 0
                        NotificationSettings.setToggle("Quiet hours", v)
                    },
                    backdrop = masterBackdrop,
                    accent = AppTheme.accent
                )
            }

            Spacer(Modifier.height(24.dp))
            SectionLabel("SCHEDULES")

            val presets = NotificationSettings.BUILTIN_QUIET_PRESETS + NotificationSettings.customQuietPresets
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card)
            ) {
                presets.forEachIndexed { i, pick ->
                    val (s, e) = pick
                    val isCurrent = start == s && end == e
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                NotificationSettings.chooseQuietStart(s)
                                NotificationSettings.chooseQuietEnd(e)
                            }
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            NotificationSettings.clockLabel(s) + " – " + NotificationSettings.clockLabel(e),
                            fontSize = 16.sp,
                            color = AppTheme.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (isCurrent) {
                            Image(
                                imageVector = AppIcons.AllineCheck,
                                contentDescription = "Selected",
                                modifier = Modifier.width(17.dp)
                            )
                        }
                    }
                    // Always divided: "+ Add" follows the last preset.
                    HorizontalDivider(
                        color = AppTheme.divider, thickness = 0.5.dp,
                        modifier = Modifier.padding(start = 18.dp)
                    )
                }

                // "+ Add" is the last row of the same card, so it reads as
                // "one more schedule" rather than a detached action.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAdd() }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "+ Add",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.accent
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                if (enabled == 1)
                    "Message, reaction and call alerts stay silent between these times. " +
                        "Notifications turn back on by themselves at " +
                        NotificationSettings.clockLabel(end) + ", with nothing to switch off in the morning."
                else
                    "Turn Quiet hours on to use this schedule.",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = AppTheme.textPrimary.copy(0.42f),
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }

        // Pinned glass header (matches the other settings sub-pages).
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Quiet Hours",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

// ---------------------------------------------------------------------
//  Builder: Start -> End -> save
// ---------------------------------------------------------------------

/**
 * Two-step schedule builder. One wheel, centred; the heading and the pill
 * swap between "Start / Next" and "End / Finish" rather than pushing a second
 * page, so the wheel itself never leaves the screen.
 *
 * Finishing both saves the window as a preset and makes it the active one —
 * you just picked those times, so needing a second tap to apply them would be
 * busywork.
 */
@Composable
fun QuietHoursAddScreen(masterBackdrop: GlassBackdrop, onDone: () -> Unit) {
    val contentBackdrop = rememberGlassBackdrop()

    // 0 = choosing start, 1 = choosing end.
    var step by remember { mutableIntStateOf(0) }
    var startMin by remember { mutableIntStateOf(22 * 60) }
    var endMin by remember { mutableIntStateOf(7 * 60) }

    // Back steps to Start before it leaves the page.
    fun goBack() { if (step == 1) step = 0 else onDone() }
    androidx.activity.compose.BackHandler { goBack() }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .padding(top = 112.dp, bottom = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))

            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val forward = targetState > initialState
                    val dx = if (forward) 1 else -1
                    (slideInHorizontally(tween(260)) { dx * it / 3 } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(tween(260)) { -dx * it / 3 } + fadeOut(tween(160)))
                },
                label = "quiet-step"
            ) { s ->
                Text(
                    if (s == 0) "Start" else "End",
                    fontSize = 30.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.7).sp,
                    color = AppTheme.textPrimary,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
            }

            Spacer(Modifier.height(6.dp))
            Text(
                if (step == 0) "Silence notifications from" else "and turn them back on at",
                fontSize = 13.sp,
                color = AppTheme.textPrimary.copy(0.45f)
            )

            Spacer(Modifier.height(22.dp))

            // One wheel per step, keyed so switching steps rebuilds it at the
            // right time rather than carrying the previous step's position.
            androidx.compose.runtime.key(step) {
                TimeWheel(
                    minuteOfDay = if (step == 0) startMin else endMin,
                    onChange = { if (step == 0) startMin = it else endMin = it },
                    modifier = Modifier.padding(horizontal = 28.dp)
                )
            }

            Spacer(Modifier.weight(1f))

            // Accent pill: Next -> Finish.
            Box(
                modifier = Modifier
                    .padding(horizontal = 28.dp)
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(CircleShape)
                    .background(AppTheme.accent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (step == 0) step = 1
                        else {
                            NotificationSettings.addQuietPreset(startMin, endMin)
                            NotificationSettings.chooseQuietStart(startMin)
                            NotificationSettings.chooseQuietEnd(endMin)
                            onDone()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        (fadeIn(tween(180)) togetherWith fadeOut(tween(140)))
                    },
                    label = "quiet-cta"
                ) { s ->
                    Text(
                        if (s == 0) "Next" else "Finish",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                }
            }
        }

        // Chevron only — the heading over the wheel names the step.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = { goBack() },
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
}

// ---------------------------------------------------------------------
//  Time wheel: hour / minute / AM-PM
// ---------------------------------------------------------------------

// internal, not private: the disappearing-messages picker builds the same drum
// from WheelColumn and has to match its row height and visible-row count
// exactly, or the selection band would sit off the centred row.
internal const val WHEEL_VISIBLE = 5
internal val WHEEL_ITEM_HEIGHT = 44.dp

/**
 * Three coupled wheels making one clock time. Reports the composed
 * minutes-since-midnight whenever any column moves.
 *
 * Shared with the screen-time schedule builder (ScreenTime.kt) rather than
 * copied — one wheel implementation means the infinite-scroll behaviour and
 * the detent haptics can't drift between the two places they appear.
 */
@Composable
fun TimeWheel(minuteOfDay: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val h24 = minuteOfDay / 60
    // Remember only the *initial* wheel positions: after that the wheels own
    // the value. Re-seeding them from `minuteOfDay` on every recomposition
    // would fight the user's finger mid-scroll.
    var hourIdx by remember { mutableIntStateOf(if (h24 % 12 == 0) 11 else (h24 % 12) - 1) }
    var minIdx by remember { mutableIntStateOf(minuteOfDay % 60) }
    var pmIdx by remember { mutableIntStateOf(if (h24 >= 12) 1 else 0) }

    fun emit() {
        val h12 = hourIdx + 1                       // 1..12
        val base = if (h12 == 12) 0 else h12        // 12 AM -> 0, 12 PM -> 12
        onChange((base + if (pmIdx == 1) 12 else 0) * 60 + minIdx)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AppTheme.card)
            .height(WHEEL_ITEM_HEIGHT * WHEEL_VISIBLE)
    ) {
        // Selection band, behind the wheels.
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
                count = 12,
                initialIndex = hourIdx,
                loop = true,
                label = { "${it + 1}" },
                onIndexChange = { hourIdx = it; emit() },
                align = TextAlign.End,
                modifier = Modifier.weight(1f)
            )
            WheelColumn(
                count = 60,
                initialIndex = minIdx,
                loop = true,
                label = { "%02d".format(it) },
                onIndexChange = { minIdx = it; emit() },
                align = TextAlign.Center,
                modifier = Modifier.width(76.dp)
            )
            WheelColumn(
                count = 2,
                initialIndex = pmIdx,
                // AM/PM doesn't loop — iOS doesn't either, and spinning
                // endlessly through two values is disorienting.
                loop = false,
                label = { if (it == 0) "AM" else "PM" },
                onIndexChange = { pmIdx = it; emit() },
                align = TextAlign.Start,
                modifier = Modifier.weight(1f)
            )
        }

        // Edge fades: the top and bottom rows dissolve into the card rather
        // than being clipped off mid-glyph.
        val fadeH = WHEEL_ITEM_HEIGHT * 1.4f
        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(fadeH)
                .background(Brush.verticalGradient(listOf(AppTheme.card, AppTheme.card.copy(alpha = 0f))))
        )
        Box(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fadeH)
                .background(Brush.verticalGradient(listOf(AppTheme.card.copy(alpha = 0f), AppTheme.card)))
        )
    }
}

// How many times a looping column repeats its values. The list is virtual, so
// this costs nothing but index arithmetic — and starting in the middle leaves
// ~1000 turns of travel in each direction, which no thumb will ever exhaust.
private const val WHEEL_LOOPS = 2000

/**
 * One spinning column.
 *
 * The wheel illusion is a per-item `rotationX` proportional to the item's
 * distance from the centre line, with a short camera distance so perspective
 * foreshortening compresses rows toward the edges: the same trick a real drum
 * picker relies on. The scroll itself is an ordinary LazyColumn with a snap
 * fling, so momentum and rubber-banding come free.
 *
 * When [loop] is set the column presents its values [WHEEL_LOOPS] times over
 * and starts in the middle copy, so it spins forever in both directions. That
 * is cheaper and far steadier than re-centring the list mid-scroll, which
 * visibly stutters the moment a fling crosses the seam.
 */
@Composable
internal fun WheelColumn(
    count: Int,
    initialIndex: Int,
    loop: Boolean,
    label: (Int) -> String,
    onIndexChange: (Int) -> Unit,
    align: TextAlign,
    modifier: Modifier = Modifier
) {
    val virtualCount = if (loop) count * WHEEL_LOOPS else count
    val startIndex = if (loop) (WHEEL_LOOPS / 2) * count + initialIndex else initialIndex

    val state = rememberLazyListState(
        initialFirstVisibleItemIndex = startIndex.coerceIn(0, (virtualCount - 1).coerceAtLeast(0))
    )
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    val view = LocalView.current
    val itemPx = with(LocalDensity.current) { WHEEL_ITEM_HEIGHT.toPx() }
    val pad = WHEEL_ITEM_HEIGHT * (WHEEL_VISIBLE / 2)

    // Which row is under the centre line right now, tracked live rather than
    // only on settle so the value follows the finger.
    val centered by remember(virtualCount) {
        derivedStateOf {
            val i = state.firstVisibleItemIndex
            val off = state.firstVisibleItemScrollOffset
            (if (off > itemPx / 2f) i + 1 else i).coerceIn(0, virtualCount - 1)
        }
    }

    var lastTick by remember { mutableIntStateOf(startIndex) }
    LaunchedEffect(centered) {
        if (centered != lastTick) {
            lastTick = centered
            // One detent click per row crossed: the wheel's whole character.
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        onIndexChange(centered % count)
    }

    LazyColumn(
        state = state,
        flingBehavior = fling,
        modifier = modifier.fillMaxHeight(),
        contentPadding = PaddingValues(top = pad, bottom = pad)
    ) {
        items(virtualCount) { i ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WHEEL_ITEM_HEIGHT)
                    .graphicsLayer {
                        val center = state.firstVisibleItemIndex +
                            state.firstVisibleItemScrollOffset / itemPx
                        val d = (i - center).coerceIn(-3f, 3f)
                        val angle = d * 24f
                        rotationX = angle
                        // Short camera distance = pronounced drum curvature.
                        cameraDistance = 10f * density
                        val c = cos(Math.toRadians(abs(angle).toDouble())).toFloat()
                        alpha = (0.18f + 0.82f * c).coerceIn(0f, 1f)
                        scaleX = 0.86f + 0.14f * c
                        scaleY = scaleX
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label(i % count),
                    fontSize = 23.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Medium,
                    color = AppTheme.textPrimary,
                    textAlign = align,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                )
            }
        }
    }
}
