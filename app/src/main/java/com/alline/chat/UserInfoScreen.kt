package com.alline.chat

import androidx.compose.ui.layout.boundsInRoot

import androidx.compose.ui.layout.onGloballyPositioned

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.components.GlassBackButton

/**
 * Theme-aware "frosted card" fill. In light mode it keeps the translucent
 * white that frosts over the blue profile gradient; in dark mode it becomes a
 * solid dark card so the Mute/Search/Share/Leave tiles, section cards, etc.
 * don't render as washed-out grey over the black background.
 */
private val frostedSurface: Color
    @Composable get() = if (LocalOnProfileAura.current) ProfileSurfaces.card else if (AppTheme.dark) AppTheme.card else Color.White.copy(alpha = 0.82f)

/** Same idea for the small glass chrome discs (back / more / avatar ring). */
private val chromeGlass: Color
    @Composable get() = if (AppTheme.dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.18f)

/** Avatar ring â€” bright white in light mode, a faint hairline in dark. */
private val avatarRing: Color
    @Composable get() = if (AppTheme.dark) Color.White.copy(alpha = 0.14f) else Color.White

/**
 * Slide-in profile page for the recipient of a chat. Reached by tapping
 * the avatar or the username pill in the chat header.
 *
 * Layout (z-order, bottom to top):
 *   1. Gradient background.
 *   2. Profile column â€” avatar, name, @handle, presence, action tiles.
 *   3. Chevron back button â€” anchored to top-LEFT via Alignment.TopStart
 *      so it never moves when the dropdown grows. (Earlier revision had
 *      both chrome controls in a centered Row, which shifted the chevron
 *      downward as the dropdown expanded.)
 *   4. Tap-anywhere scrim â€” rendered ONLY while the dropdown is open.
 *      Invisible Box catching every tap outside the dropdown so the user
 *      can dismiss it by tapping anywhere else on the screen.
 *   5. The AppDropdown itself â€” anchored to top-RIGHT, rendered LAST so
 *      it sits above every other element including the profile picture.
 */
