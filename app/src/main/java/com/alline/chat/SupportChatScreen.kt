package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.alline.liquidglass.components.GlassBackButton

/**
 * The "Alline Advice" row in the chat list — the same support conversation
 * the public advice.allinechat.com widget and the staff app read and write to,
 * reached here as an ordinary contact instead of a buried settings page.
 *
 * Deliberately its own screen rather than a reuse of [ChatScreen]: there's no
 * E2E, no attachments, no read receipts or presence here — just text in and
 * text back, which is all the support relationship needs and all the website
 * widget offers. Routed exactly like the built-in Notes contact: intercepted
 * before it ever reaches the real chat/socket machinery (see HomeScreen).
 */
@Composable
fun SupportChatScreen(
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    // Mirrors ChatScreen's onMessageSent: an actual outgoing message bumps the
    // row to the top of the inbox; merely opening the screen to check for a
    // reply must not, same rule as every real contact.
    onMessageSent: () -> Unit = {}
) {
    androidx.activity.compose.BackHandler { onBack() }
    val contentBackdrop = rememberGlassBackdrop()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyListState()

    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val messages = SupportChatState.thread.messages

    suspend fun scrollToEnd() {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    LaunchedEffect(Unit) {
        SupportChatState.refresh()
        scrollToEnd()
    }
    // Live-ish without a dedicated socket round trip for every keystroke —
    // matches the cadence the staff app polls an open thread at.
    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            val before = SupportChatState.thread.messages.size
            SupportChatState.refresh()
            if (SupportChatState.thread.messages.size != before) scrollToEnd()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        // Captures the message list + composer into their own layer so the
        // header (a SIBLING below) can refract it. MUST NOT also be captured
        // by the header itself — sampling a layer from within the thing that
        // captures it is a render-tree cycle and crashes the RenderThread
        // with a native stack overflow (hit this exact bug on Quiet Hours'
        // toggle earlier; same fix applies here).
        Column(modifier = Modifier.fillMaxSize().glassSource(contentBackdrop)) {
            Spacer(Modifier.height(112.dp))

            if (messages.isEmpty() && !SupportChatState.loading) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier.size(72.dp).clip(CircleShape).background(AppTheme.accent.copy(0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.SupportAgent, null, tint = AppTheme.accent, modifier = Modifier.size(32.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "Message our support team",
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary,
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "A real person answers here — same team behind advice.allinechat.com.",
                        fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.5f),
                        textAlign = TextAlign.Center, lineHeight = 18.sp
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.at + it.text.hashCode() }) { m ->
                        SupportBubble(m)
                    }
                }
            }

            error?.let {
                Text(
                    it, color = Color(0xFFE5484D), fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
            }

            // Composer — rounded pill input + accent circular send button,
            // matching the visual language used across the app's other
            // bottom-pinned action rows.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.ime)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(AppTheme.card)
                        .padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    if (input.isEmpty()) {
                        Text("Message support…", color = AppTheme.textPrimary.copy(0.35f), fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it; error = null },
                        textStyle = TextStyle(color = AppTheme.textPrimary, fontSize = 15.sp),
                        cursorBrush = SolidColor(AppTheme.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(if (input.isNotBlank() && !sending) AppTheme.accent else AppTheme.accent.copy(0.35f))
                        .then(
                            if (input.isNotBlank() && !sending) Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                val text = input.trim()
                                input = ""
                                sending = true
                                scope.launch {
                                    val err = SupportChatState.send(text)
                                    sending = false
                                    if (err != null) { error = err; input = text }
                                    else { onMessageSent(); scrollToEnd() }
                                }
                            } else Modifier
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (sending) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Icon(AppIcons.Send, contentDescription = "Send", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Pinned glass header (matches every other settings/chat sub-page).
        // A plain sibling Box — it samples `contentBackdrop` (captured by the
        // Column above) but must never capture that same layer itself.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Row(
                modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.padding(start = 20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(AppTheme.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppIcons.SupportAgent, null, tint = Color.White, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    SUPPORT_CHAT_NAME,
                    fontSize = 19.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.4).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
            }
        }
    }
}

/** Chat-list avatar for the built-in Support row — mirrors [NotesAvatar]'s
 *  gradient-circle-plus-glyph treatment so the two system rows read as one
 *  family, distinct from real contacts' photo/initial avatars. */
@Composable
fun SupportAvatar(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.clip(CircleShape).background(AppTheme.accent),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.45f),
                            Color.White.copy(alpha = 0.05f),
                            Color.Transparent
                        )
                    )
                )
        )
        Icon(
            AppIcons.SupportAgent,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.fillMaxSize().padding(13.dp)
        )
    }
}

@Composable
private fun SupportBubble(m: SupportChatMsg) {
    val fromStaff = m.from == "staff"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromStaff) Arrangement.Start else Arrangement.End
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(if (fromStaff) AppTheme.card else AppTheme.accent)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                m.text,
                color = if (fromStaff) AppTheme.textPrimary else Color.White,
                fontSize = 15.sp,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
        }
    }
}
