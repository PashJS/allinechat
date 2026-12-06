package com.alline.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassIcon
import com.alline.liquidglass.components.GlassLabel
import com.alline.liquidglass.components.GlassSheet
import androidx.compose.ui.text.rememberTextMeasurer
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.components.GlassSymbols
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop

/**
 * The "You" tab â€” a rich profile page mirroring the web's You panel: an
 * avatar with a story ring, editable name & bio, a share-profile QR,
 * Stories (add + view), and Posts (create + grid + view). Backed by /me,
 * /me/profile, /me/name, /stories, /posts.
 */
@Composable
fun ProfileView(
    user: UserInfo,
    onLogout: () -> Unit,
    masterBackdrop: GlassBackdrop,
    refreshKey: Int = 0,
    onNewPost: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    /** True while the full-screen photo viewer is up, so the host can hide its footer. */
    onFullscreenChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var me by remember { mutableStateOf<NetworkModule.MeProfile?>(null) }
    var stories by remember { mutableStateOf<List<NetworkModule.Story>>(emptyList()) }
    var posts by remember { mutableStateOf<List<NetworkModule.Post>>(emptyList()) }

    suspend fun reloadStories() { stories = NetworkModule.getStories(user.username) }
    suspend fun reloadPosts() { posts = NetworkModule.getPosts(user.username) }

    // Reloads on entry and whenever refreshKey changes (after a new post/story
    // created via the full-screen flows).
    LaunchedEffect(user.id, refreshKey) {
        me = NetworkModule.getMe()
        reloadStories()
        reloadPosts()
    }

    // Falls back to the LAST KNOWN display name rather than straight to the
    // username, so opening this tab shows the right name immediately instead of
    // flashing the handle until /me lands.
    var name by remember(me) {
        mutableStateOf(
            me?.name?.takeIf { it.isNotBlank() } ?: MyProfileState.nameOr(user.name ?: user.username)
        )
    }
    var bio by remember(me) { mutableStateOf(me?.bio ?: "") }
    var avatar by remember(me) { mutableStateOf(me?.avatar ?: MyProfileState.avatarOr(user.avatar)) }
    // /me is the authority on the current photo; seed the shared value from it
    // so every other screen stops trusting the login-time snapshot.
    LaunchedEffect(me?.avatar, me?.name) {
        me?.let {
            MyProfileState.set(context, it.avatar)
            MyProfileState.setName(context, it.name?.takeIf { n -> n.isNotBlank() })
        }
    }
    val phoneNumber = me?.phoneNumber

    var showNameEdit by remember { mutableStateOf(false) }
    var showBioEdit by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    var viewingStories by remember { mutableStateOf(false) }
    var viewingPost by remember { mutableStateOf<NetworkModule.Post?>(null) }
    var busyAvatar by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busyAvatar = true
            val url = uploadPicked(context, uri)
            if (url != null && NetworkModule.updateProfile(avatar = url)) {
                avatar = url
                // Everything that draws "my photo" — the Your Story ring, the
                // settings card, the chat header — reads this, so they all
                // change over at once instead of keeping the old face until
                // the next cold start.
                MyProfileState.set(context, url)
                // The previous file is deleted server-side, so anything Coil
                // still holds for it is dead weight pointing at a 404.
                coil.Coil.imageLoader(context).memoryCache?.clear()
            }
            busyAvatar = false
        }
    }
    val hasStory = stories.isNotEmpty()

    // ─── Banner ───
    // Nothing until one is set. "Set Photo" opens a glass sheet: profile
    // picture or banner. A banner is cropped to a wide strip before upload.
    // Seeded from the cache so it's there on the first frame; /me corrects it.
    var banner by remember(me) {
        mutableStateOf(if (me != null) me?.banner else MyProfileState.bannerOr(user.banner))
    }
    LaunchedEffect(me) { me?.let { MyProfileState.setBanner(context, it.banner) } }
    var showPhotoSheet by remember { mutableStateOf(false) }
    var bannerCropBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var busyBanner by remember { mutableStateOf(false) }
    val bannerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeSampledBitmap(context, uri) }
            if (bmp != null) bannerCropBitmap = bmp
            else android.widget.Toast.makeText(context, "Couldn't open that image", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val pageBackdrop = rememberGlassBackdrop()
    // The full-screen photo's open amount (0 closed .. 1 open), reported by the
    // viewer every frame; the top-left glass button morphs Edit <-> back on it.
    var viewerProgress by remember { mutableFloatStateOf(0f) }
    var viewerCloseRequest by remember { mutableIntStateOf(0) }

    // ─── Profile music ───
    var showPlaylist by remember { mutableStateOf(false) }
    var showLibrary by remember { mutableStateOf(false) }
    var sharingTrack by remember { mutableStateOf<ProfileTrack?>(null) }
    var sharingPlaylist by remember { mutableStateOf(false) }
    var shareChats by remember { mutableStateOf<List<ChatPreview>>(emptyList()) }
    LaunchedEffect(Unit) { ProfileMusic.init(context) }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val added = withContext(Dispatchers.IO) { ProfileMusic.importFromDevice(context, uri) }
            if (added == null) {
                android.widget.Toast.makeText(context, context.getString(R.string.you_err_add_track), android.widget.Toast.LENGTH_SHORT).show()
            } else {
                ProfileMusic.addToPlaylist(added)
            }
        }
    }
    val currentTrack = ProfileMusic.selected
    // Publish the playlist and the chosen song so other people see and can play
    // the same thing you do. Keyed on the ids, so it only runs when the playlist
    // or the selection actually changes — uploads are cached per track.
    val publishKey = ProfileMusic.playlist.joinToString(",") + "|" + currentTrack?.id
    LaunchedEffect(publishKey) {
        if (ProfileMusic.playlist.isNotEmpty()) {
            withContext(Dispatchers.IO) { ProfileMusic.publishSelected(context) }
        }
    }

    // ─── Collapsing avatar header ───
    // State, gesture handling and sizing all live in rememberProfileHeaderState
    // so this page and someone else's profile run the SAME header code rather
    // than two lookalikes that drift apart.
    val header = rememberProfileHeaderState()
    // The sheets and the viewer all draw inside the tab content, and the host
    // composes its footer afterwards — so they have to tell it to get out of
    // the way, or the footer floats on top of them.
    LaunchedEffect(header.viewerOpen, showPlaylist, showLibrary, showPhotoSheet, bannerCropBitmap) {
        onFullscreenChanged(
            header.viewerOpen || showPlaylist || showLibrary || showPhotoSheet || bannerCropBitmap != null
        )
    }

    val storyRing: (@Composable () -> Unit)? = if (!hasStory) null else {
        {
            Box(
                modifier = Modifier.fillMaxSize().border(
                    width = 3.dp,
                    brush = Brush.sweepGradient(
                        listOf(AppTheme.accent, Color(0xFF34C759), Color(0xFFFF9500), AppTheme.accent)
                    ),
                    shape = CircleShape
                )
            )
        }
    }
    val plusBadge: (@Composable () -> Unit)? =
        if (PlusBadgeState.visible) { { PlusBadgeMark(size = 21) } } else null

    // Everything on this page sits on its colours: see-through surfaces (ProfileSurfaces).
    androidx.compose.runtime.CompositionLocalProvider(LocalOnProfileAura provides true) {
    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Box(modifier = Modifier.fillMaxSize().glassSource(pageBackdrop)) {
        // Your colours behind the whole page (ProfileAura.kt), inside what the
        // glass records so the buttons refract them too.
        Box(Modifier.matchParentSize().profileAura(rememberProfileAuraColors(name.ifBlank { user.username }, avatar)))
        Column(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(header.connection)
                .verticalScroll(header.scrollState)
                .padding(bottom = 130.dp)
        ) {
            ProfileExpandingHeader(
                header = header,
                avatarUrl = avatar,
                bannerUrl = banner,
                bannerFadesOut = true,
                name = name.ifBlank { user.username },
                handle = "@${user.username.lowercase()}",
                bio = bio,
                onPhotoClick = {
                    if (hasStory) viewingStories = true else showPhotoSheet = true
                },
                placeholder = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(avatarColorFor(name.ifBlank { user.username })),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            name.ifBlank { user.username }.take(1).uppercase(),
                            color = Color.White, fontSize = 40.sp,
                            fontWeight = FontWeight.Bold, fontFamily = SFFontFamily
                        )
                    }
                },
                ring = storyRing,
                onNameClick = { showNameEdit = true },
                badge = plusBadge,
                musicLine = { onPhoto ->
                    ProfileMusicLine(
                        label = currentTrack?.let { "${it.artist} - ${it.title}" },
                        onPhoto = onPhoto,
                        onClick = { showPlaylist = true }
                    )
                }
            )

            // ─── Now playing ───
            // Sits above the info card. Visible whenever a track is loaded —
            // NOT only while playing, since pausing shouldn't take away the
            // controls you'd use to resume. Only its X dismisses it.
            AnimatedVisibility(
                visible = ProfileMusic.showNowPlaying && currentTrack != null,
                enter = fadeIn(tween(200)) + expandVertically(tween(220)),
                exit = fadeOut(tween(160)) + shrinkVertically(tween(200))
            ) {
                currentTrack?.let { t ->
                    Column {
                        NowPlayingBar(
                            item = t.toMusicItem(),
                            player = OwnMusicPlayer,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }

            // â”€â”€â”€ Info card: phone, bio, username â”€â”€â”€
            // Grouped list rather than separate pill rows â€” each line's field
            // name sits underneath it in grey, like the reference. Bio and
            // username are tap targets (edit / copy); phone is display-only,
            // there's nowhere in this app to change it from yet.
            Column(
                modifier = Modifier
                    .fillMaxWidth().padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(18.dp)).background(ProfileSurfaces.card)
                    .border(0.5.dp, AppTheme.divider, RoundedCornerShape(18.dp))
            ) {
                if (!phoneNumber.isNullOrBlank()) {
                    InfoCardRow(value = phoneNumber, label = "Mobile") {
                        clipboard.setText(AnnotatedString(phoneNumber))
                        android.widget.Toast.makeText(context, "Phone number copied", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    HorizontalDividerThin()
                }
                InfoCardRow(
                    value = bio.ifBlank { "Add a bio…" },
                    label = "Bio",
                    dimmed = bio.isBlank(),
                    onClick = { showBioEdit = true }
                )
                HorizontalDividerThin()
                InfoCardRow(value = "@${user.username.lowercase()}", label = "Username") {
                    clipboard.setText(AnnotatedString("@${user.username.lowercase()}"))
                    android.widget.Toast.makeText(context, "Username copied", android.widget.Toast.LENGTH_SHORT).show()
                }
            }

            Spacer(Modifier.height(14.dp))

            // â”€â”€â”€ Share / saved â”€â”€â”€
            YouActionRow(icon = AppIcons.Share, iconColor = AppTheme.accent, title = stringResource(R.string.you_share_profile), subtitle = stringResource(R.string.you_show_qr)) { showQr = true }

            Spacer(Modifier.height(18.dp))

            // â”€â”€â”€ Posts â”€â”€â”€
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 26.dp, end = 20.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "POSTS",
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp
                )
                if (posts.isNotEmpty()) {
                    Icon(
                        AppIcons.AddCircle, "New post", tint = AppTheme.accent,
                        modifier = Modifier.size(22.dp).clickable(
                            interactionSource = remember { MutableInteractionSource() }, indication = null
                        ) { onNewPost() }
                    )
                }
            }
            if (posts.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(AppIcons.PhotoCamera, null, tint = AppTheme.textPrimary.copy(0.1f), modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("No posts yet…", color = AppTheme.textPrimary.copy(0.5f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Publish photos and videos to display on your profile page",
                        color = AppTheme.textPrimary.copy(0.35f), fontSize = 13.sp, fontFamily = SFFontFamily,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 40.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(percent = 50))
                            .background(AppTheme.accent)
                            .clickable { onNewPost() }
                            .padding(horizontal = 22.dp, vertical = 12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.PhotoCamera, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Add a post", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, fontFamily = SFFontFamily)
                        }
                    }
                }
            } else {
                PostsGrid(posts = posts, onOpen = { viewingPost = it })
            }

            Spacer(Modifier.height(20.dp))

            // â”€â”€â”€ Log out â”€â”€â”€
            Box(
                modifier = Modifier
                    .fillMaxWidth().padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color(0xFFFF3B30).copy(alpha = 0.1f))
                    .clickable { onLogout() }.padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.Logout, null, tint = Color(0xFFFF3B30), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Log Out", color = Color(0xFFFF3B30), fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Alline Chat v${BuildConfig.VERSION_NAME}",
                fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.2f),
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
        }

        // â”€â”€â”€ Pinned title bar â”€â”€â”€
        // Invisible while expanded (alpha tracks collapseFraction), takes over
        // showing the name the moment the in-content name/avatar have faded
        // and shrunk away above.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .graphicsLayer { alpha = header.collapseFraction }
                .background(AppTheme.screenBg)
                .statusBarsPadding()
                .height(48.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                name.ifBlank { user.username },
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.textPrimary,
                fontFamily = SFFontFamily,
                letterSpacing = (-0.3).sp
            )
        }

        // ─── Full-screen photo viewer ───
        // Reached by pulling further once the header photo is already open.
        // The shared viewer, same as someone else's profile uses.
        if (header.viewerOpen) {
            ProfilePhotoViewer(
                avatarUrl = avatar,
                title = name.ifBlank { user.username },
                onClose = { header.setViewerOpen(false); viewerProgress = 0f },
                // The back button is the page's own Edit button, morphed.
                showBackButton = false,
                closeRequest = viewerCloseRequest,
                onProgress = { viewerProgress = it }
            )
        }
        }

        // ─── Music sheets ───
        val playlist = ProfileMusic.playlistTracks
        // The sheet works in MusicItems so a peer's published song can drive
        // the same UI; map back to the real track for anything touching disk.
        fun trackFor(item: MusicItem) = playlist.firstOrNull { it.id == item.id }
        ProfilePlaylistSheet(
            visible = showPlaylist,
            title = "Your playlist",
            tracks = playlist.map { it.toMusicItem() },
            currentId = ProfileMusic.selected?.id,
            player = OwnMusicPlayer,
            onDismiss = { showPlaylist = false },
            onOpenLibrary = { showLibrary = true },
            onPlay = { item -> trackFor(item)?.let { ProfileMusic.play(it) } },
            onRemove = { item -> trackFor(item)?.let { ProfileMusic.removeFromPlaylist(it) } },
            onSharePlaylist = {
                sharingTrack = null
                sharingPlaylist = true
                scope.launch { shareChats = NetworkModule.getChats(user.username) }
            },
            onShareTrack = { item ->
                sharingPlaylist = false
                sharingTrack = trackFor(item)
                scope.launch { shareChats = NetworkModule.getChats(user.username) }
            }
        )
        // Chat picker for both share paths. Slides up from the bottom rather
        // than appearing outright.
        AnimatedVisibility(
            visible = sharingTrack != null || sharingPlaylist,
            enter = slideInVertically(
                animationSpec = tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            ) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(
                animationSpec = tween(240, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            ) { it } + fadeOut(tween(160))
        ) {
            val track = sharingTrack
            val closeShare = { sharingTrack = null; sharingPlaylist = false }
            val sendTo: (String) -> Unit = { peer ->
                val t = track
                closeShare()
                scope.launch {
                    if (t != null) shareTrackTo(context, user.username, peer, t)
                    else sharePlaylistTo(context, user.username, peer, name.ifBlank { user.username })
                }
            }
            ForwardSheet(
                messageText = track?.let { "${it.artist} - ${it.title}" }
                    ?: "Playlist · ${ProfileMusic.playlistTracks.size} songs",
                chats = shareChats,
                masterBackdrop = masterBackdrop,
                onDismiss = { closeShare() },
                onForwardToChat = { chat -> sendTo(chat.name) },
                onForwardToSelf = { sendTo(user.username) }
            )
        }
        CloudMusicSheet(
            visible = showLibrary,
            onDismiss = { showLibrary = false },
            onAddFromDevice = { musicPicker.launch("audio/*") },
            // Toggles membership and KEEPS the sheet open. Closing after each
            // pick meant building a playlist took one round-trip per song,
            // which is why it never held more than one.
            onPick = {
                if (ProfileMusic.playlist.any { id -> id == it.id }) ProfileMusic.removeFromPlaylist(it)
                else ProfileMusic.addToPlaylist(it)
            },
            onDelete = { ProfileMusic.deleteFromLibrary(it) }
        )

        // â”€â”€â”€ QR overlay â”€â”€â”€
        AnimatedVisibility(
            visible = showQr,
            enter = fadeIn(tween(180)) + scaleIn(tween(200), initialScale = 0.9f),
            exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.9f)
        ) { ProfileQrOverlay(username = user.username, onDismiss = { showQr = false }) }

        // â”€â”€â”€ Story viewer â”€â”€â”€
        if (viewingStories && hasStory) {
            StoryViewerOverlay(
                stories = stories,
                onDelete = { id -> scope.launch { if (NetworkModule.deleteStory(id)) reloadStories() } },
                onDismiss = { viewingStories = false }
            )
        }

        // â”€â”€â”€ Post detail â”€â”€â”€
        viewingPost?.let { p ->
            PostDetailOverlay(
                post = p,
                onDelete = {
                    scope.launch { if (NetworkModule.deletePost(p.id)) { reloadPosts(); viewingPost = null } }
                },
                onDismiss = { viewingPost = null }
            )
        }

        // ─── Top bar: Edit (left) and QR / Set Photo (right), liquid glass ───
        // Pinned over the page; they refract whatever is under them, the
        // full-screen photo included. When the photo opens, Edit MORPHS into
        // the back button (the same piece of glass, as iOS does), and the
        // right-hand pair fades out of the way.
        val vp = viewerProgress.coerceIn(0f, 1f)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .zIndex(70f)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EditBackMorphButton(
                progress = vp,
                backdrop = pageBackdrop,
                onEdit = { onOpenAccount() },
                onBack = { viewerCloseRequest++ }
            )
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.graphicsLayer {
                    alpha = 1f - vp
                    val sc = 1f - 0.15f * vp
                    scaleX = sc; scaleY = sc
                },
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    onClick = { showQr = true },
                    backdrop = pageBackdrop,
                    icon = SFIcons.Qrcode,
                    contentDescription = "Show my QR code",
                    size = 44.dp,
                    iconSize = 20.dp,
                    enabled = vp < 0.5f
                )
                Spacer(Modifier.width(10.dp))
                GlassIconButton(
                    onClick = { showPhotoSheet = true },
                    backdrop = pageBackdrop,
                    icon = SFIcons.PhotoFill,
                    contentDescription = "Set photo or banner",
                    size = 44.dp,
                    iconSize = 20.dp,
                    enabled = vp < 0.5f
                )
            }
        }

        // ─── Set Photo: profile picture or banner ───
        GlassSheet(
            visible = showPhotoSheet,
            onDismiss = { showPhotoSheet = false },
            backdrop = pageBackdrop
        ) { sheet ->
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlassLabel("Set Photo", size = 17.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp))
                GlassButton(
                    onClick = { showPhotoSheet = false; avatarPicker.launch("image/*") },
                    backdrop = sheet,
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    GlassIcon(SFIcons.PersonCropCircleFill, contentDescription = null)
                    GlassLabel("Profile Picture")
                }
                GlassButton(
                    onClick = { showPhotoSheet = false; bannerPicker.launch("image/*") },
                    backdrop = sheet,
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    GlassIcon(SFIcons.PhotoFill, contentDescription = null)
                    GlassLabel("Banner")
                }
                if (!banner.isNullOrBlank()) {
                    Text(
                        "Remove Banner",
                        color = Color(0xFFFF3B30), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        fontFamily = SFFontFamily,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showPhotoSheet = false
                                scope.launch {
                                    busyBanner = true
                                    if (NetworkModule.updateProfile(clearBanner = true)) {
                                        banner = null
                                        MyProfileState.setBanner(context, null)
                                    }
                                    busyBanner = false
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }
        }

        // ─── Banner cropper: a wide, short strip ───
        bannerCropBitmap?.let { bmp ->
            androidx.activity.compose.BackHandler { bannerCropBitmap = null }
            Box(Modifier.fillMaxSize().zIndex(80f)) {
                ImageCropper(
                    bitmap = bmp,
                    aspect = PROFILE_BANNER_ASPECT,
                    onCancel = { bannerCropBitmap = null },
                    onConfirm = { cropped ->
                        bannerCropBitmap = null
                        scope.launch {
                            busyBanner = true
                            val bytes = withContext(Dispatchers.IO) {
                                java.io.ByteArrayOutputStream().use { bos ->
                                    cropped.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, bos)
                                    bos.toByteArray()
                                }
                            }
                            val url = NetworkModule.uploadImage(bytes, "image/jpeg")
                            if (url != null && NetworkModule.updateProfile(banner = url)) {
                                banner = url
                                MyProfileState.setBanner(context, url)
                            } else {
                                android.widget.Toast.makeText(context, "Couldn't set the banner", android.widget.Toast.LENGTH_SHORT).show()
                            }
                            busyBanner = false
                        }
                    }
                )
            }
        }

    }
    }

    // â”€â”€â”€ Edit dialogs â”€â”€â”€
    if (showNameEdit) {
        GroupTextEditDialog(
            title = "Edit name", initialText = name, placeholder = "Your name", singleLine = true,
            onConfirm = { v ->
                showNameEdit = false
                if (v.isNotBlank()) scope.launch {
                    val err = NetworkModule.setDisplayName(v.trim())
                    if (err == null) {
                        name = v.trim()
                        // Share it immediately, so nothing else keeps drawing
                        // the previous name until the next cold start.
                        MyProfileState.setName(context, v.trim())
                    }
                    else android.widget.Toast.makeText(context, err, android.widget.Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { showNameEdit = false }
        )
    }
    if (showBioEdit) {
        GroupTextEditDialog(
            title = "Edit bio", initialText = bio, placeholder = "Tell people about yourself", singleLine = false,
            onConfirm = { v -> showBioEdit = false; scope.launch { if (NetworkModule.updateProfile(bio = v)) bio = v } },
            onDismiss = { showBioEdit = false }
        )
    }
}

// ── Shared profile header ───────────────────────────────────────────────────

/** Profile banners are cropped to, and shown at, width : height = 2.4 : 1. */
const val PROFILE_BANNER_ASPECT = 2.4f
/** Where, down the banner (0 = top, 1 = bottom), its fade into the page starts and is complete. */
/**
 * The banner fading itself out (an alpha mask, same smoothstep and stops as the
 * page-colour fade), so whatever is behind the page shows below it: the
 * profile's colours become the banner's shadow.
 */
private fun Modifier.bannerFadeMask(): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(
                colorStops = Array(20) { i ->
                    if (i == 19) 1f to Color.Transparent
                    else {
                        val t = i / 18f
                        val smooth = t * t * (3f - 2f * t)
                        (BANNER_FADE_START + (BANNER_FADE_END - BANNER_FADE_START) * t) to Color.Black.copy(alpha = 1f - smooth)
                    }
                }
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
        )
    }

private const val BANNER_FADE_START = 0.42f
private const val BANNER_FADE_END = 0.96f

/**
 * Everything the pull-to-expand profile photo needs, in one place so the "You"
 * tab and someone else's profile run the SAME code instead of two lookalikes
 * that drift apart.
 *
 * [connection] must be attached with `Modifier.nestedScroll(...)` ABOVE the
 * `verticalScroll` it shares a scroll state with: it consumes drag deltas
 * before the scroller sees them, which is what lets a pull-down grow the photo
 * rather than scroll the page.
 */
class ProfileHeaderState(
    val scrollState: androidx.compose.foundation.ScrollState,
    val connection: androidx.compose.ui.input.nestedscroll.NestedScrollConnection,
    val collapseFraction: Float,
    val expandFraction: Float,
    val circleDp: Dp,
    val photoWidth: Dp,
    val photoHeight: Dp,
    val photoCorner: Dp,
    val headerHeight: Dp,
    val photoTopOffset: Dp,
    val viewerOpen: Boolean,
    val setViewerOpen: (Boolean) -> Unit
)

/**
 * @param collapsible when false the photo never shrinks on scroll — used on
 *   profiles that have no pinned title bar to hand the name over to.
 * @param bottomGap room reserved under the circle for the collapsed name block.
 *   Profiles that show an extra line there (presence) need more than the
 *   name + @handle default, or it overruns the photo.
 */
@Composable
fun rememberProfileHeaderState(
    collapsible: Boolean = true,
    topGap: Dp = 20.dp,
    bottomGap: Dp = 66.dp
): ProfileHeaderState {
    val density = LocalDensity.current
    val view = androidx.compose.ui.platform.LocalView.current
    val configuration = LocalConfiguration.current
    val screenWidthDp = configuration.screenWidthDp.dp
    val screenHeightDp = configuration.screenHeightDp.dp
    val scrollState = rememberScrollState()

    val maxAvatarDp = 112.dp
    val maxStretchPx = with(density) { 150.dp.toPx() }
    val collapseRangePx = with(density) { maxAvatarDp.toPx() }
    val viewerTriggerPx = with(density) { 70.dp.toPx() }

    var collapsePx by remember { mutableFloatStateOf(0f) }
    var stretchPx by remember { mutableFloatStateOf(0f) }
    var extraPullPx by remember { mutableFloatStateOf(0f) }
    var hapticArmed by remember { mutableStateOf(true) }
    var viewerArmed by remember { mutableStateOf(false) }
    var viewerOpen by remember { mutableStateOf(false) }

    val connection = remember(collapseRangePx, maxStretchPx, viewerTriggerPx, collapsible) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                val dy = available.y
                // Only a real finger drag drives the header. Without this a
                // fast fling back to the top keeps delivering momentum deltas
                // at scroll position 0, which pile into the stretch and shoot
                // straight through to the full-screen viewer on their own.
                if (source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.Drag) {
                    return androidx.compose.ui.geometry.Offset.Zero
                }
                return when {
                    dy < 0f -> {
                        extraPullPx = 0f
                        if (stretchPx > 0f) {
                            val c = (-dy).coerceAtMost(stretchPx)
                            stretchPx -= c
                            if (stretchPx == 0f) hapticArmed = true
                            androidx.compose.ui.geometry.Offset(0f, -c)
                        } else if (collapsible && collapsePx < collapseRangePx) {
                            val c = (-dy).coerceAtMost(collapseRangePx - collapsePx)
                            collapsePx += c
                            androidx.compose.ui.geometry.Offset(0f, -c)
                        } else androidx.compose.ui.geometry.Offset.Zero
                    }
                    dy > 0f -> {
                        if (collapsePx > 0f) {
                            val c = dy.coerceAtMost(collapsePx)
                            collapsePx -= c
                            androidx.compose.ui.geometry.Offset(0f, c)
                        } else if (scrollState.value == 0) {
                            if (stretchPx >= maxStretchPx) {
                                if (viewerArmed) {
                                    extraPullPx += dy
                                    if (!viewerOpen && extraPullPx >= viewerTriggerPx) {
                                        viewerOpen = true
                                        view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                    }
                                }
                            } else {
                                if (stretchPx == 0f && hapticArmed) {
                                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    hapticArmed = false
                                }
                                stretchPx = (stretchPx + dy * 0.55f).coerceAtMost(maxStretchPx)
                            }
                            androidx.compose.ui.geometry.Offset(0f, dy)
                        } else androidx.compose.ui.geometry.Offset.Zero
                    }
                    else -> androidx.compose.ui.geometry.Offset.Zero
                }
            }
        }
    }

    // Settle to whichever end is nearer, and only arm the full-screen viewer
    // once the photo has latched open AFTER the finger lifted — so one long
    // pull opens the header and stops there.
    LaunchedEffect(scrollState.isScrollInProgress) {
        if (!scrollState.isScrollInProgress) {
            extraPullPx = 0f
            if (stretchPx > 0f) {
                val target = if (stretchPx >= maxStretchPx * 0.5f) maxStretchPx else 0f
                if (stretchPx != target) {
                    androidx.compose.animation.core.Animatable(stretchPx).animateTo(
                        target,
                        animationSpec = androidx.compose.animation.core.spring(
                            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                        )
                    ) { stretchPx = value }
                }
                if (target == 0f) hapticArmed = true
                viewerArmed = target == maxStretchPx
            }
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val collapsedTopGap = statusBarTop + topGap
    val collapseFraction = (collapsePx / collapseRangePx).coerceIn(0f, 1f)
    val pull = (stretchPx / maxStretchPx).coerceIn(0f, 1f)
    val nudge = (pull / 0.35f).coerceIn(0f, 1f)
    val expand = ((pull - 0.35f) / 0.35f).coerceIn(0f, 1f)
    val circle = with(density) { (maxAvatarDp.toPx() - collapsePx).coerceAtLeast(0f).toDp() } + (28.dp * nudge)
    val expandedH = screenHeightDp * 0.62f

    return ProfileHeaderState(
        scrollState = scrollState,
        connection = connection,
        collapseFraction = collapseFraction,
        expandFraction = expand,
        circleDp = circle,
        photoWidth = androidx.compose.ui.unit.lerp(circle, screenWidthDp, expand),
        photoHeight = androidx.compose.ui.unit.lerp(circle, expandedH, expand),
        photoCorner = androidx.compose.ui.unit.lerp(circle / 2f, 0.dp, expand),
        headerHeight = androidx.compose.ui.unit.lerp(collapsedTopGap + circle + bottomGap, expandedH, expand),
        photoTopOffset = androidx.compose.ui.unit.lerp(collapsedTopGap, 0.dp, expand),
        viewerOpen = viewerOpen,
        setViewerOpen = { viewerOpen = it }
    )
}

/**
 * The whole pull-to-expand header, shared by the "You" tab and someone else's
 * profile: the photo that grows from a circle into a full-bleed panel running
 * up under the status bar, the blur that fades in over its bottom half, the
 * white name/bio that rides up onto it with the quick actions and the song
 * pill, and — when collapsed — the name/@handle block underneath plus the same
 * actions and pill on the page itself.
 *
 * Call it as the FIRST child of the scrolling Column that carries
 * [ProfileHeaderState.connection] and [ProfileHeaderState.scrollState].
 *
 * [buttons] and [musicLine] are each composed twice — once over the photo and
 * once below it — with `onPhoto` saying which, because the on-photo copies go
 * white-on-glass. Only one is ever visible: the two crossfade (and collapse
 * their height) on [ProfileHeaderState.expandFraction].
 */
@Composable
fun ProfileExpandingHeader(
    header: ProfileHeaderState,
    /** A morph arriving from a chat header: told where the avatar, name and
     *  presence are, and hides them until its flying copy lands (ProfileMorph.kt). */
    hero: ProfileMorph? = null,
    /** The page has its colours behind it (ProfileAura): the banner fades
     *  OUT into them, rather than into the plain page colour. */
    bannerFadesOut: Boolean = false,
    avatarUrl: String?,
    name: String,
    handle: String,
    bio: String,
    onPhotoClick: () -> Unit,
    /** The wide strip behind the top of the header; nothing is drawn without one. */
    bannerUrl: String? = null,
    /** Shown in place of the picture when there isn't one. */
    placeholder: @Composable () -> Unit,
    /** Circle-only decoration over the photo: story ring, avatar hairline. */
    ring: (@Composable () -> Unit)? = null,
    /** Tapping the collapsed name — editing your own, nothing on a peer's. */
    onNameClick: (() -> Unit)? = null,
    /** Drawn after the collapsed name, e.g. the Plus mark. */
    badge: (@Composable () -> Unit)? = null,
    /** Extra collapsed-only line under the @handle (presence). */
    subtitle: (@Composable () -> Unit)? = null,
    /** Quick actions under the name; null draws no row at all. */
    buttons: (@Composable RowScope.(onPhoto: Boolean) -> Unit)? = null,
    musicLine: (@Composable (onPhoto: Boolean) -> Unit)? = null
) {
    val expandFraction = header.expandFraction
    val collapseFraction = header.collapseFraction

    // The name/bio/actions overlay appears only once the photo has FINISHED
    // opening, never part-way through. Tying its alpha to expandFraction meant
    // it was visible (and half-placed) all through the drag; this waits for the
    // shape to settle, then fades in on its own.
    val fullyExpanded = expandFraction >= 0.999f
    val overlayAlpha by animateFloatAsState(
        targetValue = if (fullyExpanded) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "profileOverlay"
    )

    // One element that simply grows: the circle nudges a little larger over the
    // first part of the pull, then snaps out into a rectangle of the SAME
    // picture. The corner radius animates from half the width (a circle, by
    // definition) to 0, so there's no second layout to crossfade to.
    Box(
        modifier = Modifier.fillMaxWidth().height(header.headerHeight),
        contentAlignment = Alignment.TopCenter
    ) {
        // Banner: full width, a third of it tall, running up under the status
        // bar. Its lower part fades into the page colour (white in light mode,
        // near-black in dark), so the photo and the name sit on the page rather
        // than on a hard edge. It gives way as the photo opens to full screen.
        if (!bannerUrl.isNullOrBlank() && expandFraction < 0.999f) {
            val bannerH = LocalConfiguration.current.screenWidthDp.dp / PROFILE_BANNER_ASPECT
            val pageColor = AppTheme.screenBg
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(if (bannerH < header.headerHeight) bannerH else header.headerHeight)
                    .graphicsLayer { alpha = 1f - expandFraction }
                    .then(if (bannerFadesOut) Modifier.bannerFadeMask() else Modifier)
            ) {
                AsyncImage(
                    model = NetworkModule.absoluteUrl(bannerUrl),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                if (!bannerFadesOut) Box(
                    modifier = Modifier.fillMaxSize().background(
                        // An even crossfade of the photo into the page colour:
                        // clear above BANNER_FADE_START, then a smoothstep
                        // (3t^2 - 2t^3) down to fully page-coloured at
                        // BANNER_FADE_END, and solid page colour below that.
                        // Finishing BEFORE the bottom edge is what hides the
                        // seam: the banner's edge sits on plain page colour.
                        // Many stops avoid visible banding.
                        Brush.verticalGradient(
                            colorStops = Array(20) { i ->
                                if (i == 19) {
                                    1f to pageColor
                                } else {
                                    val t = i / 18f
                                    val smooth = t * t * (3f - 2f * t)
                                    (BANNER_FADE_START + (BANNER_FADE_END - BANNER_FADE_START) * t) to
                                        pageColor.copy(alpha = smooth)
                                }
                            }
                        )
                    )
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = header.photoTopOffset)
                .size(width = header.photoWidth, height = header.photoHeight)
                .then(
                    if (hero == null) Modifier
                    else Modifier
                        .onGloballyPositioned { hero.profAvatar = it.boundsInRoot() }
                        .graphicsLayer { alpha = hero.profileHeroAlpha() }
                )
                .clip(RoundedCornerShape(header.photoCorner))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null
                ) { onPhotoClick() }
        ) {
            if (!avatarUrl.isNullOrBlank()) {
                AsyncImage(
                    model = NetworkModule.absoluteUrl(avatarUrl),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                placeholder()
            }
            // Circular only, so it goes as the shape squares off.
            if (ring != null && expandFraction < 0.999f) {
                Box(modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 1f - expandFraction }) {
                    ring()
                }
            }
            // Everything laid over the photo is composed only once it is fully
            // open, so none of it can be seen mid-drag.
            if (overlayAlpha > 0.01f) {
                // A blurred copy of the photo covering the WHOLE picture,
                // revealed by a mask that ramps from nothing at the very top to
                // full at the very bottom. Covering everything is what removes
                // the "where did this start?" problem: a shorter strip always
                // has a top edge somewhere in the middle of the image, however
                // softly it's faded.
                if (!avatarUrl.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = overlayAlpha
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                            .drawWithContent {
                                drawContent()
                                // Only the mask's ALPHA matters to DstIn.
                                // Weighted towards the bottom so the top of the
                                // photo stays essentially sharp while the text
                                // area is fully blurred.
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0.00f to Color.Black.copy(alpha = 0f),
                                        0.40f to Color.Black.copy(alpha = 0.05f),
                                        0.60f to Color.Black.copy(alpha = 0.20f),
                                        0.75f to Color.Black.copy(alpha = 0.45f),
                                        0.88f to Color.Black.copy(alpha = 0.78f),
                                        1.00f to Color.Black
                                    ),
                                    blendMode = BlendMode.DstIn
                                )
                            }
                    ) {
                        AsyncImage(
                            model = NetworkModule.absoluteUrl(avatarUrl),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().blur(30.dp),
                            contentScale = ContentScale.Crop
                        )
                        // Blur evens out detail but not brightness, so a light
                        // tint guarantees the white name and labels stay
                        // readable over a bright photo. It sits inside the
                        // masked layer, so it fades on the same curve instead
                        // of having an edge of its own.
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.28f)))
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .graphicsLayer { alpha = overlayAlpha }
                        .padding(start = 18.dp, end = 18.dp, bottom = 18.dp)
                ) {
                    Text(
                        name,
                        fontSize = 28.sp, fontWeight = FontWeight.ExtraBold,
                        color = Color.White, fontFamily = SFFontFamily, letterSpacing = (-0.5).sp
                    )
                    if (bio.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            bio,
                            fontSize = 15.sp, color = Color.White.copy(0.85f),
                            fontFamily = SFFontFamily, maxLines = 2
                        )
                    }
                    // The same quick actions, laid over the photo once open.
                    if (buttons != null) {
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            buttons(true)
                        }
                    }
                    if (musicLine != null) {
                        Spacer(Modifier.height(10.dp))
                        musicLine(true)
                    }
                }
            }
        }

        // Collapsed name + handle, sitting under the circle. Hidden once the
        // photo expands — the name moves onto the picture instead, and the
        // @handle is dropped there (it's already in the info card below, and
        // the bio is the more useful line to show).
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .graphicsLayer { alpha = (1f - collapseFraction) * (1f - expandFraction) },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // No separate edit icon — the name itself is the tap target,
                    // same as tapping Bio/Username below.
                    .then(
                        if (onNameClick == null) Modifier
                        else Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() }, indication = null
                        ) { onNameClick() }
                    ),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    name,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    fontFamily = SFFontFamily,
                    letterSpacing = (-0.5).sp,
                    modifier = if (hero == null) Modifier else Modifier
                        .onGloballyPositioned { hero.profName = it.boundsInRoot() }
                        .graphicsLayer { alpha = hero.profileHeroAlpha() }
                )
                if (badge != null) {
                    Spacer(Modifier.width(7.dp))
                    badge()
                }
            }
            Text(
                handle,
                fontSize = 15.sp, color = AppTheme.textPrimary.copy(0.45f), fontFamily = SFFontFamily,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp), textAlign = TextAlign.Center
            )
            if (subtitle != null) {
                Spacer(Modifier.height(6.dp))
                Box(
                    if (hero == null) Modifier else Modifier
                        .onGloballyPositioned { hero.profStatus = it.boundsInRoot() }
                        .graphicsLayer { alpha = hero.profileHeroAlpha() }
                ) { subtitle() }
            }
        }
    }

    Spacer(Modifier.height(androidx.compose.ui.unit.lerp(20.dp, 10.dp, expandFraction)))

    // Hidden while expanded — the copy laid over the photo takes over. Its
    // HEIGHT collapses too, not just its alpha: an invisible row still occupies
    // its full ~72dp, which is what was leaving a large dead gap between the
    // open photo and the info card below it.
    if (buttons != null) Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(androidx.compose.ui.unit.lerp(72.dp, 0.dp, expandFraction))
            .clipToBounds()
            .graphicsLayer { alpha = 1f - expandFraction }
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        buttons(false)
    }

    // Collapses alongside the buttons row above it for the same reason.
    if (musicLine != null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(androidx.compose.ui.unit.lerp(38.dp, 0.dp, expandFraction))
                .clipToBounds()
                .graphicsLayer { alpha = 1f - expandFraction },
            contentAlignment = Alignment.Center
        ) {
            musicLine(false)
        }
    }

    Spacer(Modifier.height(androidx.compose.ui.unit.lerp(18.dp, 0.dp, expandFraction)))
}