@Composable
fun UserInfoScreen(
    /** The header → profile morph that brings this page in (ProfileMorph.kt). */
    morph: ProfileMorph? = null,
    recipient: String,
    recipientOnline: Boolean,
    onBack: () -> Unit,
    onStartCall: () -> Unit,
    onStartVideoCall: () -> Unit,
    onBlock: () -> Unit = {},
    onWatchTogether: () -> Unit = {},
    onShare: () -> Unit = {},
    onEdit: () -> Unit = {},
    onMute: () -> Unit = {},
    onDelete: () -> Unit = {},
    onSecretChat: () -> Unit = {},
    /** Opens the timer picker. The label carries the current setting. */
    onDisappearing: () -> Unit = {},
    /** Current disappearing timer in ms, 0 when off — shown on the menu row. */
    disappearingTtlMs: Long = 0L,
    // ISO-8601 last-seen timestamp returned by the server. The only
    // value the client meaningfully discriminates today is the Unix
    // epoch (the server's shadow-ban marker for "this user has blocked
    // you"); anything else falls back to the "recently" label. When
    // real last-seen tracking lands later this can grow into "X
    // minutes/hours/days ago" without touching the call sites.
    lastSeenAt: String? = null,
    // True when the current user has blocked `recipient`. Drives the
    // dropdown label between "Block" and "Unblock".
    isBlockedByMe: Boolean = false,
    // Drives the dropdown label between "Mute" and "Unmute", so the entry says
    // what tapping it will do rather than naming the feature.
    isMuted: Boolean = false,
    /** "Verified" / "Not verified" / "Changed…" — null hides the row (not loaded yet). */
    securityLabel: String? = null,
    onVerifySecurity: () -> Unit = {}
) {
    val brush = if (AppTheme.dark) Brush.linearGradient(listOf(AppTheme.screenBg, AppTheme.screenBg))
    else Brush.linearGradient(
        colorStops = arrayOf(
            0.0f to Color(0xFFDDE8FB),
            0.6f to Color(0xFFF3F1FD),
            1.0f to Color(0xFFFFFFFF)
        ),
        start = Offset.Zero,
        end = Offset.Infinite
    )
    // Opened by the header morph: the page records the morph's backdrop (the
    // chat with this page on top, clipped to the reveal circle) and its own
    // chrome refracts that too, the very backdrop the chat header's glass uses
    // while it morphs, so nothing changes colour at the hand-off.
    val ownBackdrop = rememberGlassBackdrop()
    val morphGlass = morph?.glass
    val morphChat = morph?.chatBackdrop
    val backdrop = if (morphGlass != null && morphChat != null) morphGlass else ownBackdrop
    if (morph != null) androidx.compose.runtime.DisposableEffect(morph) {
        morph.profileRecords = true
        onDispose { morph.profileRecords = false }
    }

    // Track dropdown open/closed state up here so we can render the
    // tap-anywhere-to-close scrim only when needed, and pump the
    // closeRequest counter when the user taps it.
    var isDropdownOpen by remember { mutableStateOf(false) }
    var menuCloseRequest by remember { mutableIntStateOf(0) }

    // Everything on this page sits on its colours: see-through surfaces (ProfileSurfaces).
    androidx.compose.runtime.CompositionLocalProvider(LocalOnProfileAura provides true) {
    Box(modifier = Modifier.fillMaxSize().background(brush)) {
        // â”€â”€â”€ Capture layer â€” wraps the profile content so the
        //     liquid-glass chrome above can actually refract it.
        //     The previous revision had this Box empty, which is why
        //     the dropdown looked like flat transparency: there was
        //     literally nothing for the lens to bend. Putting the
        //     avatar + name + action tiles INSIDE the layerBackdrop
        //     means the dropdown's lens has real content to refract
        //     once it grows down over the picture.
        Box(
            modifier = Modifier.fillMaxSize().then(
                if (morphGlass != null && morphChat != null && morph != null)
                    // The page colour is painted INSIDE what is recorded, so the
                    // glass sees it; the clip matches what the eye sees.
                    Modifier.glassSource(morphGlass, behind = morphChat).profileRevealClip(morph).background(brush)
                else Modifier.glassSource(backdrop)
            )
        ) {
            // â”€â”€â”€ (2) Profile column â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
            // Mirrors the "You" tab's layout â€” avatar, name, quick actions,
            // grouped info card, posts grid â€” so a profile reads the same
            // whether it's yours or someone else's. Everything here is
            // read-only; the editing affordances stay on the You page.
            val ctx = LocalContext.current
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            // Seeded, not null: starting empty drew the letter fallback for a
            // frame before the profile fetch landed, so opening a contact
            // flashed a placeholder over a face we already knew.
            var peerAvatar by remember(recipient) {
                mutableStateOf(ProfileCache.avatar(recipient) ?: ContactStore.avatarOf(recipient))
            }
            var peerServerName by remember(recipient) { mutableStateOf(recipient) }
            // Their own display name, unless the user has saved them under a
            // different one in their address book — that wins here just as it
            // does in the chat list and the chat header.
            val peerName = ContactStore.forUsername(recipient)?.name?.takeIf { it.isNotBlank() }
                ?: peerServerName
            var peerBio by remember(recipient) { mutableStateOf("") }
            var peerPosts by remember(recipient) { mutableStateOf<List<NetworkModule.Post>>(emptyList()) }
            var viewingPeerPost by remember(recipient) { mutableStateOf<NetworkModule.Post?>(null) }
            // Their published playlist, and whichever song of it is loaded —
            // their own selection to begin with, then whatever the viewer taps.
            var peerPlaylist by remember(recipient) { mutableStateOf<List<ProfileMusicDto>>(emptyList()) }
            var peerMusic by remember(recipient) { mutableStateOf<ProfileMusicDto?>(null) }
            var peerPlaylistOpen by remember(recipient) { mutableStateOf(false) }
            // Seeded from the cache so their banner is there on the first frame.
            var peerBanner by remember(recipient) { mutableStateOf(ProfileCache.banner(recipient)) }
            LaunchedEffect(recipient) {
                runCatching { NetworkModule.searchUser(recipient).user }.getOrNull()?.let { u ->
                    // Only overwrite with something real — a profile that came
                    // back without a photo must not erase the one on screen.
                    u.avatar?.takeIf { it.isNotBlank() }?.let { peerAvatar = it }
                    peerServerName = u.name?.takeIf { it.isNotBlank() } ?: recipient
                    ProfileCache.put(recipient, avatar = u.avatar, name = u.name)
                    peerBio = u.bio.orEmpty()
                    peerBanner = u.banner?.takeIf { it.isNotBlank() }
                    ProfileCache.putBanner(recipient, peerBanner)
                    peerPlaylist = u.profilePlaylist.filter { it.url.isNotBlank() }
                    peerMusic = u.profileMusic?.takeIf { it.url.isNotBlank() }
                        ?: peerPlaylist.firstOrNull()
                }
                peerPosts = NetworkModule.getPosts(recipient)
            }

            // ─── Pull-to-expand photo header ───
            // Not a lookalike: this is the You tab's own header. The state
            // holder, the header composable and the full-screen viewer all come
            // from YouPage, so the photo, the blur, the name riding up onto the
            // picture and the two-stage pull behave identically here.
            //
            // Collapsible is off — there's no pinned title bar on this page to
            // hand the name over to — and the bottom gap is widened to make room
            // for the presence line under the @handle.
            val header = rememberProfileHeaderState(collapsible = false, bottomGap = 92.dp)

            // Profiles published before the playlist field existed only carry
            // the single song, so fall back to it rather than showing an empty
            // sheet next to a pill that names a track.
            val peerTracks = if (peerPlaylist.isNotEmpty()) peerPlaylist else listOfNotNull(peerMusic)

            // Their songs stream from the URLs they published; the shared music
            // UI drives them through ChatAudio instead of the local library.
            //
            // The now-playing pill is up as soon as there's a song to play, not
            // only after one has been started — same as your own profile, where
            // it's the control you'd use to start it. Only its X takes it down.
            var peerBarDismissed by remember(recipient) { mutableStateOf(false) }
            val peerNowPlaying = peerMusic != null && !peerBarDismissed
            val peerPlayer = remember(peerMusic?.url) {
                PeerMusicPlayer(peerMusic?.url.orEmpty()) { peerBarDismissed = true }
            }
            val peerMusicLine: (@Composable (Boolean) -> Unit)? = peerMusic?.let { m ->
                { onPhoto: Boolean ->
                    ProfileMusicLine(
                        label = "${m.artist} - ${m.title}",
                        onPhoto = onPhoto,
                        onClick = { peerPlaylistOpen = true }
                    )
                }
            }

            // Their colours behind the whole page (ProfileAura.kt), inside what
            // the glass records so the buttons refract them too.
            Box(Modifier.matchParentSize().profileAura(rememberProfileAuraColors(peerName, peerAvatar)))

            // No horizontal padding on the scroller: the photo has to reach both
            // edges when it opens, so each section below pads itself instead.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nestedScroll(header.connection)
                    .verticalScroll(header.scrollState)
                    .padding(bottom = 120.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ProfileExpandingHeader(
                    header = header,
                    hero = morph,
                    bannerFadesOut = true,
                    avatarUrl = peerAvatar,
                    bannerUrl = peerBanner,
                    name = peerName,
                    handle = "@${recipient.lowercase()}",
                    bio = peerBio,
                    onPhotoClick = { if (!peerAvatar.isNullOrBlank()) header.setViewerOpen(true) },
                    placeholder = {
                        LiquidAvatar(name = peerName, modifier = Modifier.fillMaxSize(), fontSize = 44.sp)
                    },
                    subtitle = { PeerPresenceLine(recipientOnline, lastSeenAt) },
                    buttons = { onPhoto ->
                        YouStackedButton(
                            icon = AppIcons.Call, label = stringResource(R.string.chat_call), busy = false,
                            modifier = Modifier.weight(1f), onPhoto = onPhoto, onClick = onStartCall
                        )
                        YouStackedButton(
                            icon = AppIcons.Videocam, label = stringResource(R.string.chat_video), busy = false,
                            modifier = Modifier.weight(1f), onPhoto = onPhoto, onClick = onStartVideoCall
                        )
                        YouStackedButton(
                            icon = AppIcons.PlayCircleOutline, label = stringResource(R.string.chat_watch), busy = false,
                            modifier = Modifier.weight(1f), onPhoto = onPhoto, onClick = onWatchTogether
                        )
                        YouStackedButton(
                            icon = AppIcons.Block,
                            label = stringResource(if (isBlockedByMe) R.string.chat_unblock else R.string.chat_block),
                            busy = false,
                            danger = !isBlockedByMe,
                            modifier = Modifier.weight(1f),
                            onPhoto = onPhoto,
                            onClick = onBlock
                        )
                    },
                    musicLine = peerMusicLine
                )

                // ─── Now playing ───
                // The same pill as your own profile, above the info card, so
                // their song has transport controls and a scrubber. Stays up
                // while paused — only its X takes it down.
                AnimatedVisibility(
                    visible = peerNowPlaying && peerMusic != null,
                    enter = fadeIn(tween(200)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(160)) + shrinkVertically(tween(200))
                ) {
                    peerMusic?.let { m ->
                        Column {
                            NowPlayingBar(
                                item = m.toMusicItem(),
                                player = peerPlayer,
                                modifier = Modifier.padding(horizontal = 20.dp)
                            )
                            Spacer(Modifier.height(14.dp))
                        }
                    }
                }

                // Grouped info card. Bio only appears when they've set one and
                // their privacy lets us see it — an empty "Bio" row on someone
                // else's profile is noise, unlike on your own where it's a
                // prompt to fill in.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(ProfileSurfaces.card)
                        .border(0.5.dp, AppTheme.divider, RoundedCornerShape(18.dp))
                ) {
                    if (peerBio.isNotBlank()) {
                        InfoCardRow(value = peerBio, label = stringResource(R.string.chat_bio))
                        HorizontalDividerThin()
                    }
                    InfoCardRow(value = "@${recipient.lowercase()}", label = stringResource(R.string.chat_username)) {
                        clipboard.setText(AnnotatedString("@${recipient.lowercase()}"))
                        android.widget.Toast.makeText(ctx, "Username copied", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    if (securityLabel != null) {
                        HorizontalDividerThin()
                        // The 30-digit code covering every device on both
                        // accounts — how you know nobody was added in between.
                        InfoCardRow(value = securityLabel, label = "Security code", onClick = onVerifySecurity)
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Their posts.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 26.dp, end = 20.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "POSTS",
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp
                    )
                }
                if (peerPosts.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(AppIcons.PhotoCamera, null, tint = AppTheme.textPrimary.copy(0.1f), modifier = Modifier.size(52.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "No posts yet",
                            color = AppTheme.textPrimary.copy(0.4f), fontSize = 15.sp,
                            fontFamily = SFFontFamily
                        )
                    }
                } else {
                    PostsGrid(posts = peerPosts, onOpen = { viewingPeerPost = it })
                }
            }

            viewingPeerPost?.let { p ->
                PostDetailOverlay(
                    post = p,
                    // Someone else's post — viewing only, no delete.
                    onDelete = null,
                    onDismiss = { viewingPeerPost = null }
                )
            }

            // Their playlist, through the You tab's sheet — same slide-up, same
            // rows, same pinned player. Tapping a row loads that song and brings
            // the now-playing pill up, exactly as it does on your own profile.
            ProfilePlaylistSheet(
                visible = peerPlaylistOpen,
                title = "$peerName's playlist",
                tracks = peerTracks.map { it.toMusicItem() },
                currentId = peerMusic?.url,
                player = peerPlayer,
                onDismiss = { peerPlaylistOpen = false },
                onPlay = { item ->
                    val picked = peerTracks.firstOrNull { it.url == item.id }
                    if (picked != null) {
                        peerBarDismissed = false
                        // A different song replaces what's loaded and starts;
                        // the one already loaded just toggles.
                        if (picked.url != peerMusic?.url) {
                            peerMusic = picked
                            ChatAudio.toggle(picked.url)
                        } else peerPlayer.toggle()
                    }
                },
                emptyMessage = "No music here…"
            )

            // The You tab's viewer, shared — not a second copy.
            if (header.viewerOpen) {
                ProfilePhotoViewer(
                    avatarUrl = peerAvatar,
                    title = peerName,
                    onClose = { header.setViewerOpen(false) }
                )
            }
        }  // â”€â”€â”€ end capture layer â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

        // â”€â”€â”€ (3) Chevron back â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        // Anchored to TopStart so growing chrome on the other side
        // doesn't shift it. Independent of the dropdown's layout.
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 12.dp)
                .then(if (morph == null) Modifier else Modifier.onGloballyPositioned { morph.profBack = it.boundsInRoot() })
        ) {
            GlassBackButton(
                onClick = onBack,
                backdrop = backdrop
            )
        }

        // â”€â”€â”€ (4) Tap-anywhere-to-close scrim â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        // Active ONLY while the dropdown is open. Invisible
        // (Color.Transparent) but consumes taps â€” anywhere the user
        // touches outside the dropdown bumps menuCloseRequest, which
        // the dropdown observes and dismisses on. Placed BEFORE the
        // dropdown in source so the dropdown is z-ordered above
        // (taps on the dropdown still reach it).
        if (isDropdownOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { menuCloseRequest++ }
                    )
            )
        }

        // â”€â”€â”€ (5) AppDropdown â€” anchored TopEnd, rendered LAST â”€â”€â”€â”€
        // Last child of the outer Box, so it draws above every other
        // element â€” including the profile picture below. Growing
        // downward when opened, it overlays the avatar / name / etc.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 8.dp, end = 12.dp)
                .then(if (morph == null) Modifier else Modifier.onGloballyPositioned { morph.profMore = it.boundsInRoot() })
        ) {
            AppDropdown(
                backdrop = backdrop,
                onOpenStateChange = { isDropdownOpen = it },
                closeRequest = menuCloseRequest,
                options = listOf(
                    AppDropdownOption(
                        label = stringResource(R.string.common_share),
                        icon = AppIcons.Send,
                        onSelect = onShare
                    ),
                    AppDropdownOption(
                        label = stringResource(R.string.common_edit),
                        icon = AppIcons.DriveFileRenameOutline,
                        onSelect = onEdit
                    ),
                    AppDropdownOption(
                        label = stringResource(if (isMuted) R.string.chat_unmute else R.string.chat_mute),
                        icon = if (isMuted) AppIcons.Notifications else AppIcons.NotificationsOff,
                        onSelect = onMute
                    ),
                    AppDropdownOption(
                        label = stringResource(R.string.common_delete),
                        icon = AppIcons.DeleteOutline,
                        isDestructive = true,
                        onSelect = onDelete
                    ),
                    AppDropdownOption(
                        label = stringResource(R.string.chat_secret_chat),
                        icon = AppIcons.Lock,
                        onSelect = onSecretChat
                    ),
                    AppDropdownOption(
                        // The row states the timer rather than just naming the
                        // feature, so the menu answers "is it on?" without
                        // having to be opened.
                        label = if (disappearingTtlMs > 0L)
                            "Disappearing · ${Disappearing.label(disappearingTtlMs)}"
                        else "Disappearing messages",
                        icon = AppIcons.Timer,
                        onSelect = onDisappearing
                    )
                )
            )
        }
    }
    }
}

