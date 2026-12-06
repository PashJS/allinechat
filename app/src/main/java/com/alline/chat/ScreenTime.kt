package com.alline.chat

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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.launch
import com.alline.liquidglass.components.GlassBackButton

/**
 * Age Restrictions → Screen time limit.
 *
 * Lists the limits in force plus a history of everything ever set, and offers
 * the two ways to add one behind the round `+` in the header:
 *
 *  - **Schedule** — blocked between two clock times (the Quiet Hours wheel).
 *  - **Manual** — a daily budget of on-screen minutes.
 *
 * A guardian editing a child picks the target with the chips at the top; with
 * no children the only target is yourself.
 */
@Composable
fun ScreenTimeScreen(
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    onAdd: (kind: String, target: String) -> Unit
) {
    androidx.activity.compose.BackHandler { onBack() }
    val contentBackdrop = rememberGlassBackdrop()
    val scope = rememberCoroutineScope()

    val children = FamilyState.summary.children
    var target by remember { mutableStateOf(children.firstOrNull()?.child ?: "") }
    // Drives the tap-outside scrim; the counter is how AppDropdown accepts a
    // "close politely" request from its parent.
    var menuOpen by remember { mutableStateOf(false) }
    var menuCloseRequest by remember { mutableIntStateOf(0) }

    LaunchedEffect(target) { ScreenTimeState.load(target.ifBlank { null }) }
    val policy = ScreenTimeState.editing

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            // Who these limits apply to. Only shown when there's a choice.
            if (children.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 18.dp)) {
                    TargetChip("Me", target.isBlank()) { target = "" }
                    children.forEach { c ->
                        TargetChip("@${c.child}", target == c.child) { target = c.child }
                    }
                }
            }

            if (policy.rules.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppTheme.card)
                        .padding(vertical = 30.dp, horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "No limits set",
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tap + to add a schedule or a daily limit.",
                            fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.45f), textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                SectionLabel("IN FORCE")
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card)
                ) {
                    policy.rules.forEachIndexed { i, rule ->
                        RuleRow(rule, removable = policy.editable) {
                            scope.launch { ScreenTimeState.remove(rule.id, target.ifBlank { null }) }
                        }
                        if (i < policy.rules.lastIndex) {
                            HorizontalDivider(
                                color = AppTheme.divider, thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 18.dp)
                            )
                        }
                    }
                }

                // Live budget readout — the measured foreground clock, so it
                // reflects actual use rather than time since the rule was set.
                if (target.isBlank()) {
                    ScreenTimeState.budgetRemaining()?.let { left ->
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (left > 0) "${durationShort(left.toInt())} left today"
                            else "Daily limit reached — resets at midnight",
                            fontSize = 12.sp,
                            color = if (left > 0) AppTheme.textPrimary.copy(0.45f) else Color(0xFFE5484D),
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }

            if (policy.history.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                SectionLabel("HISTORY")
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card)
                ) {
                    policy.history.forEachIndexed { i, rule ->
                        HistoryRow(rule)
                        if (i < policy.history.lastIndex) {
                            HorizontalDivider(
                                color = AppTheme.divider, thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 18.dp)
                            )
                        }
                    }
                }
            }

            if (!policy.editable) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "These limits were set by your guardian and can't be changed here.",
                    fontSize = 12.sp, lineHeight = 17.sp,
                    color = AppTheme.textPrimary.copy(0.42f),
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }

        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Screen Time",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        // ─── The round "+" ───────────────────────────────────────────────
        // Deliberately NOT inside the 48dp header row. Compose only delivers
        // touches to a child within its parent's bounds, so an expanded menu
        // hanging below a fixed-height header draws correctly but is dead to
        // the finger below the fold — which looked exactly like the second
        // option not existing. Hosted in the full-size root instead, it has
        // room to expand and every option stays tappable.
        if (policy.editable) {
            // Tap-anywhere-else to dismiss. Sits under the menu (added first)
            // and only exists while it's open, so it never eats stray taps.
            if (menuOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { menuCloseRequest++ }
                )
            }
            AppDropdown(
                backdrop = contentBackdrop,
                icon = AppIcons.Add,
                options = listOf(
                    AppDropdownOption("Schedule", AppIcons.Schedule) { onAdd("schedule", target) },
                    AppDropdownOption("Manual", AppIcons.Timer) { onAdd("manual", target) }
                ),
                onOpenStateChange = { menuOpen = it },
                closeRequest = menuCloseRequest,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 52.dp, end = 20.dp)
            )
        }
    }
}

