package com.alline.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.alline.chat.miniapp.MiniAppCatalog
import com.alline.chat.miniapp.MiniAppEntry
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassSearchField
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Alline's search: one field, and a row of tabs right under it.
 *
 *   All        the best few of every kind below, each with "See all"
 *   Chats      conversations and groups you're in (on-device)
 *   People     an exact @username on Alline, your phone contacts, and people
 *              you already chat with. Exact only, by design: nobody can browse
 *              for accounts by partial name.
 *   Spaces     public groups and channels (the Discover directory)
 *   Mini Apps  the Mini App store
 *   Messages   text of messages cached on THIS phone. Decrypted in memory with
 *              the same ratchet-safe warm-up the inbox uses
 *              (E2EEncrypt.warm); nothing decrypted is ever written to disk,
 *              and the index is dropped when this page closes.
 */
enum class SearchTab(val label: String) {
    All("All"), Chats("Chats"), People("People"), Spaces("Spaces"), MiniApps("Mini Apps"), Messages("Messages")
}

/** One message match: which chat it is in, the decrypted text, and when. */
private data class MessageHit(val chat: ChatPreview, val text: String, val timestamp: String, val fromMe: Boolean)

@Composable
fun AllineSearchPage(
    account: String,
    chats: List<ChatPreview>,
    contacts: List<DeviceContact>,
    hasContactPermission: Boolean,
    onRequestContactPermission: () -> Unit,
    installedMiniApps: Set<String>,
    onBack: () -> Unit,
    onOpenChat: (ChatPreview) -> Unit,
    onOpenUser: (username: String, id: String) -> Unit,
    onOpenSpace: (NetworkModule.GroupPreview) -> Unit,
    onJoinSpace: (NetworkModule.GroupPreview) -> Unit,
    onOpenMiniApp: (String) -> Unit,
    onShowMiniApp: (String) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(SearchTab.All) }
    val q = query.trim().removePrefix("@")

    // ── Sources ─────────────────────────────────────────────────────────────
    // Public spaces and the Mini App catalog load once when the page opens;
    // matching against them is local, so typing never waits on the network.
    var spaces by remember { mutableStateOf<List<NetworkModule.GroupPreview>?>(null) }
    var miniApps by remember { mutableStateOf<List<MiniAppEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        miniApps = MiniAppCatalog.available(context)
        spaces = NetworkModule.getPublicGroups()
        MiniAppCatalog.refresh()
        miniApps = MiniAppCatalog.available(context)
    }

    // Exact @username on Alline. Debounced; a stale answer never wins.
    var exactUser by remember { mutableStateOf<UserInfo?>(null) }
    var lookingUp by remember { mutableStateOf(false) }
    LaunchedEffect(q) {
        exactUser = null
        if (q.length < 3) { lookingUp = false; return@LaunchedEffect }
        lookingUp = true
        delay(300)
        val found = runCatching { NetworkModule.searchUser(q).user }.getOrNull()
        if (q == query.trim().removePrefix("@")) exactUser = found
        lookingUp = false
    }

    // Message index: built once, in the background, from the cached threads of
    // your chats. Memory only, gone when the page closes.
    var messageIndex by remember { mutableStateOf<List<MessageHit>?>(null) }
    LaunchedEffect(chats) {
        messageIndex = buildMessageIndex(context, account, chats)
    }

    // ── Matching ────────────────────────────────────────────────────────────
    val chatHits = remember(q, chats) {
        if (q.isBlank()) emptyList() else chats.filter {
            it.name.contains(q, true) || ContactStore.displayName(it.name).contains(q, true)
        }
    }
    val dmPeople = remember(chatHits) { chatHits.filter { !it.isGroup } }
    val contactHits = remember(q, contacts) {
        if (q.isBlank()) emptyList() else contacts.filter { it.name.contains(q, true) }
    }
    val spaceHits = remember(q, spaces) {
        val all = spaces.orEmpty()
        if (q.isBlank()) all.take(12) else all.filter {
            it.name.contains(q, true) || it.description.contains(q, true)
        }
    }
    val appHits = remember(q, miniApps) {
        if (q.isBlank()) miniApps.take(12) else miniApps.filter {
            it.name.contains(q, true) || it.tagline.contains(q, true) ||
                it.description.contains(q, true) || it.category.contains(q, true)
        }
    }
    val messageHits = remember(q, messageIndex) {
        val idx = messageIndex ?: emptyList()
        if (q.length < 2) emptyList() else idx.filter { it.text.contains(q, true) }.take(200)
    }

    // ── Layout ──────────────────────────────────────────────────────────────
    val contentBackdrop = rememberGlassBackdrop()
    var chromeHeightPx by remember { mutableIntStateOf(0) }
    val chromeHeight = with(density) { chromeHeightPx.toDp() }

    androidx.activity.compose.BackHandler { onBack() }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Box(modifier = Modifier.fillMaxSize().glassSource(contentBackdrop)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = chromeHeight + 6.dp, bottom = 60.dp)
            ) {
                when (tab) {
                    SearchTab.All -> {
                        if (q.isBlank()) {
                            // Before typing: your recent chats as a quick row,
                            // then spaces and Mini Apps worth a look.
                            if (chats.isNotEmpty()) {
                                item { SectionHeader("Recent") }
                                item { RecentRow(chats.take(12), onOpenChat) }
                            }
                            if (spaceHits.isNotEmpty()) {
                                item { SectionHeader("Spaces", onSeeAll = { tab = SearchTab.Spaces }) }
                                items(spaceHits.take(3), key = { "s" + it.id }) { SpaceRow(it, q, onOpenSpace, onJoinSpace) }
                            }
                            if (appHits.isNotEmpty()) {
                                item { SectionHeader("Mini Apps", onSeeAll = { tab = SearchTab.MiniApps }) }
                                items(appHits.take(3), key = { "a" + it.id }) { MiniAppRow(it, q, it.id in installedMiniApps, onOpenMiniApp, onShowMiniApp) }
                            }
                        } else {
                            val any = chatHits.isNotEmpty() || exactUser != null || contactHits.isNotEmpty() ||
                                spaceHits.isNotEmpty() || appHits.isNotEmpty() || messageHits.isNotEmpty()
                            if (exactUser != null) {
                                item { SectionHeader("On Alline") }
                                item { ExactUserRow(exactUser!!, onOpenUser) }
                            }
                            if (chatHits.isNotEmpty()) {
                                item { SectionHeader("Chats", onSeeAll = if (chatHits.size > 4) ({ tab = SearchTab.Chats }) else null) }
                                items(chatHits.take(4), key = { "c" + it.id }) { ChatRow(it, q, onOpenChat) }
                            }
                            if (spaceHits.isNotEmpty()) {
                                item { SectionHeader("Spaces", onSeeAll = if (spaceHits.size > 3) ({ tab = SearchTab.Spaces }) else null) }
                                items(spaceHits.take(3), key = { "s" + it.id }) { SpaceRow(it, q, onOpenSpace, onJoinSpace) }
                            }
                            if (appHits.isNotEmpty()) {
                                item { SectionHeader("Mini Apps", onSeeAll = if (appHits.size > 3) ({ tab = SearchTab.MiniApps }) else null) }
                                items(appHits.take(3), key = { "a" + it.id }) { MiniAppRow(it, q, it.id in installedMiniApps, onOpenMiniApp, onShowMiniApp) }
                            }
                            if (messageHits.isNotEmpty()) {
                                item { SectionHeader("Messages", onSeeAll = if (messageHits.size > 3) ({ tab = SearchTab.Messages }) else null) }
                                items(messageHits.take(3)) { MessageRow(it, q, onOpenChat) }
                            }
                            if (contactHits.isNotEmpty()) {
                                item { SectionHeader("Contacts", onSeeAll = if (contactHits.size > 3) ({ tab = SearchTab.People }) else null) }
                                items(contactHits.take(3)) { ContactRow(it, q, onOpenUser) }
                            }
                            if (!any && !lookingUp) item { EmptyState("No results for “$q”", "Try a different spelling, or an exact @username.") }
                            if (lookingUp && !any) item { Loading() }
                        }
                    }

                    SearchTab.Chats -> {
                        val list = if (q.isBlank()) chats else chatHits
                        if (list.isEmpty()) item { EmptyState(if (q.isBlank()) "No chats yet" else "No chats match “$q”", null) }
                        items(list, key = { "c" + it.id }) { ChatRow(it, q, onOpenChat) }
                    }

                    SearchTab.People -> {
                        if (q.isBlank()) item { HintCard("Find someone by their exact @username, or by a name in your contacts.") }
                        if (lookingUp) item { Loading() }
                        exactUser?.let { u ->
                            item { SectionHeader("On Alline") }
                            item { ExactUserRow(u, onOpenUser) }
                        }
                        if (dmPeople.isNotEmpty()) {
                            item { SectionHeader("People you chat with") }
                            items(dmPeople, key = { "p" + it.id }) { ChatRow(it, q, onOpenChat) }
                        }
                        item { SectionHeader("Contacts") }
                        if (!hasContactPermission) item {
                            HintCard("Allow access to your contacts to see who's already on Alline.", action = "Allow", onAction = onRequestContactPermission)
                        } else {
                            val list = if (q.isBlank()) contacts else contactHits
                            if (list.isEmpty()) item { EmptyState(if (q.isBlank()) "No contacts" else "No contacts match “$q”", null) }
                            items(list) { ContactRow(it, q, onOpenUser) }
                        }
                        if (q.length in 1..2) item { EmptyState(null, "Type at least 3 characters to look up a username.") }
                    }

                    SearchTab.Spaces -> {
                        if (spaces == null) item { Loading() }
                        else if (spaceHits.isEmpty()) item { EmptyState(if (q.isBlank()) "No public spaces yet" else "No spaces match “$q”", null) }
                        val list = if (q.isBlank()) spaces.orEmpty() else spaceHits
                        items(list, key = { "s" + it.id }) { SpaceRow(it, q, onOpenSpace, onJoinSpace) }
                    }

                    SearchTab.MiniApps -> {
                        val list = if (q.isBlank()) miniApps else appHits
                        if (list.isEmpty()) item { EmptyState(if (q.isBlank()) "No Mini Apps yet" else "No Mini Apps match “$q”", null) }
                        items(list, key = { "a" + it.id }) { MiniAppRow(it, q, it.id in installedMiniApps, onOpenMiniApp, onShowMiniApp) }
                    }

                    SearchTab.Messages -> {
                        item { HintCard("Searches messages saved on this phone. They're decrypted here, in memory, and never leave the device.") }
                        if (messageIndex == null) item { Loading() }
                        else if (q.length < 2) item { EmptyState(null, "Type at least 2 characters.") }
                        else if (messageHits.isEmpty()) item { EmptyState("No messages match “$q”", null) }
                        items(messageHits) { MessageRow(it, q, onOpenChat) }
                    }
                }
            }
        }

        // ── Floating chrome: back + field, and the tabs right under it ──
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
                .onSizeChanged { chromeHeightPx = it.height }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBackButton(onClick = onBack, backdrop = contentBackdrop)
                Spacer(Modifier.width(12.dp))
                GlassSearchField(
                    value = query,
                    onValueChange = { query = it },
                    backdrop = contentBackdrop,
                    modifier = Modifier.weight(1f).height(44.dp),
                    placeholder = "Search Alline",
                    accent = AppTheme.accent
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SearchTab.entries.forEach { t ->
                    SearchTabChip(t.label, selected = t == tab) { tab = t }
                }
            }
        }
    }
}