/**
 * "Online" or a last-seen label, under the @handle while the header is
 * collapsed. Crossfades between the two rather than swapping outright.
 */
@Composable
private fun PeerPresenceLine(online: Boolean, lastSeenAt: String?) {
    AnimatedContent(
        targetState = online,
        transitionSpec = {
            (fadeIn(tween(220)) +
                slideInVertically(tween(220)) { it / 2 }) togetherWith
                (fadeOut(tween(160)) +
                    slideOutVertically(tween(160)) { -it / 2 })
        },
        label = "UserInfoPresence"
    ) { isOnline ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isOnline) {
                Text(
                    text = stringResource(R.string.chat_online),
                    color = Color(0xFF23C965),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.1).sp
                )
            } else {
                // Server returns the Unix epoch ("1970-â€¦") as its shadow-ban
                // marker when the recipient has blocked us. Anything earlier
                // than ~2010 is safely the marker (the app didn't exist then).
                // Real timestamps fall through to the "recently" label until
                // the server starts tracking actual last-seen.
                val isAncient = lastSeenAt?.let {
                    it.startsWith("1970") || it.startsWith("19") || it.startsWith("200")
                } == true
                Text(
                    text = if (isAncient) "Last seen a long time ago" else "Last seen recently",
                    color = AppTheme.textPrimary.copy(alpha = 0.5f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.1).sp
                )
            }
        }
    }
}