// Local copy rather than sharing QuietHours' — several files already define a
// private SectionLabel, and widening any of them collides across the package.
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
}

@Composable
private fun TargetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) AppTheme.accent else AppTheme.card)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Color.White else AppTheme.textPrimary
        )
    }
}

private fun ruleTitle(rule: ScreenTimeRule): String =
    if (rule.kind == "schedule")
        NotificationSettings.clockLabel(rule.startMin) + " – " + NotificationSettings.clockLabel(rule.endMin)
    else durationShort(rule.durationMin) + " a day"

@Composable
private fun RuleRow(rule: ScreenTimeRule, removable: Boolean, onRemove: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(ruleTitle(rule), fontSize = 16.sp, color = AppTheme.textPrimary)
            Text(
                if (rule.kind == "schedule") "Blocked during these hours" else "Daily screen budget",
                fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.45f),
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        if (removable) {
            Text(
                "Remove",
                fontSize = 15.sp, color = Color(0xFFE5484D),
                modifier = Modifier
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onRemove() }
                    .padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
            )
        }
    }
}

@Composable
private fun HistoryRow(rule: ScreenTimeRule) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                ruleTitle(rule),
                fontSize = 15.sp,
                color = AppTheme.textPrimary.copy(if (rule.active) 1f else 0.45f)
            )
            Text(
                java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date(rule.createdAt)) +
                    (if (rule.createdBy.isNotBlank()) " · @${rule.createdBy}" else ""),
                fontSize = 11.sp, color = AppTheme.textPrimary.copy(0.4f),
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Text(
            if (rule.active) "Active" else "Removed",
            fontSize = 12.sp,
            color = if (rule.active) AppTheme.accent else AppTheme.textPrimary.copy(0.35f)
        )
    }
}

// ─────────────────────────────────────────────────────────────────────
//  Builders
// ─────────────────────────────────────────────────────────────────────

/**
 * Schedule builder — the same two-step Start → End wheel flow as the Quiet
 * Hours page, using the same [TimeWheel] so the infinite scroll and detent
 * haptics can't drift apart.
 */