// ── Building the message index ───────────────────────────────────────────────

/**
 * Plaintext of the cached messages of your chats, decrypted OFF the main thread
 * with E2EEncrypt.warm (which never moves an E2E3 ratchet) and read back from
 * its in-memory memo. Media and system markers are skipped: only words.
 */
private suspend fun buildMessageIndex(
    context: android.content.Context,
    account: String,
    chats: List<ChatPreview>
): List<MessageHit> = withContext(Dispatchers.Default) {
    val deviceId = CryptoKeyStore.ownDeviceId(context)
    val key = runCatching { CryptoKeyStore.ownPrivateKey(context) }.getOrNull() ?: return@withContext emptyList()
    val me = account.lowercase()
    val out = ArrayList<MessageHit>()
    for (c in chats.take(80)) {
        val threadKey = ChatCache.threadKey(c.name, if (c.isGroup) c.id else null, if (c.secret) c.id else null, null)
        val msgs = ChatCache.peekMessages(account, threadKey)
            ?: ChatCache.loadMessages(context, account, threadKey)
            ?: continue
        val live = msgs.filter { !it.isDeleted }
        E2EEncrypt.warm(live.map { it.text to (it.sender.lowercase() == me) }, deviceId, key)
        for (m in live) {
            val fromMe = m.sender.lowercase() == me
            val plain = E2EEncrypt.knownPlaintext(m.text, fromMe, deviceId) ?: continue
            if (plain.isBlank() || plain.startsWith("[")) continue
            out += MessageHit(c, plain, m.timestamp, fromMe)
        }
    }
    out.sortedByDescending { it.timestamp }
}