@Composable
private fun UserInfoActionTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val accent = if (destructive) Color(0xFFFF4C4C) else AppTheme.accent
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(frostedSurface)
            .border(0.5.dp, AppTheme.divider, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = accent,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            color = AppTheme.textPrimary.copy(alpha = 0.85f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/**
 * Group counterpart to [UserInfoScreen]. Reached the same way â€” tapping the
 * group name pill / avatar in the chat header â€” but a group is NOT a person,
 * so it gets a group-shaped layout instead of the 1:1 @handle / presence /
 * Block-Call-Video card:
 *
 *   1. The group photo (loaded from `avatarUrl`, not just an initial).
 *   2. The group name + "N members".
 *   3. A row of quick actions (Mute / Search / Share / Leave).
 *   4. The full member roster in an inset card â€” the current user pinned to
 *      the top as "You", everyone else alphabetical.
 *
 * Android only; the iOS side keeps its own implementation.
 */
@Composable
fun GroupInfoScreen(
    groupId: String,
    groupName: String,
    groupAvatar: String?,
    members: List<String>,
    currentUsername: String,
    // App-root capture layer (threaded from ChatScreen). The reused settings
    // sub-pages' liquid-glass controls refract THIS layer â€” same as the app's
    // own settings pages â€” so they render correctly over the page.
    masterBackdrop: GlassBackdrop,
    isMuted: Boolean = false,
    description: String? = null,
    messages: List<ChatMessage> = emptyList(),
    onBack: () -> Unit,
    onMute: () -> Unit = {},
    onSearch: () -> Unit = {},
    onShare: () -> Unit = {},
    onLeave: () -> Unit = {},
    // Fired when the group photo changes, so the chat header avatar updates
    // immediately instead of falling back to the letter avatar until reopen.
    onAvatarChanged: (String) -> Unit = {},
    /** Current disappearing timer in ms, 0 when off — shown on the menu row. */
    disappearingTtlMs: Long = 0L,
    /** Opens the disappearing-messages timer picker. */
    onDisappearing: () -> Unit = {},
    // Fired with the server-confirmed group detail whenever it loads or
    // changes, so the chat enforces the latest banned words, send permission
    // and slow mode without waiting to be reopened.
    onDetailChanged: (GroupDetails) -> Unit = {},
    /** Pending join requests (owner only; 0 for everyone else). */
    joinRequestCount: Int = 0,
    /** Opens the join-requests Manage popup. */
    onManageJoinRequests: () -> Unit = {}
) {
    val brush = if (AppTheme.dark) Brush.linearGradient(listOf(AppTheme.screenBg, AppTheme.screenBg))
    else Brush.linearGradient(
        colorStops = arrayOf(
            0.0f to Color(0xFFDDE8FB),
            0.6f to Color(0xFFF3F1FD),
            1.0f to Color(0xFFFFFFFF)
        ),
        start = Offset.Zero,
        end = Offset.Infinite
    )
    val backdrop = rememberGlassBackdrop()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast: (String) -> Unit = {
        android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
    }

    // Live detail is the source of truth (name/photo/description/owner/members/
    // settings). Seeded from the props passed by the chat header until the
    // fetch returns; every mutation endpoint also returns fresh detail.
    var detail by remember(groupId) { mutableStateOf<GroupDetails?>(null) }
    LaunchedEffect(groupId) { detail = NetworkModule.getGroupDetails(groupId) }
    val bannedKeywords = detail?.bannedKeywords ?: emptyList()
    LaunchedEffect(detail) { detail?.let(onDetailChanged) }
    val name = detail?.name?.takeIf { it.isNotBlank() } ?: groupName
    val avatar = detail?.avatar ?: groupAvatar
    val desc = detail?.description ?: (description ?: "")
    val memberList = detail?.participants?.takeIf { it.isNotEmpty() } ?: members
    val creator = detail?.creator ?: ""
    val adminOnly = detail?.adminOnly ?: false
    val requireApproval = detail?.requireApproval ?: false
    val allowJoinLink = detail?.allowJoinLink ?: true
    val notifyRequests = detail?.notifyRequests ?: true
    var confirmResetLink by remember { mutableStateOf(false) }
    // Channels are broadcast spaces: invite-only membership, "subscribers"
    // terminology, and an owner-only posting-settings card instead of the
    // members-add flow â€” matching how the web treats channels.
    val isChannel = detail?.isChannel == true
    val inviteCode = detail?.inviteCode
    val viewerIsOwner = creator.isNotBlank() && creator.equals(currentUsername, ignoreCase = true)
    // Who may edit metadata / add members. "Only owner can edit" wins; below
    // that, the Permissions page's two member switches decide.
    val canEdit = viewerIsOwner || (!adminOnly && detail?.membersCanEditInfo != false)
    val canInvite = viewerIsOwner || (!adminOnly && detail?.membersCanInvite != false)
    val sendPermission = detail?.sendPermission ?: "all"
    val slowModeSeconds = detail?.slowModeSeconds ?: 0
    var showSendPicker by remember { mutableStateOf(false) }
    var showSlowPicker by remember { mutableStateOf(false) }
    var showBans by remember { mutableStateOf(false) }
    var bans by remember { mutableStateOf<List<NetworkModule.BannedMember>?>(null) }
    var showQuietPicker by remember { mutableStateOf(false) }
    // Bumped after saving quiet hours so the row's label re-reads the prefs.
    var quietVersion by remember { mutableIntStateOf(0) }
    val events = detail?.events ?: emptyList()
    val bannerPhoto = detail?.eventBanner

    // Channel stats (posts / media / polls / subscribers / createdAt) â€” fetched
    // once we know this space is a channel; drives the minimal stats card.
    var stats by remember(groupId) { mutableStateOf<GroupStats?>(null) }
    LaunchedEffect(groupId, isChannel) {
        if (isChannel) stats = NetworkModule.getGroupStats(groupId)
    }
    val nowSeed = remember(events) { System.currentTimeMillis() }
    val nextEvent = remember(events, nowSeed) {
        events
            .filter { (it.at.toLongOrNull() ?: 0L) > nowSeed }
            .minByOrNull { it.at.toLongOrNull() ?: Long.MAX_VALUE }
    }

    // Online count among members (self counts as online while viewing).
    var onlineCount by remember(groupId) { mutableStateOf(0) }
    LaunchedEffect(memberList) {
        var c = 0
        for (m in memberList) {
            if (m.equals(currentUsername, ignoreCase = true)) { c++; continue }
            val p = NetworkModule.getPresenceDetails(m)
            if (p?.online == true) c++
        }
        onlineCount = c
    }

    // Dialog / overlay state.
    var showFullPhoto by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showDescDialog by remember { mutableStateOf(false) }
    var showAddMembers by remember { mutableStateOf(false) }
    var showAddEvent by remember { mutableStateOf(false) }
    var eventToDelete by remember { mutableStateOf<GroupEvent?>(null) }
    var removingEventId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(removingEventId) {
        val id = removingEventId ?: return@LaunchedEffect
        kotlinx.coroutines.delay(280) // let the collapse animation play first
        val d = NetworkModule.removeGroupEvent(groupId, id)
        if (d != null) detail = d
        removingEventId = null
    }
    var memberToRemove by remember { mutableStateOf<String?>(null) }
    var showBannedKeywords by remember { mutableStateOf(false) }
    // 3-dot menu state: open flag drives the tap-outside scrim, and bumping
    // the counter asks the dropdown to close (see AppDropdown.closeRequest).
    var isDropdownOpen by remember { mutableStateOf(false) }
    var menuCloseRequest by remember { mutableIntStateOf(0) }
    var sharedContent by remember { mutableStateOf<String?>(null) }
    // Group settings sub-page route ("group_notifications" / "group_permissions"
    // / "group_requests"), or null when none is open.
    var settingsRoute by remember { mutableStateOf<String?>(null) }

    // Change-photo flow: pick â†’ upload â†’ update â†’ refresh from the response.
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes != null) {
                val url = NetworkModule.uploadImage(bytes, "image/jpeg")
                if (url != null) {
                    val d = NetworkModule.updateGroup(groupId, avatar = url)
                    if (d != null) detail = d
                    onAvatarChanged(url)   // reflect in the chat header right away
                }
            }
        }
    }
    // Countdown banner background photo â€” decode â†’ crop â†’ upload, so the user
    // chooses which part of the photo becomes the (strictly sized) banner.
    var bannerCropBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val bannerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeSampledBitmap(context, uri) }
            if (bmp != null) bannerCropBitmap = bmp
        }
    }

    // Shared-content counts derived from the (decrypted) message list.
    val mediaCount = remember(messages) { groupContentCount(messages, "media") }
    val filesCount = remember(messages) { groupContentCount(messages, "files") }
    val linksCount = remember(messages) { groupContentCount(messages, "links") }

    // Self first ("You"), then everyone else alphabetically.
    val ordered = remember(memberList, currentUsername) {
        val me = memberList.filter { it.equals(currentUsername, ignoreCase = true) }
        val others = memberList
            .filter { !it.equals(currentUsername, ignoreCase = true) }
            .sortedBy { it.lowercase() }
        me + others
    }

    Box(modifier = Modifier.fillMaxSize().background(brush)) {
        Box(modifier = Modifier.fillMaxSize().glassSource(backdrop)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 78.dp, bottom = 48.dp)
            ) {
                // â”€â”€â”€ Header: photo (+ camera badge) + name (+ edit) + count â”€â”€
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box {
                        LiquidAvatar(
                            name = name,
                            avatarUrl = avatar,
                            modifier = Modifier
                                .size(132.dp)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { showFullPhoto = true }
                                )
                                .border(4.dp, avatarRing, CircleShape),
                            fontSize = 50.sp
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = (-6).dp, y = (-6).dp)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(AppTheme.card)
                                .border(0.5.dp, AppTheme.divider, CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        if (canEdit) photoPicker.launch("image/*")
                                        else toast("Only the owner can change the photo")
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                AppIcons.PhotoCamera,
                                contentDescription = "Change photo",
                                tint = AppTheme.accent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = name,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Black,
                            color = AppTheme.textPrimary,
                            letterSpacing = (-0.6).sp
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            AppIcons.Edit,
                            contentDescription = "Rename group",
                            tint = AppTheme.textPrimary.copy(alpha = 0.4f),
                            modifier = Modifier
                                .size(20.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        if (canEdit) showRename = true
                                        else toast("Only the owner can rename this group")
                                    }
                                )
                        )
                    }

                    Spacer(Modifier.height(5.dp))

                    // "N members â€¢ M Online"
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${memberList.size} ${if (isChannel) "subscribers" else "members"}",
                            fontSize = 15.sp,
                            color = AppTheme.textPrimary.copy(alpha = 0.45f),
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.width(7.dp))
                        Box(
                            modifier = Modifier
                                .size(3.5.dp)
                                .clip(CircleShape)
                                .background(AppTheme.textPrimary.copy(alpha = 0.3f))
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "$onlineCount Online",
                            fontSize = 15.sp,
                            color = Color(0xFF23C965),
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(Modifier.height(22.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GroupActionTile(
                            modifier = Modifier.weight(1f),
                            icon = AppIcons.NotificationsOff,
                            label = stringResource(R.string.chat_mute),
                            status = if (isMuted) "On" else "Off",
                            tint = AppTheme.accent,
                            onClick = onMute
                        )
                        GroupActionTile(
                            modifier = Modifier.weight(1f),
                            icon = AppIcons.Search,
                            label = stringResource(R.string.common_search),
                            tint = AppTheme.accent,
                            onClick = onSearch
                        )
                        GroupActionTile(
                            modifier = Modifier.weight(1f),
                            icon = AppIcons.Send,
                            label = stringResource(R.string.common_share),
                            tint = AppTheme.accent,
                            onClick = onShare
                        )
                        GroupActionTile(
                            modifier = Modifier.weight(1f),
                            icon = AppIcons.Logout,
                            label = stringResource(R.string.chat_leave),
                            tint = Color(0xFFFF3B30),
                            onClick = onLeave
                        )
                    }
                }

                if (isChannel) {
                    // â”€â”€â”€ Minimal channel body: stats + notifications only â”€â”€
                    ChannelMinimalBody(
                        stats = stats,
                        subscriberFallback = memberList.size,
                        createdAt = detail?.createdAt,
                        isMuted = isMuted,
                        onNotifications = { settingsRoute = "group_notifications" }
                    )
                } else {

                // â”€â”€â”€ Live countdown to the next event (round, full width) â”€â”€
                // Latch the last event so the card can animate OUT (showing the
                // just-deleted event) instead of vanishing the instant the data
                // refreshes.
                var lastEvent by remember { mutableStateOf(nextEvent) }
                LaunchedEffect(nextEvent) { if (nextEvent != null) lastEvent = nextEvent }
                AnimatedVisibility(
                    visible = nextEvent != null,
                    enter = fadeIn(tween(220)) + expandVertically(tween(280)),
                    exit = fadeOut(tween(200)) + shrinkVertically(tween(280))
                ) {
                    val ev = lastEvent
                    Column {
                        Spacer(Modifier.height(18.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .clip(RoundedCornerShape(30.dp))
                                .then(
                                    if (bannerPhoto.isNullOrEmpty())
                                        Modifier.background(Brush.linearGradient(listOf(Color(0xFF0E1B3D), Color(0xFF2A4DA8))))
                                    else Modifier
                                )
                        ) {
                            if (!bannerPhoto.isNullOrEmpty()) {
                                AsyncImage(
                                    model = NetworkModule.absoluteUrl(bannerPhoto),
                                    contentDescription = null,
                                    modifier = Modifier.matchParentSize(),
                                    contentScale = ContentScale.Crop
                                )
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.55f))
                                            )
                                        )
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp, horizontal = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "until ${ev?.title ?: ""}",
                                    fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.7f),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(6.dp))
                                CountdownText(
                                    targetMs = ev?.at?.toLongOrNull(),
                                    fontSize = 40.sp,
                                    fontWeight = FontWeight.Black,
                                    color = Color.White
                                )
                            }
                            if (canEdit) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(10.dp)
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.3f))
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { bannerPicker.launch("image/*") }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(AppIcons.PhotoCamera, contentDescription = "Set banner photo", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // â”€â”€â”€ Description â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(frostedSurface)
                        .border(0.5.dp, AppTheme.divider, RoundedCornerShape(22.dp))
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = desc.takeIf { it.isNotBlank() } ?: "Add a group descriptionâ€¦",
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        color = if (desc.isBlank()) AppTheme.textPrimary.copy(alpha = 0.4f) else AppTheme.textPrimary.copy(alpha = 0.7f),
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Edit",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.accent,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (canEdit) showDescDialog = true
                                else toast("Only the owner can edit the description")
                            }
                        )
                    )
                }

                Spacer(Modifier.height(26.dp))

                // â”€â”€â”€ Countdown / Events (live) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "COUNTDOWN",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showAddEvent = true }
                        )
                    ) {
                        Text("Add Event", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.accent)
                        Spacer(Modifier.width(5.dp))
                        Icon(AppIcons.Add, null, tint = AppTheme.accent, modifier = Modifier.size(17.dp))
                    }
                }

                Spacer(Modifier.height(10.dp))

                GroupSectionCard(modifier = Modifier.padding(horizontal = 20.dp).animateContentSize(tween(280))) {
                    if (events.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "No upcoming events.",
                                color = AppTheme.textPrimary.copy(alpha = 0.4f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        val sorted = events.sortedBy { it.at.toLongOrNull() ?: Long.MAX_VALUE }
                        sorted.forEachIndexed { index, ev ->
                            AnimatedVisibility(
                                visible = removingEventId != ev.id,
                                exit = shrinkVertically(tween(260)) + fadeOut(tween(200))
                            ) {
                                Column {
                                    GroupEventRow(
                                        event = ev,
                                        canRemove = viewerIsOwner || ev.createdBy.equals(currentUsername, ignoreCase = true),
                                        onRemove = { eventToDelete = ev }
                                    )
                                    if (index < sorted.lastIndex) GroupRowDivider()
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(26.dp))

                // â”€â”€â”€ Media / Files / Links â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                GroupSectionCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                    GroupIconRow(
                        iconColor = Color(0xFF3B82F6),
                        icon = AppIcons.PhotoCamera,
                        title = "Media",
                        value = mediaCount.toString(),
                        onClick = { sharedContent = "media" }
                    )
                    GroupRowDivider()
                    GroupIconRow(
                        iconColor = Color(0xFF7C6CF0),
                        icon = AppIcons.Description,
                        title = "Files",
                        value = filesCount.toString(),
                        onClick = { sharedContent = "files" }
                    )
                    GroupRowDivider()
                    GroupIconRow(
                        iconColor = Color(0xFF34C759),
                        icon = AppIcons.AttachFile,
                        title = "Links",
                        value = linksCount.toString(),
                        onClick = { sharedContent = "links" }
                    )
                }

                Spacer(Modifier.height(26.dp))

                // â”€â”€â”€ Members â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isChannel) "SUBSCRIBERS" else "MEMBERS",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.weight(1f)
                    )
                    // Channels are invite-only: no member picker, people join via
                    // the link. Groups keep the Add Members affordance.
                    if (!isChannel) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    if (canInvite) showAddMembers = true
                                    else toast("Only the owner can add members")
                                }
                            )
                        ) {
                            Text(
                                text = "Add Members",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.accent
                            )
                            Spacer(Modifier.width(5.dp))
                            Icon(
                                AppIcons.PersonAdd,
                                contentDescription = null,
                                tint = AppTheme.accent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                GroupSectionCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                    ordered.forEachIndexed { index, member ->
                        GroupMemberRow(
                            username = member,
                            isMe = member.equals(currentUsername, ignoreCase = true),
                            isOwner = creator.isNotBlank() && member.equals(creator, ignoreCase = true),
                            onOptions = {
                                if (viewerIsOwner) memberToRemove = member
                                else toast("Only the owner can manage members")
                            }
                        )
                        if (index < ordered.lastIndex) GroupRowDivider()
                    }
                }

                Spacer(Modifier.height(26.dp))

                // â”€â”€â”€ Settings â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
                Text(
                    text = "SETTINGS",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.textPrimary.copy(alpha = 0.4f),
                    letterSpacing = 0.6.sp,
                    modifier = Modifier.padding(start = 26.dp, bottom = 10.dp)
                )

                GroupSectionCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                    GroupIconRow(
                        iconColor = Color(0xFF7C6CF0),
                        icon = AppIcons.Notifications,
                        title = "Notifications",
                        value = if (isMuted) "Off" else "On",
                        onClick = { settingsRoute = "group_notifications" }
                    )
                    GroupRowDivider()
                    GroupIconRow(
                        iconColor = Color(0xFF34C759),
                        icon = AppIcons.Shield,
                        title = "Permissions",
                        value = if (adminOnly) "Only Owner" else "All Members",
                        onClick = { settingsRoute = "group_permissions" }
                    )
                    GroupRowDivider()
                    GroupIconRow(
                        iconColor = Color(0xFFFF9500),
                        icon = AppIcons.PersonAdd,
                        title = "Member Requests",
                        value = when {
                            joinRequestCount > 0 -> "$joinRequestCount pending"
                            requireApproval -> "On"
                            else -> "Off"
                        },
                        onClick = { settingsRoute = "group_requests" }
                    )
                    GroupRowDivider()
                    GroupIconRow(
                        iconColor = Color(0xFFFF3B30),
                        icon = AppIcons.Block,
                        title = "Banned Keywords",
                        value = bannedKeywords.size.toString(),
                        onClick = { showBannedKeywords = true }
                    )
                }
                }  // end group-only sections (else branch)
            }
        }

        // â”€â”€â”€ Chevron back â€” top-left â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 12.dp)
        ) {
            GlassBackButton(
                onClick = onBack,
                backdrop = backdrop
            )
        }

        // --- Tap-anywhere-to-close scrim (only while the menu is open) ---
        if (isDropdownOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { menuCloseRequest++ }
                    )
            )
        }

        // --- Overflow menu - top-right ---
        // Same AppDropdown as the 1:1 profile page. Groups
        // get the iOS group actions plus Android's chat-menu extras;
        // channels keep to what a subscriber can actually do.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 8.dp, end = 12.dp)
        ) {
            val muteOption = AppDropdownOption(
                label = stringResource(if (isMuted) R.string.chat_unmute else R.string.chat_mute),
                icon = if (isMuted) AppIcons.Notifications else AppIcons.NotificationsOff,
                onSelect = onMute
            )
            val searchOption = AppDropdownOption(
                label = stringResource(R.string.common_search),
                icon = AppIcons.Search,
                onSelect = onSearch
            )
            val shareOption = AppDropdownOption(
                label = stringResource(R.string.common_share),
                icon = AppIcons.Send,
                onSelect = onShare
            )
            val leaveOption = AppDropdownOption(
                label = stringResource(R.string.chat_leave),
                icon = AppIcons.Logout,
                isDestructive = true,
                onSelect = onLeave
            )
            val options = if (isChannel) {
                listOf(searchOption, muteOption, shareOption, leaveOption)
            } else {
                listOf(
                    searchOption,
                    AppDropdownOption(
                        label = "Add Members",
                        icon = AppIcons.PersonAdd,
                        onSelect = {
                            if (canInvite) showAddMembers = true
                            else toast("Only the owner can add members")
                        }
                    ),
                    AppDropdownOption(
                        label = "Add Event",
                        icon = AppIcons.Schedule,
                        onSelect = { showAddEvent = true }
                    ),
                    muteOption,
                    AppDropdownOption(
                        // States the timer, so the menu answers "is it on?"
                        // without opening the picker.
                        label = if (disappearingTtlMs > 0L)
                            "Disappearing · ${Disappearing.label(disappearingTtlMs)}"
                        else "Disappearing messages",
                        icon = AppIcons.Timer,
                        onSelect = onDisappearing
                    ),
                    AppDropdownOption(
                        label = "Banned Keywords",
                        icon = AppIcons.Block,
                        onSelect = { showBannedKeywords = true }
                    ),
                    shareOption,
                    leaveOption
                )
            }
            AppDropdown(
                backdrop = backdrop,
                options = options,
                onOpenStateChange = { isDropdownOpen = it },
                closeRequest = menuCloseRequest
            )
        }

        // â”€â”€â”€ Full-screen group photo â€” screenshot-protected â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        AnimatedVisibility(
            visible = showFullPhoto,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(220)),
            exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.92f, animationSpec = tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            BackHandler { showFullPhoto = false }
            val ctx = LocalContext.current
            DisposableEffect(Unit) {
                val activity = ctx.findSecureActivity()
                activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose {
                    activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { showFullPhoto = false }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (!avatar.isNullOrEmpty()) {
                    AsyncImage(
                        model = NetworkModule.absoluteUrl(avatar),
                        contentDescription = name,
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    LiquidAvatar(name = name, modifier = Modifier.size(240.dp), fontSize = 96.sp)
                }
            }
        }

        // â”€â”€â”€ Shared content (Media / Files / Links) overlay â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        var lastSharedType by remember { mutableStateOf("media") }
        LaunchedEffect(sharedContent) { sharedContent?.let { lastSharedType = it } }
        AnimatedVisibility(
            visible = sharedContent != null,
            enter = slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize()
        ) {
            BackHandler { sharedContent = null }
            GroupSharedContentScreen(
                type = lastSharedType,
                messages = messages,
                onClose = { sharedContent = null }
            )
        }

        // â”€â”€â”€ Banner photo cropper overlay â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        bannerCropBitmap?.let { bmp ->
            BackHandler { bannerCropBitmap = null }
            ImageCropper(
                bitmap = bmp,
                aspect = 2.4f,
                onCancel = { bannerCropBitmap = null },
                onConfirm = { cropped ->
                    bannerCropBitmap = null
                    scope.launch {
                        val bytes = withContext(Dispatchers.IO) {
                            java.io.ByteArrayOutputStream().use { bos ->
                                cropped.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, bos)
                                bos.toByteArray()
                            }
                        }
                        val url = NetworkModule.uploadImage(bytes, "image/jpeg")
                        if (url != null) {
                            val d = NetworkModule.updateGroup(groupId, eventBanner = url)
                            if (d != null) detail = d
                        }
                    }
                }
            )
        }

        // â”€â”€â”€ Settings sub-page overlay â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
        // Reuses the app's SettingsDetailScreen (rich cards + bottom search
        // bar). Slides in from the right like the app's settings tab. The
        // owner-backed toggles are seeded from live detail and persisted via
        // onToggleChanged (refracting the app-root masterBackdrop so the
        // liquid-glass switches render correctly); the rest are page-local.
        var lastSettingsRoute by remember { mutableStateOf("group_notifications") }
        LaunchedEffect(settingsRoute) { settingsRoute?.let { lastSettingsRoute = it } }
        AnimatedVisibility(
            visible = settingsRoute != null,
            enter = slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize()
        ) {
            val route = lastSettingsRoute
            BackHandler { settingsRoute = null }
            // Two sources, in this order: the server owns mute/permissions/approval,
            // and this device owns the rest (previews, alert style, join alerts).
            // Stored device preferences are layered on top of — never over —
            // server truth, which is why GroupPrefs refuses the server-owned
            // titles outright rather than relying on ordering here.
            val serverSeed: Map<String, Boolean> = when (route) {
                "group_notifications" -> mapOf("Mute this group" to isMuted)
                "group_permissions" -> mapOf(
                    "Only owner can edit" to adminOnly,
                    "Allow member invites" to (detail?.membersCanInvite ?: true),
                    "Allow members to edit info" to (detail?.membersCanEditInfo ?: true),
                    "Only owner can pin" to (detail?.onlyOwnerPins ?: false)
                )
                "group_requests" -> mapOf(
                    "Require approval to join" to requireApproval,
                    "Allow joining via link" to allowJoinLink,
                    "Notify me of requests" to notifyRequests
                )
                else -> emptyMap()
            }
            val seed: Map<String, Boolean> = remember(route, groupId, isMuted, detail) {
                GroupPrefs.seed(context, groupId, SettingsCatalog.toggleTitles(route)) + serverSeed
            }
            Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
                SettingsDetailScreen(
                    route = route,
                    masterBackdrop = masterBackdrop,
                    onBack = { settingsRoute = null },
                    seedToggles = seed,
                    onToggleChanged = { ttl, value ->
                        when (ttl) {
                            "Mute this group" -> onMute()
                            "Only owner can edit" ->
                                if (viewerIsOwner) scope.launch {
                                    val d = NetworkModule.setGroupSettings(groupId, adminOnly = value)
                                    if (d != null) detail = d
                                } else toast("Only the owner can change permissions")
                            "Require approval to join" ->
                                if (viewerIsOwner) scope.launch {
                                    val d = NetworkModule.setGroupSettings(groupId, requireApproval = value)
                                    if (d != null) detail = d
                                } else toast("Only the owner can change this")
                            "Allow member invites" ->
                                if (viewerIsOwner) scope.launch {
                                    val d = NetworkModule.setGroupSettings(groupId, membersCanInvite = value)
                                    if (d != null) detail = d
                                } else toast("Only the owner can change permissions")
                            "Allow members to edit info" ->
                                if (viewerIsOwner) scope.launch {
                                    val d = NetworkModule.setGroupSettings(groupId, membersCanEditInfo = value)
                                    if (d != null) detail = d
                                } else toast("Only the owner can change permissions")
                            "Only owner can pin" ->
                                if (viewerIsOwner) scope.launch {
                                    val d = NetworkModule.setGroupSettings(groupId, onlyOwnerPins = value)
                                    if (d != null) detail = d
                                } else toast("Only the owner can change permissions")
                            "Allow joining via link" ->
                                if (viewerIsOwner) scope.launch {
                                    val d = NetworkModule.setGroupSettings(groupId, allowJoinLink = value)
                                    if (d != null) detail = d
                                } else toast("Only the owner can change this")
                            "Notify me of requests" ->
                                if (viewerIsOwner) scope.launch {
                                    val d = NetworkModule.setGroupSettings(groupId, notifyRequests = value)
                                    if (d != null) detail = d
                                } else toast("Only the owner gets join requests")
                            // Everything else is this device's preference for
                            // this group, and now actually remembers.
                            else -> GroupPrefs.set(context, groupId, ttl, value)
                        }
                    },
                    // Member Requests page: live values + working rows.
                    valueOverrides = when (route) {
                        "group_requests" -> mapOf(
                            "Pending requests" to joinRequestCount.toString(),
                            "Invite link" to if (inviteCode != null) "Share" else "None",
                            "Reset link" to ""
                        )
                        "group_notifications" -> mapOf(
                            "Quiet hours schedule" to quietVersion.let { GroupNotify.quietLabel(context, groupId) }
                        )
                        "group_permissions" -> mapOf(
                            "Who can send messages" to if (sendPermission == "owner") "Only Owner" else "All Members",
                            "Slow mode" to slowModeLabel(slowModeSeconds, short = true),
                            "Banned members" to (detail?.bannedCount ?: 0).toString()
                        )
                        else -> emptyMap()
                    },
                    onNavClick = { ttl ->
                        when (ttl) {
                            "Pending requests" ->
                                if (!viewerIsOwner) toast("Only the owner can review requests")
                                else if (joinRequestCount == 0) toast("No pending requests")
                                else onManageJoinRequests()
                            "Invite link" -> {
                                val code = inviteCode
                                if (code == null) toast("This group has no invite link")
                                else context.startActivity(
                                    android.content.Intent.createChooser(
                                        android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(android.content.Intent.EXTRA_TEXT, "Join \"$name\" on Alline: ${inviteLinkFor(code)}")
                                        },
                                        "Share invite link"
                                    )
                                )
                            }
                            "Reset link" ->
                                if (viewerIsOwner) confirmResetLink = true
                                else toast("Only the owner can reset the link")
                            "Quiet hours schedule" -> showQuietPicker = true
                            "Who can send messages" ->
                                if (viewerIsOwner) showSendPicker = true
                                else toast("Only the owner can change this")
                            "Slow mode" ->
                                if (viewerIsOwner) showSlowPicker = true
                                else toast("Only the owner can change this")
                            "Banned members" ->
                                if (viewerIsOwner) {
                                    bans = null
                                    showBans = true
                                    scope.launch {
                                        bans = NetworkModule.getGroupBans(groupId) ?: emptyList()
                                    }
                                } else toast("Only the owner can see banned members")
                        }
                    }
                )
            }
        }

        // ─── New event — the chat's editor, sliding in over this page ───
        AnimatedVisibility(
            visible = showAddEvent,
            enter = slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { it },
            exit = slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { it },
            modifier = Modifier.fillMaxSize()
        ) {
            EventEditorScreen(
                groupId = groupId,
                groupName = name,
                existing = null,
                currentUser = currentUsername,
                backdrop = masterBackdrop,
                onSaved = { d -> detail = d; showAddEvent = false },
                onClose = { showAddEvent = false }
            )
        }
    }

    // â”€â”€â”€ Dialogs â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€
    if (showRename) {
        GroupTextEditDialog(
            title = "Rename group",
            initialText = name,
            placeholder = "Group name",
            singleLine = true,
            onConfirm = { v ->
                showRename = false
                if (v.isNotBlank()) scope.launch {
                    val d = NetworkModule.updateGroup(groupId, name = v)
                    if (d != null) detail = d
                }
            },
            onDismiss = { showRename = false }
        )
    }
    if (showDescDialog) {
        GroupTextEditDialog(
            title = "Edit description",
            initialText = desc,
            placeholder = "What's this group about?",
            singleLine = false,
            onConfirm = { v ->
                showDescDialog = false
                scope.launch {
                    val d = NetworkModule.updateGroup(groupId, description = v)
                    if (d != null) detail = d
                }
            },
            onDismiss = { showDescDialog = false }
        )
    }
    if (showAddMembers) {
        AddMembersDialog(
            existing = memberList,
            currentUsername = currentUsername,
            onAdd = { picked ->
                showAddMembers = false
                scope.launch {
                    val d = NetworkModule.addGroupMembers(groupId, picked)
                    if (d != null) detail = d
                }
            },
            onDismiss = { showAddMembers = false }
        )
    }
    if (confirmResetLink) {
        GroupConfirmDialog(
            title = "Reset invite link?",
            message = "Everyone who has the current link will no longer be able to use it.",
            confirmLabel = "Reset",
            onConfirm = {
                confirmResetLink = false
                scope.launch {
                    if (NetworkModule.resetInviteCode(groupId) != null) {
                        NetworkModule.getGroupDetails(groupId)?.let { detail = it }
                        toast("Link reset — old links no longer work")
                    } else toast("Couldn't reset the link — try again")
                }
            },
            onDismiss = { confirmResetLink = false }
        )
    }
    if (showBannedKeywords) {
        BannedKeywordsDialog(
            keywords = bannedKeywords,
            isOwner = viewerIsOwner,
            onChange = { updated ->
                scope.launch {
                    val d = NetworkModule.setGroupSettings(groupId, bannedKeywords = updated)
                    if (d != null) detail = d
                    else toast("Couldn't update the word list — try again")
                }
            },
            onDismiss = { showBannedKeywords = false }
        )
    }
    memberToRemove?.let { m ->
        GroupConfirmDialog(
            title = "Remove @${m.lowercase()}?",
            message = "They'll be removed from the group and stop receiving its messages. Banning also stops them rejoining.",
            confirmLabel = "Remove",
            onConfirm = {
                memberToRemove = null
                scope.launch {
                    val d = NetworkModule.removeGroupMember(groupId, m)
                    if (d != null) detail = d
                }
            },
            onDismiss = { memberToRemove = null },
            secondaryLabel = "Remove and ban",
            onSecondary = {
                memberToRemove = null
                scope.launch {
                    val d = NetworkModule.removeGroupMember(groupId, m, ban = true)
                    if (d != null) {
                        detail = d
                        toast("@${m.lowercase()} was removed and banned")
                    } else toast("Couldn't remove @${m.lowercase()} — try again")
                }
            }
        )
    }
    if (showSendPicker) {
        GroupChoiceDialog(
            title = "Who can send messages?",
            message = "When only the owner can send, members can still read, react and see everything.",
            options = listOf("All Members", "Only Owner"),
            selectedIndex = if (sendPermission == "owner") 1 else 0,
            onSelect = { i ->
                scope.launch {
                    val d = NetworkModule.setGroupSettings(groupId, sendPermission = if (i == 1) "owner" else "all")
                    if (d != null) detail = d else toast("Couldn't save — try again")
                }
            },
            onDismiss = { showSendPicker = false }
        )
    }
    if (showSlowPicker) {
        GroupChoiceDialog(
            title = "Slow mode",
            message = "Members have to wait this long between messages. You're never slowed down.",
            options = SLOW_MODE_SECONDS.map { slowModeLabel(it) },
            selectedIndex = SLOW_MODE_SECONDS.indexOf(slowModeSeconds).coerceAtLeast(0),
            onSelect = { i ->
                scope.launch {
                    val d = NetworkModule.setGroupSettings(groupId, slowModeSeconds = SLOW_MODE_SECONDS[i])
                    if (d != null) detail = d else toast("Couldn't save — try again")
                }
            },
            onDismiss = { showSlowPicker = false }
        )
    }
    if (showQuietPicker) {
        GroupQuietHoursDialog(
            start = GroupNotify.quietStart(context, groupId),
            end = GroupNotify.quietEnd(context, groupId),
            onSave = { from, to ->
                GroupNotify.setQuietHours(context, groupId, from, to)
                quietVersion++
                showQuietPicker = false
                if (!GroupPrefs.get(context, groupId, "Quiet hours", false)) {
                    toast("Turn on Quiet hours to use this schedule")
                }
            },
            onDismiss = { showQuietPicker = false }
        )
    }
    if (showBans) {
        BannedMembersDialog(
            bans = bans,
            onUnban = { username, done ->
                scope.launch {
                    val left = NetworkModule.unbanGroupMember(groupId, username)
                    if (left != null) {
                        bans = left
                        NetworkModule.getGroupDetails(groupId)?.let { detail = it }
                    } else toast("Couldn't unban — try again")
                    done(left != null)
                }
            },
            onDismiss = { showBans = false }
        )
    }
    eventToDelete?.let { ev ->
        GroupConfirmDialog(
            title = "Delete event?",
            message = "\"${ev.title}\" will be removed for everyone in the group.",
            confirmLabel = "Delete",
            onConfirm = {
                eventToDelete = null
                removingEventId = ev.id
            },
            onDismiss = { eventToDelete = null }
        )
    }
}

