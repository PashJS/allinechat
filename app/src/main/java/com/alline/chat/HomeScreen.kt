package com.alline.chat

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.key
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import com.alline.chat.miniapp.DebugMiniAppStore
import com.alline.chat.miniapp.MiniAppCatalog
import com.alline.chat.miniapp.MiniAppDetailScreen
import com.alline.chat.miniapp.StoreCard
import com.alline.chat.miniapp.StoreSectionHeader
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
// Aliased: the page blur reads apart from glass at a glance.
import androidx.compose.ui.draw.blur as pageBlur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import android.provider.ContactsContract
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.components.GlassSearchField
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    user: UserInfo,
    masterBackdrop: GlassBackdrop,
    onLogout: () -> Unit,
    onStartCall: (String) -> Unit,
    onStartVoiceCall: (String) -> Unit = onStartCall,
    // Renaming changes the identity every authenticated request is keyed to,
    // so the host must re-seed and persist it — not just this screen.
    onUsernameChanged: (String) -> Unit = {},
    // Multi-account. Both re-seat the whole session, so the host owns them.
    onSwitchAccount: (SessionManager.SavedAccount) -> Unit = {},
    onAddAccount: () -> Unit = {}
) {
    // Opens on the tab chosen in Chat Settings → Footer.
    var selectedTab by remember { mutableIntStateOf(FooterSettings.startTab) }
    // Settings tab sub-routing: null = the root SettingsView list, any
    // other value = a settings sub-page (e.g. "devices", "chat"). Lives
    // at HomeScreen scope (not inside SettingsView) so switching tabs
    // while inside a sub-page and coming back leaves the user where they
    // were.
    var settingsRoute by remember { mutableStateOf<String?>(null) }
                                        // Seeded from /me when the Account page opens, so the
                                        // editors start from the real stored values.
                                        var accountEmail by remember { mutableStateOf("") }
                                        var accountPhone by remember { mutableStateOf("") }
                                        LaunchedEffect(settingsRoute) {
                                            if (settingsRoute == "account") {
                                                NetworkModule.getMe()?.let {
                                                    accountEmail = it.email.orEmpty()
                                                    accountPhone = it.phoneNumber.orEmpty()
                                                }
                                            }
                                        }
    // Where the Alline Plus page returns to (Account vs Manage Storage teaser).
    var plusReturn by remember { mutableStateOf("account") }
    // A tapped device-render notification asks us to jump to Active Sessions.
    LaunchedEffect(PendingNav.openSessions) {
        if (PendingNav.openSessions) {
            selectedTab = 3
            settingsRoute = "sessions"
            PendingNav.openSessions = false
        }
    }
    // Where the shared wallpaper picker returns to (Chat Settings vs Personalization).
    var wallpaperReturn by remember { mutableStateOf("chat") }
    // Which account the screen-time builders are writing a rule for ("" = me).
    var screenTimeTarget by remember { mutableStateOf("") }
    // Non-null while the Maximum-encryption gate is open; the value is the
    // requested state (true = turning on). Nothing changes until the server
    // accepts the password.
    var maxEncryptionPrompt by remember { mutableStateOf<Boolean?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    // "Archive read chats" (Chat Settings): when on, fully-read chats collapse
    // into an Archived section at the bottom of the inbox.
    var archivedExpanded by remember { mutableStateOf(false) }
    var openChatId by remember { mutableStateOf<String?>(null) }
    // Non-null when the open conversation is a secret chat (its own chat id).
    var openSecretChatId by remember { mutableStateOf<String?>(null) }
    var openChatName by remember { mutableStateOf("") }
    // Group-open state (parallel to openChatId). When openGroupId != null the
    // open chat is a group, rendered with group params.
    var openGroupId by remember { mutableStateOf<String?>(null) }
    var openGroupMembers by remember { mutableStateOf<List<String>>(emptyList()) }
    var openGroupAvatar by remember { mutableStateOf<String?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    // Landscape: the footer becomes a rail down the right edge, the Chats title
    // a small pinned header at the top, search and folders tucked under it.
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val screenHeightDp = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    // "Inbox" (Main), "Requests", "Unread", "Favorite" or "folder:<id>" — see ChatFolders.kt.
    var viewMode by remember { mutableStateOf("Inbox") }
    // New / edit folder: choosing contacts, then naming it over the blurred page.
    var folderFlow by remember { mutableStateOf<FolderFlow?>(null) }
    // Where the folder strip sits on screen, so the naming box lands right on it.
    var folderStripTop by remember { mutableStateOf(0f) }
    var groupCreateType by remember { mutableStateOf<String?>(null) } // "group" or "channel"
    // Contacts: create/edit sheet target. showContactSheet gates it; editingContact
    // is null for a brand-new contact, or the contact being edited.
    var showContactSheet by remember { mutableStateOf(false) }
    var editingContact by remember { mutableStateOf<Contact?>(null) }
    // Prefilled fields for a NEW contact (e.g. importing a phone contact).
    var prefillContact by remember { mutableStateOf<Contact?>(null) }
    // "You" tab full-screen flows (footer hidden): "newpost" | "storycam".
    var youFlow by remember { mutableStateOf<String?>(null) }
    // True while the You tab's full-screen profile-photo viewer is open.
    var youPhotoFullscreen by remember { mutableStateOf(false) }
    var storyEditUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var storyVideoUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var youRefreshKey by remember { mutableStateOf(0) }
    // Which user's stories are open in the full-screen viewer (null = closed).
    var viewingStoryUser by remember { mutableStateOf<String?>(null) }
    // The Mini App currently open over everything (null = closed).
    var openMiniApp by remember { mutableStateOf<MiniAppPackage?>(null) }
    // The song a Mini App was opened on from a song card (SongShare), if any.
    var miniAppLaunchSong by remember { mutableStateOf<org.json.JSONObject?>(null) }
    // A Mini App's product page, by id (null = closed).
    var miniAppDetail by remember { mutableStateOf<String?>(null) }
    // LocalContext directly: `context` is declared further down this composable.
    val miniAppContext = LocalContext.current
    var installedMiniApps by remember { mutableStateOf(MiniAppCatalog.installed(miniAppContext)) }
    // Whatever this account last pushed from the editor. Asked for once on open;
    // after that the `debug_app` socket event keeps it current on every save.
    LaunchedEffect(Unit) { DebugMiniAppStore.refresh() }

    // ─── Hardware back button ────────────────────────────────────────────
    // One BackHandler per dismissible state, registered in
    // most-specific-first order. Compose's BackHandler enabled=true
    // claims the back press at the most-recently-composed site, so the
    // Devices sub-screen will eat the press before the chat-open one,
    // which eats it before the search one. The final fallback lets the
    // OS do its default — Activity moveTaskToBack / minimise.
    androidx.activity.compose.BackHandler(enabled = settingsRoute != null) {
        settingsRoute = null
    }
    androidx.activity.compose.BackHandler(enabled = openChatId != null) {
        openChatId = null
        openChatName = ""
        openGroupId = null
        openGroupMembers = emptyList()
        openGroupAvatar = null
    }
    androidx.activity.compose.BackHandler(enabled = isSearching) {
        isSearching = false
    }
    // The pendingDeleteChat back handler is wired below the variable's
    // declaration so it can read the state.
    var requests by remember { mutableStateOf<List<ChatRequest>>(emptyList()) }
    var chats by remember { mutableStateOf<List<ChatPreview>>(emptyList()) }
    // Tapped an event notification or "Open event" on an alarm: open that
    // group here; ChatScreen then opens the event. Waits for the chat list.
    LaunchedEffect(EventNav.pending, chats) {
        val p = EventNav.pending ?: return@LaunchedEffect
        val g = chats.firstOrNull { it.id == p.first && it.isGroup } ?: return@LaunchedEffect
        if (openGroupId != g.id) {
            openSecretChatId = null
            openChatName = g.name
            openChatId = g.id
            openGroupId = g.id
            openGroupMembers = g.participants
            openGroupAvatar = g.avatar
        }
        selectedTab = 0
        if (p.second.isBlank()) EventNav.pending = null
    }
    // Per-peer unread counters. Incremented when `new_message` arrives for a chat
    // other than the currently-open one; reset when the user opens that chat.
    // Server-side read receipts aren't surfaced in the /chats payload yet, so we
    // keep this client-local and persist to the same SharedPreferences file the
    // recency order uses, so the badges survive an app restart.
    val unreadCtx = LocalContext.current
    val unreadPrefs = remember(user.id) {
        unreadCtx.getSharedPreferences("alline_chat_order", android.content.Context.MODE_PRIVATE)
    }
    val unreadKey = remember(user.id) { "unread_counts_${user.id}" }
    var unreadCounts by remember(user.id) {
        val initial: Map<String, Int> = unreadPrefs.getString(unreadKey, "")
            ?.split('\n')
            ?.mapNotNull {
                val parts = it.split('\t', limit = 2)
                val name = parts.getOrNull(0)?.takeIf { n -> n.isNotEmpty() } ?: return@mapNotNull null
                val count = parts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
                name to count
            }
            ?.toMap()
            ?: emptyMap()
        mutableStateOf(initial)
    }
    LaunchedEffect(unreadCounts) {
        val payload = unreadCounts
            .filterValues { it > 0 }
            .entries
            .joinToString("\n") { (k, v) -> "$k\t$v" }
        unreadPrefs.edit(commit = false) { putString(unreadKey, payload) }
    }
    // Live presence — usernames in this set get the green online dot. Seeded via
    // REST /presence for each chat name on initial load, then kept in sync by
    // the `presence_update` socket event.
    var onlineUsers by remember { mutableStateOf(setOf<String>()) }
    // Per-name "we've already fetched initial presence" guard so re-fetching the
    // chat list on every `new_message` doesn't re-issue N REST calls.
    var presenceLoadedFor by remember { mutableStateOf(setOf<String>()) }
    // Client-side recency order. Each `new_message` prepends the peer's name
    // (case-insensitively). When we re-render the inbox we sort chats so anyone
    // in this list appears first in this exact order — the server /chats
    // re-fetch otherwise lands on whatever ordering the API returns, which has
    // shown stale positions in production. `sortedBy` is stable, so non-recent
    // entries keep their server-provided position relative to each other.
    //
    // Persisted to SharedPreferences keyed by user.id so the order survives
    // app restarts — otherwise relaunches resort by whatever the server
    // returns, undoing every bump from the previous session.
    val recencyCtx = LocalContext.current
    val recencyPrefs = remember(user.id) {
        recencyCtx.getSharedPreferences("alline_chat_order", android.content.Context.MODE_PRIVATE)
    }
    val recencyKey = remember(user.id) { "recent_peers_${user.id}" }
    // Chat currently queued for the delete-confirmation dialog. Set by
    // `onRequestDelete` from a swiped chat row; cleared by the dialog itself
    // on either confirm or dismiss.
    var pendingDeleteChat by remember { mutableStateOf<ChatPreview?>(null) }
    androidx.activity.compose.BackHandler(enabled = pendingDeleteChat != null) {
        pendingDeleteChat = null
    }

    // Long-press peek on an inbox row: the lifted row, its preview, its menu.
    val chatPeek = rememberChatPeekController()
    // Read once for the peek's preview. The inbox already reads these deeper
    // in the tree for its own row previews; the peek is mounted above that
    // scope, so it needs its own handle on them.
    val peekPrivKey = remember(user.id) { CryptoKeyStore.ownPrivateKey(unreadCtx) }
    val peekDeviceId = remember(user.id) { CryptoKeyStore.ownDeviceId(unreadCtx) }
    // Held separately from the peek, because the duration sheet has to OUTLIVE
    // the overlay — the peek is already animating away by the time it opens.
    var mutePickerFor by remember { mutableStateOf<ChatPreview?>(null) }
    // Set by the peek's Edit action on a group, consumed by ChatScreen on the
    // very next open, then cleared so a later manual open lands in the thread.
    var openChatShowingInfo by remember { mutableStateOf(false) }

    // Locally-hidden chat ids. Persisted to SharedPreferences so the deletion
    // sticks across re-fetches and app restarts even when the server hasn't
    // implemented a real /chats/delete route yet (the optimistic removal
    // otherwise came right back the next time we hit /chats).
    val hiddenChatsPrefs = remember(user.id) {
        unreadCtx.getSharedPreferences("alline_chat_order", android.content.Context.MODE_PRIVATE)
    }
    val hiddenChatsKey = remember(user.id) { "hidden_chats_${user.id}" }
    var hiddenChatIds by remember(user.id) {
        mutableStateOf(
            hiddenChatsPrefs.getString(hiddenChatsKey, "")
                ?.split('\n')
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
        )
    }
    LaunchedEffect(hiddenChatIds) {
        hiddenChatsPrefs.edit(commit = false) {
            putString(hiddenChatsKey, hiddenChatIds.joinToString("\n"))
        }
    }
    var recentPeers by remember(user.id) {
        mutableStateOf(
            recencyPrefs.getString(recencyKey, "")
                ?.split('\n')
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
        )
    }
    // Persist on every change. Capped at 200 entries so the list can't grow
    // without bound across years of conversations.
    LaunchedEffect(recentPeers) {
        val toStore = recentPeers.take(200)
        recencyPrefs.edit(commit = false) { putString(recencyKey, toStore.joinToString("\n")) }
    }

    // Reapply client-side recency AND drop any locally-deleted chats. Pure
    // function — call after every chat-list assignment. The hidden filter
    // makes the optimistic delete survive a /chats re-fetch even when the
    // server doesn't actually delete anything on its side.
    fun bumpByRecency(list: List<ChatPreview>): List<ChatPreview> {
        val filtered = if (hiddenChatIds.isEmpty()) list
        else list.filterNot { it.id in hiddenChatIds }
        // Newest activity first, by the server's timestamp (bumped locally the
        // moment a message arrives or leaves). Recency only breaks ties, e.g.
        // rows with no timestamp yet; on its own it sank any chat it hadn't
        // seen, however new its messages were.
        val recencyIdx = recentPeers.withIndex().associate { (i, name) -> name.lowercase() to i }
        return filtered.sortedWith(
            compareByDescending<ChatPreview> { it.lastTimestamp }
                .thenBy { recencyIdx[it.name.lowercase()] ?: Int.MAX_VALUE }
        )
    }
    val context = LocalContext.current
    // Load this user's local contact book before first paint (reactive via ContactStore).
    remember(user.id) { ContactStore.init(context, user.id) }
    // Same deal for their archived / starred lists: they are read during
    // composition of the very first inbox frame, so they have to be loaded
    // before it rather than by an effect that runs after.
    remember(user.username) { ChatOrganizer.init(context, user.username) }
    val socket = remember { NetworkModule.getSocket(user.id, user.username) }
    val scope = rememberCoroutineScope()
    // A song card's "Open": the app joins the user's chats if it isn't there,
    // then opens on that song.
    val launchRequest = MiniAppLaunch.request
    LaunchedEffect(launchRequest) {
        val req = launchRequest ?: return@LaunchedEffect
        MiniAppLaunch.request = null
        // Cards name the app by its manifest id; a bundled app goes by its file.
        val appId = com.alline.chat.miniapp.MiniAppCatalog.localId(context, req.appId)
        if (!com.alline.chat.miniapp.MiniAppCatalog.installed(context).contains(appId)) {
            com.alline.chat.miniapp.MiniAppCatalog.install(context, appId)
            installedMiniApps = com.alline.chat.miniapp.MiniAppCatalog.installed(context)
        }
        miniAppLaunchSong = req.song
        val pkg = openAnyMiniApp(context, appId, scope) { openMiniApp = it }
        if (pkg != null) openMiniApp = pkg
        else if (com.alline.chat.miniapp.MiniAppCatalog.remoteById(appId) == null) {
            android.widget.Toast.makeText(context, "Alline Music isn't available in this version", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // System ringtone/sound picker for the Notifications page ("Notification
    // sound" / "Ringtone" rows). On pick, store the URI + recreate channels so
    // the new sound actually applies.
    var ringtonePickerTarget by remember { mutableStateOf("sound") }
    val ringtoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val uri = result.data?.getParcelableExtra<android.net.Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            val title = uri?.let { runCatching { android.media.RingtoneManager.getRingtone(context, it)?.getTitle(context) }.getOrNull() } ?: "None"
            if (ringtonePickerTarget == "sound") NotificationSettings.setSound(uri, title)
            else NotificationSettings.setRingtone(uri, title)
            Notifications.rebuildChannels(context)
        }
    }
    val launchRingtonePicker: (String) -> Unit = { target ->
        ringtonePickerTarget = target
        val type = if (target == "sound") android.media.RingtoneManager.TYPE_NOTIFICATION else android.media.RingtoneManager.TYPE_RINGTONE
        val intent = android.content.Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE, type)
            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, if (target == "sound") "Notification sound" else "Ringtone")
            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        }
        runCatching { ringtoneLauncher.launch(intent) }
    }
    var deviceContacts by remember { mutableStateOf<List<DeviceContact>>(emptyList()) }
    var hasContactPermission by remember { 
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
    }

    val contactPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasContactPermission = isGranted
        if (isGranted) {
            scope.launch {
                deviceContacts = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { fetchContacts(context) }
            }
        }
    }

    LaunchedEffect(user.id) {
        if (hasContactPermission) {
            deviceContacts = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { fetchContacts(context) }
        }
        // Paint the last known inbox first. On a cold start this is the
        // difference between an empty screen for the length of a round trip and
        // the app simply being there; with no network it is the difference
        // between a usable app and a blank one.
        if (chats.isEmpty()) {
            ChatCache.loadChats(context, user.username)?.let { cached ->
                if (cached.isNotEmpty()) {
                    chats = bumpByRecency(cached)
                    // Cache hit: there is real content on screen, so the launch
                    // screen has nothing left to wait for.
                    AppLaunchState.markReady()
                }
            }
        }
        val freshChats = NetworkModule.getChats(user.username)
        // An empty result is ambiguous — a genuinely empty inbox and a failed
        // request look identical through getChats(). Keeping what we have
        // rather than blanking the screen is the safer reading of both.
        if (freshChats.isNotEmpty()) {
            chats = bumpByRecency(freshChats)
            ChatCache.saveChats(context, user.username, freshChats)
        }
        // The inbox carries everyone's avatar already. Banking them here is
        // what lets a contact page or a chat header open with the right face in
        // frame one, before any profile fetch has been made.
        ProfileCache.putAll(chats.map { it.name to it.avatar })

        // Decode the most recent threads into memory now, so the first tap on
        // any of them opens with content already in hand rather than paying
        // for a read the moment the screen appears.
        ChatCache.warm(context, user.username, chats.map { ChatCache.threadKey(it.name) })
        // Ready either way — including a genuinely empty inbox, which is a
        // finished screen and not a failure to load.
        AppLaunchState.markReady()
        requests = NetworkModule.getRequests(user.username)
        SupportChatState.refresh()
    }

    // Listen for deep link invite codes (allinechat://invite/{code})
    LaunchedEffect(Unit) {
        GroupInviteBus.code.collect { code ->
            scope.launch {
                val group = NetworkModule.joinGroupByCode(code)
                if (group != null && group.pending) {
                    // Approval-only group: nothing to open until the owner says yes.
                    android.widget.Toast.makeText(
                        context,
                        "Request sent — you'll join ${group.name.ifBlank { "the group" }} once the owner approves",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                } else if (group != null) {
                    NetworkModule.getChats(user.username).let { fetched ->
                            if (fetched.isNotEmpty()) {
                                chats = bumpByRecency(fetched)
                                ChatCache.saveChats(context, user.username, fetched)
                            }
                        }
                    openChatName = group.name
                    openChatId = group.id
                    openGroupId = group.id
                    openGroupMembers = group.participants
                    openGroupAvatar = group.avatar
                    android.widget.Toast.makeText(context, "Joined ${group.name}", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(context, "Could not join group. Invalid or expired invite code.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    DisposableEffect(socket, user.id) {
        val s = socket ?: return@DisposableEffect onDispose { }
        val newMessageListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject
            val sender = data?.optString("sender", "").orEmpty()
            val recipientName = data?.optString("recipient", "").orEmpty()
            // The chat to bump/badge is the OTHER party — for a message we
            // received, that's the sender; for one we sent (echoed back over
            // the socket), it's the recipient. Either way, that's the chat
            // whose row should jump to the top.
            // A group message belongs to the GROUP's row. Keying it on the
            // sender bumped and badged that person's 1:1 chat instead.
            val groupRow = data?.optString("chatId", "")?.takeIf { it.isNotEmpty() }
                ?.let { id -> chats.firstOrNull { it.id == id && it.isGroup } }
            val peer = when {
                groupRow != null -> groupRow.name
                sender.isNotEmpty() && sender.lowercase() != user.username.lowercase() -> sender
                recipientName.isNotEmpty() && recipientName.lowercase() != user.username.lowercase() -> recipientName
                else -> ""
            }
            val isIncoming = sender.isNotEmpty() && sender.lowercase() != user.username.lowercase()
            if (peer.isNotEmpty()) {
                // New activity from someone the user previously hid: un-hide
                // them so the row comes back. Matching the chat id requires
                // a re-fetch first, but the simpler heuristic of matching by
                // peer name lets us clear hidden entries by name immediately.
                if (hiddenChatIds.isNotEmpty()) {
                    val matchingId = chats.firstOrNull { it.name.equals(peer, ignoreCase = true) }?.id
                    if (matchingId != null && matchingId in hiddenChatIds) {
                        hiddenChatIds = hiddenChatIds - matchingId
                    }
                }
                // A chat is only actually "open" when openChatId is set —
                // openChatName lingers after the user backs out, which used to
                // silently swallow every subsequent unread bump from that peer.
                val isOpenChat = openChatId != null && openChatName.equals(peer, ignoreCase = true)
                if (isIncoming && !isOpenChat) {
                    // Normalize keys to lowercase so the map lookup in the
                    // chat row (`unreadCounts[chat.name.lowercase()]`) always
                    // matches, regardless of how the socket payload casing
                    // happens to differ from the /chats response.
                    val key = peer.lowercase()
                    unreadCounts = unreadCounts + (key to ((unreadCounts[key] ?: 0) + 1))
                }
                // Record this peer as most-recently-active. Stays in front of
                // the server-returned list across subsequent /chats fetches.
                recentPeers = listOf(peer) + recentPeers.filter { !it.equals(peer, ignoreCase = true) }
                // Optimistic reorder: surface the activity immediately so the row
                // moves before the slower /chats refetch returns.
                val at = data?.optString("timestamp", "").orEmpty().ifEmpty { nowIso() }
                chats = bumpByRecency(chats.map { if (it.name.equals(peer, ignoreCase = true)) it.copy(lastTimestamp = at) else it })
            }
            scope.launch {
                val fresh = NetworkModule.getChats(user.username)
                // If the server returned a chat for this peer — possibly
                // because they sent us a message, or because *we* messaged
                // them after a one-sided delete (which clears deletedFor
                // server-side, see /chats/delete) — clear the matching id
                // out of our local hidden mirror BEFORE bumpByRecency runs.
                // The earlier inline check above looks up `chats` (the stale
                // pre-refetch state) and can't find a row that was wiped on
                // delete, so the hiddenChatIds entry survived and silently
                // re-stripped the row that the server just brought back.
                if (peer.isNotEmpty() && hiddenChatIds.isNotEmpty()) {
                    val revived = fresh.firstOrNull { it.name.equals(peer, ignoreCase = true) }
                    if (revived != null && revived.id in hiddenChatIds) {
                        hiddenChatIds = hiddenChatIds - revived.id
                    }
                }
                if (fresh.isNotEmpty()) {
                    chats = bumpByRecency(fresh)
                    ChatCache.saveChats(context, user.username, fresh)
                }
                requests = NetworkModule.getRequests(user.username)
            }
        }
        val presenceListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val whom = data.optString("username", "")
            if (whom.isEmpty()) return@Listener
            val online = data.optBoolean("online", false)
            scope.launch {
                onlineUsers = if (online) onlineUsers + whom else onlineUsers - whom
            }
        }
        // Fired by the server when the OTHER party deletes the conversation
        // for both sides. Mirror the same client-side wipe we do for our own
        // deletes: pull the soon-to-be-gone messages first so we can purge
        // Coil's caches by URL, then drop every local trace of the chat
        // (hidden id, list row, unread badge, recency entry). If we miss the
        // /messages fetch (server already pruned, or network blip), the row
        // hide still happens so the inbox at minimum reflects reality.
        val chatDeletedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            val deletedChatId = data.optString("chatId", "")
            val deletedBy = data.optString("deletedBy", "")
            // Who the conversation was with, from THIS account's side. Older
            // servers only sent deletedBy, which is the peer for that case.
            val peerName = data.optString("peer", "").ifEmpty { deletedBy }
            if (deletedChatId.isEmpty()) return@Listener
            scope.launch {
                // Nothing of the old conversation stays on this device; the
                // next message from them arrives as a new request.
                if (peerName.isNotEmpty() && !peerName.equals(user.username, ignoreCase = true)) {
                    runCatching { MediaWipe.wipeConversation(context, user.username, peerName, deletedChatId) }
                }
                if (deletedBy.isNotEmpty()) {
                    runCatching {
                        val msgs = NetworkModule.getMessages(user.username, deletedBy)
                        val urls = msgs.flatMap { MediaWipe.urlsIn(it.text) }
                        if (urls.isNotEmpty()) MediaWipe.wipeUrls(context, urls)
                    }
                }
                hiddenChatIds = hiddenChatIds + deletedChatId
                chats = chats.filterNot { it.id == deletedChatId }
                if (peerName.isNotEmpty()) {
                    unreadCounts = unreadCounts - peerName.lowercase()
                    recentPeers = recentPeers.filterNot { it.equals(peerName, ignoreCase = true) }
                }
                // If the user happened to be inside this exact chat when the
                // peer wiped it, kick them back to the inbox so they don't
                // sit on a screen pointing at a deleted thread.
                if (openChatId == deletedChatId) {
                    openChatId = null
                    openChatName = ""
                }
            }
        }
        // Staff replied in Alline Advice (see server's deliverLatestMessage —
        // fires for the live-chat thread the same way it fires for tickets and
        // appeals). Re-fetch rather than trust the payload text directly: it's
        // the same "ask the server" approach the open SupportChatScreen already
        // polls with, so there's one source of truth instead of two.
        val supportReplyListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? JSONObject ?: return@Listener
            if (data.optString("type") != "support") return@Listener
            scope.launch { SupportChatState.refresh() }
            recentPeers = listOf(SUPPORT_CHAT_NAME) + recentPeers.filter { !it.equals(SUPPORT_CHAT_NAME, ignoreCase = true) }
        }
        s.on("new_message", newMessageListener)
        s.on("presence_update", presenceListener)
        s.on("chat_deleted", chatDeletedListener)
        s.on("support_reply", supportReplyListener)
        if (!s.connected()) s.connect()
        onDispose {
            s.off("new_message", newMessageListener)
            s.off("presence_update", presenceListener)
            s.off("chat_deleted", chatDeletedListener)
            s.off("support_reply", supportReplyListener)
            // Don't disconnect — the socket is shared with MainActivity / ChatScreen.
        }
    }

    // One-shot presence fetch per chat name. Re-runs when new names appear in
    // the chat list (e.g. on first load, or after accepting a request); names
    // already fetched are skipped so the /chats re-fetch on every new_message
    // doesn't trigger N parallel REST calls.
    LaunchedEffect(chats) {
        val newNames = chats.map { it.name }.toSet() - presenceLoadedFor
        if (newNames.isEmpty()) return@LaunchedEffect
        presenceLoadedFor = presenceLoadedFor + newNames
        newNames.forEach { name ->
            launch {
                val isOnline = NetworkModule.getPresence(name)
                onlineUsers = if (isOnline) onlineUsers + name else onlineUsers - name
            }
        }
    }

    // Story feed: learn which chat peers + contacts have an active story so the
    // ring can be painted everywhere and the inbox stories row can be built.
    // Re-runs when the chat list changes or after the user posts a story.
    LaunchedEffect(chats, youRefreshKey) {
        val fromChats = chats.filter { !it.isGroup }.map { it.name }
        val fromContacts = ContactStore.contacts.mapNotNull { it.username.ifBlank { null } }
        val candidates = (fromChats + fromContacts).map { it.lowercase() }.distinct()
        val resp = NetworkModule.getStoriesFeed(candidates)
        StoryFeedState.apply(resp)
    }

    // Refresh on return from chat or search
    LaunchedEffect(openChatId, isSearching) {
        if (openChatId == null && !isSearching) {
            NetworkModule.getChats(user.username).let { fetched ->
                            if (fetched.isNotEmpty()) {
                                chats = bumpByRecency(fetched)
                                ChatCache.saveChats(context, user.username, fetched)
                            }
                        }
            requests = NetworkModule.getRequests(user.username)
        }
    }

    // Bump on OPEN only for Notes — opening Notes counts as activity
    // because there's no separate "send" event for it (the user is just
    // editing local notes). For real contacts, opening a chat without
    // saying anything must NOT shuffle the inbox; only an actual outgoing
    // message should bump them. That second case is handled by the
    // `onMessageSent` callback passed into ChatScreen below.
    LaunchedEffect(openChatId) {
        if (openChatId == NotesStore.NOTES_CHAT_ID) {
            val name = NotesStore.NOTES_CHAT_NAME
            recentPeers = listOf(name) + recentPeers.filter { !it.equals(name, ignoreCase = true) }
        }
    }

    // Bumps `recipient` to the top of recentPeers. Invoked by ChatScreen
    // every time the user emits a `send_message` (text, image, video,
    // voice, forward). Wrapped in remember so the lambda identity is
    // stable across recompositions — otherwise ChatScreen sees a fresh
    // callback on every parent render and may miss bumps mid-flight.
    val bumpRecipient: (String) -> Unit = remember {
        { peer ->
            if (peer.isNotBlank()) {
                recentPeers = listOf(peer) + recentPeers.filter { !it.equals(peer, ignoreCase = true) }
                val at = nowIso()
                chats = bumpByRecency(chats.map { if (it.name.equals(peer, ignoreCase = true)) it.copy(lastTimestamp = at) else it })
            }
        }
    }

    // Tell MainApp whether the user is on the top-level home view — drives the in-app
    // "On call" banner, which only shows on home. Everywhere else the OS handles the
    // ongoing-call indicator via the system notification.
    LaunchedEffect(openChatId, isSearching) {
        CallStateHolder.isOnHomeRoot = openChatId == null && !isSearching
    }
    DisposableEffect(Unit) {
        onDispose { CallStateHolder.isOnHomeRoot = false }
    }

    var isLoading by remember { mutableStateOf(false) } 

    // Background paints the global app wash all the way to the window
    // edges (status bar + nav bar inclusive). The activity is edge-to-edge
    // so this Box extends behind both system bars; with the bars
    // themselves drawn transparent + contrast scrim disabled, this colour
    // shows through. The window-level background fix didn't help because
    // Compose's ComposeView paints opaque over it — solving it here at
    // the root of HomeScreen guarantees the bar area matches whenever the
    // inbox is visible.
    // Captures the inbox tab content so the footer's liquid glass (a sibling
    // rendered on top) can actually refract it. The footer can't sample
    // masterBackdrop because it lives inside that layer (→ flat, no refraction).
    val homeContentBackdrop = rememberGlassBackdrop()

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        // Shared "space created / joined" hand-off: surface it in the inbox and
        // open the thread on the Chats tab.
        val openCreatedSpace: (ChatPreview) -> Unit = { group ->
            groupCreateType = null
            bumpRecipient(group.name)
            openChatName = group.name
            openChatId = group.id
            openGroupId = group.id
            openGroupMembers = group.participants
            openGroupAvatar = group.avatar
            selectedTab = 0
        }
        when (groupCreateType) {
            "group" -> GroupCreateSheet(
                currentUser = user,
                masterBackdrop = masterBackdrop,
                onDismiss = { groupCreateType = null },
                onCreated = openCreatedSpace
            )
            "channel" -> ChannelCreateSheet(
                currentUser = user,
                masterBackdrop = masterBackdrop,
                onDismiss = { groupCreateType = null },
                onCreated = openCreatedSpace
            )
        }
        // ─── Birthday, asked once right after signup ───
        if (SignupFlowState.justRegistered) {
            BirthdaySheet(
                onSave = { y, m, d ->
                    BirthdayStore.set(context, y, m, d)
                    SignupFlowState.justRegistered = false
                },
                onSkip = { SignupFlowState.justRegistered = false }
            )
        }
        // Contacts create/edit sheet.
        if (showContactSheet) {
            ContactEditSheet(
                existing = editingContact,
                prefill = prefillContact,
                masterBackdrop = masterBackdrop,
                onDismiss = {
                    showContactSheet = false
                    prefillContact = null
                },
                onSaved = { c ->
                    if (editingContact == null) ContactStore.add(c) else ContactStore.update(c)
                },
                onDeleted = { id -> ContactStore.delete(id) }
            )
        }

        // Maximum-encryption gate: consequences → biometrics → password.
        maxEncryptionPrompt?.let { enabling ->
            MaxEncryptionDialog(
                enabling = enabling,
                onDismiss = { maxEncryptionPrompt = null },
                onDone = { nowOn ->
                    maxEncryptionPrompt = null
                    android.widget.Toast.makeText(
                        context,
                        if (nowOn) "Maximum encryption on — other devices signed out"
                        else "Maximum encryption off",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            )
        }

        // The page itself blurs behind the peek. Animated to zero on the way
        // out so the blur and the overlay's scrim clear together — snapping it
        // off leaves the dim hanging for a frame and reads as a glitch.
        // Below Android 12 this is a no-op and the scrim carries the effect
        // alone, which is why the overlay dims as well as blurring.
        // Opening a chat should cost nothing in its first frame: decrypt the
        // newest messages of the top chats ahead of time, off the main thread,
        // whenever the list changes. (See E2EEncrypt.warm — it never moves a
        // ratchet.)
        // A photo wallpaper: decoded now, not by the first chat to open.
        LaunchedEffect(ChatSettings.wallpaper) { ChatPhotoWallpaper.load(context, ChatSettings.wallpaper) }
        LaunchedEffect(chats) {
            val top = chats.take(10)
            if (top.isEmpty()) return@LaunchedEffect
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val deviceId = CryptoKeyStore.ownDeviceId(context)
                val key = runCatching { CryptoKeyStore.ownPrivateKey(context) }.getOrNull() ?: return@withContext
                val me = user.username.lowercase()
                for (c in top) {
                    val threadKey = ChatCache.threadKey(
                        c.name,
                        if (c.isGroup) c.id else null,
                        if (c.secret) c.id else null,
                        null
                    )
                    // Right after launch nothing is in memory yet: read it from disk
                    // now, so the FIRST chat opened has its messages in frame one too.
                    val msgs = ChatCache.peekMessages(user.username, threadKey)
                        ?: ChatCache.loadMessages(context, user.username, threadKey)
                        ?: continue
                    E2EEncrypt.warm(
                        msgs.sortedBy { it.timestamp }.takeLast(20).map { it.text to (it.sender.lowercase() == me) },
                        deviceId, key
                    )
                }
            }
        }
        val peekBlur by animateDpAsState(
            targetValue = if (chatPeek.active || folderFlow is FolderFlow.Naming) 20.dp else 0.dp,
            // Matched to the overlay's own exit so the page comes back into
            // focus exactly as the card finishes landing.
            animationSpec = tween(if (chatPeek.active) 200 else 260, easing = FastOutSlowInEasing),
            label = "peekBlur"
        )
        val openChatSnapshot = openChatId?.let {
            OpenChatSnapshot(it, openChatName, openGroupId, openGroupMembers, openGroupAvatar, openSecretChatId, openChatShowingInfo)
        }
        // ═══ The chat stack ═══
        // The Chats page stays composed underneath at all times; the open chat
        // slides over it. Measured with a trace on the Galaxy, the old
        // AnimatedContent cost: both pages and ALL their liquid glass moving at
        // once (GPU memory allocated every frame, ~25-30 fps on 60 Hz), and the
        // Chats page being thrown away on open and rebuilt on close (40-45 ms of
        // layout in the first frame of every close).
        //
        //  - The Chats page never moves, so its glass is not re-rendered while a
        //    chat slides; it only dims. Fully covered, it is not drawn at all.
        //  - The chat page moves by a layer translation only: no relayout.
        //  - Opening composes the chat one frame BEFORE it starts moving, so its
        //    heavy first frame happens off screen and the slide starts clean.
        //  - Closing keeps drawing the chat that was open (shownChat) until it is
        //    off screen.
        var shownChat by remember { mutableStateOf<OpenChatSnapshot?>(null) }
        val slide = remember { androidx.compose.animation.core.Animatable(0f) }
        // Opening: the chat is DRAWN once, invisibly (alpha 1/255, in place),
        // before it moves. Off screen it was only composed, not drawn — a trace
        // showed its first real draw compiling a GPU pipeline for 89 ms on the
        // first frame of the slide. This way that happens while nothing moves.
        var chatPrimer by remember { mutableStateOf(false) }
        // Closing: the Chats page is drawn again, under the still-covering chat,
        // for a frame or two before the chat slides away (its first draw after
        // being hidden cost 30-40 ms).
        var homePrimer by remember { mutableStateOf(false) }
        LaunchedEffect(openChatSnapshot) {
            val target = openChatSnapshot
            if (target != null) {
                val alreadyOpen = shownChat != null && slide.value > 0.999f
                shownChat = target
                if (!alreadyOpen) {
                    if (slide.value < 0.001f) {
                        chatPrimer = true
                        androidx.compose.runtime.withFrameNanos { }
                        androidx.compose.runtime.withFrameNanos { }
                        chatPrimer = false
                    }
                    slide.animateTo(1f, tween(durationMillis = 300, easing = FastOutSlowInEasing))
                }
            } else if (shownChat != null) {
                if (slide.value > 0.999f) {
                    homePrimer = true
                    androidx.compose.runtime.withFrameNanos { }
                    androidx.compose.runtime.withFrameNanos { }
                }
                slide.animateTo(0f, tween(durationMillis = 260, easing = FastOutSlowInEasing))
                homePrimer = false
                shownChat = null
            }
        }
        val pageCorner = with(LocalDensity.current) { 44.dp.toPx() }
        Box(
            // No blur layer at all unless something is blurring.
            modifier = (if (peekBlur > 0.dp) Modifier.pageBlur(peekBlur) else Modifier).fillMaxSize()
        ) {
            // GPU warm-up: the chat page background drawn through the sliding page's
            // rounded clip, 2 dp and invisible, so those pipelines compile at
            // launch instead of on the first chat opened.
            Box(
                Modifier
                    .size(2.dp)
                    .graphicsLayer {
                        alpha = 1f / 255f
                        shape = RoundedCornerShape(44.dp)
                        clip = true
                    }
                    .background(AppTheme.edgeFade)
            )
            // The Chats page: always composed, never moving.
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val p = slide.value
                        // Completely covered by an open chat: skip drawing it.
                        if (shownChat != null && p > 0.999f && !homePrimer) return@drawWithContent
                        drawContent()
                        if (p > 0f) drawRect(Color.Black.copy(alpha = 0.22f * p))
                    }
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = isSearching,
                        transitionSpec = {
                            if (targetState) {
                                slideInHorizontally(tween(250)) { it } togetherWith slideOutHorizontally(tween(250)) { -it / 2 }
                            } else {
                                slideInHorizontally(tween(250)) { -it / 2 } togetherWith slideOutHorizontally(tween(250)) { it }
                            }
                        },
                        label = "SearchTransition"
                    ) { searching ->
                        if (searching) {
                            // Opens a chat row exactly as the inbox does.
                            val openFromSearch: (ChatPreview) -> Unit = { c ->
                                openChatName = c.name
                                openChatId = c.id
                                if (c.isGroup) {
                                    openGroupId = c.id
                                    openGroupMembers = c.participants
                                    openGroupAvatar = c.avatar
                                } else {
                                    openGroupId = null
                                    openGroupMembers = emptyList()
                                    openGroupAvatar = null
                                }
                                openSecretChatId = if (c.secret) c.id else null
                                isSearching = false
                            }
                            // A space you're in: refresh the inbox so it's there,
                            // then open it like any group.
                            val openSpaceFromSearch: (String) -> Unit = { groupId ->
                                scope.launch {
                                    val group = NetworkModule.getGroupDetails(groupId)
                                    if (group != null) {
                                        NetworkModule.getChats(user.username).let { fetched ->
                                            if (fetched.isNotEmpty()) {
                                                chats = bumpByRecency(fetched)
                                                ChatCache.saveChats(context, user.username, fetched)
                                            }
                                        }
                                        openChatName = group.name
                                        openChatId = group.id
                                        openGroupId = group.id
                                        openGroupMembers = group.participants
                                        openGroupAvatar = group.avatar
                                        openSecretChatId = null
                                        isSearching = false
                                    }
                                }
                            }
                            // New search is a btw beta: joined accounts get the
                            // tabbed page, everyone else keeps the classic one.
                            if (Betas.newSearch) AllineSearchPage(
                                account = user.username,
                                chats = chats,
                                contacts = deviceContacts,
                                hasContactPermission = hasContactPermission,
                                onRequestContactPermission = { contactPermissionLauncher.launch(Manifest.permission.READ_CONTACTS) },
                                installedMiniApps = installedMiniApps,
                                onBack = { isSearching = false },
                                onOpenChat = openFromSearch,
                                onOpenUser = { name, id ->
                                    openChatName = name
                                    openChatId = id
                                    openGroupId = null
                                    openGroupMembers = emptyList()
                                    openGroupAvatar = null
                                    openSecretChatId = null
                                    isSearching = false
                                },
                                onOpenSpace = { space -> openSpaceFromSearch(space.id) },
                                onJoinSpace = { space ->
                                    scope.launch {
                                        val code = space.inviteCode
                                        val joined = if (code != null) NetworkModule.joinGroupByCode(code) else null
                                        when {
                                            joined == null -> android.widget.Toast.makeText(
                                                context, "Couldn't join ${space.name}", android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                            joined.pending -> android.widget.Toast.makeText(
                                                context, "Request sent \u2014 the owner will review it", android.widget.Toast.LENGTH_LONG
                                            ).show()
                                            else -> openSpaceFromSearch(space.id)
                                        }
                                    }
                                },
                                onOpenMiniApp = { appId ->
                                    openMiniApp = openAnyMiniApp(context, appId, scope) { openMiniApp = it }
                                },
                                onShowMiniApp = { appId -> miniAppDetail = appId }
                            ) else SearchView(
                                onBack = { isSearching = false },
                                contacts = deviceContacts,
                                hasPermission = hasContactPermission,
                                onRequestPermission = { contactPermissionLauncher.launch(Manifest.permission.READ_CONTACTS) },
                                masterBackdrop = masterBackdrop,
                                onUserClick = { name, id ->
                                    openChatName = name
                                    openChatId = id
                                    openGroupId = null
                                    openGroupMembers = emptyList()
                                    openGroupAvatar = null
                                    openSecretChatId = null
                                    isSearching = false
                                }
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxSize()) {
                                // A tab's page stays built once it has been shown (RetainedTabs), so
                                // coming back to it is a short fade and nothing else. Rebuilding
                                // the page on every switch — what AnimatedContent did, under a
                                // half-second cross-fade — was the hitch on every tap.
                                RetainedTabs(
                                    selected = selectedTab,
                                    modifier = Modifier.fillMaxSize().glassSource(homeContentBackdrop),
                                ) { targetTab ->
                                    val bannerSpace = LocalCallBannerSpace.current
                                    // Landscape: the content keeps the SAME margin on both sides — the
                                    // rail's width plus the larger safe inset (camera cutout, system
                                    // bars) — so what is centred sits in the middle of the screen,
                                    // not the middle of what's left of the rail.
                                    val safe = WindowInsets.safeDrawing.asPaddingValues()
                                    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
                                    val side = if (landscape) 96.dp + maxOf(safe.calculateLeftPadding(dir), safe.calculateRightPadding(dir)) else 0.dp
                                    Box(Modifier.fillMaxSize().padding(horizontal = side)) {
                                    when (targetTab) {
                                        0 -> { // Chats (index stays 0)
                                            Box(Modifier.fillMaxSize()) {
                                            LazyColumn(
                                                modifier = Modifier.fillMaxSize(),
                                                contentPadding = if (landscape) PaddingValues(top = 72.dp, bottom = 24.dp)
                                                    else PaddingValues(bottom = 120.dp)
                                            ) {
                                                if (!landscape) item {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            // iOS 26 large-title inset: sits lower, well below
                                                            // the status bar.
                                                            .padding(top = 82.dp, start = 24.dp, end = 20.dp, bottom = 11.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column {
                                                            Text(
                                                                stringResource(R.string.chats_title),
                                                                fontSize = 39.sp,
                                                                // SF Rounded for the tab titles. Bold, not
                                                                // ExtraBold: Bold is the only cut in that
                                                                // family, so asking for heavier just gets a
                                                                // synthetically emboldened one.
                                                                fontFamily = SFRoundedFontFamily,
                                                                fontWeight = FontWeight.Bold,
                                                                color = AppTheme.textPrimary,
                                                                letterSpacing = (-1.1).sp,
                                                                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                                                            )
                                                        }

                                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.align(Alignment.Top)) {
                                                            // (New groups are made from Discover → + → New Group.)
                                                            // Your status: Default, Offline, DND, Sleep or a custom one (MyStatus.kt).
                                                            PresenceButton(backdrop = masterBackdrop)
                                                            GlassIconButton(
                                                                onClick = { isSearching = true },
                                                                backdrop = masterBackdrop,
                                                                icon = ImageVector.vectorResource(R.drawable.ios_search),
                                                                contentDescription = null,
                                                                size = 46.dp,
                                                                iconSize = 22.dp
                                                            )
                                                        }
                                                    }
                                                }
                                                // Search — a capsule of glass under the title that
                                                // filters the chats you already have, by username or
                                                // by the name you saved them under. (The magnifier in
                                                // the header still opens the full search for new people.)
                                                item {
                                                    com.alline.liquidglass.components.GlassSearchField(
                                                        value = searchQuery,
                                                        onValueChange = { searchQuery = it },
                                                        backdrop = masterBackdrop,
                                                        placeholder = "Search chats and contacts",
                                                        style = chatsBarGlass(),
                                                        accent = AppTheme.accent,
                                                        height = 42.dp,
                                                        textSize = 16.sp,
                                                        iconSize = 18.dp,
                                                        modifier = if (landscape) Modifier.fillMaxWidth().wrapContentWidth()
                                                            .widthIn(max = 440.dp).padding(horizontal = 16.dp).padding(bottom = 10.dp)
                                                        else Modifier.padding(start = 16.dp, end = 16.dp, bottom = 11.dp),
                                                    )
                                                }
                                                // Folders — boxed: Main, Requests, Unread, Favorite, the
                                                // user's own, and "+" for a new one (ChatFolders.kt).
                                                // Landscape has them as a rail on the left instead.
                                                if (!landscape) item {
                                                    FolderStrip(
                                                        backdrop = masterBackdrop,
                                                        selected = viewMode,
                                                        requestsCount = requests.size,
                                                        unreadCount = unreadCounts.values.count { it > 0 } +
                                                            (if (SupportChatState.unread) 1 else 0),
                                                        onSelect = { viewMode = it },
                                                        onAdd = { folderFlow = FolderFlow.Selecting(editing = null) },
                                                        onEditFolder = { folderFlow = FolderFlow.Selecting(editing = it) },
                                                        onRenameFolder = { folderFlow = FolderFlow.Naming(editing = it, members = it.members) },
                                                        onTopInRoot = { folderStripTop = it },
                                                        modifier = if (landscape) Modifier.widthIn(max = 420.dp) else Modifier,
                                                        height = 41.dp,
                                                    )
                                                    Spacer(Modifier.height(11.dp))
                                                }
                                                // Stories row — "Your Story" + every contact/chat peer with
                                                // an active story, right below the folders. Out of the way
                                                // while searching, so results start right under the folders.
                                                if (searchQuery.isBlank()) item {
                                                    InboxStoriesRow(
                                                        user = user,
                                                        onAddStory = { youFlow = "storycam" },
                                                        onOpenUser = { viewingStoryUser = it }
                                                    )
                                                }
                                                // FOMO preview: event reminder under the stories row.
                                                if (FomoState.enabled) {
                                                    item { FomoReminderBanner() }
                                                }
                                                // Make room for the in-app call banner so the first chat row
                                                // never slides under it.
                                                if (bannerSpace > 0.dp) {
                                                    item { Spacer(modifier = Modifier.height(bannerSpace + 8.dp)) }
                                                }
                                                if (isLoading) {
                                                    item { Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AppTheme.accent) } }
                                                } else {
                                                    item {
                                                        AnimatedContent(
                                                            targetState = viewMode,
                                                            transitionSpec = {
                                                                val order = folderOrder()
                                                                if (order.indexOf(targetState) > order.indexOf(initialState)) {
                                                                    slideInHorizontally(tween(250)) { it } togetherWith slideOutHorizontally(tween(250)) { -it / 2 }
                                                                } else {
                                                                    slideInHorizontally(tween(250)) { -it / 2 } togetherWith slideOutHorizontally(tween(250)) { it }
                                                                }
                                                            },
                                                            label = "FolderTransition"
                                                        ) { currentMode ->
                                                            if (currentMode != "Requests") {
                                                                Column {
                                                                    if (chats.isEmpty()) {
                                                                        // An empty inbox is the worst place for a
                                                                        // dead end. Notes and Support are always
                                                                        // reachable, and the rest of the space goes
                                                                        // to the two things that actually populate
                                                                        // it: contacts already here, and contacts
                                                                        // worth inviting.
                                                                        EmptyInboxView(
                                                                            deviceContacts = deviceContacts,
                                                                            onOpenNotes = {
                                                                                openChatId = NotesStore.NOTES_CHAT_ID
                                                                                openChatName = NotesStore.NOTES_CHAT_NAME
                                                                            },
                                                                            onOpenSupport = {
                                                                                openChatId = SUPPORT_CHAT_ID
                                                                                openChatName = SUPPORT_CHAT_NAME
                                                                            },
                                                                            onMessage = { name ->
                                                                                openChatName = name
                                                                                openChatId = name
                                                                                openGroupId = null
                                                                                openGroupMembers = emptyList()
                                                                                openGroupAvatar = null
                                                                            },
                                                                            onInvite = { c ->
                                                                                val text = "Join me on Alline Chat — " +
                                                                                    "https://u.allinechat.com/${user.username.lowercase()}"
                                                                                val i = android.content.Intent(android.content.Intent.ACTION_SENDTO).apply {
                                                                                    data = android.net.Uri.parse("smsto:${c.phone}")
                                                                                    putExtra("sms_body", text)
                                                                                }
                                                                                runCatching { context.startActivity(i) }
                                                                            }
                                                                        )
                                                                    } else {
                                                                        // Match the username OR whatever the user
                                                                        // renamed them to — searching for the name
                                                                        // you see on screen has to find the chat.
                                                                        val filtered = chats.filter {
                                                                            it.name.contains(searchQuery, true) ||
                                                                                ContactStore.displayName(it.name).contains(searchQuery, true)
                                                                        }
                                                                        val notesPreview = NotesStore.previewForInbox(context, user.id)
                                                                        val notesChat = ChatPreview(
                                                                            id = NotesStore.NOTES_CHAT_ID,
                                                                            name = NotesStore.NOTES_CHAT_NAME,
                                                                            lastMessage = notesPreview,
                                                                            time = "",
                                                                            isVerified = true
                                                                        )
                                                                        val supportChat = ChatPreview(
                                                                            id = SUPPORT_CHAT_ID,
                                                                            name = SUPPORT_CHAT_NAME,
                                                                            lastMessage = SupportChatState.previewText(),
                                                                            time = SupportChatState.previewTime(),
                                                                            isVerified = true
                                                                        )
                                                                        // Own private key + deviceId for inbox-row decryption.
                                                                        // The server holds only ciphertext for last-message
                                                                        // previews — decrypt locally before handing the row
                                                                        // to ChatListItem. tryDecryptAny handles both [E2E2]
                                                                        // (looks up this device's deviceId in the wrap map)
                                                                        // and legacy [E2E] (tries both from-me/from-peer
                                                                        // blobs since the preview text has no sender field).
                                                                        val ownPrivKey = remember(user.id) {
                                                                            CryptoKeyStore.ownPrivateKey(context)
                                                                        }
                                                                        val ownDeviceId = remember(user.id) {
                                                                            CryptoKeyStore.ownDeviceId(context)
                                                                        }
                                                                        val renderRow: @Composable (ChatPreview) -> Unit = { c ->
                                                                            val isNotesRow = c.id == NotesStore.NOTES_CHAT_ID
                                                                            val isSupportRow = c.id == SUPPORT_CHAT_ID
                                                                            val isMiniAppRow = c.id.startsWith(MINI_APP_CHAT_PREFIX)
                                                                            val isDebugAppRow = c.id == DEBUG_MINI_APP_CHAT_ID
                                                                            val isSystemRow = isNotesRow || isSupportRow || isMiniAppRow
                                                                            val decryptedPreview = if (E2EEncrypt.isEncrypted(c.lastMessage)) {
                                                                                E2EEncrypt.tryDecryptAny(c.lastMessage, ownDeviceId, ownPrivKey)
                                                                                    ?: stringResource(R.string.chats_encrypted_message)
                                                                            } else c.lastMessage
                                                                            val displayChat =
                                                                                if (decryptedPreview != c.lastMessage)
                                                                                    c.copy(lastMessage = decryptedPreview)
                                                                                else c
                                                                            // Hoisted out of the call: the peek redraws this same row,
                                                                            // and a badge or a presence dot that disagreed between the
                                                                            // list and the lifted copy would give the illusion away.
                                                                            val rowUnread = when {
                                                                                isSupportRow -> if (SupportChatState.unread) 1 else 0
                                                                                isNotesRow -> 0
                                                                                else -> unreadCounts[c.name.lowercase()] ?: 0
                                                                            }
                                                                            val rowOnline = !isSystemRow &&
                                                                                onlineUsers.any { it.equals(c.name, ignoreCase = true) }
                                                                            ChatListItem(
                                                                                chat = displayChat,
                                                                                unreadCount = rowUnread,
                                                                                isOnline = rowOnline,
                                                                                // System rows have no history to preview and nothing the
                                                                                // menu could act on - no contact to edit, no thread to
                                                                                // delete - so they keep plain tap-to-open.
                                                                                onLongPress = if (isSystemRow) null else { bounds ->
                                                                                    chatPeek.open(
                                                                                        ChatPeekTarget(
                                                                                            chat = displayChat,
                                                                                            anchor = bounds,
                                                                                            unreadCount = rowUnread,
                                                                                            isOnline = rowOnline
                                                                                        )
                                                                                    )
                                                                                },
                                                                                isNotes = isNotesRow,
                                                                                isSupport = isSupportRow,
                                                                                isApp = isSystemRow,
                                                                                isDebugApp = isDebugAppRow,
                                                                                onClick = {
                                                                                    // An App row launches the Mini App rather
                                                                                    // than opening a conversation.
                                                                                    if (isDebugAppRow) {
                                                                                        // Already in memory — a debug build is
                                                                                        // never on disk to be loaded from.
                                                                                        openMiniApp = DebugMiniAppStore.app
                                                                                        return@ChatListItem
                                                                                    }
                                                                                    if (isMiniAppRow) {
                                                                                        val appId = c.id.removePrefix(MINI_APP_CHAT_PREFIX)
                                                                                        val bundled = loadBundledMiniApp(context, appId)
                                                                                        if (bundled != null) {
                                                                                            openMiniApp = bundled
                                                                                        } else {
                                                                                            // Published through the portal, so it lives on
                                                                                            // the server rather than in assets.
                                                                                            val slug = MiniAppCatalog.remoteById(appId)?.slug
                                                                                            if (slug != null) scope.launch {
                                                                                                openMiniApp = loadRemoteMiniApp(slug)
                                                                                            }
                                                                                        }
                                                                                        return@ChatListItem
                                                                                    }
                                                                                    openChatName = c.name
                                                                                    openChatId = c.id
                                                                                    if (c.isGroup) {
                                                                                        openGroupId = c.id
                                                                                        openGroupMembers = c.participants
                                                                                        openGroupAvatar = c.avatar
                                                                                    } else {
                                                                                        openGroupId = null
                                                                                        openGroupMembers = emptyList()
                                                                                        openGroupAvatar = null
                                                                                    }
                                                                                    // A secret row is a separate
                                                                                    // conversation with the same
                                                                                    // person — opened by ITS id.
                                                                                    openSecretChatId = if (c.secret) c.id else null
                                                                                    if (!isSystemRow) {
                                                                                        unreadCounts = unreadCounts - c.name.lowercase()
                                                                                    }
                                                                                },
                                                                                onRequestDelete = {
                                                                                    if (!isSystemRow) pendingDeleteChat = c
                                                                                },
                                                                                onOpenStory = if (!isSystemRow && !c.isGroup)
                                                                                    { { viewingStoryUser = c.name } } else null
                                                                            )
                                                                        }
                                                                        // === ORDERING ===
                                                                        // No search → Notes is injected into the chat list
                                                                        // and the whole combined list is run through
                                                                        // bumpByRecency, so Notes slots into its true
                                                                        // recency position. Open Pash → Pash bumps to top,
                                                                        // Notes drops a row. Open Notes → Notes bumps back.
                                                                        // Active search → direct contact matches rank above
                                                                        // Notes (Notes still appears below them so it stays
                                                                        // reachable while you search). Gibberish queries with
                                                                        // no matches and that don't match "Notes" → empty.
                                                                        if (searchQuery.isBlank()) {
                                                                            // FOMO preview: a pile of fake unread chats up top.
                                                                            if (FomoState.enabled) {
                                                                                FomoState.fakeChats.forEach { fc ->
                                                                                    ChatListItem(
                                                                                        chat = ChatPreview(
                                                                                            id = "fomo_${fc.name}",
                                                                                            name = fc.name,
                                                                                            lastMessage = fc.message,
                                                                                            time = fc.time
                                                                                        ),
                                                                                        unreadCount = fc.unread,
                                                                                        isOnline = true,
                                                                                        onClick = {}
                                                                                    )
                                                                                }
                                                                            }
                                                                            // Mini Apps the user tapped GET on sit in the inbox
                                                                            // alongside Notes and Support, carrying the same "App"
                                                                            // tag — they are system rows, not conversations.
                                                                            // remember(): reading the manifests is asset I/O plus a
                                                                            // JSON parse, and the inbox recomposes constantly
                                                                            // (typing, presence, unread counts). Doing that per
                                                                            // frame on the main thread stalls the chat list.
                                                                            // Hoisted out of remember(): stringResource is
                                                                            // @Composable, and keying on it rebuilds the rows
                                                                            // when the app language changes.
                                                                            val miniAppLabel = stringResource(R.string.store_mini_app)
                                                                            // openMiniApp: re-read when an app closes, so the
                                                                            // one just used moves up with the recent chats.
                                                                            val appRows = remember(installedMiniApps, miniAppLabel, openMiniApp) {
                                                                                installedMiniApps.mapNotNull { id ->
                                                                                    MiniAppCatalog.byId(context, id)?.let { e ->
                                                                                        ChatPreview(
                                                                                            id = MINI_APP_CHAT_PREFIX + e.id,
                                                                                            name = e.name,
                                                                                            lastMessage = e.tagline.ifBlank { miniAppLabel },
                                                                                            time = "",
                                                                                            isVerified = true,
                                                                                            // Sorts like a chat's last message: when it was got or last opened.
                                                                                            lastTimestamp = MiniAppCatalog.lastUsed(context, e.id)
                                                                                        )
                                                                                    }
                                                                                }
                                                                            }
                                                                            val appChats = appRows.filter {
                                                                                searchQuery.isBlank() || it.name.contains(searchQuery, true)
                                                                            }
                                                                            // The build pushed from the editor sits above the
                                                                            // installed apps — it is the one being worked on.
                                                                            val debugApp = DebugMiniAppStore.app
                                                                            val debugChats = if (
                                                                                debugApp != null &&
                                                                                (searchQuery.isBlank() ||
                                                                                    debugApp.name.contains(searchQuery, true))
                                                                            ) {
                                                                                listOf(
                                                                                    ChatPreview(
                                                                                        id = DEBUG_MINI_APP_CHAT_ID,
                                                                                        name = debugApp.name,
                                                                                        lastMessage = DebugMiniAppStore.tagline
                                                                                            .ifBlank { miniAppLabel },
                                                                                        time = "",
                                                                                        isVerified = false
                                                                                    )
                                                                                )
                                                                            } else emptyList()
                                                                            val combined =
                                                                                listOf(notesChat, supportChat) + debugChats + appChats + filtered
                                                                            // Starred chats ride at the top, keeping their
                                                                            // relative recency order - pinning one must not
                                                                            // scramble everything below it. Sorted HERE and
                                                                            // not inside bumpByRecency because that helper
                                                                            // also runs from coroutines, where reading a
                                                                            // snapshot subscribes nothing to later changes.
                                                                            val favIds = ChatOrganizer.favorites
                                                                            val ordered = bumpByRecency(combined).let { rows ->
                                                                                if (favIds.isEmpty()) rows
                                                                                else rows.sortedByDescending { it.id in favIds }
                                                                            }
                                                                            // Two ways into the Archived section, and they
                                                                            // compose: the user filed this chat there by hand
                                                                            // (long-press, then Archive), or "Archive read
                                                                            // chats" swept it there for having nothing unread.
                                                                            // Wanting attention = Notes, unread Support, or any
                                                                            // chat carrying an unread count.
                                                                            val wantsAttention: (ChatPreview) -> Boolean = { row ->
                                                                                row.id == NotesStore.NOTES_CHAT_ID ||
                                                                                    // An app has no unread messages to wait on, so
                                                                                    // "Archive read chats" would always sweep it away.
                                                                                    row.id.startsWith(MINI_APP_CHAT_PREFIX) ||
                                                                                    (row.id == SUPPORT_CHAT_ID && SupportChatState.unread) ||
                                                                                    (row.id != SUPPORT_CHAT_ID && (unreadCounts[row.name.lowercase()] ?: 0) > 0)
                                                                            }
                                                                            val filedAway = ChatOrganizer.archived
                                                                            val (archived, active) = ordered.partition { row ->
                                                                                row.id in filedAway ||
                                                                                    (ChatSettings.archiveReadChats && !wantsAttention(row))
                                                                            }
                                                                            // A folder other than Main shows only its own chats,
                                                                            // archived or not — the folder IS the filter.
                                                                            val folder = ChatOrganizer.folders.firstOrNull { folderKey(it) == currentMode }
                                                                            val inFolder: ((ChatPreview) -> Boolean)? = when {
                                                                                currentMode == FOLDER_UNREAD -> { row ->
                                                                                    row.id != NotesStore.NOTES_CHAT_ID && wantsAttention(row)
                                                                                }
                                                                                currentMode == FOLDER_FAVORITE -> { row -> row.id in favIds }
                                                                                folder != null -> { row ->
                                                                                    !row.isGroup && row.name.lowercase() in folder.members
                                                                                }
                                                                                else -> null
                                                                            }
                                                                            if (inFolder != null) {
                                                                                val rows = ordered.filter(inFolder)
                                                                                if (rows.isEmpty()) {
                                                                                    Text(
                                                                                        when {
                                                                                            currentMode == FOLDER_UNREAD -> "You’re all caught up."
                                                                                            currentMode == FOLDER_FAVORITE -> "No favorites yet. Long-press a chat and tap Favorite."
                                                                                            else -> "No chats with these people yet. Long-press the folder to change who’s in it."
                                                                                        },
                                                                                        color = AppTheme.textSecondary,
                                                                                        fontSize = 15.sp,
                                                                                        fontFamily = SFFontFamily,
                                                                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 56.dp)
                                                                                    )
                                                                                } else rows.forEach { renderRow(it) }
                                                                            } else {
                                                                            active.forEach { renderRow(it) }
                                                                            if (archived.isNotEmpty()) {
                                                                                ArchivedSectionHeader(
                                                                                    count = archived.size,
                                                                                    expanded = archivedExpanded,
                                                                                    onToggle = { archivedExpanded = !archivedExpanded }
                                                                                )
                                                                                if (archivedExpanded) archived.forEach { renderRow(it) }
                                                                            }
                                                                            }
                                                                        } else {
                                                                            filtered.forEach { renderRow(it) }
                                                                            val notesMatches = NotesStore.NOTES_CHAT_NAME
                                                                                .contains(searchQuery, ignoreCase = true)
                                                                            val supportMatches = SUPPORT_CHAT_NAME
                                                                                .contains(searchQuery, ignoreCase = true)
                                                                            if (filtered.isNotEmpty() || notesMatches) {
                                                                                renderRow(notesChat)
                                                                            }
                                                                            if (filtered.isNotEmpty() || supportMatches) {
                                                                                renderRow(supportChat)
                                                                            }
                                                                        }
                                                                    }
                                                                }
                                                            } else {
                                                                Column {
                                                                    if (requests.isEmpty()) {
                                                                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                                                            Text(stringResource(R.string.chats_no_requests), color = AppTheme.textPrimary.copy(0.3f))
                                                                        }
                                                                    } else {
                                                                        requests.forEach { req ->
                                                                            RequestItem(
                                                                                request = req,
                                                                                onAccept = {
                                                                                    scope.launch {
                                                                                        // Strip "req_" prefix if present so the server gets the bare chatId
                                                                                        val rawId = if (req.id.startsWith("req_")) req.id.substring(4) else req.id
                                                                                        val success = NetworkModule.acceptChat(rawId)
                                                                                        if (success) {
                                                                                            NetworkModule.getChats(user.username).let { fetched ->
                            if (fetched.isNotEmpty()) {
                                chats = bumpByRecency(fetched)
                                ChatCache.saveChats(context, user.username, fetched)
                            }
                        }
                                                                                            requests = NetworkModule.getRequests(user.username)
                                                                                            openChatName = req.sender
                                                                                            openChatId = rawId
                                                                                        }
                                                                                    }
                                                                                },
                                                                                onClick = {
                                                                                    openChatName = req.sender
                                                                                    openChatId = req.id
                                                                                }
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            if (landscape) LandscapePageTitle(stringResource(R.string.chats_title))
                                            }
                                        }
                                        1 -> { // Contacts
                                            ContactsPage(
                                                backdrop = masterBackdrop,
                                                bannerSpace = bannerSpace,
                                                deviceContacts = deviceContacts,
                                                hasContactPermission = hasContactPermission,
                                                onRequestPermission = {
                                                    contactPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                                                },
                                                onCreate = {
                                                    editingContact = null
                                                    prefillContact = null
                                                    showContactSheet = true
                                                },
                                                onEdit = { c ->
                                                    editingContact = c
                                                    prefillContact = null
                                                    showContactSheet = true
                                                },
                                                onImport = { prefill ->
                                                    editingContact = null
                                                    prefillContact = prefill
                                                    showContactSheet = true
                                                },
                                                onOpenChat = { username ->
                                                    scope.launch {
                                                        // Resolve the Alline account and open the DM.
                                                        val u = NetworkModule.searchUser(username).user
                                                        if (u != null) {
                                                            openGroupId = null
                                                            openGroupMembers = emptyList()
                                                            openGroupAvatar = null
                                                            openChatName = u.username
                                                            openChatId = u.id
                                                            selectedTab = 0
                                                        } else {
                                                            android.widget.Toast.makeText(
                                                                context,
                                                                "@$username isn't on Alline",
                                                                android.widget.Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                },
                                                onOpenStory = { username -> viewingStoryUser = username }
                                            )
                                        }
                                        2 -> { // Discover
                                            // Open a space we already belong to (or just joined):
                                            // pull fresh details, surface it in the inbox, and jump
                                            // into the thread on the Chats tab.
                                            val openSpace: (String) -> Unit = { groupId ->
                                                scope.launch {
                                                    val group = NetworkModule.getGroupDetails(groupId)
                                                    if (group != null) {
                                                        NetworkModule.getChats(user.username).let { fetched ->
                            if (fetched.isNotEmpty()) {
                                chats = bumpByRecency(fetched)
                                ChatCache.saveChats(context, user.username, fetched)
                            }
                        }
                                                        openChatName = group.name
                                                        openChatId = group.id
                                                        openGroupId = group.id
                                                        openGroupMembers = group.participants
                                                        openGroupAvatar = group.avatar
                                                        selectedTab = 0 // Return to Chats
                                                    }
                                                }
                                            }
                                            DiscoverPage(
                                                backdrop = masterBackdrop,
                                                bannerSpace = bannerSpace,
                                                onCreateType = { type -> groupCreateType = type },
                                                onOpenSpace = openSpace,
                                                onOpenMiniApp = { appId ->
                                                    openMiniApp = openAnyMiniApp(context, appId, scope) { openMiniApp = it }
                                                },
                                                onShowMiniApp = { appId -> miniAppDetail = appId },
                                                installedApps = installedMiniApps,
                                                onGetMiniApp = { appId ->
                                                    // "GET" adds it to the inbox as an App row,
                                                    // the way Notes and Support already appear.
                                                    MiniAppCatalog.install(context, appId)
                                                    installedMiniApps = MiniAppCatalog.installed(context)
                                                },
                                                onJoinSpace = { space, onDone ->
                                                    scope.launch {
                                                        val code = space.inviteCode
                                                        val joined = if (code != null) NetworkModule.joinGroupByCode(code) else null
                                                        if (joined != null && joined.pending) {
                                                            android.widget.Toast.makeText(
                                                                context,
                                                                "Request sent — the owner will review it",
                                                                android.widget.Toast.LENGTH_LONG
                                                            ).show()
                                                        } else if (joined != null) {
                                                            NetworkModule.getChats(user.username).let { fetched ->
                            if (fetched.isNotEmpty()) {
                                chats = bumpByRecency(fetched)
                                ChatCache.saveChats(context, user.username, fetched)
                            }
                        }
                                                            openChatName = joined.name
                                                            openChatId = joined.id
                                                            openGroupId = joined.id
                                                            openGroupMembers = joined.participants
                                                            openGroupAvatar = joined.avatar
                                                            selectedTab = 0
                                                        } else {
                                                            android.widget.Toast.makeText(
                                                                context,
                                                                "Couldn't join this community",
                                                                android.widget.Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                        onDone()
                                                    }
                                                }
                                            )
                                        }
                                        3 -> { // Settings
                                            // Animate between the root list and any sub-page:
                                            // sub-page rides in from the right, the list parks
                                            // slightly left under it; reverse on back.
                                            AnimatedContent(
                                                targetState = settingsRoute,
                                                transitionSpec = {
                                                    val anim = tween<IntOffset>(300, easing = FastOutSlowInEasing)
                                                    if (targetState != null) {
                                                        (slideInHorizontally(anim) { it } + fadeIn(tween(300))) togetherWith
                                                            (slideOutHorizontally(anim) { -it / 4 } + fadeOut(tween(300)))
                                                    } else {
                                                        (slideInHorizontally(anim) { -it / 4 } + fadeIn(tween(300))) togetherWith
                                                            (slideOutHorizontally(anim) { it } + fadeOut(tween(300)))
                                                    }
                                                },
                                                label = "SettingsRoute"
                                            ) { route ->
                                                when (route) {
                                                    null -> SettingsView(
                                                        user = user,
                                                        onOpen = { settingsRoute = it }
                                                    )
                                                    "account" -> AccountScreen(
                                                        user = user,
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        onOpenPlus = {
                                                            plusReturn = "account"
                                                            settingsRoute = "alline_plus"
                                                        },
                                                        onOpenField = { field ->
                                                            if (field == "User ID") {
                                                                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                                                    as android.content.ClipboardManager
                                                                cm.setPrimaryClip(
                                                                    android.content.ClipData.newPlainText("Alline user ID", user.id)
                                                                )
                                                                android.widget.Toast.makeText(
                                                                    context, "User ID copied", android.widget.Toast.LENGTH_SHORT
                                                                ).show()
                                                            } else settingsRoute = "field:$field"
                                                        },
                                                        onSwitchAccount = onSwitchAccount,
                                                        onAddAccount = onAddAccount
                                                    )
                                                    "alline_plus" -> AllinePlusScreen(
                                                        onBack = { settingsRoute = plusReturn },
                                                        masterBackdrop = masterBackdrop,
                                                        username = user.username
                                                    )
                                                    "devices" -> DevicesScreen(onBack = { settingsRoute = null }, masterBackdrop = masterBackdrop)
                                                    "software_update" -> SoftwareUpdateScreen(onBack = { settingsRoute = null }, masterBackdrop = masterBackdrop)
                                                    "sessions" -> SessionsScreen(onBack = { settingsRoute = null }, masterBackdrop = masterBackdrop)
                                                    "change_password" -> ChangePasswordScreen(onBack = { settingsRoute = null }, masterBackdrop = masterBackdrop)
                                                    "tests" -> TestsScreen(onBack = { settingsRoute = null }, masterBackdrop = masterBackdrop)
                                                    // Chat Settings — the one page backed by the
                                                    // real, persistent ChatSettings store.
                                                    "chat" -> SettingsDetailScreen(
                                                        route = "chat",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = ChatSettings.toggleSeed(),
                                                        onToggleChanged = { t, v ->
                                                            if (t != ChatSettings.TITLE_INCOGNITO) ChatSettings.setToggle(t, v)
                                                            // A Plus perk: without Plus the switch opens the Plus page
                                                            // instead, and the page reseeds it off on the way back.
                                                            else if (v && !PlusState.active) { plusReturn = "chat"; settingsRoute = "alline_plus" }
                                                            else {
                                                                ChatSettings.setToggle(t, v)
                                                                scope.launch {
                                                                    val err = NetworkModule.setIncognito(v)
                                                                    if (err != null) {
                                                                        ChatSettings.setToggle(t, !v)
                                                                        android.widget.Toast.makeText(context, "Couldn't change Incognito texting", android.widget.Toast.LENGTH_SHORT).show()
                                                                    }
                                                                }
                                                            }
                                                        },
                                                        seedSliders = ChatSettings.sliderSeed(),
                                                        onSliderChanged = { t, v -> ChatSettings.setSlider(t, v) },
                                                        onNavClick = {
                                                            when (it) {
                                                                ChatSettings.TITLE_WALLPAPER -> { wallpaperReturn = "chat"; settingsRoute = "chat_wallpaper" }
                                                                "Paid messages" -> settingsRoute = "paid_messages"
                                                                "Footer" -> settingsRoute = "footer"
                                                            }
                                                        },
                                                        valueOverrides = mapOf(ChatSettings.TITLE_WALLPAPER to ChatSettings.wallpaperLabel())
                                                    )
                                                    "footer" -> FooterSettingsScreen(
                                                        onBack = { settingsRoute = "chat" },
                                                        masterBackdrop = masterBackdrop
                                                    )
                                                    "paid_messages" -> PaidMessagesScreen(
                                                        onBack = { settingsRoute = "chat" },
                                                        masterBackdrop = masterBackdrop,
                                                        onOpenPlus = { plusReturn = "paid_messages"; settingsRoute = "alline_plus" }
                                                    )
                                                    "sparks" -> SparksScreen(
                                                        onBack = { settingsRoute = null },
                                                        masterBackdrop = masterBackdrop
                                                    )
                                                    "chat_wallpaper" -> WallpaperPickerScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = wallpaperReturn }
                                                    )
                                                    "accent_color" -> AccentColorScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "personalization" }
                                                    )
                                                    "plus_badge" -> PlusBadgeScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "personalization" },
                                                        displayName = user.username
                                                    )
                                                    "screen_time" -> ScreenTimeScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "age" },
                                                        onAdd = { kind, target ->
                                                            screenTimeTarget = target
                                                            settingsRoute = if (kind == "schedule") "st_schedule" else "st_manual"
                                                        }
                                                    )
                                                    "st_schedule" -> ScreenTimeScheduleScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        target = screenTimeTarget,
                                                        onDone = { settingsRoute = "screen_time" }
                                                    )
                                                    "st_manual" -> ScreenTimeManualScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        target = screenTimeTarget,
                                                        onDone = { settingsRoute = "screen_time" }
                                                    )
                                                    "add_child" -> AddChildAccountScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "age" },
                                                        onDone = { settingsRoute = "age" }
                                                    )
                                                    "quiet_hours" -> QuietHoursScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "notifications" },
                                                        onAdd = { settingsRoute = "quiet_add" }
                                                    )
                                                    "quiet_add" -> QuietHoursAddScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onDone = { settingsRoute = "quiet_hours" }
                                                    )
                                                    // Notifications — backed by the persistent
                                                    // NotificationSettings store (gates real alerts).
                                                    "notifications" -> SettingsDetailScreen(
                                                        route = "notifications",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = NotificationSettings.toggleSeed(),
                                                        onToggleChanged = { t, v ->
                                                            NotificationSettings.setToggle(t, v)
                                                            // Channel-governed toggles → recreate channel so it applies.
                                                            if (NotificationSettings.affectsChannel(t)) Notifications.rebuildChannels(context)
                                                        },
                                                        onNavClick = { t ->
                                                            when (t) {
                                                                // Sound rows open the SYSTEM ringtone picker —
                                                                // already "another page", just not one of ours.
                                                                "Notification sound" -> launchRingtonePicker("sound")
                                                                "Ringtone" -> launchRingtonePicker("ringtone")
                                                                "Quiet hours schedule" -> settingsRoute = "quiet_hours"
                                                                else -> if (hasSettingsOptions(t)) {
                                                                    settingsRoute = "pick:notifications:$t"
                                                                }
                                                            }
                                                        },
                                                        valueOverrides = mapOf(
                                                            "Alert Style" to NotificationSettings.alertStyle,
                                                            "Show Previews" to NotificationSettings.showPreviews,
                                                            "Notification sound" to NotificationSettings.soundTitle,
                                                            "Ringtone" to NotificationSettings.ringtoneTitle,
                                                            "Quiet hours schedule" to NotificationSettings.quietLabel()
                                                        )
                                                    )
                                                    // Age Restrictions — real age assurance via the
                                                    // Play Age Signals API (see AgeVerification.kt).
                                                    "age" -> SettingsDetailScreen(
                                                        route = "age",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = mapOf(
                                                            "Show 18+ content" to AgeVerification.show18
                                                        ),
                                                        onToggleChanged = { t, v ->
                                                            if (t == "Show 18+ content") {
                                                                // The store refuses without a verdict, so a
                                                                // flipped switch on an unverified account
                                                                // silently stays off — say why.
                                                                AgeVerification.chooseShow18(v)
                                                                if (v && !AgeVerification.verified) {
                                                                    android.widget.Toast.makeText(
                                                                        context,
                                                                        "Verify your age first",
                                                                        android.widget.Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                            }
                                                        },
                                                        onNavClick = { t ->
                                                            when (t) {
                                                                "Verify with Google Play" -> {
                                                                    val act = context as? android.app.Activity
                                                                    if (act == null) {
                                                                        android.widget.Toast.makeText(
                                                                            context, "Unavailable here",
                                                                            android.widget.Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    } else scope.launch {
                                                                        val msg = when (AgeVerification.requestPlatformSignal(act)) {
                                                                            AgeVerification.Outcome.RESOLVED ->
                                                                                if (AgeVerification.verified) "Verified — you're 18 or over"
                                                                                else "Google Play reports you're under 18"
                                                                            AgeVerification.Outcome.DECLINED ->
                                                                                "You chose not to share your age"
                                                                            AgeVerification.Outcome.NOT_PLAY_INSTALL ->
                                                                                "This build wasn't installed from Google Play, so Play " +
                                                                                    "won't share an age band. Install from Play to verify."
                                                                            AgeVerification.Outcome.NEEDS_PLAY_STORE ->
                                                                                "Verify your age in the Play Store, then try again"
                                                                            AgeVerification.Outcome.UNAVAILABLE ->
                                                                                AgeVerification.lastError
                                                                                    ?: "Play age signals aren't available on this device"
                                                                        }
                                                                        android.widget.Toast.makeText(
                                                                            context, msg, android.widget.Toast.LENGTH_LONG
                                                                        ).show()
                                                                    }
                                                                }
                                                                "+ Add a child account" -> settingsRoute = "add_child"
                                                                "Screen time limit" -> settingsRoute = "screen_time"
                                                                "Simulate 18+ signal" -> scope.launch {
                                                                    val ok = AgeVerification.simulateAdultSignal()
                                                                    android.widget.Toast.makeText(
                                                                        context,
                                                                        if (ok) "Simulated 18+ — covers should lift"
                                                                        else "Couldn't reach the server",
                                                                        android.widget.Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                                "Remove verification" -> scope.launch {
                                                                    AgeVerification.apply(NetworkModule.ageReset())
                                                                    android.widget.Toast.makeText(
                                                                        context, "Age verification removed",
                                                                        android.widget.Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                                else -> {
                                                                    // Family rows are titled "@handle" /
                                                                    // "Supervised by @handle"; tapping one
                                                                    // removes that link from either side.
                                                                    val handle = t.substringAfter('@', "")
                                                                    if (handle.isNotBlank()) scope.launch {
                                                                        NetworkModule.familyUnlink(handle)
                                                                        FamilyState.refresh()
                                                                    } else if (hasSettingsOptions(t)) {
                                                                        settingsRoute = "pick:age:$t"
                                                                    }
                                                                }
                                                            }
                                                        },
                                                        valueOverrides = mapOf(
                                                            "Age status" to when {
                                                                !AgeVerification.verified -> "Unverified"
                                                                AgeVerification.method == "card" -> "18+ · Alline Plus card"
                                                                AgeVerification.method == "platform" -> "18+ · Google Play"
                                                                else -> "18+ · " + AgeVerification.method
                                                            }
                                                        )
                                                    )
                                                    // Battery — every control backed by the real
                                                    // BatterySettings store (see that file for what
                                                    // each one actually changes).
                                                    "battery" -> SettingsDetailScreen(
                                                        route = "battery",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = BatterySettings.toggleSeed(),
                                                        onToggleChanged = { t, v ->
                                                            BatterySettings.setToggle(t, v)
                                                            // Background gates decide whether the
                                                            // foreground service should exist at all.
                                                            if (t == BatterySettings.TITLE_BG_SYNC ||
                                                                t == BatterySettings.TITLE_BG_CALLS
                                                            ) {
                                                                if (BatterySettings.serviceWanted) {
                                                                    MessagingService.start(context, user.id, user.username)
                                                                } else {
                                                                    MessagingService.stop(context)
                                                                }
                                                            }
                                                        },
                                                        seedSliders = BatterySettings.sliderSeed(),
                                                        onSliderChanged = { t, v -> BatterySettings.setSlider(t, v) },
                                                        onNavClick = { t ->
                                                            when (t) {
                                                                BatterySettings.TITLE_BREAKDOWN -> settingsRoute = "battery_usage"
                                                                // These two leave our app for the OS /
                                                                // OEM screens that own the setting.
                                                                BatterySettings.TITLE_OPTIMIZATION ->
                                                                    OemKeepAlive.requestBatteryOptimizationDisable(context)
                                                                BatterySettings.TITLE_AUTOSTART ->
                                                                    OemKeepAlive.openAutoStartSettings(context)
                                                            }
                                                        },
                                                        valueOverrides = mapOf(
                                                            BatterySettings.TITLE_USAGE to BatterySettings.usageLabel(),
                                                            BatterySettings.TITLE_BG_USAGE to BatterySettings.backgroundLabel(),
                                                            BatterySettings.TITLE_BREAKDOWN to BatterySettings.levelLabel(),
                                                            BatterySettings.TITLE_OPTIMIZATION to
                                                                BatterySettings.optimizationLabel(context),
                                                            BatterySettings.TITLE_AUTOSTART to OemKeepAlive.oemLabel()
                                                        )
                                                    )
                                                    "battery_usage" -> BatteryUsageScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "battery" }
                                                    )
                                                    // Personalization — Appearance (theme), Accent Color,
                                                    // Chat Wallpaper, Bubble Style, Text size, and the
                                                    // Larger emoji / Increase contrast / Reduce motion
                                                    // toggles are all backed for real (AppTheme).
                                                    "personalization" -> SettingsDetailScreen(
                                                        route = "personalization",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = mapOf(
                                                            "Larger emoji" to AppTheme.largerEmoji,
                                                            "Bold text" to AppTheme.boldText,
                                                            "Increase contrast" to AppTheme.increaseContrast,
                                                            "Reduce motion" to AppTheme.reduceMotion
                                                        ),
                                                        onToggleChanged = { t, v -> AppTheme.setPersonalToggle(t, v) },
                                                        seedSliders = mapOf(
                                                            "Text size" to ChatSettings.messageTextSize,
                                                            "Corner radius" to AppTheme.bubbleRadius
                                                        ) + GlassSettings.sliderSeed(),
                                                        onSliderChanged = { t, v ->
                                                            when {
                                                                t == "Text size" -> ChatSettings.setSlider(ChatSettings.TITLE_TEXTSIZE, v)
                                                                t == "Corner radius" -> AppTheme.applyBubbleRadius(v)
                                                                GlassSettings.isTuning(t) -> GlassSettings.setSlider(t, v)
                                                            }
                                                        },
                                                        onNavClick = { t ->
                                                            when (t) {
                                                                GlassSettings.RESET -> GlassSettings.reset()
                                                                GlassSettings.COMPONENT, GlassSettings.FLOATING, GlassSettings.FLAT -> GlassSettings.setComponent(t)
                                                                "Plus" -> settingsRoute = "plus_badge"
                                                                "Accent Color" -> settingsRoute = "accent_color"
                                                                "Chat Wallpaper" -> { wallpaperReturn = "personalization"; settingsRoute = "chat_wallpaper" }
                                                                // Appearance / Bubble Style / Font used to cycle in
                                                                // place under a chevron; they now slide to a picker
                                                                // page like every other chevron row.
                                                                else -> if (hasSettingsOptions(t)) {
                                                                    settingsRoute = "pick:personalization:$t"
                                                                }
                                                            }
                                                        },
                                                        valueOverrides = mapOf(
                                                            "Appearance" to if (AppTheme.dark) "Dark" else "Light",
                                                            "Accent Color" to AppTheme.accentName(),
                                                            "Chat Wallpaper" to ChatSettings.wallpaperLabel(),
                                                            "Bubble Style" to AppTheme.bubbleStyle,
                                                            "Font" to AppTheme.fontChoice
                                                        )
                                                    )
                                                    // Privacy — the "Security alerts" section (Notify
                                                    // my devices when opened + schedule + silence) is
                                                    // backed for real by DeviceAlerts; the rest of the
                                                    // page's controls stay cosmetic (unknown keys no-op).
                                                    "privacy" -> SettingsDetailScreen(
                                                        route = "privacy",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        // Security-alerts section is DeviceAlerts;
                                                        // several other controls map to real stores
                                                        // (typing, link previews, App Lock, screenshots).
                                                        seedToggles = DeviceAlerts.toggleSeed() +
                                                            PrivacySettings.localToggleSeed() + mapOf(
                                                            "Typing indicators" to ChatSettings.typingIndicators,
                                                            "Disable link previews" to !ChatSettings.linkPreviews,
                                                            PrivacySettings.TITLE_APP_LOCK to AppLock.enabled,
                                                            PrivacySettings.TITLE_SILENCE_UNKNOWN to PrivacySettings.prefs.silenceUnknown
                                                        ),
                                                        onToggleChanged = { t, v ->
                                                            when (t) {
                                                                "Typing indicators" -> ChatSettings.setToggle(ChatSettings.TITLE_TYPING, v)
                                                                "Disable link previews" -> ChatSettings.setToggle(ChatSettings.TITLE_LINK, !v)
                                                                PrivacySettings.TITLE_APP_LOCK -> {
                                                                    // No lock screen enrolled → the gate could never
                                                                    // open. Say so instead of silently enabling it.
                                                                    if (v && !AppLock.available(context)) {
                                                                        android.widget.Toast.makeText(
                                                                            context,
                                                                            "Set up a screen lock or fingerprint first",
                                                                            android.widget.Toast.LENGTH_LONG
                                                                        ).show()
                                                                    } else AppLock.setEnabled(context, v)
                                                                }
                                                                PrivacySettings.TITLE_SILENCE_UNKNOWN -> scope.launch {
                                                                    if (!PrivacySettings.setSilenceUnknown(v)) {
                                                                        android.widget.Toast.makeText(
                                                                            context, "Couldn't save — check your connection",
                                                                            android.widget.Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                }
                                                                PrivacySettings.TITLE_BLOCK_SS,
                                                                PrivacySettings.TITLE_HIDE_RECENTS,
                                                                PrivacySettings.TITLE_INCOGNITO_KB,
                                                                PrivacySettings.TITLE_RELAY_CALLS,
                                                                PrivacySettings.TITLE_KEY_ALERTS ->
                                                                    PrivacySettings.setLocalToggle(t, v)
                                                                else -> DeviceAlerts.setToggle(t, v)
                                                            }
                                                        },
                                                        onNavClick = { t ->
                                                            when (t) {
                                                                DeviceAlerts.TITLE_HOURS -> settingsRoute = "active_hours"
                                                                DeviceAlerts.TITLE_SILENCE -> settingsRoute = "silence_alerts"
                                                                PrivacySettings.TITLE_BLOCKED -> settingsRoute = "blocked"
                                                                // Device codes ARE the security code — comparing them
                                                                // with a contact is what the Devices page already does.
                                                                PrivacySettings.TITLE_VERIFY -> settingsRoute = "devices"
                                                                PrivacySettings.TITLE_LAST_SEEN,
                                                                PrivacySettings.TITLE_PROFILE_PHOTO,
                                                                PrivacySettings.TITLE_ABOUT,
                                                                PrivacySettings.TITLE_READ_RECEIPTS,
                                                                PrivacySettings.TITLE_AUTOLOCK ->
                                                                    settingsRoute = "pick:privacy:$t"
                                                            }
                                                        },
                                                        valueOverrides = mapOf(
                                                            DeviceAlerts.TITLE_HOURS to DeviceAlerts.hoursLabel(),
                                                            DeviceAlerts.TITLE_SILENCE to DeviceAlerts.silenceLabel(),
                                                            PrivacySettings.TITLE_LAST_SEEN to PrivacySettings.prefs.lastSeen,
                                                            PrivacySettings.TITLE_PROFILE_PHOTO to PrivacySettings.prefs.profilePhoto,
                                                            PrivacySettings.TITLE_ABOUT to PrivacySettings.prefs.about,
                                                            PrivacySettings.TITLE_READ_RECEIPTS to PrivacySettings.prefs.readReceipts,
                                                            PrivacySettings.TITLE_AUTOLOCK to PrivacySettings.autoLockLabel()
                                                        )
                                                    )
                                                    // Security — account, encryption, App Lock and
                                                    // sessions. Maximum encryption is gated behind
                                                    // biometrics + password (MaxEncryptionDialog).
                                                    "security" -> SettingsDetailScreen(
                                                        route = "security",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = SecuritySettings.toggleSeed() + mapOf(
                                                            PrivacySettings.TITLE_APP_LOCK to AppLock.enabled,
                                                            PrivacySettings.TITLE_BLOCK_SS to PrivacySettings.blockScreenshots,
                                                            SecuritySettings.TITLE_LOGIN_ALERTS to DeviceAlerts.enabled
                                                        ),
                                                        onToggleChanged = { t, v ->
                                                            when (t) {
                                                                SecuritySettings.TITLE_MAX_ENC -> {
                                                                    // Never applied straight from the switch —
                                                                    // the dialog owns the whole flow and only
                                                                    // the server's answer flips the store.
                                                                    if (!SecuritySettings.maxEncryptionAvailable) {
                                                                        android.widget.Toast.makeText(
                                                                            context,
                                                                            "Needs Android 9 or newer",
                                                                            android.widget.Toast.LENGTH_LONG
                                                                        ).show()
                                                                    } else maxEncryptionPrompt = v
                                                                }
                                                                PrivacySettings.TITLE_APP_LOCK -> {
                                                                    if (v && !AppLock.available(context)) {
                                                                        android.widget.Toast.makeText(
                                                                            context,
                                                                            "Set up a screen lock or fingerprint first",
                                                                            android.widget.Toast.LENGTH_LONG
                                                                        ).show()
                                                                    } else AppLock.setEnabled(context, v)
                                                                }
                                                                PrivacySettings.TITLE_BLOCK_SS ->
                                                                    PrivacySettings.setScreenshotBlock(v)
                                                                SecuritySettings.TITLE_LOGIN_ALERTS ->
                                                                    DeviceAlerts.setToggle(DeviceAlerts.TITLE_ENABLED, v)
                                                                else -> SecuritySettings.setToggle(t, v)
                                                            }
                                                        },
                                                        onNavClick = { t ->
                                                            when (t) {
                                                                SecuritySettings.TITLE_CHANGE_PW -> settingsRoute = "change_password"
                                                                SecuritySettings.TITLE_RECOVERY_EMAIL -> settingsRoute = "field:Email"
                                                                SecuritySettings.TITLE_ENCRYPTION_KEYS,
                                                                SecuritySettings.TITLE_LINKED_DEVICES -> settingsRoute = "devices"
                                                                SecuritySettings.TITLE_ACTIVE_SESSIONS -> settingsRoute = "sessions"
                                                                SecuritySettings.TITLE_CHECKUP -> settingsRoute = "security_checkup"
                                                                PrivacySettings.TITLE_AUTOLOCK ->
                                                                    settingsRoute = "pick:security:${PrivacySettings.TITLE_AUTOLOCK}"
                                                            }
                                                        },
                                                        valueOverrides = mapOf(
                                                            SecuritySettings.TITLE_RECOVERY_EMAIL to (user.email?.takeIf { it.isNotBlank() } ?: "Not set"),
                                                            PrivacySettings.TITLE_AUTOLOCK to PrivacySettings.autoLockLabel(),
                                                            "Encryption" to if (SecuritySettings.maxEncryption)
                                                                "Maximum (cascade)" else "End-to-end"
                                                        )
                                                    )
                                                    "security_checkup" -> SecurityCheckupScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "security" },
                                                        onOpen = { settingsRoute = it }
                                                    )
                                                    // Media Controlling — every control backed by
                                                    // MediaSettings and read by the real players.
                                                    "media" -> SettingsDetailScreen(
                                                        route = "media",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = MediaSettings.toggleSeed(),
                                                        onToggleChanged = { t, v -> MediaSettings.setToggle(t, v) },
                                                        seedSliders = MediaSettings.sliderSeed(),
                                                        onSliderChanged = { t, v -> MediaSettings.setSlider(t, v) }
                                                    )
                                                    "blocked" -> BlockedContactsScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "privacy" }
                                                    )
                                                    "active_hours" -> ActiveHoursScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "privacy" }
                                                    )
                                                    "silence_alerts" -> SilenceAlertsScreen(
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = "privacy" }
                                                    )
                                                    // Data & Storage — "Manage Storage" opens the real
                                                    // 10 GB per-account quota manager (usage bar, Auto
                                                    // Clean with accept, per-file delete).
                                                    "storage" -> {
                                                        // Live figures: cloud usage from /storage, on-device cache
                                                        // from the filesystem, traffic from DataSettings' counters.
                                                        // Nothing on this page is a placeholder.
                                                        var storageInfo by remember { mutableStateOf<NetworkModule.StorageInfo?>(null) }
                                                        var cacheBytes by remember { mutableStateOf(DataSettings.cacheBytes()) }
                                                        var refreshTick by remember { mutableStateOf(0) }
                                                        val ctx = LocalContext.current
                                                        LaunchedEffect(refreshTick) {
                                                            storageInfo = NetworkModule.getStorage()
                                                            cacheBytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DataSettings.cacheBytes() }
                                                        }
                                                        fun bytesOf(vararg kinds: String): Long =
                                                            storageInfo?.items.orEmpty()
                                                                .filter { it.kind in kinds }
                                                                .sumOf { it.bytes }

                                                        SettingsDetailScreen(
                                                            route = "storage",
                                                            masterBackdrop = masterBackdrop,
                                                            onBack = { settingsRoute = null },
                                                            seedToggles = DataSettings.toggleSeed(),
                                                            onToggleChanged = { t, v -> DataSettings.setToggle(t, v) },
                                                            onNavClick = { t ->
                                                                when (t) {
                                                                    "Manage Storage" -> settingsRoute = "manage_storage"
                                                                    "Clear Cache" -> {
                                                                        val freed = DataSettings.clearCache()
                                                                        cacheBytes = DataSettings.cacheBytes()
                                                                        android.widget.Toast.makeText(
                                                                            ctx,
                                                                            if (freed > 0) "Freed ${formatBytes(freed)}"
                                                                            else "Cache is already empty",
                                                                            android.widget.Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                    "Reset statistics" -> {
                                                                        DataSettings.resetTraffic()
                                                                        refreshTick++
                                                                        android.widget.Toast.makeText(
                                                                            ctx, "Network statistics reset",
                                                                            android.widget.Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                }
                                                            },
                                                            valueOverrides = mapOf(
                                                                "Total used" to (storageInfo?.let { formatBytes(it.used) } ?: "…"),
                                                                "Remaining" to (storageInfo?.let {
                                                                    formatBytes((it.quota - it.used).coerceAtLeast(0L))
                                                                } ?: "…"),
                                                                "Clear Cache" to formatBytes(cacheBytes),
                                                                "Photos" to formatBytes(bytesOf("image")),
                                                                "Videos" to formatBytes(bytesOf("video")),
                                                                "Voice Messages" to formatBytes(bytesOf("audio")),
                                                                "Files & Documents" to formatBytes(bytesOf("file")),
                                                                "Data sent" to formatBytes(DataSettings.bytesSent),
                                                                "Data received" to formatBytes(DataSettings.bytesReceived)
                                                            )
                                                        )
                                                    }
                                                    "manage_storage" -> ManageStorageScreen(
                                                        onBack = { settingsRoute = "storage" },
                                                        masterBackdrop = masterBackdrop,
                                                        onUpgrade = {
                                                            plusReturn = "manage_storage"
                                                            settingsRoute = "alline_plus"
                                                        }
                                                    )
                                                    // Calls & Video — every control backed by CallSettings.
                                                    // The multi-choice rows cycle on tap, like Appearance
                                                    // and Bubble Style elsewhere in Settings.
                                                    "calls" -> SettingsDetailScreen(
                                                        route = "calls",
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        seedToggles = CallSettings.toggleSeed(),
                                                        onToggleChanged = { t, v -> CallSettings.setToggle(t, v) },
                                                        onNavClick = { t ->
                                                            if (hasSettingsOptions(t)) settingsRoute = "pick:calls:$t"
                                                        },
                                                        valueOverrides = mapOf(
                                                            CallSettings.TITLE_WHO to CallSettings.whoCanCall,
                                                            CallSettings.TITLE_OUT to CallSettings.audioOutput,
                                                            CallSettings.TITLE_CAM to CallSettings.defaultCamera,
                                                            CallSettings.TITLE_QUALITY to CallSettings.videoQuality,
                                                            CallSettings.TITLE_RING to CallSettings.ringtone
                                                        )
                                                    )
                                                    // "pick:<parent>:<row title>" — the generic option
                                                    // picker every chevron row slides to. Routed here so
                                                    // it inherits the same page-slide animation.
                                                    // "field:<name>" — the single-field editors the
                                                    // Account rows slide to.
                                                    else -> if (route != null && route.startsWith("field:")) {
                                                        when (route.removePrefix("field:")) {
                                                            "Email" -> AccountFieldEditScreen(
                                                                title = "Email",
                                                                label = "Email address",
                                                                initial = accountEmail,
                                                                placeholder = "you@example.com",
                                                                keyboard = androidx.compose.ui.text.input.KeyboardType.Email,
                                                                footnote = "Used to sign in and to reach you about your account. " +
                                                                    "Leave empty to remove it.",
                                                                onSave = { NetworkModule.setEmail(it) },
                                                                onSaved = { accountEmail = it },
                                                                onBack = { settingsRoute = "account" }
                                                            )
                                                            "Phone" -> AccountFieldEditScreen(
                                                                title = "Phone",
                                                                label = "Phone number",
                                                                initial = accountPhone,
                                                                placeholder = "+374 00 000000",
                                                                keyboard = androidx.compose.ui.text.input.KeyboardType.Phone,
                                                                footnote = "Lets people who have your number find you. " +
                                                                    "Leave empty to remove it.",
                                                                onSave = { NetworkModule.setPhone(it) },
                                                                onSaved = { accountPhone = it },
                                                                onBack = { settingsRoute = "account" }
                                                            )
                                                            "Username" -> AccountFieldEditScreen(
                                                                title = "Username",
                                                                label = "Username",
                                                                initial = user.username,
                                                                placeholder = "username",
                                                                footnote = "Changing your username can only be done " +
                                                                    "occasionally, and your old link stops working.",
                                                                prefixText = "u.allinechat.com/",
                                                                // Mirrors the server's rule exactly, so the client can
                                                                // never accept something the server will reject.
                                                                validate = { v ->
                                                                    val lc = v.lowercase()
                                                                    when {
                                                                        v.isEmpty() -> null
                                                                        lc.length < 3 -> "At least 3 characters"
                                                                        lc.length > 64 -> "At most 64 characters"
                                                                        !lc.matches(Regex("^[a-z0-9_.-]+$")) -> {
                                                                            val bad = lc.filterNot {
                                                                                it.isLetterOrDigit() || it == '_' || it == '.' || it == '-'
                                                                            }.toSet().joinToString(" ")
                                                                            "Not allowed: $bad — use letters, digits, _ . -"
                                                                        }
                                                                        else -> null
                                                                    }
                                                                },
                                                                checkAvailability = { NetworkModule.usernameAvailable(it) },
                                                                onSave = { NetworkModule.changeUsername(it) },
                                                                // Update identity immediately rather than waiting on the
                                                                // socket echo: every authenticated call keys off this
                                                                // name, and a stale one gets 403'd by the server.
                                                                onSaved = { newName ->
                                                                    onUsernameChanged(newName)
                                                                },
                                                                onBack = { settingsRoute = "account" }
                                                            )
                                                            else -> SettingsDetailScreen(
                                                                route = "account",
                                                                masterBackdrop = masterBackdrop,
                                                                onBack = { settingsRoute = "account" }
                                                            )
                                                        }
                                                    } else if (route != null && route.startsWith("pick:")) {
                                                        val parts = route.split(":", limit = 3)
                                                        val parent = parts.getOrNull(1) ?: "personalization"
                                                        val rowTitle = parts.getOrNull(2).orEmpty()
                                                        val spec = settingsOptionsFor(rowTitle)
                                                        SettingsOptionPicker(
                                                            title = rowTitle,
                                                            options = spec.options,
                                                            selected = spec.selected(),
                                                            subtitleFor = spec.subtitle,
                                                            onSelect = { chosen ->
                                                                spec.onSelect(chosen)
                                                                // Side effects a plain store write can't cover.
                                                                if (rowTitle == CallSettings.TITLE_WHO) {
                                                                    scope.launch { NetworkModule.setCallPrivacy(chosen) }
                                                                }
                                                                if (rowTitle == "Alert Style") {
                                                                    Notifications.rebuildChannels(context)
                                                                }
                                                            },
                                                            onBack = { settingsRoute = parent }
                                                        )
                                                    } else SettingsDetailScreen(
                                                        route = route,
                                                        masterBackdrop = masterBackdrop,
                                                        onBack = { settingsRoute = null },
                                                        // THE RULE, applied to every page that has no
                                                        // bespoke handling: a chevron row with declared
                                                        // options slides to its picker.
                                                        onNavClick = { t ->
                                                            if (hasSettingsOptions(t)) {
                                                                settingsRoute = "pick:${route.orEmpty()}:$t"
                                                            }
                                                        },
                                                        valueOverrides = genericChoiceOverrides()
                                                    )
                                                }
                                            }
                                        }
                                        4 -> { // You
                                            ProfileView(
                                                user, onLogout, masterBackdrop,
                                                refreshKey = youRefreshKey,
                                                onNewPost = { youFlow = "newpost" },
                                                onOpenSettings = { selectedTab = 3 },
                                                onOpenAccount = { selectedTab = 3; settingsRoute = "account" },
                                                onFullscreenChanged = { youPhotoFullscreen = it }
                                            )
                                        }
                                        else -> {
                                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                Text("Coming Soon", color = AppTheme.textPrimary.copy(0.3f))
                                            }
                                        }
                                    }
                                    }
                                }

                                // ═══════════════ LANDSCAPE: FOLDER RAIL (left) ═══════════════
                                // The footer's mirror: the folders as the same vertical glass
                                // bar down the left edge, "+" above it, clear of the cutout and
                                // system bars on that side.
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = landscape && selectedTab == 0,
                                    enter = slideInHorizontally { -it } + fadeIn(),
                                    exit = slideOutHorizontally { -it } + fadeOut(),
                                    modifier = Modifier.align(Alignment.CenterStart)
                                ) {
                                    FolderRail(
                                        backdrop = homeContentBackdrop,
                                        selected = viewMode,
                                        requestsCount = requests.size,
                                        unreadCount = unreadCounts.values.count { it > 0 } +
                                            (if (SupportChatState.unread) 1 else 0),
                                        onSelect = { viewMode = it },
                                        onAdd = { folderFlow = FolderFlow.Selecting(editing = null) },
                                        onEditFolder = { folderFlow = FolderFlow.Selecting(editing = it) },
                                        onRenameFolder = { folderFlow = FolderFlow.Naming(editing = it, members = it.members) },
                                        maxLength = (screenHeightDp - 72 - 56).coerceAtLeast(200).dp,
                                        modifier = Modifier
                                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                                            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
                                    )
                                }

                                // ═══════════════ LIQUID GLASS FOOTER ═══════════════
                                // Slides away while a Settings sub-page is open so the
                                // sub-page's own bottom search bar owns the bottom edge,
                                // and while the profile photo viewer is up — that one
                                // draws inside the tab content, so without this the
                                // footer would float on top of a "full-screen" viewer.
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !(selectedTab == 3 && settingsRoute != null) && !youPhotoFullscreen,
                                    enter = if (landscape) slideInHorizontally { it } + fadeIn() else slideInVertically { it } + fadeIn(),
                                    exit = if (landscape) slideOutHorizontally { it } + fadeOut() else slideOutVertically { it } + fadeOut(),
                                    modifier = Modifier.align(if (landscape) Alignment.CenterEnd else Alignment.BottomCenter)
                                ) {
                                Box(
                                    modifier = if (landscape) Modifier.fillMaxHeight() else Modifier.fillMaxWidth(),
                                    contentAlignment = if (landscape) Alignment.CenterEnd else Alignment.BottomCenter
                                ) {
                                    // Landscape: the buttons and the rail share one column down
                                    // the right edge, the buttons above the rail.
                                    val railButtons = 2 * 46 + 2 * 10
                                    // Icons only on the rail, so its tabs can be short.
                                    val railLength = (screenHeightDp - 72 - (if (selectedTab == 0) railButtons else 0))
                                        .let { val most = FooterSettings.visible.size * 54; it.coerceIn(minOf(200, most), most) }.dp
                                    Column(
                                        // an inset floating pill
                                        // Clear of the camera cutout and the system bars on whichever
                                        // side they land when the phone turns.
                                        modifier = if (landscape) Modifier
                                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
                                            .padding(end = 16.dp, top = 12.dp, bottom = 12.dp)
                                            else if (com.alline.liquidglass.GlassMaterial.flat) Modifier
                                                // Flat: a bar along the bottom edge, full width, on the
                                                // page colour with a hairline above it.
                                                .fillMaxWidth()
                                                .background(AppTheme.screenBg)
                                                .drawBehind {
                                                    drawLine(
                                                        if (AppTheme.dark) Color.White.copy(0.08f) else Color.Black.copy(0.08f),
                                                        androidx.compose.ui.geometry.Offset(0f, 0f),
                                                        androidx.compose.ui.geometry.Offset(size.width, 0f),
                                                        strokeWidth = 1.dp.toPx()
                                                    )
                                                }
                                                .navigationBarsPadding()
                                                .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
                                            else Modifier
                                                .padding(bottom = 32.dp, start = 20.dp, end = 20.dp)
                                                .widthIn(max = 340.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        if (landscape && selectedTab == 0) {
                                            GlassIconButton(
                                                onClick = { isSearching = true },
                                                backdrop = homeContentBackdrop,
                                                icon = ImageVector.vectorResource(R.drawable.ios_search),
                                                contentDescription = null,
                                                size = 46.dp,
                                                iconSize = 22.dp
                                            )
                                        }
                                        val tabs = listOf(
                                            // Labels only — the selected tab is tracked by index,
                                            // so translating these changes nothing but the text.
                                            Triple(stringResource(R.string.tab_chats), AppIcons.ChatsTab, AppIcons.ChatsTabFill),
                                            Triple(stringResource(R.string.tab_contacts), AppIcons.ContactsTab, AppIcons.ContactsTabFill),
                                            Triple(stringResource(R.string.tab_discover), AppIcons.Globe, AppIcons.Globe),
                                            Triple(stringResource(R.string.tab_settings), AppIcons.SettingsTab, AppIcons.SettingsTabFill),
                                            Triple(stringResource(R.string.tab_you), null, null)
                                        )

                                        // Chat Settings → Footer: which tabs, in what order. Tabs
                                        // keep their ids; the footer maps positions to ids.
                                        val shownTabs = FooterSettings.visible
                                        LiquidBottomTabs(
                                            selectedTabIndex = { shownTabs.indexOf(selectedTab).coerceIn(0, shownTabs.lastIndex) },
                                            onTabSelected = { selectedTab = shownTabs[it] },
                                            // Sample the captured tab content so the glass
                                            // refracts the inbox behind it (not masterBackdrop,
                                            // which the footer lives inside).
                                            backdrop = homeContentBackdrop,
                                            tabsCount = shownTabs.size,
                                            modifier = if (landscape) Modifier.height(railLength) else Modifier,
                                            vertical = landscape,
                                        ) {
                                            // Unselected tabs read white in dark mode, grey in light.
                                            val unselected = if (AppTheme.dark) Color.White else Color(0xFF8E8E93)
                                            shownTabs.forEach { index ->
                                                val (label, icon, iconFill) = tabs[index]
                                                val isSelected = selectedTab == index
                                                LiquidBottomTab(onClick = { selectedTab = index }) {
                                                    Box(contentAlignment = Alignment.TopEnd) {
                                                        if (icon != null) {
                                                            Icon(
                                                                // Selected tab fills in + turns blue as the glass
                                                                // indicator lands on it.
                                                                imageVector = if (isSelected && iconFill != null) iconFill else icon,
                                                                contentDescription = label,
                                                                tint = if (isSelected) AppTheme.accent else unselected,
                                                                modifier = Modifier.size(if (com.alline.liquidglass.GlassMaterial.flat) 27.dp else 24.dp)
                                                            )
                                                        } else {
                                                            Box(
                                                                modifier = Modifier
                                                                    // Tracks the icon size above: the avatar circle
                                                                    // has to read as the same weight as its
                                                                    // neighbours or the last tab looks undersized.
                                                                    .size(26.dp)
                                                                    .clip(CircleShape)
                                                                    .background(if (isSelected) AppTheme.accent.copy(0.1f) else unselected.copy(0.2f)),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Text(
                                                                    user.username.take(1).uppercase(),
                                                                    color = if (isSelected) AppTheme.accent else unselected,
                                                                    fontSize = 11.sp,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                        // App Update: a "1" on Settings while an update waits.
                                                        if (index == 3 && AppUpdates.hasUpdate) {
                                                            FomoBadge(count = 1, modifier = Modifier.offset(x = 12.dp, y = (-8).dp))
                                                        } else
                                                        // FOMO preview: unread badge floating over the icon.
                                                        if (FomoState.enabled) {
                                                            val n = FomoState.tabBadges.getOrElse(index) { 0 }
                                                            if (n > 0) {
                                                                FomoBadge(
                                                                    count = n,
                                                                    modifier = Modifier.offset(x = 12.dp, y = (-8).dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                    // The landscape rail is icons only.
                                                    if (!landscape) Text(
                                                        label,
                                                        fontSize = 10.sp,
                                                        color = if (isSelected) AppTheme.accent else unselected,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }
                                    }

                                }
                                }
                            }
                        }
                    }
                }
            }

            // The chat page, sliding over it.
            shownChat?.let { snap ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = slide.value
                            alpha = if (chatPrimer) 1f / 255f else 1f
                            translationX = if (chatPrimer) 0f else (1f - p) * size.width
                            // Very round on its leading edge while it moves; square at rest.
                            // All four corners alike ON PURPOSE: Android clips a uniform
                            // rounded rect in hardware, but a left-only one is a path
                            // clip — a full-screen offscreen layer allocated EVERY frame
                            // (the trace showed ~5 GPU image allocations per frame of the
                            // slide). The right corners are past the screen edge while
                            // it slides, so they are never seen.
                            if (p < 0.999f) {
                                shape = RoundedCornerShape(44.dp)
                                clip = true
                            } else {
                                shape = RectangleShape
                                clip = false
                            }
                        }
                        // Touches never fall through to the Chats page underneath.
                        .pointerInput(Unit) { }
                ) {
                // Route the synthetic Notes chat into its own local-only
                // screen — no socket, no calls, no presence.
                if (snap.id == NotesStore.NOTES_CHAT_ID) {
                    NotesChatScreen(
                        user = user,
                        masterBackdrop = masterBackdrop,
                        onBack = {
                            openChatId = null
                            openChatName = ""
                        }
                    )
                } else if (snap.id == SUPPORT_CHAT_ID) {
                    // Same idea — the support conversation isn't a real chat
                    // peer, so it skips ChatScreen's E2E/socket/call machinery
                    // entirely and talks straight to /support/chat/*.
                    SupportChatScreen(
                        masterBackdrop = masterBackdrop,
                        onBack = {
                            openChatId = null
                            openChatName = ""
                        },
                        onMessageSent = {
                            recentPeers = listOf(SUPPORT_CHAT_NAME) +
                                recentPeers.filter { !it.equals(SUPPORT_CHAT_NAME, ignoreCase = true) }
                        }
                    )
                } else {
                    ChatScreen(
                        user = user,
                        recipient = snap.name,
                        groupId = snap.groupId,
                        groupName = if (snap.groupId != null) snap.name else null,
                        groupAvatar = snap.groupAvatar,
                        groupMembers = snap.groupMembers,
                        secretChatId = snap.secretId,
                        masterBackdrop = masterBackdrop,
                        openInfoOnEntry = snap.showingInfo,
                        // Seeded from the inbox payload so the info menu and the
                        // pull gesture know the timer before any fetch lands.
                        initialDisappearingTtlMs = chats
                            .firstOrNull { it.id == snap.id }?.disappearingTtlMs ?: 0L,
                        onBack = {
                            openChatId = null
                            openSecretChatId = null
                            openChatShowingInfo = false
                            // Reset the name too — otherwise the unread-badge guard
                            // ("don't bump when this chat is open") keeps treating
                            // the just-closed chat as open and never re-arms.
                            openChatName = ""
                            openGroupId = null
                            openGroupMembers = emptyList()
                            openGroupAvatar = null
                        },
                        // Groups call through the SFU (GroupCall.kt); 1:1 stays direct.
                        onStartCall = {
                            if (snap.groupId == null) onStartCall(snap.name)
                            else GroupCalls.start(snap.groupId, snap.name, snap.groupAvatar, video = true)
                        },
                        onStartVoiceCall = {
                            if (snap.groupId == null) onStartVoiceCall(snap.name)
                            else GroupCalls.start(snap.groupId, snap.name, snap.groupAvatar, video = false)
                        },
                        onMessageSent = { peer -> bumpRecipient(peer) },
                        onMessageOwner = { owner ->
                            // Channel bar "Chat" → open a private 1:1 with the owner.
                            scope.launch {
                                val u = NetworkModule.searchUser(owner).user
                                if (u != null) {
                                    openGroupId = null
                                    openGroupMembers = emptyList()
                                    openGroupAvatar = null
                                    openChatName = u.username
                                    openChatId = u.id
                                }
                            }
                        }
                    )
                }
                }
            }
        }

        // === INCOMING SHARE FORWARD PICKER ===
        // Text or media shared TO Alline from another app lands in
        // ShareIntentBus via MainActivity. We pop ForwardSheet so the user
        // can pick a destination chat. Sending uses the socket's existing
        // `send_message` event — for media we upload first and emit the
        // matching [IMAGE] / [VIDEO] payload.
        val pendingPayload = ShareIntentBus.pending
        if (pendingPayload != null) {
            val previewText = when (pendingPayload) {
                is ShareIntentBus.Payload.Text -> pendingPayload.text
                is ShareIntentBus.Payload.Media -> "Shared ${if (pendingPayload.mimeType.startsWith("video/")) "video" else "image"}"
            }
            val sendToRecipient: (String) -> Unit = sendTo@ { recipient ->
                val s = socket
                if (s == null || !s.connected()) {
                    android.widget.Toast.makeText(
                        context,
                        "Not connected — couldn't share",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    ShareIntentBus.clear()
                    return@sendTo
                }
                // E2E: fetch the destination peer's trusted device set + our
                // own trusted set and wrap the payload via the multi-device
                // [E2E2] format before emit. OS share entries arrive outside
                // any open chat, so we fetch on demand. Plaintext fallback
                // when neither side has any keys on file yet.
                when (val p = pendingPayload) {
                    is ShareIntentBus.Payload.Text -> {
                        scope.launch {
                            val peerDevs = TrustedDeviceKeysCache.getAll(context, recipient)
                            val ownDevs = TrustedDeviceKeysCache.getAll(context, user.username)
                            val payload = if (peerDevs.isEmpty() && ownDevs.isEmpty()) {
                                p.text
                            } else runCatching {
                                E2EEncrypt.encryptForDevices(
                                    plaintext = p.text,
                                    recipientDevices = peerDevs.map { it.deviceId to it.publicKey },
                                    ownDevices = ownDevs.map { it.deviceId to it.publicKey }
                                )
                            }.getOrDefault(p.text)
                            s.emit("send_message", org.json.JSONObject().apply {
                                put("sender", user.username)
                                put("recipient", recipient)
                                put("text", payload)
                            })
                            android.widget.Toast.makeText(
                                context,
                                "Shared to $recipient",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            ShareIntentBus.clear()
                        }
                    }
                    is ShareIntentBus.Payload.Media -> {
                        // Hand off to a coroutine — we need to read the URI,
                        // upload bytes, and only then emit the message event.
                        scope.launch {
                            android.widget.Toast.makeText(
                                context,
                                "Uploading shared media…",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            val uploaded = uploadSharedMedia(context, p.uri, p.mimeType)
                            if (uploaded != null) {
                                val peerDevs = TrustedDeviceKeysCache.getAll(context, recipient)
                                val ownDevs = TrustedDeviceKeysCache.getAll(context, user.username)
                                val payload = if (peerDevs.isEmpty() && ownDevs.isEmpty()) {
                                    uploaded
                                } else runCatching {
                                    E2EEncrypt.encryptForDevices(
                                        plaintext = uploaded,
                                        recipientDevices = peerDevs.map { it.deviceId to it.publicKey },
                                        ownDevices = ownDevs.map { it.deviceId to it.publicKey }
                                    )
                                }.getOrDefault(uploaded)
                                s.emit("send_message", org.json.JSONObject().apply {
                                    put("sender", user.username)
                                    put("recipient", recipient)
                                    put("text", payload)
                                })
                                android.widget.Toast.makeText(
                                    context,
                                    "Shared to $recipient",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                android.widget.Toast.makeText(
                                    context,
                                    "Upload failed",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            ShareIntentBus.clear()
                        }
                    }
                    else -> {
                        // Exhaustive check for null or unexpected types
                        ShareIntentBus.clear()
                    }
                }
            }
            ForwardSheet(
                messageText = previewText,
                chats = chats,
                masterBackdrop = masterBackdrop,
                onDismiss = { ShareIntentBus.clear() },
                onForwardToChat = { target -> sendToRecipient(target.name) },
                onForwardToSelf = { sendToRecipient(user.username) }
            )
        }

        // === LONG-PRESS PEEK ===
        // The lifted row, its conversation preview and its action menu. Mounted
        // at HomeScreen scope so it can float above the tab bar, and OUTSIDE
        // the AnimatedContent that the peek blurs - blurring an ancestor of the
        // overlay would blur the overlay too.
        // === CHAT FOLDERS: select contacts → name the folder ===
        when (val flow = folderFlow) {
            is FolderFlow.Selecting -> {
                val me = user.username.lowercase()
                val candidates = remember(chats, ContactStore.contacts) {
                    (ContactStore.contacts.map { it.username } + chats.filter { !it.isGroup && !it.secret }.map { it.name })
                        .map { it.trim().lowercase() }
                        .filter { it.isNotBlank() && it != me }
                        .distinct()
                        .map { FolderCandidate(it, ContactStore.displayName(it)) }
                        .sortedBy { it.name.lowercase() }
                }
                SelectContactsSheet(
                    candidates = candidates,
                    initial = flow.editing?.members ?: emptySet(),
                    masterBackdrop = masterBackdrop,
                    onClose = { folderFlow = null },
                    onNext = { picked ->
                        if (flow.editing != null) {
                            ChatOrganizer.setFolderMembers(flow.editing.id, picked)
                            folderFlow = null
                        } else {
                            folderFlow = FolderFlow.Naming(editing = null, members = picked)
                        }
                    },
                )
            }
            is FolderFlow.Naming -> {
                val density = LocalDensity.current
                NameFolderOverlay(
                    stripTop = if (landscape) 96.dp else with(density) { folderStripTop.toDp() },
                    initialName = flow.editing?.name ?: "",
                    onDone = { name ->
                        if (flow.editing != null) {
                            ChatOrganizer.renameFolder(flow.editing.id, name)
                        } else {
                            val id = ChatOrganizer.createFolder(name, flow.members)
                            viewMode = "folder:$id"
                        }
                        folderFlow = null
                    },
                    onCancel = { folderFlow = null },
                )
            }
            null -> Unit
        }

        chatPeek.target?.let { peeked ->
            val row = peeked.chat
            // Mute is keyed the way the rest of the app keys it: a group by its
            // id, a person by their username. Getting this wrong would show
            // "Mute" on an already-silenced chat.
            val muteKey = if (row.isGroup) row.id else row.name
            ChatPeekOverlay(
                controller = chatPeek,
                account = user.username,
                archived = ChatOrganizer.isArchived(row.id),
                favorite = ChatOrganizer.isFavorite(row.id),
                muted = MuteStore.isMuted(context, muteKey),
                // Cached bodies are stored as written - encrypted. tryDecryptAny
                // is the right tool here because a preview has no sender field
                // to say which half of the envelope to open, so it tries both.
                decrypt = { body ->
                    if (E2EEncrypt.isEncrypted(body))
                        E2EEncrypt.tryDecryptAny(body, peekDeviceId, peekPrivKey)
                            ?: context.getString(R.string.chats_encrypted_message)
                    else body
                },
                onOpen = {
                    openChatName = row.name
                    openChatId = row.id
                    if (row.isGroup) {
                        openGroupId = row.id
                        openGroupMembers = row.participants
                        openGroupAvatar = row.avatar
                    } else {
                        openGroupId = null
                        openGroupMembers = emptyList()
                        openGroupAvatar = null
                    }
                    openSecretChatId = if (row.secret) row.id else null
                    unreadCounts = unreadCounts - row.name.lowercase()
                },
                onArchive = {
                    ChatOrganizer.setArchived(row.id, !ChatOrganizer.isArchived(row.id))
                    // Deliberately NOT touching archivedExpanded. The count on
                    // the Archived header is the feedback that the row landed
                    // somewhere; springing the whole section open on every
                    // archive would undo the tidying the user just asked for.
                },
                onEdit = {
                    if (row.isGroup) {
                        // A group has no address-book entry: its name and photo
                        // are edited on the group info page, so Edit opens the
                        // conversation already showing it.
                        openChatShowingInfo = true
                        openChatName = row.name
                        openChatId = row.id
                        openGroupId = row.id
                        openGroupMembers = row.participants
                        openGroupAvatar = row.avatar
                        openSecretChatId = null
                    } else {
                        val saved = ContactStore.forUsername(row.name)
                        if (saved != null) {
                            editingContact = saved
                            prefillContact = null
                        } else {
                            // Not in the address book yet - open the sheet as a
                            // NEW contact seeded from what the inbox knows, so
                            // Edit still does something useful the first time.
                            editingContact = null
                            prefillContact = Contact(
                                id = "",
                                name = row.name,
                                username = row.name,
                                avatar = row.avatar
                            )
                        }
                        showContactSheet = true
                    }
                },
                onFavorite = {
                    ChatOrganizer.setFavorite(row.id, !ChatOrganizer.isFavorite(row.id))
                },
                onMute = {
                    if (MuteStore.isMuted(context, muteKey)) {
                        MuteStore.unmute(context, muteKey)
                        scope.launch { NetworkModule.setChatMuted(muteKey, false) }
                    } else {
                        // Muting asks for how long, the same sheet the chat
                        // screen uses. It opens after the peek has closed.
                        mutePickerFor = row
                    }
                },
                onDelete = { pendingDeleteChat = row }
            )
        }

        // Duration picker handed over by the peek's Mute action.
        mutePickerFor?.let { target ->
            val muteKey = if (target.isGroup) target.id else target.name
            MuteSheet(
                chatLabel = if (target.isGroup) target.name else ContactStore.displayName(target.name),
                masterBackdrop = masterBackdrop,
                onDismiss = { mutePickerFor = null },
                onPicked = { rule ->
                    MuteStore.mute(context, muteKey, rule)
                    // The store holds the expiry; the server only needs to know
                    // to stop pushing, so it gets a plain muted flag.
                    scope.launch { NetworkModule.setChatMuted(muteKey, true) }
                    android.widget.Toast.makeText(
                        context,
                        when {
                            rule.isRoutine -> "Muted " + rule.label + " every day"
                            rule.minutes == 0L -> "Muted"
                            else -> "Muted for " + rule.label.lowercase()
                        },
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }

        // === DELETE-CHAT CONFIRMATION ===
        // Hoisted at the top level of HomeScreen so it overlays the whole inbox
        // (including the bottom tab bar). On confirm we hit /chats/delete, drop
        // the row from the local `chats` list optimistically, and clear any
        // unread badge for that peer.
        pendingDeleteChat?.let { target ->
            DeleteChatDialog(
                chatName = target.name,
                masterBackdrop = masterBackdrop,
                isGroup = target.isGroup,
                onConfirm = { secondaryAction ->
                    pendingDeleteChat = null
                    // Optimistic local hide so the row vanishes the instant
                    // the user taps Delete — the server round-trip below
                    // catches up to it.
                    hiddenChatIds = hiddenChatIds + target.id
                    // A deleted thread has no business staying in the archive
                    // or the favourites list, where it would resurface the
                    // moment the same id came back from the server.
                    ChatOrganizer.forget(target.id)
                    chats = chats.filterNot { it.id == target.id }
                    unreadCounts = unreadCounts - target.name.lowercase()
                    recentPeers = recentPeers.filterNot { it.equals(target.name, ignoreCase = true) }
                    scope.launch {
                        if (target.isGroup) {
                            // Groups: the toggle means "Leave Group". On →
                            // remove me from the group server-side; Off → a
                            // one-sided soft delete that just hides the thread
                            // on my device while I stay a member.
                            if (secondaryAction) {
                                MuteStore.setMuted(context, target.id, false)
                                NetworkModule.leaveGroup(target.id)
                            } else {
                                NetworkModule.deleteChat(target.id, false)
                            }
                            return@launch
                        }
                        // Fetch the conversation BEFORE asking the server to
                        // delete it so we still have the message bodies to
                        // mine for media URLs. Then wipe Coil's memory + disk
                        // caches for every image/video/voice attachment in
                        // those messages — that's the "every pixel from this
                        // device" half of the delete guarantee. Without this
                        // step the bytes would linger in Coil's disk cache
                        // and re-render instantly if any other code path
                        // happened to request the same URL.
                        runCatching {
                            val msgs = NetworkModule.getMessages(user.username, target.name)
                            val urls = msgs.flatMap { MediaWipe.urlsIn(it.text) }
                            if (urls.isNotEmpty()) MediaWipe.wipeUrls(context, urls)
                        }
                        // Now ask the server to wipe. `alsoForPeer=true`
                        // triggers a real two-sided wipe + a `chat_deleted`
                        // socket event to the peer. `false` is a one-sided
                        // soft delete tagged with my username, which the
                        // server filters out of my future /chats and
                        // /messages responses.
                        NetworkModule.deleteChat(target.id, secondaryAction)
                        // Either way, this device keeps nothing of it.
                        if (!target.isGroup) {
                            runCatching { MediaWipe.wipeConversation(context, user.username, target.name, target.id) }
                        }
                    }
                },
                onDismiss = { pendingDeleteChat = null }
            )
        }

        // Story viewer — tapping a story ring anywhere opens that user's stories
        // (scales up from the tapped circle; cube-swipes between authors).
        viewingStoryUser?.let { uname ->
            UserStoriesViewer(
                username = uname,
                me = user.username,
                onDismiss = { viewingStoryUser = null }
            )
        }

        // Mini App product page — pushes in from the right and back out on exit,
        // the same navigation gesture the rest of the app uses for sub-pages.
        // Held, not derived: clearing miniAppDetail must not blank the page, or
        // AnimatedVisibility has nothing left to slide out and the exit is invisible.
        var detailEntry by remember { mutableStateOf<com.alline.chat.miniapp.MiniAppEntry?>(null) }
        LaunchedEffect(miniAppDetail) {
            miniAppDetail?.let { detailEntry = MiniAppCatalog.byId(context, it) }
        }
        AnimatedVisibility(
            visible = miniAppDetail != null,
            enter = slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(180)),
            modifier = Modifier.zIndex(118f)
        ) {
            // Held during the exit animation so the page doesn't blank out mid-slide.
            detailEntry?.let { entry ->
                val appId = entry.id
                Box(modifier = Modifier.fillMaxSize()) {
                    MiniAppDetailScreen(
                        entry = entry,
                        installed = appId in installedMiniApps,
                        onGet = {
                            MiniAppCatalog.install(context, appId)
                            installedMiniApps = MiniAppCatalog.installed(context)
                        },
                        onOpen = {
                            miniAppDetail = null
                            openMiniApp = openAnyMiniApp(context, appId, scope) { openMiniApp = it }
                        },
                        onBack = { miniAppDetail = null }
                    )
                }
            }
        }

        // Mini App itself — same push-in transition, one layer above the store page.
        AnimatedVisibility(
            visible = openMiniApp != null,
            enter = slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(180)),
            modifier = Modifier.zIndex(120f)
        ) {
            // Same reason as above: keep the last package alive through the exit.
            var shown by remember { mutableStateOf<MiniAppPackage?>(null) }
            LaunchedEffect(openMiniApp) { openMiniApp?.let { shown = it } }
            shown?.let { pkg ->
                Box(modifier = Modifier.fillMaxSize()) {
                    MiniAppScreen(
                        pkg = pkg,
                        chats = chats,
                        launchSong = miniAppLaunchSong,
                        onClose = { openMiniApp = null; miniAppLaunchSong = null }
                    )
                }
            }
        }

        // ═══════════════ "YOU" FULL-SCREEN FLOWS ═══════════════
        // Rendered as the LAST children of the root Box so they draw over
        // every tab AND the footer — nothing from the You tab can bleed
        // through. Each flow is an opaque, animated, full-screen layer with
        // its own hardware-back handling.

        // New Post — slides up from the bottom over the whole app.
        AnimatedVisibility(
            visible = youFlow == "newpost",
            enter = slideInVertically(tween(320, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(220)),
            exit = slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(180)),
            modifier = Modifier.zIndex(100f)
        ) {
            androidx.activity.compose.BackHandler { youFlow = null }
            Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
                NewPostScreen(
                    masterBackdrop = masterBackdrop,
                    onClose = { youFlow = null },
                    onPosted = { youRefreshKey++ }
                )
            }
        }

        // Story camera — fades/zooms in like a camera opening, on solid black.
        AnimatedVisibility(
            visible = youFlow == "storycam",
            enter = fadeIn(tween(240)) + scaleIn(tween(300, easing = FastOutSlowInEasing), initialScale = 1.08f),
            exit = fadeOut(tween(200)),
            modifier = Modifier.zIndex(100f)
        ) {
            androidx.activity.compose.BackHandler { youFlow = null }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                InAppCameraScreen(
                    onCapture = { uri ->
                        val isVideo = context.contentResolver.getType(uri)?.startsWith("video") == true ||
                            uri.toString().endsWith(".mp4", ignoreCase = true)
                        if (isVideo) storyVideoUri = uri else storyEditUri = uri
                        youFlow = null
                    },
                    onCancel = { youFlow = null }
                )
            }
        }

        // Story editor — sits above the camera so the capture hands off
        // seamlessly. Latches the last URI so the exit animation still has
        // content to draw while sliding away.
        var lastStoryUri by remember { mutableStateOf<android.net.Uri?>(null) }
        LaunchedEffect(storyEditUri) { storyEditUri?.let { lastStoryUri = it } }
        AnimatedVisibility(
            visible = storyEditUri != null,
            enter = fadeIn(tween(220)) + scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.94f),
            exit = fadeOut(tween(180)),
            modifier = Modifier.zIndex(101f)
        ) {
            androidx.activity.compose.BackHandler { storyEditUri = null }
            val uri = lastStoryUri
            if (uri != null) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    StoryEditorScreen(
                        photoUri = uri,
                        onClose = { storyEditUri = null },
                        onAdded = { youRefreshKey++ }
                    )
                }
            }
        }

        // Video story editor — CapCut-style timeline (trim / split / delete)
        // over the recorded clip, exporting the kept segments as the story.
        var lastVideoUri by remember { mutableStateOf<android.net.Uri?>(null) }
        LaunchedEffect(storyVideoUri) { storyVideoUri?.let { lastVideoUri = it } }
        AnimatedVisibility(
            visible = storyVideoUri != null,
            enter = fadeIn(tween(220)) + scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.94f),
            exit = fadeOut(tween(180)),
            modifier = Modifier.zIndex(101f)
        ) {
            androidx.activity.compose.BackHandler { storyVideoUri = null }
            val uri = lastVideoUri
            if (uri != null) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    VideoStoryEditor(
                        videoUri = uri,
                        onClose = { storyVideoUri = null },
                        onAdded = { youRefreshKey++ }
                    )
                }
            }
        }
    }
}

@Composable
fun SearchView(
    onBack: () -> Unit,
    contacts: List<DeviceContact>,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    masterBackdrop: GlassBackdrop,
    onUserClick: (String, String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filteredContacts = contacts.filter { it.name.contains(searchQuery, true) }
    
    // Real-time backend search
    var searchResult by remember { mutableStateOf<UserInfo?>(null) }
    var isSearchingBackend by remember { mutableStateOf(false) }

    LaunchedEffect(searchQuery) {
        if (searchQuery.length >= 3) {
            // Debounce: wait 300ms before hitting the server. New keystrokes cancel this effect.
            kotlinx.coroutines.delay(300)
            isSearchingBackend = true
            val q = searchQuery
            val result = NetworkModule.searchUser(q).user
            // Guard against out-of-order responses: only commit if the query is still current.
            if (q == searchQuery) searchResult = result
            isSearchingBackend = false
        } else {
            searchResult = null
        }
    }

    // The chrome floats OVER the list instead of sitting in a band above it, so
    // results scroll underneath. A soft shadow separates it from whatever it's
    // covering — light in dark mode, dark in light mode — rather than an opaque
    // strip the width of the screen.
    val contentBackdrop = rememberGlassBackdrop()
    val chromeShadow = if (AppTheme.dark) Color.White.copy(0.10f) else Color.Black.copy(0.16f)

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Box(modifier = Modifier.fillMaxSize().glassSource(contentBackdrop)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 118.dp, bottom = 40.dp)
            ) {
                item { Text(stringResource(R.string.contacts_alline_users), modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.accent) }

                if (isSearchingBackend) {
                    item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) } }
                } else if (searchResult != null) {
                    item {
                        ContactItem(
                            contact = DeviceContact(searchResult!!.username, "", isOnAlline = true, avatar = searchResult!!.avatar),
                            onAllineClick = { onUserClick(searchResult!!.username, searchResult!!.id) }
                        )
                    }
                } else if (searchQuery.isNotEmpty() && searchQuery.length >= 3) {
                    item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { Text(stringResource(R.string.contacts_nothing_found), color = AppTheme.textPrimary.copy(0.3f), fontSize = 14.sp) } }
                }

                item { Text(stringResource(R.string.contacts_suggested), modifier = Modifier.padding(start = 24.dp, top = 20.dp, end = 24.dp, bottom = 12.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8E8E93)) }

                if (!hasPermission) {
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.contacts_allow_access), color = AppTheme.textPrimary.copy(0.4f), fontSize = 14.sp, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(12.dp))
                            GlassButton(
                                onClick = onRequestPermission,
                                backdrop = masterBackdrop,
                                modifier = Modifier.size(120.dp, 36.dp)
                            ) { Text(stringResource(R.string.common_allow), color = LocalGlassContentColor.current, fontSize = 14.sp) }
                        }
                    }
                } else {
                    items(filteredContacts) { contact -> ContactItem(contact) }
                }
            }
        }

        // ─── Floating chrome ───
        // Same header treatment as every settings sub-page: the screen colour
        // fading to transparent, so content scrolls up and dissolves under the
        // controls instead of hitting a hard opaque edge.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop
                )
                Spacer(Modifier.width(12.dp))
                // The settings pages' search bar, verbatim — it's the one that
                // refracts properly. Height forced to the chevron's 44dp so the
                // two sit as a matched pair rather than the field towering over
                // it (the component's own default is 52dp).
                GlassSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    backdrop = contentBackdrop,
                    modifier = Modifier.weight(1f).height(44.dp),
                    placeholder = stringResource(R.string.contacts_search_placeholder),
                    accent = AppTheme.accent
                )
            }
        }
    }
}


