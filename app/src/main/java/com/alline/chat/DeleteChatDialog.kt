package com.alline.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassToggle

/**
 * A capsule button with a darken-on-press background. Custom-built instead of
 * Material3 Button so the press feedback is a snappy color shift rather than a
 * ripple, action sheet the dialog imitates.
 */
@Composable
private fun PillButton(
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
            // RoundedCornerShape(50%) is the canonical "capsule" — clips to
            // half the shorter side, giving a fully rounded pill regardless
            // of width.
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

@Composable
fun DeleteChatDialog(
    chatName: String,
    masterBackdrop: GlassBackdrop,
    // Group threads aren't owned by a single peer, so the second action isn't
    // "also delete for them" — it's "leave the group". Flips the toggle's label
    // + subtitle; the `alsoForPeer` flag passed to onConfirm then means "leave".
    isGroup: Boolean = false,
    onConfirm: (alsoForPeer: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var alsoForPeer by remember { mutableStateOf(false) }
    if (com.alline.liquidglass.GlassMaterial.flat) {
        FlatAlert(
            title = "Delete $chatName?",
            message = if (isGroup) {
                if (alsoForPeer) "You'll leave the group and stop receiving its messages. Your past messages stay with the other members."
                else "This conversation is removed from your device. You'll stay in the group."
            } else if (alsoForPeer) "Every message and piece of media will be wiped from both sides and $chatName's account."
            else "Every message and piece of media will be wiped from your device.",
            actions = listOf(
                FlatAlertAction("Cancel", onClick = onDismiss),
                FlatAlertAction("Delete", destructive = true, onClick = { onConfirm(alsoForPeer) })
            ),
            onDismiss = onDismiss,
            extra = {
                // A switch, like every on/off option in Alline.
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (isGroup) "Leave Group" else "Also delete for $chatName",
                        fontSize = 15.sp, color = AppTheme.textPrimary, modifier = Modifier.weight(1f)
                    )
                    com.alline.liquidglass.components.CasualSwitch(
                        checked = alsoForPeer,
                        onCheckedChange = { alsoForPeer = it },
                        accent = AppTheme.accent
                    )
                }
            }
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
            // === Title — centered, ExtraBold ===
            Text(
                text = "Delete $chatName?",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )

            // Generous title↔subtitle gap so the title doesn't feel cramped.
            Spacer(Modifier.height(14.dp))

            // === Subtitle — centered, bolder than before (SemiBold) ===
            Text(
                text = if (isGroup) {
                    if (alsoForPeer)
                        "You'll leave the group and stop receiving its messages. Your past messages stay with the other members."
                    else
                        "This conversation is removed from your device. You'll stay in the group."
                } else if (alsoForPeer)
                    "Every message and piece of media will be wiped from both sides and $chatName's account."
                else
                    "Every message and piece of media will be wiped from your device.",
                color = AppTheme.textPrimary.copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(22.dp))

            // === "Also delete for them" — no pill box ===
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isGroup) "Leave Group" else "Also delete for $chatName",
                    color = AppTheme.textPrimary,
                    fontSize = 15.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                GlassToggle(
                    checked = alsoForPeer,
                    onCheckedChange = { alsoForPeer = it },
                    backdrop = masterBackdrop,
                    accent = AppTheme.accent
                )
            }

            Spacer(Modifier.height(22.dp))

            // === DELETE — solid red capsule, darker on press ===
            PillButton(
                label = "Delete",
                bgColor = Color(0xFFFF3B30),
                pressedBgColor = Color(0xFFD32E25),
                textColor = Color.White,
                onClick = { onConfirm(alsoForPeer) }
            )

            Spacer(Modifier.height(10.dp))

            // === CANCEL — neutral grey capsule with blue label ===
            PillButton(
                label = "Cancel",
                bgColor = AppTheme.cardAlt,
                pressedBgColor = Color(0xFFCBCBD1),
                textColor = AppTheme.accent,
                onClick = onDismiss
            )
        }
    }
}

/**
 * Confirmation for leaving a group. Mirrors [DeleteChatDialog]'s look (same
 * card + capsule buttons) but with no "also delete for them" toggle — leaving
 * only affects you. Reuses the private [PillButton] in this file.
 */
@Composable
fun LeaveGroupDialog(
    groupName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    if (com.alline.liquidglass.GlassMaterial.flat) {
        FlatAlert(
            "Leave $groupName?",
            "You'll stop receiving messages from this group. Your past messages stay with the other members.",
            listOf(FlatAlertAction("Cancel", onClick = onDismiss), FlatAlertAction("Leave", destructive = true, onClick = onConfirm)),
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
                text = "Leave $groupName?",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )

            Spacer(Modifier.height(14.dp))

            Text(
                text = "You'll stop receiving messages from this group. Your past messages stay with the other members.",
                color = AppTheme.textPrimary.copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(22.dp))

            PillButton(
                label = "Leave",
                bgColor = Color(0xFFFF3B30),
                pressedBgColor = Color(0xFFD32E25),
                textColor = Color.White,
                onClick = onConfirm
            )

            Spacer(Modifier.height(10.dp))

            PillButton(
                label = "Cancel",
                bgColor = AppTheme.cardAlt,
                pressedBgColor = Color(0xFFCBCBD1),
                textColor = AppTheme.accent,
                onClick = onDismiss
            )
        }
    }
}
