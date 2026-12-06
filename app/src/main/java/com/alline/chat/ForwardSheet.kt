package com.alline.chat

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassIconButton

/**
 * Full-screen "Forward to..." picker. Slides up over the chat when the user
 * taps `Forward` in a message's context menu.
 *
 * Layout:
 *   ┌──────────────────────────────────────┐
 *   │ ←  Forward to...               ⋯    │ ← header (liquid-glass chevron + 3-dot)
 *   ├──────────────────────────────────────┤
 *   │ 🔍 Search Chats                      │ ← search bar
 *   ├──────────────────────────────────────┤
 *   │ 🔖 Saved Messages                    │ ← saved-to-self target
 *   │     Forward here to save             │
 *   ├──────────────────────────────────────┤
 *   │ [chat list — tap to forward]         │
 *   └──────────────────────────────────────┘
 *
 * Tapping a chat row sends the original message's text to that recipient
 * via the socket and dismisses the sheet. The 3-dot button opens the OS's
 * native share sheet (`Intent.ACTION_SEND`) with the message text — useful
 * for forwarding outside Alline.
 */
@Composable
fun ForwardSheet(
    messageText: String,
    chats: List<ChatPreview>,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onForwardToChat: (chat: ChatPreview) -> Unit,
    onForwardToSelf: () -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    val filtered = remember(chats, searchQuery) {
        if (searchQuery.isBlank()) chats
        else chats.filter { it.name.contains(searchQuery, ignoreCase = true) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.card)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Safe-area inset for status bar + display cutout + nav bar.
                // We deliberately skip IME so the search bar can still let the
                // keyboard overlap content (it auto-handles its own visibility).
                .windowInsetsPadding(
                    WindowInsets.systemBars
                        .union(WindowInsets.displayCutout)
                )
        ) {
            // === HEADER ===
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBackButton(
                    onClick = onDismiss,
                    backdrop = masterBackdrop
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    "Forward to...",
                    color = Color(0xFF1C1C1E),
                    fontSize = 22.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.weight(1f)
                )
                GlassIconButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, messageText)
                        }
                        context.startActivity(Intent.createChooser(intent, "Share message"))
                    },
                    backdrop = masterBackdrop,
                    icon = AppIcons.MoreHoriz,
                    contentDescription = null,
                    size = 42.dp,
                    iconSize = 20.dp
                )
            }

            // === SEARCH ===
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(AppTheme.cardAlt)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        AppIcons.Search,
                        contentDescription = null,
                        tint = AppTheme.textPrimary.copy(alpha = 0.4f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        "Search Chats",
                                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                                        fontSize = 16.sp
                                    )
                                }
                                inner()
                            }
                        }
                    )
                }
            }

            // === CHAT LIST ===
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    // Saved-to-self row — forwards to a private "Saved Messages"
                    // log. Renders before the chat list so it's always the first
                    // pickable target, matching the screenshot.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onForwardToSelf)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF8E5BFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                AppIcons.Bookmark,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Saved Messages",
                                color = Color(0xFF1C1C1E),
                                fontSize = 17.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                "Forward here to save",
                                color = Color(0xFF8E8E93),
                                fontSize = 14.sp,
                                fontFamily = SFFontFamily
                            )
                        }
                    }
                }
                items(filtered, key = { it.id }) { chat ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = { onForwardToChat(chat) })
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidAvatar(
                            name = chat.name,
                            avatarUrl = chat.avatar,
                            modifier = Modifier.size(54.dp),
                            fontSize = 20.sp
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                chat.name,
                                color = Color(0xFF1C1C1E),
                                fontSize = 17.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                            )
                            if (chat.lastMessage.isNotBlank()) {
                                Text(
                                    MessageDisplay.preview(chat.lastMessage),
                                    color = Color(0xFF8E8E93),
                                    fontSize = 14.sp,
                                    fontFamily = SFFontFamily,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}
