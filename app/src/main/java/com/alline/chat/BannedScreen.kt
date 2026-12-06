package com.alline.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BanRed = Color(0xFFFF3B30)

private fun prettyUntil(iso: String): String = try { iso.replace("T", " ").take(16) } catch (_: Exception) { iso }

/**
 * Full-screen block shown when the account is muted/banned/deleted by an admin.
 * Hardware back is swallowed — the only actions are sign out (and, implicitly,
 * appeal via support). Mirrors [DeviceRevokedScreen].
 */
@Composable
fun BannedScreen(ban: BanInfo, onLogout: () -> Unit) {
    BackHandler { /* no-op — require an explicit choice */ }

    val title = when (ban.type) {
        "strict" -> "Permanently banned"
        "delete" -> "Account scheduled for deletion"
        else -> "You've been banned"
    }
    val untilText = when {
        ban.type == "strict" -> "This ban is permanent."
        ban.type == "delete" -> ban.until?.let { "Your account will be deleted on ${prettyUntil(it)}." } ?: ""
        ban.until != null -> "In effect until ${prettyUntil(ban.until)}."
        else -> "This ban is permanent."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.card)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(BanRed.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Text("⛔", fontSize = 34.sp)
            }
            Spacer(Modifier.height(18.dp))
            Text(title, color = BanRed, fontSize = 22.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(8.dp))
            Text(
                if (ban.reason.isNotBlank()) "Reason: ${ban.reason}"
                else "Your access to Alline Chat has been restricted by an administrator.",
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontSize = 14.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center
            )
            if (untilText.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(untilText, color = BanRed.copy(alpha = 0.85f), fontSize = 13.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (ban.appealable) "You can appeal this decision by contacting support." else "This decision cannot be appealed.",
                color = AppTheme.textPrimary.copy(alpha = 0.45f),
                fontSize = 13.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(BanRed)
                    .clickable(onClick = onLogout)
                    .padding(horizontal = 28.dp, vertical = 12.dp)
            ) {
                Text("Sign out", color = Color.White, fontSize = 15.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}