/**
 * One piece of liquid glass that is "Edit" at [progress] 0 and a round back
 * chevron at 1, morphing between them the way iOS morphs a glass control that
 * keeps its identity across a transition:
 *
 *  - the capsule narrows from the label's width to a circle (a capsule as wide
 *    as it is tall IS a circle, so the shape change is continuous);
 *  - midway it swells and its lens deepens, as glass does under a press, then
 *    settles back as it arrives;
 *  - the label blurs and fades out while the chevron blurs and scales in.
 *
 * Driven by the photo's own open/close spring, so button and photo move as one.
 */
@Composable
private fun EditBackMorphButton(
    progress: Float,
    backdrop: GlassBackdrop,
    onEdit: () -> Unit,
    onBack: () -> Unit
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val labelW = remember(measurer, density) {
        with(density) {
            measurer.measure(
                "Edit",
                TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
            ).size.width.toDp()
        }
    }
    val p = progress.coerceIn(0f, 1f)
    val padH = 18.dp * (1f - p)
    val width = androidx.compose.ui.unit.lerp(labelW + 36.dp, 44.dp, p)
    // 0 at both ends, 1 halfway: the press-like swell.
    // Raised to a power below 1 so the swell holds near its peak for longer
    // instead of only touching it for a frame.
    val bump = Math.pow(kotlin.math.sin(Math.PI * p), 0.55).toFloat()
    val state = rememberGlassState(backdrop, GlassStyles.Regular)
    SideEffect {
        // Only while morphing, so a real tap's own press animation is left alone.
        if (p > 0.001f && p < 0.999f) {
            state.press = bump
            // Twice a held press's growth: the button narrows from pill to
            // circle at the same time, which hides much of a press-sized swell.
            val grow = 2f * (com.alline.liquidglass.GlassMotion.PRESS_SCALE - 1f) * bump
            state.scaleX = 1f + grow
            state.scaleY = 1f + grow
            // Light it up the way a held finger does: the glow, centred on the
            // button, plus the white flare glass gives off while it morphs.
            with(density) { state.glowCenter = androidx.compose.ui.geometry.Offset(width.toPx() / 2f, 22.dp.toPx()) }
            state.glow = bump
            state.whiten = 0.22f * bump
        } else if (state.press != 0f && (p <= 0.001f || p >= 0.999f) && bump < 0.01f) {
            state.press = 0f
            state.scaleX = 1f
            state.scaleY = 1f
            state.glow = 0f
            state.whiten = 0f
        }
    }
    GlassButton(
        onClick = { if (p < 0.5f) onEdit() else onBack() },
        backdrop = backdrop,
        modifier = Modifier.width(width).height(44.dp),
        contentPadding = PaddingValues(horizontal = padH),
        state = state
    ) {
        Box(contentAlignment = Alignment.Center) {
            val labelA = (1f - p * 1.8f).coerceIn(0f, 1f)
            val iconA = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)
            if (labelA > 0.001f) {
                GlassLabel(
                    "Edit", size = 16.sp,
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = labelA
                            val sc = 1f - 0.25f * p
                            scaleX = sc; scaleY = sc
                        }
                        .blur(6.dp * (1f - labelA))
                )
            }
            if (iconA > 0.001f) {
                GlassIcon(
                    GlassSymbols.ChevronLeft, contentDescription = "Back", size = 24.dp,
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = iconA
                            val sc = 0.6f + 0.4f * iconA
                            scaleX = sc; scaleY = sc
                        }
                        .blur(6.dp * (1f - iconA))
                )
            }
        }
    }
}

