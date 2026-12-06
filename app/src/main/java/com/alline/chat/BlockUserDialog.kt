package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * The rounded pill used by the app's confirmation popups. Shared rather than
 * private so every popup — block, delete chat, Mini App prompts — is literally the
 * same control instead of three that drift apart.
 */
@Composable
fun AppPillButton(
    label: String,
    bgColor: Color,
    pressedBgColor: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(if (isPressed) pressedBgColor else bgColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 17.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold,
            style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
        )
    }
}

/**
 * Confirmation sheet for blocking a user. Same visual language as
 * [DeleteChatDialog] (centered title + subtitle, red destructive pill,
 * neutral cancel). The wording surfaces the three concrete effects of
 * blocking so the user knows what they're committing to — those map
 * 1-1 to the server-side enforcement points (presence shadow-ban,
 * silent send_message drop, call_unavailable on start_call).
 *
 * Single-action dialog: tapping Block invokes [onConfirm] (caller does
 * the network call); tapping Cancel just dismisses.
 */
@Composable
fun BlockUserDialog(
    recipient: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    if (com.alline.liquidglass.GlassMaterial.flat) {
        FlatAlert(
            "Block $recipient?",
            "$recipient will see you as offline, their messages won't reach you, and their calls won't ring through.",
            listOf(FlatAlertAction("Cancel", onClick = onDismiss), FlatAlertAction("Block", destructive = true, onClick = onConfirm)),
            onDismiss
        )
        return
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(36.dp))
                .background(AppTheme.card)
                .padding(horizontal = 24.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Block $recipient?",
                color = Color(0xFF1C1C1E),
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )

            Spacer(Modifier.height(14.dp))

            Text(
                text = "$recipient will see you as offline, their messages won't reach you, and their calls won't ring through.",
                color = Color(0xFF1C1C1E).copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(22.dp))

            AppPillButton(
                label = "Block",
                bgColor = Color(0xFFFF3B30),
                pressedBgColor = Color(0xFFD32E25),
                textColor = Color.White,
                onClick = onConfirm
            )

            Spacer(Modifier.height(10.dp))

            AppPillButton(
                label = "Cancel",
                bgColor = AppTheme.cardAlt,
                pressedBgColor = Color(0xFFCBCBD1),
                textColor = AppTheme.accent,
                onClick = onDismiss
            )
        }
    }
}
