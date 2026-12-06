package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
 * Battery → App battery usage.
 *
 * Everything here is measured rather than modelled. Android deliberately does
 * not expose a per-app battery percentage to apps, so instead of inventing a
 * number this page reports the things we can actually count: how long the app
 * was on screen, how long a call was up, how long the background connection
 * ran, and how much work it did while it was there.
 */
@Composable
fun BatteryUsageScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    val contentBackdrop = rememberGlassBackdrop()
    val context = LocalContext.current

    val fg = BatterySettings.foregroundMs
    val call = BatterySettings.callMs
    val bg = BatterySettings.backgroundMs
    val total = (fg + call).coerceAtLeast(1L)

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            // Headline: the phone's actual charge.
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
                        BatterySettings.levelLabel(),
                        fontSize = 30.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.7).sp,
                        color = when {
                            BatterySettings.charging -> Color(0xFF34C759)
                            BatterySettings.level in 0..20 -> Color(0xFFE5484D)
                            else -> AppTheme.textPrimary
                        },
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (BatterySettings.powerSaving) "Alline is in power-saving mode"
                        else "Alline is running normally",
                        fontSize = 13.sp,
                        color = AppTheme.textPrimary.copy(0.45f)
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            UsageLabel("TODAY")
            UsageCard {
                UsageBar("On screen", durationLabel(fg), fg.toFloat() / total, AppTheme.accent)
                Divider()
                UsageBar("Calls", durationLabel(call), call.toFloat() / total, Color(0xFF34C759))
                Divider()
                UsageRow("Background connection", durationLabel(bg))
                Divider()
                UsageRow("Connection checks", "${BatterySettings.syncTicks}")
                Divider()
                UsageRow("Notifications posted", "${BatterySettings.alertsPosted}")
            }

            Spacer(Modifier.height(24.dp))
            UsageLabel("WHAT'S DRAWING POWER")
            UsageCard {
                UsageRow(
                    "Background sync",
                    if (BatterySettings.backgroundSync) "Every ${BatterySettings.syncIntervalMs / 60_000L} min" else "Off"
                )
                Divider()
                UsageRow("Background calls", if (BatterySettings.backgroundCalls) "On" else "Off")
                Divider()
                UsageRow("Call video quality", if (BatterySettings.powerSaving) "Reduced" else "Normal")
                Divider()
                UsageRow(
                    "Media autoplay",
                    if (BatterySettings.mediaPaused) "Paused (low battery)" else "Allowed"
                )
                Divider()
                UsageRow("System optimization", BatterySettings.optimizationLabel(context))
            }

            Spacer(Modifier.height(24.dp))
            UsageLabel("NETWORK (LIFETIME)")
            UsageCard {
                UsageRow("Data sent", formatBytes(DataSettings.bytesSent))
                Divider()
                UsageRow("Data received", formatBytes(DataSettings.bytesReceived))
            }

            Spacer(Modifier.height(24.dp))
            UsageCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { BatterySettings.resetUsage() }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Reset today's counters",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.accent
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Android doesn't give apps a per-app battery percentage, so these are " +
                    "measured times and counts rather than an estimate of milliamp-hours. " +
                    "For the system's own figure, open Settings → Battery on your phone.",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = AppTheme.textPrimary.copy(0.42f),
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }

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
                    "Battery Usage",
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
private fun UsageLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
}

@Composable
private fun UsageCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card),
        content = content
    )
}

@Composable
private fun Divider() {
    HorizontalDivider(
        color = AppTheme.divider, thickness = 0.5.dp,
        modifier = Modifier.padding(start = 18.dp)
    )
}

@Composable
private fun UsageRow(title: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 16.sp, color = AppTheme.textPrimary, modifier = Modifier.weight(1f))
        Text(value, fontSize = 15.sp, color = AppTheme.textPrimary.copy(0.45f))
    }
}

/** A row with a share-of-active-time bar under it. */
@Composable
private fun UsageBar(title: String, value: String, fraction: Float, color: Color) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 16.sp, color = AppTheme.textPrimary, modifier = Modifier.weight(1f))
            Text(value, fontSize = 15.sp, color = AppTheme.textPrimary.copy(0.45f))
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(AppTheme.textPrimary.copy(0.08f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(color)
            )
        }
    }
}

/**
 * Battery → "Dim video in calls".
 *
 * The screen is the biggest single draw during a video call — bigger than the
 * camera or the encoder — and a call is the one time the user is looking at
 * the other person rather than at fine detail. Drops window brightness for the
 * call's duration and puts it straight back afterwards.
 */
@Composable
fun DimScreenDuringCall(active: Boolean) {
    val context = LocalContext.current
    androidx.compose.runtime.DisposableEffect(active) {
        val window = context.findActivityWindow()
        if (window == null || !active) return@DisposableEffect onDispose { }
        val previous = window.attributes.screenBrightness
        window.attributes = window.attributes.apply { screenBrightness = CALL_DIM_BRIGHTNESS }
        onDispose {
            window.attributes = window.attributes.apply { screenBrightness = previous }
        }
    }
}

/** ~35% — dim enough to matter, bright enough to still read a face outdoors. */
private const val CALL_DIM_BRIGHTNESS = 0.35f

private tailrec fun android.content.Context.findActivityWindow(): android.view.Window? = when (this) {
    is android.app.Activity -> window
    is android.content.ContextWrapper -> baseContext.findActivityWindow()
    else -> null
}

/** "1 hr 24 min", "8 min", "—". */
fun durationLabel(ms: Long): String {
    if (ms < 60_000L) return if (ms <= 0L) "—" else "under a minute"
    val mins = ms / 60_000L
    val h = mins / 60
    val m = mins % 60
    return when {
        h == 0L -> "$m min"
        m == 0L -> "$h hr"
        else -> "$h hr $m min"
    }
}
