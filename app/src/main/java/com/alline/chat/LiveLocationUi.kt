package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * Choosing between a pin and a live share.
 *
 * Deliberately two clearly different things rather than one control with a
 * toggle: sending where you are right now and letting someone watch you move
 * for the next hour are not variations of each other, and a user should never
 * pick the second by accident.
 */
@Composable
fun LocationShareSheet(
    canShareLive: Boolean,
    live: LiveLocation.Session?,
    onSendPin: () -> Unit,
    onStartLive: (Long) -> Unit,
    onStopLive: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(AppTheme.card)
                .padding(vertical = 8.dp)
        ) {
            Text(
                "Share location",
                color = AppTheme.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = SFRoundedFontFamily,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )

            SheetRow(
                icon = AppIcons.LocationOn,
                tint = Color(0xFF30B0C7),
                title = "Send this location",
                subtitle = "A pin where you are right now"
            ) { onSendPin() }

            if (canShareLive) {
                HorizontalDivider(color = AppTheme.divider, thickness = 0.5.dp)
                if (live != null) {
                    // Already sharing: the only useful action is stopping. Two
                    // live shares from one device is not a thing worth having.
                    val until = remember(live.endsAt) {
                        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(live.endsAt))
                    }
                    SheetRow(
                        icon = AppIcons.Close,
                        tint = Color(0xFFFF3B30),
                        title = "Stop sharing live location",
                        subtitle = "Sharing with ${live.peer} until $until"
                    ) { onStopLive() }
                } else {
                    Text(
                        "Share live location",
                        color = AppTheme.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = SFFontFamily,
                        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp)
                    )
                    for ((label, ms) in LiveLocation.DURATIONS) {
                        SheetRow(
                            icon = AppIcons.Schedule,
                            tint = AppTheme.accent,
                            title = "For $label",
                            subtitle = null
                        ) { onStartLive(ms) }
                    }
                    Text(
                        "They'll see you move until it ends. You can stop any time.",
                        color = AppTheme.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = SFFontFamily,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    title: String,
    subtitle: String?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                title,
                color = AppTheme.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = SFFontFamily
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    color = AppTheme.textSecondary,
                    fontSize = 12.5.sp,
                    fontFamily = SFFontFamily
                )
            }
        }
    }
}

/**
 * A live-location bubble.
 *
 * The freshness line is the point of it. A map pin with no time on it is a
 * claim the app cannot support — the dot may be where they were an hour ago —
 * so the age of the last fix is shown as prominently as the place itself, and
 * it keeps ticking while the bubble is on screen.
 */
@Composable
fun LiveLocationBubble(text: String, isFromMe: Boolean) {
    val ann = LiveLocation.parse(text) ?: return
    val context = androidx.compose.ui.platform.LocalContext.current

    // Re-reads the clock every second so "3 minutes ago" is never stale, and so
    // the card notices the moment the session runs out.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ann.sessionId) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000L)
        }
    }

    val fix = LiveLocation.fixFor(ann.sessionId)
    val live = !LiveLocation.hasEnded(ann.sessionId) && now < ann.endsAt
    // Every offered duration is at least 15 minutes, so "endsAt minus the
    // shortest duration" is a safe lower bound on when this share began.
    val startedLongAgo = now > ann.endsAt - LiveLocation.DURATIONS.first().second + 60_000L
    val place = fix?.label?.takeIf { it.isNotBlank() }
        ?: ann.label.takeIf { it.isNotBlank() }
        ?: "Live location"

    Column(horizontalAlignment = if (isFromMe) Alignment.End else Alignment.Start) {
        if (fix != null) {
            LocationCard(
                lat = fix.lat,
                lon = fix.lon,
                title = place,
                subtitle = if (live) relativeAgo(fix.at) else "Live location ended",
                isFromMe = isFromMe,
                live = live
            )
        } else {
            // Sharing has started but no position has arrived. Saying so beats
            // drawing a map of nowhere.
            Box(
                modifier = Modifier
                    .width(232.dp)
                    .clip(RoundedCornerShape(AppTheme.bubbleCorner))
                    .background(if (isFromMe) AppTheme.accent else AppTheme.incomingBubble)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(
                    when {
                        !live -> "Live location ended"
                        // A share running for over a minute with nothing
                        // to show is not "starting up" any more. Saying so
                        // beats a spinner that never resolves.
                        startedLongAgo -> "No location yet — check location is on"
                        else -> "Waiting for location…"
                    },
                    color = if (isFromMe) Color.White else AppTheme.textPrimary,
                    fontSize = 14.sp,
                    fontFamily = SFFontFamily
                )
            }
        }

        // Only the person sharing can stop it, and only while it runs.
        if (live && isFromMe && LiveLocation.outgoing?.id == ann.sessionId) {
            Text(
                "Stop sharing",
                color = Color(0xFFFF453A),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = SFFontFamily,
                modifier = Modifier
                    .padding(top = 4.dp, end = 4.dp)
                    .clickable { LiveLocation.stop(context) }
            )
        }
    }
}