// ── Rows and pieces ─────────────────────────────────────────────────────────

@Composable
private fun SearchTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) AppTheme.accent else AppTheme.card, tween(180), label = "tabBg")
    val fg by animateColorAsState(if (selected) Color.White else AppTheme.textPrimary.copy(0.75f), tween(180), label = "tabFg")
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = fg, fontFamily = SFFontFamily)
    }
}

@Composable
private fun SectionHeader(title: String, onSeeAll: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = AppTheme.textPrimary,
            fontFamily = SFFontFamily, letterSpacing = (-0.4).sp, modifier = Modifier.weight(1f))
        if (onSeeAll != null) {
            Text("See all", fontSize = 15.sp, color = AppTheme.accent, fontFamily = SFFontFamily,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onSeeAll).padding(horizontal = 6.dp, vertical = 4.dp))
        }
    }
}

@Composable
private fun ResultRow(
    title: AnnotatedString,
    subtitle: AnnotatedString?,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary,
                fontFamily = SFFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null && subtitle.isNotEmpty()) {
                Text(subtitle, fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.5f),
                    fontFamily = SFFontFamily, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) { Spacer(Modifier.width(10.dp)); trailing() }
    }
}

@Composable
private fun PillAction(label: String, filled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(if (filled) AppTheme.accent else AppTheme.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            color = if (filled) Color.White else AppTheme.accent, fontFamily = SFFontFamily)
    }
}

