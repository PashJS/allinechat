package com.alline.chat.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.chat.AppIcons
import com.alline.chat.ChatCache
import com.alline.chat.ChatPreview
import com.alline.chat.ChatScreen
import com.alline.chat.E2EEncrypt
import com.alline.chat.LiquidAvatar
import com.alline.chat.MessageDisplay
import com.alline.chat.NetworkModule
import com.alline.chat.ProfileCache
import com.alline.chat.UserInfo
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PanelBg = Color(0xF2121214)
private val Hair = Color(0x22FFFFFF)

/** The 1:1 chats this account has, cached first, then fresh from the server. */
@Composable
private fun rememberDms(user: UserInfo): Pair<List<ChatPreview>, Boolean> {
    val context = LocalContext.current
    var chats by remember { mutableStateOf<List<ChatPreview>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(user.username) {
        ChatCache.loadChats(context, user.username)?.let { chats = it.filter { c -> !c.isGroup } }
        val fresh = withContext(Dispatchers.IO) { runCatching { NetworkModule.getChats(user.username) }.getOrNull() }
        if (fresh != null) chats = fresh.filter { !it.isGroup }
        loading = false
    }
    return chats to loading
}

/**
 * The messages sidebar. The list is light; opening a conversation embeds the
 * app's real ChatScreen, so a message sent from here is the same encrypted
 * message, with the same features, as one sent from the inbox.
 */
@Composable
fun WatchDmPanel(user: UserInfo, masterBackdrop: GlassBackdrop, onClose: () -> Unit) {
    val (chats, loading) = rememberDms(user)
    var open by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxHeight()) {
        Box(
            Modifier
                .fillMaxHeight()
                .width((maxWidth * 0.46f).coerceAtLeast(300.dp))
                .background(PanelBg)
                .border(1.dp, Hair)
                .pointerInput(Unit) { detectTapGestures { } }       // nothing reaches the video beneath
        ) {
            val peer = open
            if (peer != null) {
                ChatScreen(user = user, recipient = peer, masterBackdrop = masterBackdrop, onBack = { open = null })
            } else {
                Column(Modifier.fillMaxSize()) {
                    PanelHeader("Messages", onClose)
                    when {
                        loading && chats.isEmpty() -> Centered { CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(24.dp)) }
                        chats.isEmpty() -> Centered { Text("No conversations yet", color = Color.White.copy(0.6f), fontSize = 14.sp) }
                        else -> LazyColumn(Modifier.fillMaxSize()) {
                            items(chats, key = { it.id }) { c ->
                                ChatRow(c.name, previewOf(c.lastMessage), onClick = { open = c.name })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Host only: ring more people into the session. */
@Composable
fun WatchInvitePanel(user: UserInfo, live: WatchManager.Live, onClose: () -> Unit) {
    val (chats, loading) = rememberDms(user)
    val result = remember { mutableStateMapOf<String, String>() }   // user → status line
    BoxWithConstraints(Modifier.fillMaxHeight()) {
        Column(
            Modifier
                .fillMaxHeight()
                .width((maxWidth * 0.40f).coerceAtLeast(280.dp))
                .background(PanelBg)
                .border(1.dp, Hair)
                .pointerInput(Unit) { detectTapGestures { } }
        ) {
            PanelHeader("Invite to watch", onClose)
            val here = live.members.map { it.user }.toSet()
            val ringing = live.invites.filter { it.state == "ringing" }.map { it.user }.toSet()
            val candidates = chats.filter { it.name.lowercase() !in here && it.name.lowercase() != user.username.lowercase() }
            when {
                loading && candidates.isEmpty() -> Centered { CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(24.dp)) }
                candidates.isEmpty() -> Centered { Text("Everyone you chat with is already here", color = Color.White.copy(0.6f), fontSize = 14.sp) }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(candidates, key = { it.id }) { c ->
                        val u = c.name.lowercase()
                        val status = when {
                            u in ringing -> "Ringing…"
                            else -> result[u]
                        }
                        ChatRow(c.name, status ?: "Tap to invite", trailing = {
                            if (u !in ringing && status == null) {
                                Text("Invite", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF34C759))
                                        .padding(horizontal = 12.dp, vertical = 6.dp))
                            }
                        }, onClick = {
                            if (u in ringing) return@ChatRow
                            result[u] = "Ringing…"
                            WatchManager.invite(u) { err -> if (err != null) result[u] = err else result.remove(u) }
                        })
                    }
                }
            }
        }
    }
}

private fun previewOf(text: String): String =
    if (E2EEncrypt.isEncrypted(text) || text.startsWith("[E2E")) "Message"
    else MessageDisplay.preview(text).ifBlank { " " }

@Composable
private fun PanelHeader(title: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Box(Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(0.1f)).clickable(onClick = onClose),
            contentAlignment = Alignment.Center) {
            Icon(AppIcons.Close, "Close", tint = Color.White, modifier = Modifier.size(15.dp))
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Hair))
}

@Composable
private fun ChatRow(name: String, subtitle: String, trailing: @Composable () -> Unit = {}, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LiquidAvatar(name = name, avatarUrl = ProfileCache.avatar(name), fontSize = 15.sp,
            modifier = Modifier.size(40.dp).clip(CircleShape))
        Column(Modifier.weight(1f)) {
            Text(name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(0.55f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { content() }
}