/**
 * The full-screen photo viewer.
 *
 * Opening, the photo grows out of exactly where the open header photo sits
 * (full width at the top, cropped) into the whole picture fitted to the screen,
 * while the backdrop fades to black. Closing runs the same motion backwards, so
 * the picture settles back into the header it came from. Both are springs, so a
 * close started mid-drag carries on from where the finger left it.
 *
 * Drag down (or up) to dismiss; the picture follows the finger and the black
 * thins out with it.
 */
@Composable
fun ProfilePhotoViewer(
    avatarUrl: String?,
    title: String,
    onClose: () -> Unit,
    /** False when the host supplies its own back button (the morphing one). */
    showBackButton: Boolean = true,
    /** Bump to ask the viewer to close (runs the closing animation first). */
    closeRequest: Int = 0,
    /** The open amount every frame, 0 closed .. 1 open. */
    onProgress: (Float) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    val drag = remember { androidx.compose.animation.core.Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    // The picture's own shape, once loaded; square until then (most avatars are).
    var aspect by remember(avatarUrl) { mutableFloatStateOf(1f) }

    LaunchedEffect(Unit) {
        progress.animateTo(
            1f,
            androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 340f)
        )
    }
    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            launch { drag.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 380f)) }
            progress.animateTo(
                0f,
                androidx.compose.animation.core.spring(dampingRatio = 0.92f, stiffness = 380f)
            )
            onClose()
        }
    }
    androidx.activity.compose.BackHandler { close() }
    // Only a request made AFTER this viewer opened counts.
    val firstRequest = remember { closeRequest }
    LaunchedEffect(closeRequest) { if (closeRequest != firstRequest) close() }
    val reportProgress by androidx.compose.runtime.rememberUpdatedState(onProgress)
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { progress.value }.collect { reportProgress(it) }
    }

    // The viewer's own glass backdrop: the black and the photo, nothing else,
    // so the glass back button above them can refract them without sampling a
    // layer it is itself drawn into.
    val viewerBackdrop = rememberGlassBackdrop()
    val startHeightDp = LocalConfiguration.current.screenHeightDp.dp * 0.62f

    BoxWithConstraints(modifier = Modifier.fillMaxSize().zIndex(60f)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val startH = with(density) { startHeightDp.toPx() }
        // Where the picture ends up: fitted, centred.
        val fitW = if (aspect >= w / h) w else h * aspect
        val fitH = if (aspect >= w / h) w / aspect else h

        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(viewerBackdrop)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (kotlin.math.abs(drag.value) > 120f) close()
                            else scope.launch {
                                drag.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f))
                            }
                        },
                        onDragCancel = {
                            scope.launch { drag.animateTo(0f) }
                        }
                    ) { _, d -> if (!closing) scope.launch { drag.snapTo(drag.value + d) } }
                }
        ) {
            // Black, fading in with the open and thinning as the photo is dragged.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val dragFade = (1f - kotlin.math.abs(drag.value) / 900f).coerceIn(0.55f, 1f)
                        alpha = progress.value.coerceIn(0f, 1f) * dragFade
                    }
                    .background(Color.Black)
            )
            if (!avatarUrl.isNullOrBlank()) {
                // The frame morphs from the header's crop to the fitted picture;
                // the picture fills it (Crop), so at the end, where the frame has
                // the picture's own shape, nothing is cropped at all.
                val t = progress.value
                val left = ((w - fitW) / 2f) * t
                val top = ((h - fitH) / 2f) * t
                val frameW = w + (fitW - w) * t
                val frameH = startH + (fitH - startH) * t
                Box(
                    modifier = Modifier
                        .offset { androidx.compose.ui.unit.IntOffset(left.toInt(), (top + drag.value).toInt()) }
                        .size(with(density) { frameW.toDp() }, with(density) { frameH.toDp() })
                        .graphicsLayer {
                            val sc = (1f - kotlin.math.abs(drag.value) / 2400f).coerceIn(0.85f, 1f)
                            scaleX = sc; scaleY = sc
                            clip = true
                        }
                ) {
                    AsyncImage(
                        model = NetworkModule.absoluteUrl(avatarUrl),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        onSuccess = { st ->
                            val d = st.result.drawable
                            if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                                aspect = d.intrinsicWidth.toFloat() / d.intrinsicHeight
                            }
                        }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .height(52.dp)
                .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }
        ) {
            if (showBackButton) GlassBackButton(
                onClick = { close() },
                backdrop = viewerBackdrop,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
            )
            Text(
                title, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                color = Color.White, fontFamily = SFFontFamily,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

// â”€â”€ Small building blocks â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

/**
 * A track as the shared music UI needs to draw it. Your own imported file and
 * someone else's published song differ only in where the audio and the cover
 * art live, so both collapse into this before they reach the rows, the sheet
 * player and the now-playing bar — one set of components, two sources.
 */
data class MusicItem(
    val id: String,
    val title: String,
    val artist: String,
    /** Anything Coil can load: a File for local imports, a URL for peers. */
    val art: Any?
)

fun ProfileTrack.toMusicItem() = MusicItem(id, title, artist, artFile)

fun ProfileMusicDto.toMusicItem() =
    MusicItem(url, title, artist, artUrl?.takeIf { it.isNotBlank() }?.let { NetworkModule.absoluteUrl(it) })

/**
 * The transport the shared music UI drives. Your own profile plays imported
 * files through [ProfileMusic]; someone else's streams their published URL
 * through [ChatAudio]. Same controls either way.
 */
interface ProfilePlayer {
    val playing: Boolean
    val positionMs: Int
    val durationMs: Int
    /** A peer publishes a single song, so there is nothing to skip to. */
    val canStep: Boolean get() = true
    fun toggle()
    fun seekTo(ms: Int)
    fun seekBy(deltaMs: Int)
    fun step(forward: Boolean)
    fun close()
}

/** Your own playlist. */
object OwnMusicPlayer : ProfilePlayer {
    override val playing: Boolean get() = ProfileMusic.playing
    override val positionMs: Int get() = ProfileMusic.positionMs
    override val durationMs: Int get() = ProfileMusic.durationMs
    override fun toggle() = ProfileMusic.togglePlayPause()
    override fun seekTo(ms: Int) = ProfileMusic.seekTo(ms)
    override fun seekBy(deltaMs: Int) = ProfileMusic.seekBy(deltaMs)
    override fun step(forward: Boolean) = ProfileMusic.step(forward)
    override fun close() = ProfileMusic.closeNowPlaying()
}

/** Someone else's published song, streamed rather than played from disk. */
class PeerMusicPlayer(
    private val url: String,
    private val onClosed: () -> Unit
) : ProfilePlayer {
    private val mine: Boolean get() = ChatAudio.isCurrent(url)
    override val playing: Boolean get() = mine && ChatAudio.playing
    override val positionMs: Int get() = if (mine) ChatAudio.positionMs else 0
    override val durationMs: Int get() = if (mine) ChatAudio.durationMs else 0
    override val canStep = false
    override fun toggle() = ChatAudio.toggle(url)
    override fun seekTo(ms: Int) { if (mine) ChatAudio.seekTo(ms) }
    override fun seekBy(deltaMs: Int) { if (mine) ChatAudio.seekTo((positionMs + deltaMs).coerceAtLeast(0)) }
    override fun step(forward: Boolean) {}
    override fun close() { ChatAudio.stop(); onClosed() }
}

/**
 * The line under the quick actions: "Add to your playlist" when nothing is
 * chosen, or the chosen track. Always a rounded pill so it reads as a control
 * rather than stray text. [onPhoto] switches to white-on-glass for the
 * expanded header, where the accent would land on an arbitrary picture.
 */
@Composable
fun ProfileMusicLine(
    label: String?,
    onPhoto: Boolean,
    // Blank means "use the default label". It can't be spelled as a default
    // argument because the translated text needs a Composable to resolve.
    emptyLabel: String = "",
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (onPhoto) Color.Black.copy(0.30f) else ProfileSurfaces.card)
            .then(
                if (onPhoto) Modifier
                else Modifier.border(0.5.dp, AppTheme.divider, RoundedCornerShape(percent = 50))
            )
            .clickable(onClick = onClick)
            .padding(start = 13.dp, end = 11.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (label == null) AppIcons.MusicNotesPlus else AppIcons.MusicNote,
            contentDescription = null,
            tint = if (onPhoto) Color.White else AppTheme.accent,
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            label ?: emptyLabel.ifBlank { stringResource(R.string.you_add_to_playlist) },
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (onPhoto) Color.White else AppTheme.accent,
            fontFamily = SFFontFamily,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(5.dp))
        Icon(
            AppIcons.ChevronRight, null,
            tint = if (onPhoto) Color.White.copy(0.7f) else AppTheme.accent.copy(0.7f),
            modifier = Modifier.size(13.dp)
        )
    }
}