/** A countdown event row: sparkle tile + title/date + a live-ticking countdown. */
@Composable
private fun GroupEventRow(
    event: GroupEvent,
    canRemove: Boolean,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(Color(0xFFFF9F0A), AppIcons.AutoAwesome)
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                event.title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(alpha = 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                formatEventDate(event.at),
                fontSize = 12.sp,
                color = AppTheme.textPrimary.copy(alpha = 0.4f),
                fontWeight = FontWeight.Medium
            )
        }
        Spacer(Modifier.width(8.dp))
        CountdownText(event.at.toLongOrNull())
        if (canRemove) {
            Spacer(Modifier.width(12.dp))
            Icon(
                AppIcons.Close,
                contentDescription = "Remove event",
                tint = AppTheme.textPrimary.copy(alpha = 0.3f),
                modifier = Modifier
                    .size(16.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onRemove
                    )
            )
        }
    }
}

/** Self-ticking countdown label â€” recomposes once a second on its own. */
@Composable
private fun CountdownText(
    targetMs: Long?,
    fontSize: TextUnit = 14.sp,
    fontWeight: FontWeight = FontWeight.Bold,
    color: Color = AppTheme.accent
) {
    var now by remember(targetMs) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(targetMs) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    val past = targetMs != null && targetMs - now <= 0
    Text(
        text = if (targetMs == null) "â€”" else formatCountdown(targetMs - now),
        fontSize = fontSize,
        fontWeight = fontWeight,
        color = if (past) color.copy(alpha = 0.5f) else color,
        letterSpacing = (-0.5).sp
    )
}

