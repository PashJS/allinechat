package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import android.widget.Toast
import kotlinx.coroutines.launch

/** Bottom sheet to manage group visibility and invite codes (owner only). */
@Composable
fun GroupVisibilitySheet(
    groupId: String,
    currentVisibility: String,
    currentInviteCode: String?,
    isOwner: Boolean,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var visibility by remember { mutableStateOf(currentVisibility) }
    var inviteCode by remember { mutableStateOf(currentInviteCode) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    if (!isOwner) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("Only group owners can manage visibility.", fontSize = 14.sp, color = AppTheme.textPrimary.copy(alpha = 0.6f))
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(AppTheme.screenBg)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(AppIcons.Close, null, modifier = Modifier.size(20.dp).clickable { onDismiss() }, tint = AppTheme.textPrimary)
            Text("Group Visibility", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppTheme.textPrimary, fontFamily = SFFontFamily)
        }

        if (error != null) {
            Text(error ?: "", color = Color(0xFFFF3B30), fontSize = 13.sp, fontFamily = SFFontFamily)
        }

        // Visibility toggle with smooth animation
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(AppTheme.card)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Public", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary, fontFamily = SFFontFamily)

            // Glass-style toggle switch
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (AppTheme.dark) Color(0xFF1C1C20).copy(alpha = 0.7f)
                        else Color.Black.copy(alpha = 0.05f)
                    )
                    .padding(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (visibility == "private") AppTheme.accent
                                else Color.Transparent
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .clickable(enabled = !loading) {
                                scope.launch {
                                    loading = true
                                    error = null
                                    val result = NetworkModule.setGroupVisibility(groupId, "private")
                                    if (result != null) {
                                        visibility = "private"
                                        inviteCode = result.inviteCode
                                    } else {
                                        error = "Failed to update visibility"
                                    }
                                    loading = false
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Private",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (visibility == "private") Color.White else AppTheme.textPrimary,
                            fontFamily = SFFontFamily
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (visibility == "public") AppTheme.accent
                                else Color.Transparent
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .clickable(enabled = !loading) {
                                scope.launch {
                                    loading = true
                                    error = null
                                    val result = NetworkModule.setGroupVisibility(groupId, "public")
                                    if (result != null) {
                                        visibility = "public"
                                        inviteCode = result.inviteCode
                                    } else {
                                        error = "Failed to update visibility"
                                    }
                                    loading = false
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Public",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (visibility == "public") Color.White else AppTheme.textPrimary,
                            fontFamily = SFFontFamily
                        )
                    }
                }
            }
        }

        // Invite code section (only for public groups).
        if (visibility == "public") {
            Text("Invite Code", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary, fontFamily = SFFontFamily)

            if (inviteCode != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AppTheme.card)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        inviteCode ?: "",
                        fontSize = 14.sp,
                        fontFamily = SFFontFamily,
                        color = AppTheme.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "Copy",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.accent,
                        fontFamily = SFFontFamily,
                        modifier = Modifier.clickable {
                            clipboard.setText(AnnotatedString(inviteCode ?: ""))
                            Toast.makeText(context, "Invite code copied", Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                // Reset button.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFFF3B30).copy(alpha = 0.1f))
                        .padding(vertical = 12.dp)
                        .clickable(enabled = !loading) {
                            scope.launch {
                                loading = true
                                error = null
                                val newCode = NetworkModule.resetInviteCode(groupId)
                                if (newCode != null) {
                                    inviteCode = newCode
                                } else {
                                    error = "Failed to reset invite code"
                                }
                                loading = false
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Reset Invite Code",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFFF3B30),
                        fontFamily = SFFontFamily
                    )
                }
            }
        }

        // Loading indicator.
        if (loading) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(30.dp))
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}