/**
 * Shared chrome for the music sheets: scrim, slide-up panel, grab handle,
 * title and an optional trailing action.
 *
 * The host Box is ALWAYS composed and only its children come and go. Gating
 * the whole subtree on `visible` means it first appears with visible already
 * true, leaving AnimatedVisibility no falseâ†’true change to animate â€” which is
 * why the sheet used to pop in with no entrance. An empty Box declares no
 * pointer input, so it doesn't block the page underneath while hidden.
 */
@Composable
fun MusicSheet(
    visible: Boolean,
    title: String,
    onDismiss: () -> Unit,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    androidx.activity.compose.BackHandler(enabled = visible) { onDismiss() }
    Box(modifier = Modifier.fillMaxSize()) {
        // Scrim fades; the panel slides. Animating them as one would drag the
        // scrim up the screen along with the sheet.
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(200))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(0.5f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { onDismiss() }
            )
        }
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                animationSpec = tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            ) { it },
            exit = slideOutVertically(
                animationSpec = tween(250, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            ) { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // Roughly two-thirds of the screen. A sheet sized to its
                    // content collapses to a sliver on the empty state.
                    .fillMaxHeight(0.68f)
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(AppTheme.screenBg)
                    // Swallows taps so they don't fall through to the scrim
                    // and dismiss the sheet the user is trying to use.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) {}
                    .padding(bottom = 30.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 10.dp)
                        .size(width = 38.dp, height = 4.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.textPrimary.copy(0.18f))
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        title,
                        fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
                        color = AppTheme.textPrimary, fontFamily = SFFontFamily,
                        letterSpacing = (-0.4).sp,
                        modifier = Modifier.weight(1f)
                    )
                    trailing?.invoke()
                }
                content()
            }
        }
    }
}

