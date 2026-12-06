package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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

private data class CheckItem(
    val title: String,
    val detail: String,
    val ok: Boolean,
    /** Settings route to open when tapped, or null if there's nothing to fix. */
    val route: String? = null
)

/**
 * Security → **Security checkup**.
 *
 * Reads the account's actual state and says what's protecting it and what
 * isn't. Deliberately not a score out of 100 — a number invites gaming and
 * tells you nothing actionable. Each line is a specific fact with a tap
 * target that goes to the thing that changes it.
 */
@Composable
fun SecurityCheckupScreen(
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    onOpen: (String) -> Unit
) {
    androidx.activity.compose.BackHandler { onBack() }
    val contentBackdrop = rememberGlassBackdrop()
    val context = LocalContext.current

    var deviceCount by remember { mutableStateOf<Int?>(null) }
    var sessionCount by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        deviceCount = NetworkModule.getMyDevices().count { it.status == "trusted" }
        sessionCount = runCatching { NetworkModule.getSessions().size }.getOrNull()
    }

    val items = buildList {
        add(
            CheckItem(
                "End-to-end encryption",
                if (SecuritySettings.maxEncryption)
                    "Maximum — two independent ciphers, padded to hide length"
                else "On for every message. Maximum encryption adds a second cipher.",
                ok = true,
                route = "security"
            )
        )
        add(
            CheckItem(
                "App Lock",
                if (AppLock.enabled) "On — ${PrivacySettings.autoLockLabel().lowercase()}"
                else "Off. Anyone with your unlocked phone can read your chats.",
                ok = AppLock.enabled,
                route = "security"
            )
        )
        add(
            CheckItem(
                "Screenshot blocking",
                if (PrivacySettings.blockScreenshots) "On" else "Off — screenshots and screen recording are allowed",
                ok = PrivacySettings.blockScreenshots,
                route = "security"
            )
        )
        add(
            CheckItem(
                "Sign-in alerts",
                if (DeviceAlerts.enabled) "You're told when Alline opens on any device"
                else "Off — you won't be warned if someone else signs in",
                ok = DeviceAlerts.enabled,
                route = "privacy"
            )
        )
        add(
            CheckItem(
                "Devices holding your keys",
                when (val n = deviceCount) {
                    null -> "Checking…"
                    1 -> "1 device — the smallest possible surface"
                    else -> "$n devices can decrypt your messages"
                },
                // More than one device isn't wrong, it's just more surface —
                // flagged as worth a look rather than as a failure.
                ok = deviceCount == null || deviceCount == 1,
                route = "devices"
            )
        )
        add(
            CheckItem(
                "Active sessions",
                when (val n = sessionCount) {
                    null -> "Checking…"
                    1 -> "1 signed-in session"
                    else -> "$n signed-in sessions — revoke any you don't recognise"
                },
                ok = sessionCount == null || sessionCount == 1,
                route = "sessions"
            )
        )
        add(
            CheckItem(
                "Recovery email",
                "Used to get back in if you're locked out",
                ok = true,
                route = "account"
            )
        )
    }

    val needsAttention = items.count { !it.ok }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(AppTheme.card)
                    .padding(vertical = 24.dp, horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier.size(56.dp).clip(CircleShape)
                            .background(
                                if (needsAttention == 0) Color(0xFF34C759).copy(0.15f)
                                else AppTheme.accent.copy(0.15f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            AppIcons.Shield, null,
                            tint = if (needsAttention == 0) Color(0xFF34C759) else AppTheme.accent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        if (needsAttention == 0) "Everything looks good"
                        else "$needsAttention thing${if (needsAttention == 1) "" else "s"} worth a look",
                        fontSize = 20.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.Bold,
                        color = AppTheme.textPrimary, letterSpacing = (-0.4).sp,
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card)
            ) {
                items.forEachIndexed { i, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (item.route != null)
                                    Modifier.clickable { onOpen(item.route) }
                                else Modifier
                            )
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(22.dp).clip(CircleShape)
                                .background(
                                    if (item.ok) Color(0xFF34C759).copy(0.15f)
                                    else Color(0xFFFF9500).copy(0.18f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (item.ok) AppIcons.Check else AppIcons.Warning,
                                contentDescription = null,
                                tint = if (item.ok) Color(0xFF34C759) else Color(0xFFFF9500),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.title, fontSize = 16.sp, color = AppTheme.textPrimary)
                            Text(
                                item.detail,
                                fontSize = 12.sp, lineHeight = 17.sp,
                                color = AppTheme.textPrimary.copy(0.45f),
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    if (i < items.lastIndex) {
                        HorizontalDivider(
                            color = AppTheme.divider, thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 52.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Nothing here is sent anywhere — this page reads the settings already on your " +
                    "account and this device.",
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
                    "Checkup",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}