@Composable
fun ScreenTimeScheduleScreen(masterBackdrop: GlassBackdrop, target: String, onDone: () -> Unit) {
    val contentBackdrop = rememberGlassBackdrop()
    val scope = rememberCoroutineScope()

    var step by remember { mutableIntStateOf(0) }
    var startMin by remember { mutableIntStateOf(21 * 60) }
    var endMin by remember { mutableIntStateOf(7 * 60) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun goBack() { if (step == 1) step = 0 else onDone() }
    androidx.activity.compose.BackHandler { goBack() }

    BuilderScaffold(
        contentBackdrop = contentBackdrop,
        onBack = { goBack() },
        heading = { s -> if (s == 0) "Start" else "End" },
        sub = if (step == 0) "Block the screen from" else "and unblock it at",
        step = step,
        cta = if (step == 0) "Next" else "Finish",
        busy = busy,
        error = error,
        onCta = {
            if (step == 0) step = 1
            else {
                busy = true
                scope.launch {
                    error = ScreenTimeState.add(
                        ScreenTimeRule(kind = "schedule", startMin = startMin, endMin = endMin),
                        target.ifBlank { null }
                    )
                    busy = false
                    if (error == null) { ScreenTimeState.refreshMine(); onDone() }
                }
            }
        }
    ) {
        androidx.compose.runtime.key(step) {
            TimeWheel(
                minuteOfDay = if (step == 0) startMin else endMin,
                onChange = { if (step == 0) startMin = it else endMin = it },
                modifier = Modifier.padding(horizontal = 28.dp)
            )
        }
    }
}

/**
 * Manual builder — a plain daily budget. Hours and minutes on the same wheel
 * component, so it reads as one family of controls rather than a stray slider.
 */
@Composable
fun ScreenTimeManualScreen(masterBackdrop: GlassBackdrop, target: String, onDone: () -> Unit) {
    val contentBackdrop = rememberGlassBackdrop()
    val scope = rememberCoroutineScope()

    var hours by remember { mutableIntStateOf(3) }
    var minutes by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    androidx.activity.compose.BackHandler { onDone() }

    BuilderScaffold(
        contentBackdrop = contentBackdrop,
        onBack = onDone,
        heading = { "Daily limit" },
        sub = "Total time on screen each day",
        step = 0,
        cta = "Finish",
        busy = busy,
        // A zero budget would be a permanent lockout, so the button stays off.
        ctaEnabled = hours * 60 + minutes >= 1,
        error = error,
        onCta = {
            busy = true
            scope.launch {
                error = ScreenTimeState.add(
                    ScreenTimeRule(kind = "manual", durationMin = hours * 60 + minutes),
                    target.ifBlank { null }
                )
                busy = false
                if (error == null) { ScreenTimeState.refreshMine(); onDone() }
            }
        }
    ) {
        DurationWheel(
            hours = hours, minutes = minutes,
            onHours = { hours = it }, onMinutes = { minutes = it },
            modifier = Modifier.padding(horizontal = 28.dp)
        )
    }
}

/** Hours (0–23) + minutes (0–59) drums, styled like the clock wheel. */
@Composable
private fun DurationWheel(
    hours: Int,
    minutes: Int,
    onHours: (Int) -> Unit,
    onMinutes: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AppTheme.card)
            .height(44.dp * 5)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(AppTheme.textPrimary.copy(0.07f))
        )
        Row(modifier = Modifier.fillMaxSize()) {
            WheelColumn(
                count = 24, initialIndex = hours, loop = false,
                label = { "$it" }, onIndexChange = onHours,
                align = TextAlign.End, modifier = Modifier.weight(1f)
            )
            WheelLabel("hr", Modifier.weight(0.7f))
            WheelColumn(
                count = 60, initialIndex = minutes, loop = true,
                label = { "$it" }, onIndexChange = onMinutes,
                align = TextAlign.End, modifier = Modifier.weight(1f)
            )
            WheelLabel("min", Modifier.weight(0.7f))
        }
    }
}