/** Dramatic ticking clock in "D:HH:MM:SS" form (days : hours : minutes : seconds). */
private fun formatCountdown(diffMs: Long): String {
    val totalSec = (if (diffMs > 0) diffMs else 0L) / 1000
    val d = totalSec / 86400
    val h = (totalSec % 86400) / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return "%d:%02d:%02d:%02d".format(d, h, m, s)
}

private fun formatEventDate(at: String): String {
    val ms = at.toLongOrNull() ?: return ""
    return java.text.SimpleDateFormat("MMM d, yyyy â€¢ HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(ms))
}

/** Walk the Context chain to the hosting Activity (for window flags). */
private tailrec fun Context.findSecureActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findSecureActivity()
    else -> null
}

/** A rounded white card that groups inset list rows (Media/Files/Links,
 *  members, settings). Matches the iOS-style grouped-table look. */
@Composable
private fun GroupSectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(frostedSurface)
            .border(0.5.dp, AppTheme.divider, RoundedCornerShape(24.dp))
            .padding(vertical = 4.dp),
        content = content
    )
}

/** Hairline divider, inset to clear the leading icon/avatar gutter. */
@Composable
private fun GroupRowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 66.dp)
            .height(0.5.dp)
            .background(AppTheme.divider)
    )
}

/** A small rounded square holding a white glyph on a colour fill. */
@Composable
private fun IconTile(color: Color, icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

/** A tappable list row: [IconTile] + title + optional trailing value + chevron. */
@Composable
private fun GroupIconRow(
    iconColor: Color,
    icon: ImageVector,
    title: String,
    value: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(iconColor, icon)
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = AppTheme.textPrimary.copy(alpha = 0.88f),
            modifier = Modifier.weight(1f)
        )
        if (value != null) {
            Text(
                text = value,
                fontSize = 14.sp,
                color = AppTheme.textPrimary.copy(alpha = 0.4f),
                fontWeight = FontWeight.Medium
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            AppIcons.ChevronRight,
            contentDescription = null,
            tint = AppTheme.textPrimary.copy(alpha = 0.25f),
            modifier = Modifier.size(16.dp)
        )
    }
}