@Composable
private fun ChatRow(c: ChatPreview, q: String, onOpenChat: (ChatPreview) -> Unit) {
    val name = if (c.isGroup) c.name else ContactStore.displayName(c.name)
    ResultRow(
        title = highlight(name, q),
        subtitle = AnnotatedString(if (c.isGroup) "Group" else "@${c.name.lowercase()}"),
        onClick = { onOpenChat(c) },
        leading = { LiquidAvatar(name = name, avatarUrl = c.avatar, modifier = Modifier.size(48.dp), fontSize = 18.sp) }
    )
}

@Composable
private fun ExactUserRow(u: UserInfo, onOpenUser: (String, String) -> Unit) {
    val name = u.name?.takeIf { it.isNotBlank() } ?: u.username
    ResultRow(
        title = AnnotatedString(name),
        subtitle = AnnotatedString("@${u.username.lowercase()}"),
        onClick = { onOpenUser(u.username, u.id) },
        leading = { LiquidAvatar(name = name, avatarUrl = u.avatar, modifier = Modifier.size(48.dp), fontSize = 18.sp) },
        trailing = { PillAction("Message", filled = true) { onOpenUser(u.username, u.id) } }
    )
}

@Composable
private fun ContactRow(c: DeviceContact, q: String, onOpenUser: (String, String) -> Unit) {
    val context = LocalContext.current
    ResultRow(
        title = highlight(c.name, q),
        subtitle = AnnotatedString(if (c.isOnAlline) "On Alline" else "Not on Alline yet"),
        onClick = {
            if (c.isOnAlline) onOpenUser(c.name, "") else inviteBySms(context, c.phone)
        },
        leading = { LiquidAvatar(name = c.name, avatarUrl = c.avatar, modifier = Modifier.size(48.dp), fontSize = 18.sp) },
        trailing = if (c.isOnAlline) null else ({ PillAction("Invite", filled = false) { inviteBySms(context, c.phone) } })
    )
}

private fun inviteBySms(context: android.content.Context, phone: String) {
    runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            data = android.net.Uri.parse("sms:$phone")
            putExtra("sms_body", "I'm on Alline Chat — private, fast messaging. Get it here: https://allinechat.com")
        })
    }
}

@Composable
private fun SpaceRow(
    s: NetworkModule.GroupPreview,
    q: String,
    onOpenSpace: (NetworkModule.GroupPreview) -> Unit,
    onJoinSpace: (NetworkModule.GroupPreview) -> Unit
) {
    val kind = if (s.isChannel) "Channel" else "Group"
    val members = "${s.memberCount} ${if (s.isChannel) (if (s.memberCount == 1) "subscriber" else "subscribers") else (if (s.memberCount == 1) "member" else "members")}"
    ResultRow(
        title = highlight(s.name, q),
        subtitle = AnnotatedString("$kind · $members" + if (s.description.isNotBlank()) "\n${s.description}" else ""),
        onClick = { if (s.joined) onOpenSpace(s) else onJoinSpace(s) },
        leading = { LiquidAvatar(name = s.name, avatarUrl = s.avatar, modifier = Modifier.size(48.dp), fontSize = 18.sp) },
        trailing = {
            if (s.joined) PillAction("Open", filled = false) { onOpenSpace(s) }
            else PillAction("Join", filled = true) { onJoinSpace(s) }
        }
    )
}