@Composable
private fun WheelLabel(text: String, modifier: Modifier) {
    Box(modifier = modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        Text(
            text,
            fontSize = 16.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.Medium,
            color = AppTheme.textPrimary.copy(0.55f),
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

/** Shared chrome for both builders: chevron, heading, wheel slot, accent pill. */
@Composable
private fun BuilderScaffold(
    contentBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    heading: (Int) -> String,
    sub: String,
    step: Int,
    cta: String,
    busy: Boolean,
    error: String?,
    ctaEnabled: Boolean = true,
    onCta: () -> Unit,
    wheel: @Composable () -> Unit
) {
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
                label = "st-step"
            ) { s ->
                Text(
                    heading(s),
                    fontSize = 30.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.7).sp, color = AppTheme.textPrimary,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(sub, fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.45f))
            Spacer(Modifier.height(22.dp))

            wheel()

            error?.let {
                Spacer(Modifier.height(14.dp))
                Text(it, fontSize = 13.sp, color = Color(0xFFE5484D))
            }

            Spacer(Modifier.weight(1f))

            Box(
                modifier = Modifier
                    .padding(horizontal = 28.dp)
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(CircleShape)
                    .background(if (ctaEnabled) AppTheme.accent else AppTheme.accent.copy(0.35f))
                    .clickable(
                        enabled = ctaEnabled && !busy,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onCta() },
                contentAlignment = Alignment.Center
            ) {
                if (busy) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp)
                    )
                } else {
                    Text(cta, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }

        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────
//  Enforcement
// ─────────────────────────────────────────────────────────────────────

/**
 * Full-screen block shown while a limit is in force. Deliberately modelled on
 * [DeviceBlockOverlay] so "your screen is blocked" always looks the same.
 *
 * A guardian-set limit offers no way out — that is the feature. A limit you
 * set on yourself can be lifted here, because otherwise a curious tap would
 * lock you out of your own app until midnight.
 */
@Composable
fun ScreenTimeBlockOverlay(rule: ScreenTimeRule, onLift: () -> Unit, onLogout: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current

    // Re-evaluated every 20s so the block clears by itself the moment the
    // window ends, without needing the user to relaunch.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(rule.id) {
        while (true) { kotlinx.coroutines.delay(20_000); tick++ }
    }

    // Rises on first composition rather than being there already — appearing
    // fully-formed reads as a crash screen, sliding up reads as the app
    // deliberately stopping you.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val rise by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (shown) 0f else 1f,
        animationSpec = tween(
            durationMillis = if (AppTheme.motionReduced) 140 else 480,
            easing = androidx.compose.animation.core.CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
        ),
        label = "sheetRise"
    )

    Box(modifier = Modifier.fillMaxSize().zIndex(2000f)) {
        // Dimmed backdrop behind the sheet, fading in with it.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f * (1f - rise)))
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                // Stops just below the status bar / notification shade — the
                // sheet is very tall but never covers the system UI.
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 12.dp)
                .fillMaxHeight()
                .graphicsLayer { translationY = size.height * rise }
                .clip(RoundedCornerShape(topStart = 44.dp, topEnd = 44.dp))
                .background(AppTheme.card)
                .padding(horizontal = 28.dp)
        ) {
            Spacer(Modifier.weight(1f))

            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier.size(88.dp).clip(CircleShape).background(AppTheme.accent.copy(0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        AppIcons.Timer, null,
                        tint = AppTheme.accent,
                        modifier = Modifier.size(42.dp)
                    )
                }
                Spacer(Modifier.height(24.dp))
                Text(
                    if (rule.kind == "schedule") "Not right now" else "Time's up",
                    color = AppTheme.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold,
                    fontFamily = SFFontFamily, letterSpacing = (-0.6).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (rule.kind == "schedule")
                        "Alline is unavailable until ${NotificationSettings.clockLabel(rule.endMin)}."
                    else
                        "You've used your ${durationShort(rule.durationMin)} for today. It resets at midnight.",
                    color = AppTheme.textPrimary.copy(0.55f), fontSize = 15.sp, fontFamily = SFFontFamily,
                    textAlign = TextAlign.Center, lineHeight = 22.sp
                )
                if (!ScreenTimeState.selfImposed) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Set by your guardian.",
                        color = AppTheme.textPrimary.copy(0.35f), fontSize = 13.sp, fontFamily = SFFontFamily
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (ScreenTimeState.selfImposed) {
                SheetPill("Remove this limit", filled = true) { onLift() }
                Spacer(Modifier.height(10.dp))
            }

            // Signing out is not "using the app", and on a shared phone it is
            // the only route back to the guardian's account. Without it a
            // supervised user can be locked out with no way to reach anyone.
            SheetPill("Log out", filled = false) { onLogout() }

            Spacer(Modifier.height(18.dp))
            Text(
                "Contact support",
                color = AppTheme.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = SFFontFamily,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        // Opens Alline Advice in the browser — the in-app route
                        // is behind this very block.
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://advice.allinechat.com")
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    .padding(10.dp)
            )
            Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(16.dp))
        }
    }
}

/** Full-width action in the block sheet: accent-filled, or a quiet outline. */
@Composable
private fun SheetPill(label: String, filled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(CircleShape)
            .background(if (filled) AppTheme.accent else AppTheme.textPrimary.copy(0.06f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            color = if (filled) Color.White else AppTheme.textPrimary,
            fontFamily = SFFontFamily
        )
    }
}