/** A quick-action tile (Mute / Search / Share / Leave) with an optional
 *  status line under the label (e.g. Mute â†’ "Off"). */
@Composable
private fun GroupActionTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    status: String? = null,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(frostedSurface)
            .border(0.5.dp, AppTheme.divider, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(23.dp))
        Text(
            text = label,
            color = AppTheme.textPrimary.copy(alpha = 0.85f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        Text(
            text = status ?: "",
            color = AppTheme.textPrimary.copy(alpha = 0.4f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun GroupMemberRow(
    username: String,
    isMe: Boolean,
    isOwner: Boolean,
    onOptions: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(
            name = username,
            modifier = Modifier.size(44.dp),
            fontSize = 17.sp
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isMe) "You" else username.replaceFirstChar { it.uppercase() },
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(alpha = 0.88f),
                maxLines = 1
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "@${username.lowercase()}",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = AppTheme.textPrimary.copy(alpha = 0.4f),
                maxLines = 1
            )
        }
        if (isOwner) {
            // Owner pill.
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (AppTheme.dark) Color(0xFF322A4D) else Color(0xFFEDE9FE))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "Owner",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (AppTheme.dark) Color(0xFFC4B0FF) else Color(0xFF7C3AED)
                )
            }
        } else {
            Icon(
                AppIcons.MoreHoriz,
                contentDescription = "Member options",
                tint = AppTheme.textPrimary.copy(alpha = 0.35f),
                modifier = Modifier
                    .size(22.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOptions
                    )
            )
        }
    }
}