@Composable
private fun MiniAppRow(
    a: MiniAppEntry,
    q: String,
    installed: Boolean,
    onOpenMiniApp: (String) -> Unit,
    onShowMiniApp: (String) -> Unit
) {
    ResultRow(
        title = highlight(a.name, q),
        subtitle = AnnotatedString(a.tagline.ifBlank { a.category }),
        onClick = { onShowMiniApp(a.id) },
        leading = {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(AppTheme.card), contentAlignment = Alignment.Center) {
                if (a.icon != null) {
                    AsyncImage(
                        model = if (a.remote) NetworkModule.absoluteUrl(a.icon) else MiniAppCatalog.assetUri(a.icon),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(SFIcons.CircleGrid3x3, null, tint = AppTheme.accent, modifier = Modifier.size(24.dp))
                }
            }
        },
        trailing = {
            if (installed) PillAction("Open", filled = false) { onOpenMiniApp(a.id) }
            else PillAction("Get", filled = true) { onShowMiniApp(a.id) }
        }
    )
}

@Composable
private fun MessageRow(h: MessageHit, q: String, onOpenChat: (ChatPreview) -> Unit) {
    val name = if (h.chat.isGroup) h.chat.name else ContactStore.displayName(h.chat.name)
    ResultRow(
        title = AnnotatedString(name),
        subtitle = highlight((if (h.fromMe) "You: " else "") + snippetAround(h.text, q), q),
        onClick = { onOpenChat(h.chat) },
        leading = { LiquidAvatar(name = name, avatarUrl = h.chat.avatar, modifier = Modifier.size(48.dp), fontSize = 18.sp) }
    )
}

@Composable
private fun RecentRow(chats: List<ChatPreview>, onOpenChat: (ChatPreview) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(chats, key = { "r" + it.id }) { c ->
            val name = if (c.isGroup) c.name else ContactStore.displayName(c.name)
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onOpenChat(c) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LiquidAvatar(name = name, avatarUrl = c.avatar, modifier = Modifier.size(56.dp), fontSize = 20.sp)
                Spacer(Modifier.height(6.dp))
                Text(name, fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.8f), fontFamily = SFFontFamily,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun HintCard(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(AppTheme.card)
            .padding(16.dp)
    ) {
        Text(text, fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.6f), fontFamily = SFFontFamily, lineHeight = 19.sp)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(10.dp))
            PillAction(action, filled = true, onClick = onAction)
        }
    }
}

@Composable
private fun EmptyState(title: String?, body: String?) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (title != null) Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary.copy(0.8f),
            fontFamily = SFFontFamily, textAlign = TextAlign.Center)
        if (body != null) {
            if (title != null) Spacer(Modifier.height(6.dp))
            Text(body, fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.45f), fontFamily = SFFontFamily, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = AppTheme.accent)
    }
}

/** The match in [text], bold and in the accent colour. */
@Composable
private fun highlight(text: String, q: String): AnnotatedString {
    val accent = AppTheme.accent
    return buildAnnotatedString {
        if (q.isBlank()) { append(text); return@buildAnnotatedString }
        var i = 0
        while (i < text.length) {
            val at = text.indexOf(q, i, ignoreCase = true)
            if (at < 0) { append(text.substring(i)); break }
            append(text.substring(i, at))
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(text.substring(at, at + q.length)) }
            i = at + q.length
        }
    }
}

/** A window of [text] around the first match, so long messages show the hit. */
private fun snippetAround(text: String, q: String): String {
    val oneLine = text.replace('\n', ' ')
    val at = oneLine.indexOf(q, ignoreCase = true)
    if (at < 0 || oneLine.length <= 90) return oneLine
    val start = (at - 30).coerceAtLeast(0)
    val end = (at + q.length + 60).coerceAtMost(oneLine.length)
    return (if (start > 0) "…" else "") + oneLine.substring(start, end) + (if (end < oneLine.length) "…" else "")
}