@Composable
private fun ContactItem(contact: DeviceContact, onAllineClick: () -> Unit = {}) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable {
            if (!contact.isOnAlline) {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                    data = "sms:${contact.phone}".toUri()
                    putExtra(
                        "sms_body",
                        "I'm on Alline Chat — private, fast messaging. " +
                            "Get it here: https://allinechat.com"
                    )
                }
                context.startActivity(intent)
            } else onAllineClick()
        }.padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(name = contact.name, avatarUrl = contact.avatar, modifier = Modifier.size(46.dp), fontSize = 18.sp)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(contact.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary)
            Text(stringResource(if (contact.isOnAlline) R.string.contacts_on_alline else R.string.contacts_tap_invite), fontSize = 13.sp, color = if (contact.isOnAlline) Color(0xFF34C759) else AppTheme.accent, fontWeight = FontWeight.Medium)
        }
        Icon(if (contact.isOnAlline) AppIcons.ChevronRight else AppIcons.AddCircle, null, tint = if (contact.isOnAlline) AppTheme.textPrimary.copy(0.1f) else AppTheme.accent.copy(0.4f), modifier = Modifier.size(if (contact.isOnAlline) 20.dp else 24.dp))
    }
}

@Composable
fun SettingsView(
    user: UserInfo,
    // Navigate to a settings sub-page by route key (e.g. "chat",
    // "devices"). Rows whose route is null are inert until wired.
    onOpen: (String) -> Unit = {}
) {
    val scrollState = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            // iOS 26 large-title inset — matches the Chats header so the
            // two tabs line up exactly.
            .padding(top = 82.dp, start = 20.dp, end = 20.dp, bottom = 120.dp)
    ) {
        // Title matches the Chats screen header verbatim — 44sp SF Rounded
        // Bold with the same negative tracking — so the tabs read as one
        // design system.
        Text(
            stringResource(R.string.settings_title),
            fontSize = 39.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold,
            color = AppTheme.textPrimary,
            letterSpacing = (-1.1).sp,
            style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
            modifier = Modifier.padding(bottom = 22.dp, start = 2.dp)
        )

        SettingsAccountCard(user, onClick = { onOpen("account") })
        Spacer(Modifier.height(30.dp))

        LaunchedEffect(Unit) { SparksState.refresh() }
        SettingsGroup(
            items = listOf(
                SettingsItemSpec(SFIcons.BoltFill, "Alline Sparks", SparkGold, route = "sparks",
                    subtitle = "${formatSparks(SparksState.balance)} ${if (SparksState.balance == 1) "Spark" else "Sparks"}")
            ),
            onOpen = onOpen
        )
        Spacer(Modifier.height(26.dp))

        val pending = AppUpdates.info
        if (AppUpdates.hasUpdate && pending != null) {
            SettingsGroup(
                items = listOf(
                    SettingsItemSpec(AppIcons.Download, "App Update Available", AppTheme.accent,
                        route = "software_update", badge = 1, subtitle = AppUpdates.displayName(pending))
                ),
                onOpen = onOpen
            )
            Spacer(Modifier.height(26.dp))
        }

        // Four balanced, labeled groups of four — preferences, the
        // data/device cluster, the privacy cluster, and about/support.
        SettingsSectionLabel(stringResource(R.string.settings_section_preferences))
        SettingsGroup(
            items = listOf(
                SettingsItemSpec(SFIcons.BubbleLeftFill, "Chat Settings", Color(0xFF34C759), route = "chat"),
                SettingsItemSpec(SFIcons.BellFill, "Notifications", Color(0xFFFF3B30), route = "notifications"),
                SettingsItemSpec(SFIcons.PaintpaletteFill, "Personalization", Color(0xFFAF52DE), route = "personalization"),
                SettingsItemSpec(SFIcons.GlobeAmericasFill, "Language", Color(0xFF007AFF), route = "language"),
                SettingsItemSpec(AppIcons.Videocam, "Calls & Video", Color(0xFF30B0C7), route = "calls")
            ),
            onOpen = onOpen
        )
        Spacer(Modifier.height(26.dp))

        SettingsSectionLabel("TESTS (NEW)")
        SettingsGroup(
            items = listOf(
                SettingsItemSpec(AppIcons.AutoAwesome, "FOMO Preview", Color(0xFFFF2D55), route = "tests")
            ),
            onOpen = onOpen
        )
        Spacer(Modifier.height(26.dp))

        SettingsSectionLabel(stringResource(R.string.settings_section_data))
        SettingsGroup(
            items = listOf(
                SettingsItemSpec(SFIcons.InternaldriveFill, "Data & Storage", Color(0xFF5856D6), route = "storage"),
                SettingsItemSpec(AppIcons.PlayArrow, "Media Controlling", Color(0xFFFF9500), route = "media"),
                SettingsItemSpec(AppIcons.SignalCellular4Bar, "Mobile Data", Color(0xFF34C759), route = "mobiledata"),
                SettingsItemSpec(SFIcons.Battery100percent, "Battery", Color(0xFFFFB300), route = "battery")
            ),
            onOpen = onOpen
        )
        Spacer(Modifier.height(26.dp))

        SettingsSectionLabel(stringResource(R.string.settings_section_privacy))
        SettingsGroup(
            items = listOf(
                SettingsItemSpec(AppIcons.Lock, "Privacy", AppTheme.accent, route = "privacy"),
                SettingsItemSpec(AppIcons.Shield, "Security", Color(0xFF34C759), route = "security"),
                SettingsItemSpec(SFIcons.HandRaisedFill, "Age Restrictions", Color(0xFFFF3B30), route = "age"),
                SettingsItemSpec(AppIcons.Devices, "Devices", Color(0xFF5856D6), route = "devices"),
                SettingsItemSpec(AppIcons.Person, "Active Sessions", Color(0xFF0091FF), route = "sessions"),
                SettingsItemSpec(AppIcons.Lock, "Change Password", Color(0xFFFF9500), route = "change_password")
            ),
            onOpen = onOpen
        )
        Spacer(Modifier.height(26.dp))

        SettingsSectionLabel(stringResource(R.string.settings_section_about))
        SettingsGroup(
            items = listOf(
                SettingsItemSpec(AppIcons.Download, "App Update", Color(0xFF8E8E93), route = "software_update",
                    badge = if (AppUpdates.hasUpdate) 1 else 0),
                SettingsItemSpec(SFIcons.QuestionmarkCircleFill, "Help", AppTheme.accent, route = "help"),
                SettingsItemSpec(SFIcons.TextBubbleFill, "Feedback", Color(0xFFAF52DE), route = "feedback"),
                SettingsItemSpec(SFIcons.DocFill, "Terms of Service", Color(0xFF8E8E93), route = "terms"),
                SettingsItemSpec(SFIcons.ShieldFill, "Privacy Policy", Color(0xFF8E8E93), route = "policy")
            ),
            onOpen = onOpen
        )
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(0.4f),
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 16.dp, bottom = 9.dp)
    )
}