/**
 * Channel invite card â€” the invite QR + a copyable/shareable link. Shown on a
 * channel's info page (channels are invite-only). The QR always sits on white
 * so it scans in dark mode too.
 */
@Composable
private fun ChannelInviteCard(
    inviteCode: String,
    channelName: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val link = inviteLinkFor(inviteCode)
    val sizePx = with(density) { 150.dp.roundToPx() }

    var qr by remember(inviteCode) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(inviteCode) {
        qr = withContext(Dispatchers.Default) { qrBitmap(link, sizePx)?.asImageBitmap() }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(frostedSurface)
            .border(0.5.dp, AppTheme.divider, RoundedCornerShape(24.dp))
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White)
                .padding(14.dp),
            contentAlignment = Alignment.Center
        ) {
            val bmp = qr
            if (bmp != null) {
                Image(bitmap = bmp, contentDescription = "Invite QR code", modifier = Modifier.size(150.dp))
            } else {
                Box(Modifier.size(150.dp))
            }
        }

        Spacer(Modifier.height(14.dp))

        // Link + copy.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(ProfileSurfaces.cardAlt)
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                link.removePrefix("https://"),
                fontSize = 13.sp,
                color = AppTheme.textPrimary.copy(alpha = 0.8f),
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent)
                    .clickable {
                        clipboard.setText(AnnotatedString(link))
                        android.widget.Toast.makeText(context, "Invite link copied", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("Copy", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }

        Spacer(Modifier.height(10.dp))

        // Share.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(AppTheme.accent)
                .clickable {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Join \"$channelName\" on Alline: $link")
                    }
                    runCatching { context.startActivity(Intent.createChooser(send, "Share invite")) }
                }
                .padding(vertical = 13.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Send, null, tint = Color.White, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Share invite", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

/** A settings row with an [IconTile], a title + subtitle, and a trailing [MiniSwitch]. */
@Composable
private fun ChannelToggleRow(
    iconColor: Color,
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onChange(!checked) }
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(iconColor, icon)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = AppTheme.textPrimary.copy(alpha = 0.88f)
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = AppTheme.textPrimary.copy(alpha = 0.4f)
            )
        }
        Spacer(Modifier.width(12.dp))
        MiniSwitch(checked = checked, onChange = onChange)
    }
}

/** Compact theme-aware animated switch â€” track lerps greyâ†’accent, thumb slides. */
@Composable
private fun MiniSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val frac by animateFloatAsState(if (checked) 1f else 0f, tween(180), label = "miniSwitch")
    val track = lerp(AppTheme.textPrimary.copy(alpha = 0.18f), AppTheme.accent, frac)
    Box(
        modifier = Modifier
            .size(width = 46.dp, height = 28.dp)
            .clip(CircleShape)
            .background(track)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onChange(!checked) }
            )
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = 18.dp * frac)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/**
 * The entire body of a channel's info page: a compact STATS card (messages,
 * media, polls, subscribers, created-since) and a single Notifications setting.
 * Deliberately minimal â€” a channel is a broadcast feed, not a group, so none of
 * the group machinery (description editor, events, member roster, permissions)
 * appears here.
 */
@Composable
private fun ColumnScope.ChannelMinimalBody(
    stats: GroupStats?,
    subscriberFallback: Int,
    createdAt: String?,
    isMuted: Boolean,
    onNotifications: () -> Unit
) {
    fun n(v: Int?): String = v?.toString() ?: "â€¦"

    Spacer(Modifier.height(20.dp))
    Text(
        text = "STATISTICS",
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(alpha = 0.4f),
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 26.dp, bottom = 10.dp)
    )
    GroupSectionCard(modifier = Modifier.padding(horizontal = 20.dp)) {
        GroupStatRow(Color(0xFF7C6CF0), AppIcons.ChatBubble, "Messages", n(stats?.posts))
        GroupRowDivider()
        GroupStatRow(Color(0xFF3B82F6), AppIcons.PhotoCamera, "Media", n(stats?.let { it.photos + it.videos }))
        GroupRowDivider()
        GroupStatRow(Color(0xFFFF9500), AppIcons.Description, "Polls", n(stats?.polls))
        GroupRowDivider()
        GroupStatRow(Color(0xFF34C759), AppIcons.GroupAdd, "Subscribers", (stats?.subscribers ?: subscriberFallback).toString())
        GroupRowDivider()
        GroupStatRow(Color(0xFF8E8E93), AppIcons.AutoAwesome, "Created", formatCreatedSince(createdAt ?: stats?.createdAt))
    }

    Spacer(Modifier.height(26.dp))
    Text(
        text = "SETTINGS",
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(alpha = 0.4f),
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 26.dp, bottom = 10.dp)
    )
    GroupSectionCard(modifier = Modifier.padding(horizontal = 20.dp)) {
        GroupIconRow(
            iconColor = Color(0xFF7C6CF0),
            icon = AppIcons.Notifications,
            title = "Notifications",
            value = if (isMuted) "Off" else "On",
            onClick = onNotifications
        )
    }
}

/** A non-interactive stat row: [IconTile] + title + right-aligned value (no chevron). */
@Composable
private fun GroupStatRow(
    iconColor: Color,
    icon: ImageVector,
    title: String,
    value: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(iconColor, icon)
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = AppTheme.textPrimary.copy(alpha = 0.88f),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppTheme.textPrimary.copy(alpha = 0.5f)
        )
    }
}

/** ISO-8601 -> "MMM d, yyyy" for the channel's "Created" stat. */
private fun formatCreatedSince(iso: String?): String {
    if (iso.isNullOrBlank()) return "â€”"
    return try {
        val parsed = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(iso.take(10))
        if (parsed != null)
            java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault()).format(parsed)
        else "â€”"
    } catch (_: Exception) {
        "â€”"
    }
}
