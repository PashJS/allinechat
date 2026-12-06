package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassIconButton

/** Which page of the sheet is showing. */
private enum class MutePage { List, Routine, Duration }

/** The units the manual duration wheel offers, with how many minutes each is worth. */
private val DURATION_UNITS = listOf(
    "minutes" to 1L,
    "hours" to 60L,
    "days" to 1_440L,
    "weeks" to 10_080L,
    "months" to 43_200L,
    "years" to 525_600L
)

/**
 * "For how long?" — the mute sheet. A tall bottom sheet listing the stock
 * durations plus whatever the user has built before, with a "+" menu in the top
 * right that opens two builders:
 *
 *   * **Routine** — a daily window, picked on the same Start / End clock wheels
 *     as Quiet Hours, so the chat goes quiet at the same time every day.
 *   * **Time** — an amount and a unit, for a one-off stretch the stock list
 *     doesn't cover.
 *
 * Anything built either way is saved as a preset and appears in the list the
 * next time the user mutes anything.
 */
@Composable
fun MuteSheet(
    chatLabel: String,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onPicked: (MuteRule) -> Unit
) {
    val context = LocalContext.current

    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    fun close() { visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) onDismiss()
    }

    var page by remember { mutableStateOf(MutePage.List) }
    var menuClose by remember { mutableIntStateOf(0) }

    // Routine builder: 0 = picking start, 1 = picking end.
    var routineStep by remember { mutableIntStateOf(0) }
    var startMin by remember { mutableIntStateOf(22 * 60) }
    var endMin by remember { mutableIntStateOf(7 * 60) }
    // Manual duration builder.
    var amountIdx by remember { mutableIntStateOf(29) }   // 1..99, so 29 -> "30"
    var unitIdx by remember { mutableIntStateOf(0) }

    // Back steps out of a builder before it closes the sheet.
    fun goBack() {
        when {
            page == MutePage.Routine && routineStep == 1 -> routineStep = 0
            page != MutePage.List -> { page = MutePage.List; routineStep = 0 }
            else -> close()
        }
    }
    androidx.activity.compose.BackHandler { goBack() }

    fun apply(rule: MuteRule, save: Boolean) {
        if (save) MuteStore.addPreset(context, rule)
        onPicked(rule)
        close()
    }

    Box(modifier = Modifier.fillMaxSize().zIndex(70f)) {
        AnimatedVisibility(visibleState = visibleState, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.34f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { close() }
            )
        }

        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(340)) { it },
            exit = slideOutVertically(tween(260)) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // Deliberately tall: the stock list alone is ten rows, and
                    // a short sheet would turn it into a cramped scroller.
                    .fillMaxHeight(0.92f)
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(AppTheme.screenBg)
                    // Swallow taps so they don't fall through to the scrim.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) {}
                    .navigationBarsPadding()
            ) {
                // Grab handle.
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(width = 38.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(AppTheme.textPrimary.copy(alpha = 0.18f))
                )

                // ─── Header: X, title, + ───
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)
                        .height(46.dp)
                ) {
                    GlassIconButton(
                        onClick = { goBack() },
                        backdrop = masterBackdrop,
                        icon = if (page == MutePage.List) AppIcons.Close else AppIcons.ArrowBackIosNew,
                        contentDescription = null,
                        modifier = Modifier.align(Alignment.CenterStart),
                        size = 44.dp,
                        iconSize = 18.dp
                    )
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "For how long?",
                            fontSize = 20.sp,
                            fontFamily = SFRoundedFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = AppTheme.textPrimary,
                            letterSpacing = (-0.4).sp
                        )
                        Text(
                            chatLabel,
                            fontSize = 12.sp,
                            fontFamily = SFFontFamily,
                            color = AppTheme.textPrimary.copy(0.45f),
                            maxLines = 1
                        )
                    }
                    // The "+" reuses the app dropdown, so it morphs and drags
                    // exactly like the ⋯ menu that got us here.
                    if (page == MutePage.List) {
                        Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                            AppDropdown(
                                backdrop = masterBackdrop,
                                icon = AppIcons.Add,
                                closeRequest = menuClose,
                                options = listOf(
                                    AppDropdownOption(
                                        label = "Routine",
                                        icon = AppIcons.Schedule,
                                        onSelect = { routineStep = 0; page = MutePage.Routine }
                                    ),
                                    AppDropdownOption(
                                        label = "Time",
                                        icon = AppIcons.Timer,
                                        onSelect = { page = MutePage.Duration }
                                    )
                                )
                            )
                        }
                    }
                }

                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        val forward = targetState != MutePage.List
                        val dx = if (forward) 1 else -1
                        (slideInHorizontally(tween(280)) { dx * it / 3 } + fadeIn(tween(200))) togetherWith
                            (slideOutHorizontally(tween(280)) { -dx * it / 3 } + fadeOut(tween(160)))
                    },
                    label = "mute-page"
                ) { p ->
                    when (p) {
                        MutePage.List -> MuteDurationList(
                            onPick = { apply(it, save = false) },
                            onDeletePreset = { MuteStore.deletePreset(context, it) }
                        )

                        MutePage.Routine -> MuteRoutineBuilder(
                            step = routineStep,
                            startMin = startMin,
                            endMin = endMin,
                            onStart = { startMin = it },
                            onEnd = { endMin = it },
                            onNext = { routineStep = 1 },
                            onFinish = {
                                apply(
                                    MuteRule(
                                        id = MuteStore.newId(),
                                        label = "${MuteStore.clockLabel(startMin)} – ${MuteStore.clockLabel(endMin)}",
                                        startMin = startMin,
                                        endMin = endMin
                                    ),
                                    save = true
                                )
                            }
                        )

                        MutePage.Duration -> MuteDurationBuilder(
                            amountIdx = amountIdx,
                            unitIdx = unitIdx,
                            onAmount = { amountIdx = it },
                            onUnit = { unitIdx = it },
                            onSave = {
                                val amount = (amountIdx + 1).toLong()
                                val (unitName, perUnit) = DURATION_UNITS[unitIdx]
                                // "1 hours" reads wrong — drop the plural at one.
                                val noun = if (amount == 1L) unitName.dropLast(1) else unitName
                                apply(
                                    MuteRule(
                                        id = MuteStore.newId(),
                                        label = "$amount $noun",
                                        minutes = amount * perUnit
                                    ),
                                    save = true
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}

/** The stock durations, then whatever the user has built before. */
@Composable
private fun MuteDurationList(
    onPick: (MuteRule) -> Unit,
    onDeletePreset: (String) -> Unit
) {
    val saved = MuteStore.presets
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MuteStore.BUILT_INS.forEach { rule ->
            MuteOptionRow(rule = rule, onClick = { onPick(rule) })
        }
        if (saved.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "YOURS",
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp,
                modifier = Modifier.padding(start = 8.dp, bottom = 2.dp)
            )
            saved.forEach { rule ->
                MuteOptionRow(
                    rule = rule,
                    onClick = { onPick(rule) },
                    onDelete = { onDeletePreset(rule.id) }
                )
            }
        }
    }
}

@Composable
private fun MuteOptionRow(
    rule: MuteRule,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(AppTheme.card)
            .border(0.5.dp, AppTheme.divider, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (rule.isRoutine) AppIcons.Schedule else AppIcons.NotificationsOff,
            contentDescription = null,
            tint = AppTheme.accent,
            modifier = Modifier.size(19.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            rule.label,
            fontSize = 16.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.SemiBold,
            color = AppTheme.textPrimary,
            modifier = Modifier.weight(1f)
        )
        if (rule.isRoutine) {
            Text(
                "Every day",
                fontSize = 12.sp, fontFamily = SFFontFamily,
                color = AppTheme.textPrimary.copy(0.4f)
            )
            Spacer(Modifier.width(8.dp))
        }
        // Only the user's own rules can be removed; the stock list is fixed.
        if (onDelete != null) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { onDelete() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Close, "Remove",
                    tint = AppTheme.textPrimary.copy(0.3f),
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

/**
 * Start / End clock wheels, the same two-step flow Quiet Hours uses — the wheel
 * never leaves the screen, the heading above it just swaps.
 */
@Composable
private fun MuteRoutineBuilder(
    step: Int,
    startMin: Int,
    endMin: Int,
    onStart: (Int) -> Unit,
    onEnd: (Int) -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(bottom = 20.dp),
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
            label = "mute-routine-step"
        ) { s ->
            Text(
                if (s == 0) "Start" else "End",
                fontSize = 30.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.7).sp,
                color = AppTheme.textPrimary
            )
        }

        Spacer(Modifier.height(6.dp))
        Text(
            if (step == 0) "Silence this chat from" else "and turn it back on at",
            fontSize = 13.sp,
            fontFamily = SFFontFamily,
            color = AppTheme.textPrimary.copy(0.45f)
        )

        Spacer(Modifier.height(22.dp))

        // Keyed so switching steps rebuilds the wheel at the right time instead
        // of carrying the previous step's position.
        key(step) {
            TimeWheel(
                minuteOfDay = if (step == 0) startMin else endMin,
                onChange = { if (step == 0) onStart(it) else onEnd(it) },
                modifier = Modifier.padding(horizontal = 28.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        MuteCta(label = if (step == 0) "Next" else "Save") {
            if (step == 0) onNext() else onFinish()
        }
    }
}

/** Amount + unit drums, for a stretch the stock list doesn't cover. */
@Composable
private fun MuteDurationBuilder(
    amountIdx: Int,
    unitIdx: Int,
    onAmount: (Int) -> Unit,
    onUnit: (Int) -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1f))

        Text(
            "Mute for",
            fontSize = 30.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.7).sp,
            color = AppTheme.textPrimary
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Pick any length you like",
            fontSize = 13.sp,
            fontFamily = SFFontFamily,
            color = AppTheme.textPrimary.copy(0.45f)
        )

        Spacer(Modifier.height(22.dp))

        Box(
            modifier = Modifier
                .padding(horizontal = 28.dp)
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
                    count = 99,
                    initialIndex = amountIdx,
                    loop = true,
                    label = { "${it + 1}" },
                    onIndexChange = onAmount,
                    align = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
                WheelColumn(
                    count = DURATION_UNITS.size,
                    initialIndex = unitIdx,
                    // Six values that mean different magnitudes — looping past
                    // "years" back to "minutes" would be disorienting.
                    loop = false,
                    label = { DURATION_UNITS[it].first },
                    onIndexChange = onUnit,
                    align = TextAlign.Start,
                    modifier = Modifier.weight(1.2f)
                )
            }
            val fade = 44.dp * 1.4f
            Box(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(fade)
                    .background(Brush.verticalGradient(listOf(AppTheme.card, AppTheme.card.copy(alpha = 0f))))
            )
            Box(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fade)
                    .background(Brush.verticalGradient(listOf(AppTheme.card.copy(alpha = 0f), AppTheme.card)))
            )
        }

        Spacer(Modifier.weight(1f))

        MuteCta(label = "Save", onClick = onSave)
    }
}

@Composable
private fun MuteCta(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(horizontal = 28.dp)
            .fillMaxWidth()
            .height(54.dp)
            .clip(CircleShape)
            .background(AppTheme.accent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = 17.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
    }
}