@Composable
private fun SettingsAccountCard(user: UserInfo, onClick: () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(AppTheme.card)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 18.dp, top = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(
            name = MyProfileState.nameOr(user.username),
            avatarUrl = MyProfileState.avatarOr(user.avatar),
            modifier = Modifier.size(60.dp),
            fontSize = 24.sp
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                MyProfileState.nameOr(user.username),
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.textPrimary,
                letterSpacing = (-0.3).sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                user.email ?: stringResource(R.string.settings_account_subtitle),
                fontSize = 13.sp,
                color = AppTheme.textPrimary.copy(0.45f)
            )
        }
        Icon(
            AppIcons.ChevronRight,
            contentDescription = null,
            tint = AppTheme.textPrimary.copy(0.22f),
            modifier = Modifier.size(22.dp)
        )
    }
}

private data class SettingsItemSpec(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val title: String,
    val iconBg: Color,
    // Sub-page route key. null = inert row (not wired yet).
    val route: String? = null,
    /** A red count before the chevron (0 = none). */
    val badge: Int = 0,
    /** Replaces the title's subtitle line, e.g. "Alline 4 Tide is available". */
    val subtitle: String? = null
)

@Composable
private fun SettingsGroup(
    items: List<SettingsItemSpec>,
    onOpen: (String) -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AppTheme.card)
            .padding(vertical = 4.dp)
    ) {
        items.forEachIndexed { index, item ->
            SettingsRow(item, onOpen)
            if (index < items.lastIndex) {
                HorizontalDivider(
                    color = Color(0xFFC6C6C8).copy(alpha = 0.45f),
                    thickness = 0.5.dp,
                    // under the titles: past the tile and its gap
                    modifier = Modifier.padding(start = 16.dp + SETTINGS_TILE + 14.dp)
                )
            }
        }
    }
}