/**
 * The playlist sheet — yours or someone else's. The only differences are which
 * transport drives it and which of the header/row actions make sense, so those
 * are parameters rather than a second sheet: a null callback simply drops the
 * control it belongs to.
 */
@Composable
fun ProfilePlaylistSheet(
    visible: Boolean,
    title: String,
    tracks: List<MusicItem>,
    currentId: String?,
    player: ProfilePlayer,
    onDismiss: () -> Unit,
    onPlay: (MusicItem) -> Unit,
    /** Yours only: opens the cloud locker to add more. */
    onOpenLibrary: (() -> Unit)? = null,
    /** Yours only: takes a song back off the profile. */
    onRemove: ((MusicItem) -> Unit)? = null,
    /** Header button: sends the whole playlist as one bubble. */
    onSharePlaylist: (() -> Unit)? = null,
    /** Player card button: sends just that one song as a file. */
    onShareTrack: ((MusicItem) -> Unit)? = null,
    // Blank = use the default message; see the resolve at the call below.
    emptyMessage: String = ""
) {
    val current = tracks.firstOrNull { it.id == currentId }
    MusicSheet(
        visible = visible,
        title = title,
        onDismiss = onDismiss,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (tracks.isNotEmpty() && onSharePlaylist != null) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(AppTheme.accent.copy(0.15f))
                            .clickable { onSharePlaylist() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.Share, stringResource(R.string.you_send_playlist), tint = AppTheme.accent, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (onOpenLibrary != null) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(AppTheme.accent.copy(0.15f))
                            .clickable { onOpenLibrary() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.Add, stringResource(R.string.you_add_music), tint = AppTheme.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    ) {
        if (tracks.isEmpty()) {
            MusicEmptyState(
                message = emptyMessage.ifBlank { stringResource(R.string.you_no_music) },
                actionLabel = stringResource(R.string.you_add_from_device),
                onAction = onOpenLibrary
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                tracks.forEach { t ->
                    MusicTrackRow(
                        item = t,
                        highlighted = currentId == t.id,
                        // Nothing to remove on someone else's profile, so that
                        // row just shows what's playing instead.
                        trailingIcon = if (onRemove != null) AppIcons.Close else AppIcons.MusicNote,
                        trailingDescription = if (onRemove != null) stringResource(R.string.you_remove_from_playlist) else stringResource(R.string.you_song),
                        onTrailing = { onRemove?.invoke(t) ?: onPlay(t) },
                        onClick = { onPlay(t) }
                    )
                }
            }
            // Pinned player for whatever is loaded, so tapping a row gives you
            // transport controls and a scrubber without leaving the sheet.
            current?.let {
                Spacer(Modifier.height(10.dp))
                SheetPlayer(
                    item = it,
                    player = player,
                    onShare = onShareTrack?.let { share -> { share(it) } }
                )
            }
        }
    }
}

/**
 * The cloud locker: every track imported into the app's storage. Reached from
 * the playlist's "+", and the only place device import happens.
 */
@Composable
private fun CloudMusicSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    onAddFromDevice: () -> Unit,
    onPick: (ProfileTrack) -> Unit,
    onDelete: (ProfileTrack) -> Unit
) {
    MusicSheet(
        visible = visible,
        title = stringResource(R.string.you_your_music),
        onDismiss = onDismiss,
        trailing = {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(AppTheme.accent.copy(0.15f))
                    .clickable { onAddFromDevice() },
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.Add, stringResource(R.string.you_add_from_device_short), tint = AppTheme.accent, modifier = Modifier.size(20.dp))
            }
        }
    ) {
        if (ProfileMusic.library.isEmpty()) {
            MusicEmptyState(
                message = stringResource(R.string.you_nothing_stored),
                actionLabel = stringResource(R.string.you_add_from_device),
                onAction = onAddFromDevice
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                ProfileMusic.library.forEach { t ->
                    val inPlaylist = ProfileMusic.playlist.any { it == t.id }
                    MusicTrackRow(
                        item = t.toMusicItem(),
                        highlighted = inPlaylist,
                        trailingIcon = if (inPlaylist) AppIcons.Check else AppIcons.Add,
                        trailingDescription = if (inPlaylist) stringResource(R.string.you_in_playlist) else stringResource(R.string.you_add_to_playlist_short),
                        onTrailing = { onPick(t) },
                        onClick = { onPick(t) },
                        onLongClick = { onDelete(t) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.MusicEmptyState(
    message: String,
    actionLabel: String,
    /** Null on a profile you can't add to — the message stands alone. */
    onAction: (() -> Unit)?
) {
    Column(
        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            AppIcons.MusicNote, null,
            tint = AppTheme.textPrimary.copy(0.12f),
            modifier = Modifier.size(52.dp)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            message,
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            color = AppTheme.textPrimary.copy(0.5f), fontFamily = SFFontFamily
        )
        if (onAction != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent.copy(0.13f))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(AppIcons.Add, null, tint = AppTheme.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    actionLabel,
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    color = AppTheme.accent, fontFamily = SFFontFamily
                )
            }
        }
    }
}

/** One row in either sheet: cover art (or a note when the file had none), title, artist. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MusicTrackRow(
    item: MusicItem,
    highlighted: Boolean,
    trailingIcon: androidx.compose.ui.graphics.vector.ImageVector,
    trailingDescription: String,
    onTrailing: () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MusicArtwork(art = item.art, size = 46.dp, corner = 10.dp)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                fontSize = 15.5.sp,
                fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
                color = if (highlighted) AppTheme.accent else AppTheme.textPrimary,
                fontFamily = SFFontFamily, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Text(
                item.artist,
                fontSize = 12.5.sp, color = AppTheme.textPrimary.copy(0.45f),
                fontFamily = SFFontFamily, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(32.dp).clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null
                ) { onTrailing() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                trailingIcon, trailingDescription,
                tint = if (highlighted) AppTheme.accent else AppTheme.textPrimary.copy(0.35f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Cover art, falling back to a note on the accent tint. [art] is whatever Coil
 * can load — a local File for your own imports, a URL for a peer's song.
 */
@Composable
fun MusicArtwork(art: Any?, size: Dp, corner: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(AppTheme.accent.copy(0.15f)),
        contentAlignment = Alignment.Center
    ) {
        if (art != null) {
            AsyncImage(
                model = art,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                AppIcons.MusicNote, null,
                tint = AppTheme.accent, modifier = Modifier.size(size * 0.45f)
            )
        }
    }
}

/**
 * The now-playing bar: cover art, title/artist, then âˆ’10s, previous,
 * play/pause, next, +10s and a close button.
 *
 * Stays up while paused â€” it's how you resume â€” so only the X takes it down.
 */
@Composable
fun NowPlayingBar(item: MusicItem, player: ProfilePlayer, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(ProfileSurfaces.card)
            .border(0.5.dp, AppTheme.divider, RoundedCornerShape(22.dp))
            .padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MusicArtwork(art = item.art, size = 40.dp, corner = 20.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                color = AppTheme.textPrimary, fontFamily = SFFontFamily,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Text(
                item.artist,
                fontSize = 11.5.sp, color = AppTheme.textPrimary.copy(0.45f),
                fontFamily = SFFontFamily, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(4.dp))
        // Compact on purpose: six controls at a comfortable tap size would eat
        // the row and squeeze the title down to a couple of characters.
        PillControl(AppIcons.Replay10, stringResource(R.string.you_back_10), 14.dp, box = 26.dp) { player.seekBy(-10_000) }
        if (player.canStep) {
            PillControl(AppIcons.SkipBack, stringResource(R.string.you_previous), 15.dp, box = 26.dp) { player.step(forward = false) }
        }
        PillControl(
            if (player.playing) AppIcons.Pause else AppIcons.PlayArrow,
            stringResource(R.string.you_play_pause), 19.dp, box = 28.dp
        ) { player.toggle() }
        if (player.canStep) {
            PillControl(AppIcons.SkipForward, stringResource(R.string.you_next), 15.dp, box = 26.dp) { player.step(forward = true) }
        }
        PillControl(AppIcons.Forward10, stringResource(R.string.you_forward_10), 14.dp, box = 26.dp) { player.seekBy(10_000) }
        PillControl(AppIcons.Close, stringResource(R.string.you_close), 14.dp, box = 26.dp, muted = true) { player.close() }
    }
}

/**
 * Uploads a playlist track and sends it to [peer] as a normal [FILE] message,
 * so it arrives as a playable attachment in the chat rather than a link.
 */
private suspend fun shareTrackTo(
    context: android.content.Context,
    selfUsername: String,
    peer: String,
    track: ProfileTrack
) {
    val ok = withContext(Dispatchers.IO) {
        runCatching {
            val file = java.io.File(track.path)
            val url = NetworkModule.uploadFile(file.readBytes(), "mp3") ?: return@runCatching false
            val safeName = "${track.artist} - ${track.title}.mp3".replace('|', '-')
            NetworkModule.sendMessageTo(
                context, selfUsername, peer,
                "[FILE]$url|$safeName|${file.length()}||"
            )
        }.getOrDefault(false)
    }
    withContext(Dispatchers.Main) {
        android.widget.Toast.makeText(
            context,
            if (ok) "Sent to $peer" else context.getString(R.string.you_err_send_track),
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
}

/** Sends the whole playlist as one bubble — names only, no audio uploads. */
private suspend fun sharePlaylistTo(
    context: android.content.Context,
    selfUsername: String,
    peer: String,
    ownerLabel: String
) {
    val payload = PlaylistShare.encode(ownerLabel, ProfileMusic.playlistTracks)
    val ok = NetworkModule.sendMessageTo(context, selfUsername, peer, payload)
    withContext(Dispatchers.Main) {
        android.widget.Toast.makeText(
            context,
            if (ok) "Playlist sent to $peer" else context.getString(R.string.you_err_send_playlist),
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
}

/** mm:ss for the scrubber labels. */
private fun formatTrackTime(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

/**
 * Scrubber for the playlist sheet: a draggable progress track with elapsed
 * and total time. The fill is animated so ordinary playback advances smoothly
 * instead of stepping once per poll — but the animation is skipped while the
 * user is dragging, which would otherwise make the thumb lag their finger.
 */
@Composable
private fun MusicScrubber(
    positionMs: Int,
    durationMs: Int,
    onSeek: (Int) -> Unit
) {
    var trackWidth by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    // No easing on the fill — it tracks the poll directly. An animation here
    // only fights the user's own drag and adds lag on seek.
    val target = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val fraction = if (dragging) dragFraction else target

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .onGloballyPositioned { trackWidth = it.size.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (durationMs > 0) onSeek(((offset.x / size.width) * durationMs).toInt())
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true; dragFraction = fraction },
                        onDragEnd = {
                            dragging = false
                            if (durationMs > 0) onSeek((dragFraction * durationMs).toInt())
                        },
                        onDragCancel = { dragging = false }
                    ) { change, _ ->
                        dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier.fillMaxWidth().height(4.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.textPrimary.copy(0.14f))
            )
            Box(
                Modifier.fillMaxWidth(fraction).height(4.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent)
            )
            Box(
                Modifier
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            (fraction * trackWidth - 6.dp.toPx()).toInt().coerceAtLeast(0), 0
                        )
                    }
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(AppTheme.accent)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                formatTrackTime(if (dragging) (dragFraction * durationMs).toInt() else positionMs),
                fontSize = 11.5.sp, color = AppTheme.textPrimary.copy(0.5f), fontFamily = SFFontFamily
            )
            Text(
                formatTrackTime(durationMs),
                fontSize = 11.5.sp, color = AppTheme.textPrimary.copy(0.5f), fontFamily = SFFontFamily
            )
        }
    }
}

/**
 * The player pinned to the bottom of the playlist sheet: slightly larger
 * controls than the profile bar (there's room here) plus the scrubber.
 */
@Composable
private fun SheetPlayer(item: MusicItem, player: ProfilePlayer, onShare: (() -> Unit)?) {
    // Polls rather than observing: MediaPlayer has no position callback, so a
    // ticker is the only way to follow the playhead. 250ms is under the
    // scrubber's animation window, so the fill still reads as continuous.
    var position by remember { mutableIntStateOf(0) }
    var duration by remember { mutableIntStateOf(0) }
    LaunchedEffect(item.id, player.playing) {
        while (true) {
            position = player.positionMs
            duration = player.durationMs
            kotlinx.coroutines.delay(250)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(AppTheme.card)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MusicArtwork(art = item.art, size = 44.dp, corner = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    color = AppTheme.textPrimary, fontFamily = SFFontFamily,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Text(
                    item.artist,
                    fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.45f),
                    fontFamily = SFFontFamily, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
            // Shares THIS song only — the header's button sends the playlist.
            if (onShare != null) {
                Box(
                    modifier = Modifier
                        .size(34.dp).clip(CircleShape)
                        .clickable(onClick = onShare),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppIcons.Share, stringResource(R.string.you_send_song), tint = AppTheme.accent, modifier = Modifier.size(17.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        MusicScrubber(
            positionMs = position,
            durationMs = duration,
            onSeek = { player.seekTo(it); position = it }
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillControl(AppIcons.Replay10, stringResource(R.string.you_back_10), 19.dp, box = 40.dp) { player.seekBy(-10_000) }
            if (player.canStep) {
                PillControl(AppIcons.SkipBack, stringResource(R.string.you_previous), 21.dp, box = 40.dp) { player.step(forward = false) }
            }
            PillControl(
                if (player.playing) AppIcons.Pause else AppIcons.PlayArrow,
                stringResource(R.string.you_play_pause), 28.dp, box = 46.dp
            ) { player.toggle() }
            if (player.canStep) {
                PillControl(AppIcons.SkipForward, stringResource(R.string.you_next), 21.dp, box = 40.dp) { player.step(forward = true) }
            }
            PillControl(AppIcons.Forward10, stringResource(R.string.you_forward_10), 19.dp, box = 40.dp) { player.seekBy(10_000) }
        }
    }
}

/** Transport button: the filled glyph itself is the accent, with no chip behind it. */
@Composable
private fun PillControl(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    iconSize: Dp,
    box: Dp = 34.dp,
    muted: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(box)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon, contentDescription,
            tint = if (muted) AppTheme.textPrimary.copy(0.35f) else AppTheme.accent,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Icon-over-label pill â€” the "Set Photo / Edit Info / Settings" row. Each
 * icon is the solid/filled glyph variant (e.g. a filled camera, not an
 * outlined one) tinted per-action, drawn directly on the card â€” no circle
 * chip behind it. The fill is IN the icon shape itself, not a coloured
 * background behind an outline icon.
 *
 * Tinted with the user's accent colour (Personalization → Accent Color), so
 * the row tracks their theme rather than hardcoding per-action hues.
 */
@Composable
fun YouStackedButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    busy: Boolean,
    modifier: Modifier = Modifier,
    // Over the expanded photo the card colour would be opaque and cover the
    // picture, so that variant goes translucent with white text instead.
    onPhoto: Boolean = false,
    /** Destructive actions (Block) tint red rather than accent. */
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val tint = when {
        onPhoto -> Color.White
        danger -> Color(0xFFFF3B30)
        else -> AppTheme.accent
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (onPhoto) Color.White.copy(0.16f) else ProfileSurfaces.card)
            .border(0.5.dp, if (onPhoto) Color.White.copy(0.22f) else AppTheme.divider, shape)
            .clickable(enabled = !busy, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (busy) CircularProgressIndicator(color = tint, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        else Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
            color = if (onPhoto) Color.White else AppTheme.textPrimary,
            fontFamily = SFFontFamily
        )
    }
}

/**
 * One line in the grouped info card: the value, with its field name in grey
 * underneath â€” e.g. "+374 00 000000" over "Mobile". Optional [onClick] (edit
 * the bio, copy the username); phone has none, there's nowhere to change it.
 */
@Composable
fun InfoCardRow(
    value: String,
    label: String,
    dimmed: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            value,
            fontSize = 16.sp, lineHeight = 21.sp,
            color = if (dimmed) AppTheme.textPrimary.copy(0.4f) else AppTheme.textPrimary.copy(0.9f),
            fontFamily = SFFontFamily
        )
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f), fontFamily = SFFontFamily)
    }
}

/** Hairline divider between [InfoCardRow]s, inset to align with their text. */
@Composable
fun HorizontalDividerThin() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp)
            .height(0.5.dp)
            .background(AppTheme.divider)
    )
}

