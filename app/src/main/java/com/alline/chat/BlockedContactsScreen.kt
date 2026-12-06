package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.launch
import com.alline.liquidglass.components.GlassBackButton

/**
 * Privacy → Blocked contacts.
 *
 * The list is fetched from the server (`/blocked`), not cached locally — the
 * block list is enforced server-side (presence, messages, calls) so the server
 * is the only thing that actually knows it.
 */
@Composable
fun BlockedContactsScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    val contentBackdrop = rememberGlassBackdrop()
    val scope = rememberCoroutineScope()

    var blocked by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        blocked = NetworkModule.getBlockedUsers()
        loading = false
    }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            when {
                loading -> Box(
                    Modifier.fillMaxWidth().padding(top = 60.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator(color = AppTheme.accent) }

                blocked.isEmpty() -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppTheme.card)
                        .padding(vertical = 34.dp, horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "No blocked contacts",
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Blocking someone stops their messages and calls, and hides your online status from them.",
                            fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.45f),
                            textAlign = TextAlign.Center, lineHeight = 18.sp
                        )
                    }
                }

                else -> Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card)
                ) {
                    blocked.forEachIndexed { i, name ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LiquidAvatar(
                                name = name,
                                avatarUrl = null,
                                modifier = Modifier.size(40.dp),
                                fontSize = 15.sp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "@$name",
                                fontSize = 16.sp, color = AppTheme.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (busy == name) {
                                CircularProgressIndicator(
                                    color = AppTheme.accent, strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Text(
                                    "Unblock",
                                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.accent,
                                    modifier = Modifier
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            busy = name
                                            scope.launch {
                                                if (NetworkModule.unblockUser(name)) {
                                                    blocked = blocked.filterNot { it == name }
                                                }
                                                busy = null
                                            }
                                        }
                                        .padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
                                )
                            }
                        }
                        if (i < blocked.lastIndex) {
                            HorizontalDivider(
                                color = AppTheme.divider, thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 18.dp)
                            )
                        }
                    }
                }
            }

            if (blocked.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "Blocked people can't message or call you, and see you as permanently offline. " +
                        "They aren't told they've been blocked.",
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
                    "Blocked",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}