private val SETTINGS_TILE = 38.dp

/**
 * Collapsible "Archived" header shown at the bottom of the inbox when
 * "Archive read chats" is on (Chat Settings). Tapping it expands/collapses
 * the read chats below.
 */
@Composable
private fun ArchivedSectionHeader(count: Int, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggle)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(AppIcons.Storage, contentDescription = null, tint = AppTheme.textPrimary.copy(0.4f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.chats_archived), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary.copy(0.55f))
        Spacer(Modifier.width(6.dp))
        Text("$count", fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.35f))
        Spacer(Modifier.weight(1f))
        Icon(
            AppIcons.KeyboardArrowDown,
            contentDescription = stringResource(if (expanded) R.string.chats_collapse else R.string.chats_expand),
            tint = AppTheme.textPrimary.copy(0.4f),
            modifier = Modifier.size(20.dp).rotate(if (expanded) 180f else 0f)
        )
    }
}

@Composable
private fun SettingsRow(item: SettingsItemSpec, onOpen: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.route != null) { item.route?.let(onOpen) }
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.alline.liquidglass.components.GlassIconTile(item.icon, item.iconBg, size = SETTINGS_TILE)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                // The English title is the row's identity (route lookup, saved
                // choices); only what is drawn is translated.
                SettingsLabels.tr(item.title),
                fontSize = 16.sp,
                color = AppTheme.textPrimary
            )
            if (item.subtitle != null) {
                Text(item.subtitle, fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.5f))
            }
        }
        if (item.badge > 0) {
            FomoBadge(count = item.badge, modifier = Modifier.padding(end = 6.dp))
        }
        Icon(
            AppIcons.ChevronRight,
            contentDescription = null,
            tint = AppTheme.textPrimary.copy(0.22f),
            modifier = Modifier.size(20.dp)
        )
    }
}