@Composable
private fun YouActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth().padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(18.dp)).background(ProfileSurfaces.card)
            .border(0.5.dp, AppTheme.divider, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(iconColor.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = iconColor, modifier = Modifier.size(19.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary.copy(0.88f), fontFamily = SFFontFamily)
            Text(subtitle, fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f), fontFamily = SFFontFamily)
        }
        Icon(AppIcons.ChevronRight, null, tint = AppTheme.textPrimary.copy(0.25f), modifier = Modifier.size(16.dp))
    }
}

/** 3-column grid of the user's posts (rendered inside the scrolling page). */
@Composable
fun PostsGrid(posts: List<NetworkModule.Post>, onOpen: (NetworkModule.Post) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        posts.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { post ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ProfileSurfaces.cardAlt)
                            .clickable { onOpen(post) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (!post.mediaUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = NetworkModule.absoluteUrl(post.mediaUrl),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Text(
                                post.text.take(80),
                                fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.7f),
                                fontFamily = SFFontFamily, textAlign = TextAlign.Center,
                                modifier = Modifier.padding(8.dp), maxLines = 5
                            )
                        }
                    }
                }
                // Pad short final rows so tiles keep their width.
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Full-screen viewer for the user's own stories (tap to advance; delete/close). */
@Composable
internal fun StoryViewerOverlay(
    stories: List<NetworkModule.Story>,
    onDelete: ((String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var index by remember { mutableStateOf(0) }
    val story = stories.getOrNull(index) ?: run { onDismiss(); return }

    Box(
        modifier = Modifier
            .fillMaxSize().zIndex(50f).background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (index < stories.lastIndex) index++ else onDismiss()
            },
        contentAlignment = Alignment.Center
    ) {
        if (story.mediaType == "video") {
            StoryVideoPlayer(
                url = NetworkModule.absoluteUrl(story.mediaUrl),
                modifier = Modifier.fillMaxSize()
            )
        } else {
            AsyncImage(
                model = NetworkModule.absoluteUrl(story.mediaUrl),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth(),
                contentScale = ContentScale.Fit
            )
        }
        // Progress segments.
        Row(
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            stories.forEachIndexed { i, _ ->
                Box(
                    Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (i <= index) Color.White else Color.White.copy(0.35f))
                )
            }
        }
        // Close + delete.
        Row(
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 20.dp, end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Delete is only offered when a handler is supplied (i.e. it's the
            // viewer's own story); other people's stories are read-only.
            if (onDelete != null) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(0.4f))
                        .clickable { onDelete(story.id); onDismiss() },
                    contentAlignment = Alignment.Center
                ) { Icon(AppIcons.DeleteOutline, stringResource(R.string.you_delete_story), tint = Color.White, modifier = Modifier.size(18.dp)) }
            }
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(0.4f))
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center
            ) { Icon(AppIcons.Close, stringResource(R.string.you_close), tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
    }
}

