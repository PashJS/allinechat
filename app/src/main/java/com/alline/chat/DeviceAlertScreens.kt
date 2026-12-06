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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.components.GlassBackButton

/**
 * Privacy → Security alerts → **Active hours**.
 *
 * Same two-step Start → End flow as the Quiet Hours builder, sharing the very
 * same [TimeWheel] so the infinite scroll and detent haptics can't drift apart
 * between the two places a clock is picked. Replaces the old row that cycled
 * through four fixed presets on tap.
 */
@Composable
fun ActiveHoursScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit) {
    val contentBackdrop = rememberGlassBackdrop()

    // 0 = choosing start, 1 = choosing end.
    var step by remember { mutableIntStateOf(0) }
    var startMin by remember { mutableIntStateOf(DeviceAlerts.startMin) }
    var endMin by remember { mutableIntStateOf(DeviceAlerts.endMin) }

    fun goBack() { if (step == 1) step = 0 else onBack() }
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
                label = "active-hours-step"
            ) { s ->
                Text(
                    if (s == 0) "Start" else "End",
                    fontSize = 30.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.7).sp, color = AppTheme.textPrimary,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
            }

            Spacer(Modifier.height(6.dp))
            Text(
                if (step == 0) "Alert me from" else "and stop alerting at",
                fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.45f)
            )

            Spacer(Modifier.height(22.dp))

            key(step) {
                TimeWheel(
                    minuteOfDay = if (step == 0) startMin else endMin,
                    onChange = { if (step == 0) startMin = it else endMin = it },
                    modifier = Modifier.padding(horizontal = 28.dp)
                )
            }

            Spacer(Modifier.height(14.dp))
            Text(
                NotificationSettings.clockLabel(startMin) + " – " + NotificationSettings.clockLabel(endMin),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.55f)
            )

            Spacer(Modifier.weight(1f))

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
                            DeviceAlerts.chooseStartMin(startMin)
                            DeviceAlerts.chooseEndMin(endMin)
                            onBack()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (step == 0) "Next" else "Finish",
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
            }
        }

        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()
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

/**
 * Privacy → Security alerts → **Silence alerts**.
 *
 * A proper chevron page rather than the old row that toggled a fixed one hour
 * in place — the affordance now matches what a tap actually does, and the
 * duration is a real choice.
 */
@Composable
fun SilenceAlertsScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    val contentBackdrop = rememberGlassBackdrop()

    // Re-ticks once a minute so the "x min left" caption counts down while the
    // page is open instead of freezing at whatever it said on entry.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(DeviceAlerts.silenceUntil) {
        while (DeviceAlerts.isSilenced) {
            kotlinx.coroutines.delay(30_000)
            now = System.currentTimeMillis()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            if (DeviceAlerts.isSilenced) {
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
                            DeviceAlerts.silenceLabel(),
                            fontSize = 26.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.6).sp, color = AppTheme.textPrimary,
                            style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Security alerts are muted until " +
                                java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
                                    .format(java.util.Date(DeviceAlerts.silenceUntil)),
                            fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.45f)
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            SilenceSectionLabel("SILENCE FOR")
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card)
            ) {
                DeviceAlerts.SILENCE_OPTIONS.forEachIndexed { i, (label, minutes) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { DeviceAlerts.silenceFor(minutes); now = System.currentTimeMillis() }
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, fontSize = 16.sp, color = AppTheme.textPrimary, modifier = Modifier.weight(1f))
                    }
                    if (i < DeviceAlerts.SILENCE_OPTIONS.lastIndex) {
                        HorizontalDivider(
                            color = AppTheme.divider, thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 18.dp)
                        )
                    }
                }
            }

            if (DeviceAlerts.isSilenced) {
                Spacer(Modifier.height(24.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { DeviceAlerts.clearSilence() }
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Turn alerts back on",
                            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.accent
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Silencing only stops the notification on this device. Alerts are still recorded, " +
                    "and this device keeps telling your others when it's opened.",
                fontSize = 12.sp, lineHeight = 17.sp,
                color = AppTheme.textPrimary.copy(0.42f),
                modifier = Modifier.padding(horizontal = 8.dp)
            )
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
                    "Silence Alerts",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
                )
            }
        }
    }
}

@Composable
private fun SilenceSectionLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
}