// ProfileView (the "You" tab) now lives in YouPage.kt.

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ChatListItem(
    chat: ChatPreview,
    unreadCount: Int = 0,
    isOnline: Boolean = false,
    isNotes: Boolean = false,
    // Same idea as isNotes — the built-in "Alline Advice" support row.
    // Kept as its own flag (matching the existing isNotes convention) rather
    // than a shared enum, so it draws its own avatar without touching Notes.
    isSupport: Boolean = false,
    // Renders a small "App" tag next to the contact name — used for the
    // built-in Notes/Support rows so the inbox makes clear they're system/app
    // entries rather than a real conversation partner.
    isApp: Boolean = false,
    isDebugApp: Boolean = false,
    // Fill painted behind the row. The list needs the opaque PAGE colour so the
    // red swipe-to-delete panel can't bleed through; the long-press peek draws
    // this same row as a lifted card and wants a card fill instead.
    surface: Color = AppTheme.screenBg,
    /** Off for a copy of the row that isn't in a list — see the peek overlay. */
    swipeToDelete: Boolean = true,
    /**
     * Long-press to peek. Receives the row's bounds in compose-root
     * coordinates so the overlay can redraw it exactly where it already sits.
     */
    onLongPress: ((androidx.compose.ui.geometry.Rect) -> Unit)? = null,
    onClick: () -> Unit,
    onRequestDelete: () -> Unit = {},
    // When non-null and the peer has an active story, tapping the avatar opens
    // their stories instead of the chat.
    onOpenStory: (() -> Unit)? = null
) {
    val density = LocalDensity.current
    // Re-read on every layout pass, so a long-press lands on where the row IS
    // — including part-way through a scroll or a swipe.
    var rowBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val revealPx = with(density) { 96.dp.toPx() }   // max reveal width
    val triggerPx = with(density) { 56.dp.toPx() }  // swipe past this → fire delete dialog
    val offsetX = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    // Lottie composition is cached at the row level; the row triggers it to
    // play once the reveal crosses ~50% so the icon kicks to life as the user
    // pulls the bubble away.
    val lottieComposition by com.airbnb.lottie.compose.rememberLottieComposition(
        com.airbnb.lottie.compose.LottieCompositionSpec.Asset("Delete.lottie")
    )
    var playLottie by remember { mutableStateOf(false) }
    val lottieProgress by com.airbnb.lottie.compose.animateLottieCompositionAsState(
        composition = lottieComposition,
        isPlaying = playLottie,
        iterations = 1,
        restartOnPlay = false
    )

    // `height(IntrinsicSize.Min)` pins the outer Box's height to the Row's
    // natural height, so the red reveal panel below can use `fillMaxHeight()`
    // and actually span the full contact row instead of collapsing.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
    ) {
        // === RED REVEAL UNDER THE ROW ===
        val absDragPx = (-offsetX.value).coerceAtLeast(0f)
        if (absDragPx > 0f) {
            val revealDp = with(density) { absDragPx.toDp() }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    // A bit of right/vertical inset so the rounded panel
                    // doesn't kiss the screen edge — reads as a floating
                    // capsule the user is dragging the row away from.
                    .padding(end = 10.dp, top = 4.dp, bottom = 4.dp)
                    .width((revealDp - 10.dp).coerceAtLeast(0.dp))
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFFFF3B30)),
                contentAlignment = Alignment.Center
            ) {
                // Lottie + label only after the bubble's been pulled far enough
                // that there's room to render them. Below that we just show the
                // red colour so the gesture still has visual feedback.
                if (absDragPx > with(density) { 40.dp.toPx() }) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        com.airbnb.lottie.compose.LottieAnimation(
                            composition = lottieComposition,
                            progress = { lottieProgress },
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            stringResource(R.string.chats_delete),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .background(surface)  // opaque page colour so the red reveal doesn't bleed through
                .onGloballyPositioned { rowBounds = it.boundsInRoot() }
                // Notes is a built-in row — no swipe-to-delete. The
                // `pointerInput` only attaches its drag gesture when this is a
                // real contact.
                .then(
                    if (isNotes || isSupport || !swipeToDelete) Modifier
                    else Modifier.pointerInput(chat.id) {
                    detectHorizontalDragGestures(
                        onDragStart = { playLottie = false },
                        onDragEnd = {
                            val crossed = -offsetX.value >= triggerPx
                            scope.launch {
                                offsetX.animateTo(
                                    0f,
                                    animationSpec = androidx.compose.animation.core.spring(
                                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                                        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                                    )
                                )
                                playLottie = false
                            }
                            if (crossed) onRequestDelete()
                        },
                        onDragCancel = {
                            scope.launch { offsetX.snapTo(0f) }
                            playLottie = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val newOffset = (offsetX.value + dragAmount)
                                .coerceIn(-revealPx, 0f)
                            scope.launch { offsetX.snapTo(newOffset) }
                            // Once the reveal is half-open, kick the lottie
                            // off (and don't re-trigger while still dragging).
                            if (!playLottie && -newOffset >= revealPx / 2f) {
                                playLottie = true
                            }
                        }
                    )
                    }
                )
                .then(
                    if (onLongPress == null)
                        Modifier.clickable(interactionSource = null, indication = null, onClick = onClick)
                    else Modifier.combinedClickable(
                        interactionSource = null,
                        indication = null,
                        onClick = onClick,
                        onLongClick = {
                            rowBounds?.let { bounds ->
                                haptics.performHapticFeedback(
                                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                                )
                                onLongPress(bounds)
                            }
                        }
                    )
                )
                .padding(horizontal = 22.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        // Avatar — Notes gets a custom blue glow + pencil glyph; real contacts
        // get the usual initial-or-photo avatar with an optional green
        // presence dot.
        Box(modifier = Modifier.size(50.dp)) {
            if (isNotes) {
                NotesAvatar(modifier = Modifier.size(50.dp))
            } else if (isSupport) {
                SupportAvatar(modifier = Modifier.size(50.dp))
            } else {
                val peerHasStory = StoryFeedState.hasStory(chat.name)
                if (peerHasStory) {
                    StoryRingAvatar(
                        name = chat.name,
                        avatarUrl = chat.avatar,
                        hasStory = true,
                        seen = !StoryFeedState.isUnseen(chat.name),
                        size = 50.dp,
                        fontSize = 17.sp,
                        onClick = onOpenStory
                    )
                } else {
                    LiquidAvatar(
                        // Initial follows the label, so a renamed contact
                        // doesn't show a letter that matches nothing on screen.
                        name = if (chat.isGroup) chat.name else ContactStore.displayName(chat.name),
                        avatarUrl = chat.avatar,
                        modifier = Modifier.size(50.dp),
                        fontSize = 17.sp
                    )
                }
                // Their status (Do Not Disturb, Sleep, a custom icon) takes the
                // dot's corner: a status is chosen on purpose, so it outranks
                // both the online dot and the Plus badge (MyStatus.kt).
                val peerStatus = if (chat.isGroup) null else PeerStatuses.of(chat.name)
                androidx.compose.animation.AnimatedContent(
                    targetState = peerStatus,
                    transitionSpec = {
                        (androidx.compose.animation.fadeIn(tween(180)) +
                            androidx.compose.animation.scaleIn(tween(180), initialScale = 0.6f)) togetherWith
                            (androidx.compose.animation.fadeOut(tween(140)) +
                                androidx.compose.animation.scaleOut(tween(140), targetScale = 0.6f))
                    },
                    modifier = Modifier.align(Alignment.BottomEnd),
                    label = "statusBadge"
                ) { s -> if (s != null) PeerStatusBadge(s) }
                // Online dot now flips through AnimatedVisibility so a
                // contact going online/offline gets a smooth fade-and-pop
                // instead of a single-frame appear/disappear. ~180ms in,
                // ~140ms out — fast enough not to feel laggy but long
                // enough that you can SEE the transition.
                androidx.compose.animation.AnimatedVisibility(
                    visible = isOnline && peerStatus == null,
                    enter = androidx.compose.animation.fadeIn(tween(180)) +
                        androidx.compose.animation.scaleIn(tween(180), initialScale = 0.6f),
                    exit = androidx.compose.animation.fadeOut(tween(140)) +
                        androidx.compose.animation.scaleOut(tween(140), targetScale = 0.6f),
                    modifier = Modifier.align(Alignment.BottomEnd)
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(AppTheme.card)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF34C759))
                    )
                }

                // Alline Plus badge on the avatar — same cut-out treatment as the
                // online dot, in the Plus gradient. It shares the bottom-right
                // corner with that dot and yields to it: presence is the more
                // perishable signal, so when a Plus peer is online you see the
                // green dot, and the ✦ returns the moment they go offline.
                //
                // Drawn as a vector (Phosphor Sparkle) rather than the "✦"
                // character: glyph ascent/descent metrics leave text visually
                // off-centre in a small circle, while an icon centres exactly.
                if (!chat.isGroup && !isOnline && peerStatus == null && PlusBadgeState.has(chat.name)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(17.dp)
                            .clip(CircleShape)
                            .background(AppTheme.card)
                            .padding(1.5.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF0062FF), Color(0xFFDD00FF))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            AppIcons.AutoAwesome,
                            contentDescription = "Alline Plus",
                            tint = Color.White,
                            modifier = Modifier.size(9.5.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        // Whatever the user called them in their own address
                        // book, falling back to the username. Only the LABEL
                        // changes — chat.name still keys routing, presence,
                        // unread counts and stories everywhere else. Notes is
                        // the app's own thread, so its label is translated
                        // rather than treated as someone's name.
                        when {
                            isNotes -> stringResource(R.string.chats_notes)
                            chat.isGroup -> chat.name
                            else -> ContactStore.displayName(chat.name)
                        },
                        fontSize = 17.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        color = AppTheme.textPrimary,
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    // Secret chat — a lock beside the name, so the list says
                    // which conversations are locked down without opening them.
                    if (chat.secret) {
                        Spacer(Modifier.width(5.dp))
                        Icon(
                            AppIcons.Lock,
                            contentDescription = "Secret chat",
                            tint = AppTheme.accent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (!chat.isGroup) PlusBadgeFor(chat.name, size = 14)
                    if (isDebugApp) {
                        // A local build, not a store app: amber rather than grey,
                        // and no verified tick — nothing has reviewed this code,
                        // so claiming otherwise would be a lie in the one place
                        // the badge exists to prevent it.
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.chats_debug_tag),
                            color = Color(0xFF8A5A00),
                            fontSize = 13.sp,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(percent = 50))
                                .background(Color(0x33FF9F0A))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    } else if (isApp) {
                        // Combined "App + verified" capsule — light grey
                        // pill carrying the "App" label and the scalloped
                        // blue verified badge together as one chip.
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(percent = 50))
                                .background(AppTheme.cardAlt)
                                .padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                stringResource(R.string.chats_app_tag),
                                color = AppTheme.textPrimary,
                                fontSize = 13.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Spacer(Modifier.width(5.dp))
                            Icon(
                                AppIcons.Verified,
                                contentDescription = null,
                                tint = AppTheme.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else if (chat.isVerified) {
                        // Standalone scalloped verified glyph — for real
                        // contacts that are verified but not "apps".
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            AppIcons.Verified,
                            contentDescription = null,
                            tint = AppTheme.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                val shownTime = remember(chat.lastTimestamp, chat.time) {
                    chatListTimeLabel(chat.lastTimestamp).ifEmpty { chat.time }
                }
                Text(shownTime, fontSize = 13.sp, color = Color(0xFF8E8E93))
            }
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Unread preview reads in SF ExtraBold + near-black for the same
                // "demands attention" weight as the contact name above. Read
                // chats stay light grey medium so the inbox glances easy.
                val hasUnread = unreadCount > 0
                Text(
                    MessageDisplay.preview(chat.lastMessage),
                    fontSize = 15.sp,
                    color = if (hasUnread) AppTheme.textPrimary else Color(0xFF8E8E93),
                    fontFamily = SFFontFamily,
                    fontWeight = if (hasUnread) FontWeight.ExtraBold else FontWeight.Normal,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                if (unreadCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                            .clip(CircleShape)
                            .background(AppTheme.accent)
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = SFFontFamily
                        )
                    }
                }
            }
        }
        }  // close Row
    }  // close outer Box
}