/** A single post, full-screen: media + text + like count, delete for the owner. */
@Composable
fun PostDetailOverlay(
    post: NetworkModule.Post,
    /** Null when viewing someone else's post — hides the delete affordance. */
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize().zIndex(50f).background(Color.Black.copy(0.85f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .padding(24.dp).fillMaxWidth()
                .clip(RoundedCornerShape(24.dp)).background(AppTheme.screenBg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!post.mediaUrl.isNullOrBlank()) {
                AsyncImage(
                    model = NetworkModule.absoluteUrl(post.mediaUrl),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.FillWidth
                )
                Spacer(Modifier.height(12.dp))
            }
            if (post.text.isNotBlank()) {
                Text(post.text, fontSize = 15.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Bookmark, null, tint = AppTheme.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("${post.likes} likes", fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.6f), fontFamily = SFFontFamily, modifier = Modifier.weight(1f))
                if (onDelete != null) {
                    Box(
                        Modifier.clip(RoundedCornerShape(percent = 50)).background(Color(0xFFFF3B30).copy(0.12f))
                            .clickable { onDelete() }.padding(horizontal = 16.dp, vertical = 8.dp)
                    ) { Text(stringResource(R.string.common_delete), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF3B30), fontFamily = SFFontFamily) }
                }
            }
        }
    }
}