/**
 * Discover tab — the public community hub. Fetches the real `GET /discover`
 * directory (same data the web hub shows) and lets people browse and join
 * public groups & channels. Built to match the Chats tab's visual language:
 * iOS-26 large title, glass circle action button, folder sub-tabs (All /
 * Groups / Channels), a liquid-glass search bar, and full-width contact-style
 * rows with LiquidAvatar. The + button opens an anchored dropdown (New Group /
 * New Channel) that animates from its top-right origin with a tap-away scrim.
 *
 * Like the web hub, the directory is fetched once and filtered client-side.
 */
@Composable
fun DiscoverPage(
    backdrop: GlassBackdrop,
    bannerSpace: androidx.compose.ui.unit.Dp,
    onCreateType: (String) -> Unit,
    onOpenSpace: (String) -> Unit,
    /** Launch an installed Mini App. */
    onOpenMiniApp: (String) -> Unit,
    /** Add a Mini App to the user's chats. */
    onGetMiniApp: (String) -> Unit,
    /** Open a Mini App's product page. */
    onShowMiniApp: (String) -> Unit,
    /** Ids the user has already added — drives Get vs Open. */
    installedApps: Set<String>,
    onJoinSpace: (NetworkModule.GroupPreview, onDone: () -> Unit) -> Unit
) {
    val discoverContext = LocalContext.current
    // Re-asked when Discover opens: an app approved in review should appear
    // without waiting for an app update, and this is the screen that lists them.
    var catalogVersion by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { MiniAppCatalog.refresh(); catalogVersion++ }

    // Warm a Mini App page while the user is still deciding what to open.
    //
    // Discover is the screen Mini Apps are launched FROM, so arriving here is the
    // strongest signal available that one is about to be opened — and the user is
    // reading a list, which is exactly when there is idle time to spend. The
    // asset read happens off the main thread; the WebView itself has to be built
    // on it, because WebView requires that.
    LaunchedEffect(Unit) {
        val ctx = discoverContext.applicationContext
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.alline.chat.miniapp.MiniAppWarmup.preloadAssets(ctx)
        }
        com.alline.chat.miniapp.MiniAppWarmup.prewarm(ctx)
    }
    val miniApps = remember(catalogVersion) { MiniAppCatalog.available(discoverContext) }
    var spaces by remember { mutableStateOf<List<NetworkModule.GroupPreview>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") } // All / Groups / Channels
    // Track which space's button is mid-flight so its pill shows a spinner and
    // can't be double-fired while the join round-trips.
    var busyId by remember { mutableStateOf<String?>(null) }

    // Fetch the directory once on entry. Switching away disposes the page, so
    // returning to the Discover tab re-runs this and picks up fresh spaces.
    LaunchedEffect(Unit) {
        loading = true
        spaces = NetworkModule.getPublicGroups()
        loading = false
    }

    // Client-side filtering — folder (All/Groups/Channels) + free-text over
    // name and description, exactly like the web hub's renderCommunityList.
    val visible = remember(spaces, filter, query) {
        val ql = query.trim().lowercase()
        spaces.filter { s ->
            val kindOk = when (filter) {
                "Groups" -> !s.isChannel
                "Channels" -> s.isChannel
                else -> true
            }
            val textOk = ql.isEmpty() ||
                s.name.lowercase().contains(ql) ||
                s.description.lowercase().contains(ql)
            kindOk && textOk
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ─── Large-title header (mirrors the Chats tab) ───
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 82.dp, start = 24.dp, end = 20.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column {
                    Text(
                        stringResource(R.string.discover_title),
                        fontSize = 39.sp,
                        fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.textPrimary,
                        letterSpacing = (-1.1).sp,
                        style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                    )
                    // Filters replaced by the Communities / Mini apps sections below —
                    // the shelf itself now says what kind of thing you're looking at.
                }
                // Reserve the corner — the real "+" AppDropdown is overlaid at
                // TopEnd (below) so its expand animation doesn't reflow the header.
                Spacer(Modifier.size(46.dp))
            }

            // ─── Liquid-glass search bar ───
            GlassSearchField(
                value = query,
                onValueChange = { query = it },
                backdrop = backdrop,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 6.dp),
                placeholder = stringResource(R.string.discover_search_placeholder),
                accent = AppTheme.accent
            )

            // ─── Body: loading / empty / list ───
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when {
                    loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = AppTheme.accent)
                        }
                    }
                    visible.isEmpty() -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                AppIcons.Globe,
                                null,
                                tint = AppTheme.textPrimary.copy(0.1f),
                                modifier = Modifier.size(80.dp)
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                stringResource(
                                    if (query.isNotBlank() || filter != "All") R.string.discover_empty_search
                                    else R.string.discover_empty
                                ),
                                color = AppTheme.textPrimary.copy(0.3f),
                                fontSize = 18.sp,
                                fontFamily = SFFontFamily
                            )
                            if (query.isBlank() && filter == "All") {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Tap + to start one",
                                    color = AppTheme.textPrimary.copy(0.25f),
                                    fontSize = 14.sp,
                                    fontFamily = SFFontFamily
                                )
                            }
                        }
                    }
                    // Searching falls back to the plain vertical list: rails are for
                    // browsing, a query wants results.
                    query.isNotBlank() -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = if (bannerSpace > 0.dp) bannerSpace + 8.dp else 6.dp,
                                bottom = 130.dp
                            )
                        ) {
                            items(items = visible, key = { it.id }) { space ->
                                CommunityRow(
                                    space = space,
                                    busy = busyId == space.id,
                                    onOpen = { onOpenSpace(space.id) },
                                    onJoin = {
                                        busyId = space.id
                                        onJoinSpace(space) { busyId = null }
                                    }
                                )
                            }
                        }
                    }
                    else -> {
                        // ── The store: horizontally scrolling shelves ──
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = if (bannerSpace > 0.dp) bannerSpace + 4.dp else 2.dp,
                                bottom = 130.dp
                            )
                        ) {
                            item {
                                StoreSectionHeader(stringResource(R.string.discover_communities))
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp)
                                ) {
                                    items(items = visible, key = { it.id }) { space ->
                                        StoreCard(
                                            title = space.name,
                                            subtitle = stringResource(if (space.isChannel) R.string.discover_type_channel else R.string.discover_type_group),
                                            imageUrl = space.avatar,
                                            fallbackSeed = space.name,
                                            actionLabel = stringResource(if (space.joined) R.string.common_open else R.string.common_join),
                                            onAction = {
                                                if (space.joined) onOpenSpace(space.id)
                                                else {
                                                    busyId = space.id
                                                    onJoinSpace(space) { busyId = null }
                                                }
                                            },
                                            onClick = {
                                                if (space.joined) onOpenSpace(space.id)
                                                else {
                                                    busyId = space.id
                                                    onJoinSpace(space) { busyId = null }
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            item {
                                Spacer(Modifier.height(20.dp))
                                StoreSectionHeader(stringResource(R.string.discover_mini_apps))
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp)
                                ) {
                                    items(items = miniApps, key = { it.id }) { app ->
                                        val installed = app.id in installedApps
                                        StoreCard(
                                            title = app.name,
                                            subtitle = app.category,
                                            imageUrl = app.icon?.let { MiniAppCatalog.assetUri(it) },
                                            fallbackSeed = app.name,
                                            actionLabel = stringResource(if (installed) R.string.common_open else R.string.common_get),
                                            onAction = {
                                                if (installed) onOpenMiniApp(app.id) else onGetMiniApp(app.id)
                                            },
                                            // Tapping the card opens the product page;
                                            // only the pill installs or launches.
                                            onClick = { onShowMiniApp(app.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ─── Create "+" menu — the shared morphing AppDropdown ───
        // Overlaid at the header's reserved top-right corner so its expand
        // animation floats over the list instead of reflowing the header.
        // Same component the 3-dot menus use; we just swap the glyph to "+".
        AppDropdown(
            backdrop = backdrop,
            icon = AppIcons.Add,
            options = listOf(
                AppDropdownOption(stringResource(R.string.discover_new_group), AppIcons.GroupAdd) { onCreateType("group") },
                AppDropdownOption(stringResource(R.string.discover_new_channel), AppIcons.Notifications) { onCreateType("channel") }
            ),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 82.dp, end = 20.dp)
        )
    }
}

/**
 * Discovery row for a Mini App — same avatar + title + subtitle layout as
 * [CommunityRow], without the join pill (a Mini App is opened, never joined).
 */
@Composable
private fun MiniAppRow(
    name: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(
            name = name,
            avatarUrl = null,
            modifier = Modifier.size(54.dp),
            fontSize = 20.sp
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                name,
                fontSize = 17.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                color = AppTheme.textPrimary,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
            Spacer(Modifier.height(3.dp))
            Text(
                subtitle,
                fontSize = 15.sp,
                color = Color(0xFF8E8E93),
                fontFamily = SFFontFamily,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
        }
    }
}

/**
 * Full-width discovery row — mirrors ChatListItem's avatar + title + subtitle
 * layout. Tapping the row opens the space (preview / open); the trailing pill
 * is "Open" for spaces you've joined and "Join" otherwise, matching the web hub.
 */
@Composable
private fun CommunityRow(
    space: NetworkModule.GroupPreview,
    busy: Boolean,
    onOpen: () -> Unit,
    onJoin: () -> Unit
) {
    val n = space.memberCount
    val countLabel = if (space.isChannel)
        "$n ${if (n == 1) "subscriber" else "subscribers"}"
    else
        "$n ${if (n == 1) "member" else "members"}"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (space.joined) onOpen() else onJoin() }
            )
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(
            name = space.name,
            avatarUrl = space.avatar,
            modifier = Modifier.size(54.dp),
            fontSize = 20.sp
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    space.name,
                    fontSize = 17.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
                Spacer(Modifier.width(8.dp))
                // Type chip — grey capsule like the inbox "App" tag.
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.cardAlt)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (space.isChannel) AppIcons.Notifications else AppIcons.GroupAdd,
                        null,
                        tint = AppTheme.textPrimary.copy(0.55f),
                        modifier = Modifier.size(11.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(if (space.isChannel) R.string.discover_type_channel else R.string.discover_type_group),
                        fontSize = 11.sp,
                        color = AppTheme.textPrimary.copy(0.55f),
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                // Member/subscriber count, then the description if there is one —
                // exactly the web hub's "N members · description" meta line.
                text = if (space.description.isNotBlank()) "$countLabel · ${space.description}" else countLabel,
                fontSize = 15.sp,
                color = Color(0xFF8E8E93),
                fontFamily = SFFontFamily,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
        }
        Spacer(Modifier.width(12.dp))
        // Trailing pill — "Open" (already a member, tinted) or "Join" (accent).
        // Swaps to a spinner while a join is in flight.
        val joined = space.joined
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(
                    when {
                        busy -> AppTheme.accent.copy(0.6f)
                        joined -> AppTheme.cardAlt
                        else -> AppTheme.accent
                    }
                )
                .clickable(enabled = !busy, onClick = { if (joined) onOpen() else onJoin() })
                .padding(horizontal = 20.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            if (busy) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Text(
                    stringResource(if (joined) R.string.common_open else R.string.common_join),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (joined) AppTheme.textPrimary else Color.White,
                    fontFamily = SFFontFamily
                )
            }
        }
    }
}

/**
 * Inbox id prefix for an installed Mini App row.
 *
 * Prefixed rather than stored as a flag on [ChatPreview] because these rows never
 * reach the server — they are assembled locally from the catalogue, exactly like the
 * Notes and Support rows, and the id is how the inbox tells them apart.
 */
/**
 * Open a Mini App by id, wherever it lives.
 *
 * Bundled apps are in assets and resolve immediately; an app published through
 * dev.allinechat.com has to be fetched, which cannot return a value inline —
 * hence the callback. Returning the bundled one directly keeps the common case
 * synchronous, so a shipped app still opens without a frame of blankness.
 */
fun openAnyMiniApp(
    context: android.content.Context,
    appId: String,
    scope: kotlinx.coroutines.CoroutineScope,
    onLoaded: (MiniAppPackage?) -> Unit
): MiniAppPackage? {
    com.alline.chat.miniapp.MiniAppCatalog.touch(context, appId)
    val bundled = loadBundledMiniApp(context, appId)
    if (bundled != null) return bundled
    val slug = com.alline.chat.miniapp.MiniAppCatalog.remoteById(appId)?.slug ?: return null
    scope.launch { onLoaded(loadRemoteMiniApp(slug)) }
    return null
}

const val MINI_APP_CHAT_PREFIX = "miniapp:"

/**
 * The row for the build pushed from the VS Code extension.
 *
 * Shares the Mini App prefix so it gets the same system-row treatment (app
 * avatar, launches instead of opening a conversation), but is matched exactly
 * everywhere it must behave differently — no asset to load, and a Debug badge
 * rather than the verified App capsule.
 */
const val DEBUG_MINI_APP_CHAT_ID = MINI_APP_CHAT_PREFIX + "__debug__"

// NOTE: @Serializable must stay directly above `data class ChatPreview` — anything
// inserted between them steals the annotation, and the class silently stops being
// serializable. That fails only at runtime, as an empty inbox.
@kotlinx.serialization.Serializable
data class ChatPreview(
    val id: String,
    val name: String,
    val lastMessage: String = "",
    val time: String = "",
    val isVerified: Boolean = false,
    val avatar: String? = null,
    val status: String? = null,
    val iSentRequest: Boolean = false,
    val isGroup: Boolean = false,
    val participants: List<String> = emptyList(),
    // Server-resolved: peer is entitled AND hasn't hidden their ✦ badge.
    val plus: Boolean = false,
    /** Both sides agreed to a secret chat — drives the lock next to the name. */
    val secret: Boolean = false,
    /** Username of whoever is waiting on an answer, while a request is open. */
    val secretRequestFrom: String? = null,
    /** Disappearing-message timer for this thread, 0 when off. */
    val disappearingTtlMs: Long = 0,
    /** ISO time of the last activity. The server's [time] string is formatted
     *  in the SERVER's timezone, so the row formats this one on the device. */
    val lastTimestamp: String = ""
)

/** "9:41 AM" today, "Yesterday", "Tuesday" within the week, else "Oct 12". */
private fun chatListTimeLabel(iso: String): String {
    if (iso.isEmpty()) return ""
    val ms = runCatching {
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(iso)?.time
    }.getOrNull() ?: return ""
    val zone = java.time.ZoneId.systemDefault()
    val day = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val today = java.time.LocalDate.now(zone)
    val pattern = when {
        day == today -> "h:mm a"
        day == today.minusDays(1) -> return "Yesterday"
        day.isAfter(today.minusDays(7)) -> "EEEE"
        else -> "MMM d"
    }
    return java.text.SimpleDateFormat(pattern, java.util.Locale.US).format(java.util.Date(ms))
}

/** Now, in the ISO-8601 UTC shape the server stamps messages with. */
private fun nowIso(): String =
    java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        .format(java.util.Date())

data class DeviceContact(val name: String, val phone: String, val isOnAlline: Boolean = false, val avatar: String? = null)

fun fetchContacts(context: android.content.Context): List<DeviceContact> {
    val contacts = mutableListOf<DeviceContact>()
    val cursor = try {
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            null, null, null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )
    } catch (_: Throwable) { null }
    cursor?.use {
        val nameIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
        val phoneIndex = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
        if (nameIndex < 0 || phoneIndex < 0) return contacts
        while (it.moveToNext()) {
            val name = it.getString(nameIndex) ?: continue
            val phone = it.getString(phoneIndex) ?: continue
            contacts.add(DeviceContact(name, phone))
        }
    }
    return contacts
}

/**
 * Choices for a chevron row on a settings page, resolved by the row's title.
 *
 * Single place that knows what each `>` row offers, so the picker page stays
 * generic and no row can drift out of sync with the store behind it.
 */
data class SettingsOptionSpec(
    val options: List<String>,
    val selected: () -> String,
    val onSelect: (String) -> Unit,
    val subtitle: (String) -> String? = { null }
)

fun settingsOptionsFor(title: String): SettingsOptionSpec = when (title) {
    // Backed by a real store: picking a language has to change the app's locale,
    // not just remember a string.
    LanguageStore.SETTING_TITLE -> SettingsOptionSpec(
        options = SETTINGS_OPTIONS[title] ?: emptyList(),
        selected = { LanguageStore.currentLanguage() },
        onSelect = { LanguageStore.selectLanguage(it) }
    )
    "Appearance" -> SettingsOptionSpec(
        options = listOf("Light", "Dark"),
        selected = { if (AppTheme.dark) "Dark" else "Light" },
        onSelect = { AppTheme.setDarkMode(it == "Dark") }
    )
    "Bubble Style" -> SettingsOptionSpec(
        options = AppTheme.BUBBLE_STYLES,
        selected = { AppTheme.bubbleStyle },
        onSelect = { AppTheme.applyBubbleStyle(it) }
    )
    "Font" -> SettingsOptionSpec(
        options = AppTheme.FONT_CHOICES,
        selected = { AppTheme.fontChoice },
        onSelect = { AppTheme.applyFont(it) }
    )
    CallSettings.TITLE_OUT -> SettingsOptionSpec(
        options = CallSettings.OUTPUTS,
        selected = { CallSettings.audioOutput },
        onSelect = { CallSettings.choose(title, it) },
        subtitle = {
            when (it) {
                "Automatic" -> "Speaker for video calls, earpiece for voice"
                "Speaker" -> "Always use the loudspeaker"
                else -> "Always use the earpiece"
            }
        }
    )
    CallSettings.TITLE_CAM -> SettingsOptionSpec(
        options = CallSettings.CAMERAS,
        selected = { CallSettings.defaultCamera },
        onSelect = { CallSettings.choose(title, it) }
    )
    CallSettings.TITLE_QUALITY -> SettingsOptionSpec(
        options = CallSettings.QUALITIES,
        selected = { CallSettings.videoQuality },
        onSelect = { CallSettings.choose(title, it) },
        subtitle = {
            when (it) {
                "Auto" -> "Follow the HD video switch"
                "Low" -> "240p — lightest on data"
                "Medium" -> "480p"
                else -> "720p — best quality"
            }
        }
    )
    CallSettings.TITLE_RING -> SettingsOptionSpec(
        options = CallSettings.RINGTONES,
        selected = { CallSettings.ringtone },
        onSelect = { CallSettings.choose(title, it) }
    )
    CallSettings.TITLE_WHO -> SettingsOptionSpec(
        options = CallSettings.WHO_OPTIONS,
        selected = { CallSettings.whoCanCall },
        onSelect = { CallSettings.chooseWhoCanCall(it) },
        subtitle = {
            when (it) {
                "Everyone" -> "Anyone on Alline can call you"
                "My contacts" -> "Only people you already chat with"
                else -> "No incoming calls"
            }
        }
    )
    // Privacy audiences. Selection is written to the server (and reverted on
    // failure) — see PrivacySettings.chooseAudience.
    PrivacySettings.TITLE_LAST_SEEN,
    PrivacySettings.TITLE_PROFILE_PHOTO,
    PrivacySettings.TITLE_ABOUT,
    PrivacySettings.TITLE_READ_RECEIPTS -> SettingsOptionSpec(
        options = PrivacySettings.AUDIENCES,
        selected = { PrivacySettings.audienceFor(title) },
        onSelect = { PrivacySettings.chooseAudienceAsync(title, it) },
        subtitle = {
            when (it) {
                "Everyone" -> "Anyone on Alline"
                "Contacts" -> "Only people you already chat with"
                else -> "Nobody but you"
            }
        }
    )
    PrivacySettings.TITLE_AUTOLOCK -> SettingsOptionSpec(
        options = PrivacySettings.AUTO_LOCK_OPTIONS,
        selected = { PrivacySettings.autoLockLabel() },
        onSelect = { PrivacySettings.chooseAutoLock(it) },
        subtitle = {
            if (it == "Immediately") "Lock the moment you leave the app" else null
        }
    )
    "Alert Style" -> SettingsOptionSpec(
        options = NotificationSettings.ALERT_STYLES,
        selected = { NotificationSettings.alertStyle },
        onSelect = { NotificationSettings.chooseAlertStyle(it) }
    )
    "Show Previews" -> SettingsOptionSpec(
        options = NotificationSettings.PREVIEW_MODES,
        selected = { NotificationSettings.showPreviews },
        onSelect = { NotificationSettings.chooseShowPreviews(it) },
        subtitle = {
            when (it) {
                "Always" -> "Show message text on the lock screen"
                "When Unlocked" -> "Hide text until the phone is unlocked"
                else -> "Never show message text"
            }
        }
    )
    // THE RULE: any row declared in SETTINGS_OPTIONS automatically gets a page.
    // Rows above have a real store; these fall back to the generic one, so a
    // choice is remembered and displayed even where the behaviour behind it
    // isn't wired up yet.
    else -> SETTINGS_OPTIONS[title]?.let { opts ->
        SettingsOptionSpec(
            options = opts,
            selected = { SettingsChoices.get(title, opts.first()) },
            onSelect = { SettingsChoices.set(title, it) }
        )
    } ?: SettingsOptionSpec(emptyList(), { "" }, {})
}

/** True when [title] is an option row — i.e. tapping it should slide to a page
 *  of choices. Used to give every settings page the same behaviour without
 *  enumerating rows at each call site. */
fun hasSettingsOptions(title: String): Boolean =
    settingsOptionsFor(title).options.isNotEmpty()

/** Trailing values for every generic option row on [route]'s page, so the row
 *  shows the user's actual choice rather than the hardcoded placeholder. */
fun genericChoiceOverrides(): Map<String, String> =
    SETTINGS_OPTIONS.mapValues { (title, opts) -> SettingsChoices.get(title, opts.first()) }

/**
 * What the inbox shows before there's anything in it. "No chats yet" is a dead
 * end; this offers the two threads that always exist (Notes, Support) and then
 * the two things that actually fill an inbox — people already here, and people
 * worth inviting.
 */
@Composable
private fun EmptyInboxView(
    deviceContacts: List<DeviceContact>,
    onOpenNotes: () -> Unit,
    onOpenSupport: () -> Unit,
    onMessage: (String) -> Unit,
    onInvite: (DeviceContact) -> Unit
) {
    val onAlline = deviceContacts.filter { it.isOnAlline }
    val toInvite = deviceContacts.filterNot { it.isOnAlline }
    Column(modifier = Modifier.fillMaxWidth()) {
        // Notes and Support use the inbox's own row, so an empty inbox looks
        // like an inbox with two threads in it — not a different screen.
        ChatListItem(
            chat = ChatPreview(
                id = NotesStore.NOTES_CHAT_ID,
                name = NotesStore.NOTES_CHAT_NAME,
                lastMessage = stringResource(R.string.chats_notes_subtitle),
                isVerified = true
            ),
            isNotes = true,
            onClick = onOpenNotes
        )
        ChatListItem(
            chat = ChatPreview(
                id = SUPPORT_CHAT_ID,
                name = SUPPORT_CHAT_NAME,
                lastMessage = stringResource(R.string.chats_support_subtitle),
                isVerified = true
            ),
            isSupport = true,
            onClick = onOpenSupport
        )

        if (onAlline.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.chats_contacts_on_alline),
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp,
                modifier = Modifier.padding(start = 26.dp, bottom = 6.dp)
            )
            // The Contacts tab's own row — same avatar, same two lines, same
            // trailing glyph. No cards, no boxes.
            onAlline.take(20).forEach { c ->
                ContactItem(contact = c, onAllineClick = { onMessage(c.name) })
            }
        }

        if (toInvite.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.chats_invite_contacts),
                fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = AppTheme.textPrimary.copy(0.45f),
                modifier = Modifier.padding(start = 26.dp, bottom = 6.dp)
            )
            toInvite.take(30).forEach { c -> ContactItem(contact = c) }
        }
        Spacer(Modifier.height(120.dp))
    }
}


/** Everything the chat page needs to draw the chat that is open, held as one value. */
data class OpenChatSnapshot(
    val id: String,
    val name: String,
    val groupId: String?,
    val groupMembers: List<String>,
    val groupAvatar: String?,
    val secretId: String?,
    val showingInfo: Boolean,
)


/** Chats, Contacts, Discover, Settings, You. */
private const val HOME_TAB_COUNT = 5

/**
 * The pages of a tab bar, each kept alive from the first time it is shown.
 *
 * Switching is a short cross-fade between two pages that already exist. A
 * page that is not showing is not measured, laid out or drawn (it costs a
 * little recomposition when its data changes, nothing per frame), and it
 * keeps its state — scroll position, loaded rows — for the next visit.
 */
@Composable
private fun RetainedTabs(
    selected: Int,
    modifier: Modifier = Modifier,
    content: @Composable (tab: Int) -> Unit,
) {
    // Plain, not snapshot state: it is only ever added to during the composition
    // that also reads it, so there is nothing to invalidate.
    val visited = remember { linkedSetOf<Int>() }
    visited += selected
    // Behind the launch screen, every tab is built, laid out and drawn (at an
    // invisible alpha, so the GPU does its first-time work too) for a few
    // frames, and only then is the launch screen let go: the first tap on any
    // tab afterwards finds a finished page instead of building one.
    val warming = remember { AppLaunchState.beginWarm() }
    var warm by remember { mutableStateOf(!warming) }
    if (!warm) visited += 0 until HOME_TAB_COUNT
    LaunchedEffect(warming) {
        if (!warming) return@LaunchedEffect
        repeat(3) { withFrameNanos { } }
        warm = true
        AppLaunchState.tabsWarmed()
    }
    Box(modifier) {
        for (tab in visited.toList()) {
            key(tab) {
                val alpha by androidx.compose.animation.core.animateFloatAsState(
                    if (tab == selected) 1f else 0f,
                    tween(180),
                    label = "tabFade",
                )
                val shown = tab == selected || alpha > 0.01f || !warm
                Box(
                    Modifier
                        .fillMaxSize()
                        .zIndex(if (tab == selected) 1f else 0f)
                        // 1/255 while warming: alpha 0 would skip the draw entirely.
                        .graphicsLayer { this.alpha = if (!warm && tab != selected) 1f / 255f else alpha }
                        // Hidden: not measured at all, so no layout, no draw, no touch.
                        .then(if (shown) Modifier else Modifier.layout { _, _ -> layout(0, 0) {} })
                ) {
                    content(tab)
                }
            }
        }
    }
}