/** Compose a new post â€” text + optional photo â€” in a slide-up sheet. */
@Composable
private fun PostComposerSheet(
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onPosted: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visibleState = remember { androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = true } }
    fun close() { visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) onDismiss()
    }

    var text by remember { mutableStateOf("") }
    var mediaUrl by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var posting by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            uploading = true
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes != null) {
                preview = runCatching { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                mediaUrl = NetworkModule.uploadImage(bytes, "image/jpeg")
            }
            uploading = false
        }
    }

    val canPost = text.isNotBlank() || mediaUrl != null

    Box(modifier = Modifier.fillMaxSize().zIndex(60f)) {
        AnimatedVisibility(visibleState = visibleState, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(0.28f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() })
        }
        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it },
            exit = slideOutVertically(tween(260)) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(AppTheme.screenBg).navigationBarsPadding().imePadding().padding(bottom = 12.dp)
            ) {
                Box(Modifier.padding(top = 10.dp).align(Alignment.CenterHorizontally).size(width = 38.dp, height = 5.dp).clip(CircleShape).background(AppTheme.textPrimary.copy(0.18f)))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconButton(
                        onClick = { close() },
                        backdrop = masterBackdrop,
                        icon = AppIcons.Close,
                        contentDescription = null,
                        size = 42.dp,
                        iconSize = 18.dp
                    )
                    Text(stringResource(R.string.you_new_post), color = AppTheme.textPrimary, fontSize = 22.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    GlassIconButton(
                        onClick = {
                            if (!canPost || posting) return@GlassIconButton
                            posting = true
                            scope.launch {
                                val ok = NetworkModule.addPost(text.trim(), mediaUrl, if (mediaUrl != null) "image" else null)
                                posting = false
                                if (ok) { onPosted(); close() }
                                else android.widget.Toast.makeText(context, context.getString(R.string.you_err_post), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        backdrop = masterBackdrop,
                        icon = AppIcons.Check,
                        contentDescription = null,
                        style = if (canPost) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular,
                        size = 42.dp,
                        iconSize = 20.dp,
                        enabled = canPost
                    )
                }

                // Text.
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .heightIn(min = 90.dp).clip(RoundedCornerShape(18.dp)).background(AppTheme.card)
                        .padding(16.dp)
                ) {
                    if (text.isEmpty()) Text(stringResource(R.string.you_whats_on_your_mind), color = AppTheme.textPrimary.copy(0.35f), fontSize = 16.sp, fontFamily = SFFontFamily)
                    BasicTextField(
                        value = text, onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily)
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Media preview / add.
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .height(180.dp).clip(RoundedCornerShape(18.dp)).background(AppTheme.cardAlt)
                        .clickable { picker.launch("image/*") },
                    contentAlignment = Alignment.Center
                ) {
                    val p = preview
                    when {
                        p != null -> Image(bitmap = p, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(AppIcons.PhotoCamera, null, tint = AppTheme.textPrimary.copy(0.4f), modifier = Modifier.size(28.dp))
                            Spacer(Modifier.height(6.dp))
                            Text("Add a photo (optional)", color = AppTheme.textPrimary.copy(0.4f), fontSize = 13.sp, fontFamily = SFFontFamily)
                        }
                    }
                    if (uploading) Box(Modifier.fillMaxSize().background(Color.Black.copy(0.3f)), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

/** Full-screen QR card for sharing your profile link (allinechat.com/add/<username>). */
@Composable
private fun ProfileQrOverlay(username: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val link = "https://allinechat.com/add/$username"
    val sizePx = with(density) { 240.dp.roundToPx() }

    var qr by remember(username) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(username) { qr = withContext(Dispatchers.Default) { qrBitmap(link, sizePx)?.asImageBitmap() } }

    Box(
        modifier = Modifier.fillMaxSize().zIndex(40f).background(Color.Black.copy(0.55f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(32.dp).clip(RoundedCornerShape(28.dp)).background(AppTheme.screenBg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.you_share_profile), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.textPrimary, fontFamily = SFFontFamily)
            Spacer(Modifier.height(4.dp))
            Text("@${username.lowercase()}", fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.5f), fontFamily = SFFontFamily)
            Spacer(Modifier.height(18.dp))
            Box(modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Color.White).padding(18.dp), contentAlignment = Alignment.Center) {
                val bmp = qr
                if (bmp != null) Image(bitmap = bmp, contentDescription = stringResource(R.string.you_profile_qr), modifier = Modifier.size(220.dp))
                else Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AppTheme.accent) }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(percent = 50)).background(AppTheme.card)
                        .clickable { clipboard.setText(AnnotatedString(link)); android.widget.Toast.makeText(context, context.getString(R.string.you_link_copied), android.widget.Toast.LENGTH_SHORT).show() }
                        .padding(horizontal = 22.dp, vertical = 11.dp)
                ) { Text(stringResource(R.string.you_copy_link), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.textPrimary, fontFamily = SFFontFamily) }
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(percent = 50)).background(AppTheme.accent)
                        .clickable {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, "Add me on Alline: $link") }
                            runCatching { context.startActivity(android.content.Intent.createChooser(send, context.getString(R.string.you_share_profile))) }
                        }
                        .padding(horizontal = 22.dp, vertical = 11.dp)
                ) { Text(stringResource(R.string.common_share), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily) }
            }
        }
    }
}

/**
 * Looping video playback for a video story â€” ExoPlayer driving a TextureView
 * (no media3-ui dependency), aspect-fitted once the video size is known.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun StoryVideoPlayer(
    url: String,
    modifier: Modifier = Modifier,
    /** Hold-to-pause from the story viewer: freezes playback with the bar. */
    paused: Boolean = false,
    /** Reports the clip's REAL duration (ms) once known â€” drives the story
     *  progress bar so it matches the video exactly. */
    onDuration: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    var aspect by remember(url) { mutableStateOf(9f / 16f) }
    val onDurationState = rememberUpdatedState(onDuration)
    val player = remember(url) {
        // CRITICAL: route the HTTP leg through sharedOkHttp like every other
        // media fetch. A bare ExoPlayer uses the default network stack, which
        // bypasses the pinned-DNS resolver + auth â€” story videos rendered as
        // a black screen while chat videos (VideoPlayerCache) played fine.
        val authHeaders = NetworkModule.getAuthToken()
            ?.let { mapOf("Authorization" to "Bearer $it") }
            .orEmpty()
        val httpFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
            NetworkModule.sharedOkHttp
        ).setDefaultRequestProperties(authHeaders)
        val sourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
            .setDataSourceFactory(httpFactory)
        androidx.media3.exoplayer.ExoPlayer.Builder(context)
            .setMediaSourceFactory(sourceFactory)
            .build()
            .apply {
                setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
                repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
                prepare()
                playWhenReady = true
            }
    }
    DisposableEffect(url) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val raw = videoSize.width.toFloat() / videoSize.height.toFloat()
                    aspect = raw * videoSize.pixelWidthHeightRatio
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == androidx.media3.common.Player.STATE_READY) {
                    val d = player.duration
                    if (d > 0) onDurationState.value?.invoke(d)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    // Hold-to-pause: freeze/resume with the story progress bar.
    LaunchedEffect(paused) { player.playWhenReady = !paused }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { ctx -> android.view.TextureView(ctx).also { player.setVideoTextureView(it) } },
            modifier = Modifier.fillMaxWidth().aspectRatio(aspect)
        )
    }
}

/** Read a picked image and upload it, returning its URL (or null). */
private suspend fun uploadPicked(context: android.content.Context, uri: Uri): String? {
    val bytes = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
    } ?: return null
    return NetworkModule.uploadImage(bytes, "image/jpeg")
}

