package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The full story-viewing experience:
 *  • opens by scaling up from the tapped story circle (and closes back into it)
 *  • segmented progress bars that auto-advance (images 5s, videos 15s)
 *  • hold anywhere to pause; tap left/right thirds for prev/next item
 *  • swipe between AUTHORS with the iconic 3-D cube transition
 *  • "Reply privately…" bar (E2E DM to the author) + like + comment buttons
 *  • a slide-up comment composer, cycling translucent comment bubbles in the
 *    bottom-right (rotates every 3s), and a full comments sheet with likes
 */
@Composable
fun StoryPagerViewer(
    users: List<String>,
    startIndex: Int,
    me: String,
    sourceBounds: Rect?,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()

    // 0 → closed (at the tapped circle) … 1 → fully open.
    val enter = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }
    fun requestExit() {
        if (closing) return
        closing = true
        scope.launch {
            enter.animateTo(0f, tween(280, easing = FastOutSlowInEasing))
            onDismiss()
        }
    }
    androidx.activity.compose.BackHandler { requestExit() }

    val pagerState = rememberPagerState(initialPage = startIndex.coerceIn(0, (users.size - 1).coerceAtLeast(0))) { users.size }

    Box(modifier = Modifier.fillMaxSize().zIndex(60f)) {
        // Scrim fades with the open/close progress.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = enter.value)))

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // 0px → full screen on open, full screen → 0px on close,
                    // growing out of (and shrinking back into) the tapped
                    // story circle's position.
                    val t = enter.value
                    scaleX = t
                    scaleY = t
                    if (sourceBounds != null && sourceBounds.width > 1f) {
                        translationX = (sourceBounds.center.x - size.width / 2f) * (1f - t)
                        translationY = (sourceBounds.center.y - size.height / 2f) * (1f - t)
                    }
                    clip = true
                    shape = RoundedCornerShape(((1f - t) * 200f).dp)
                }
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // The iconic story cube: pages pivot around the shared
                        // edge — the outgoing page on its trailing edge, the
                        // incoming one on its leading edge.
                        .graphicsLayer {
                            val d = (-pagerState.getOffsetDistanceInPages(page)).coerceIn(-1f, 1f)
                            cameraDistance = 20f * density
                            transformOrigin = TransformOrigin(if (d > 0f) 1f else 0f, 0.5f)
                            rotationY = -90f * d
                        }
                ) {
                    StoryPage(
                        username = users[page],
                        me = me,
                        isActive = pagerState.currentPage == page && !closing,
                        onFinished = {
                            scope.launch {
                                if (page < users.lastIndex) pagerState.animateScrollToPage(page + 1)
                                else requestExit()
                            }
                        },
                        onPrevUser = {
                            scope.launch { if (page > 0) pagerState.animateScrollToPage(page - 1) }
                        },
                        onExit = { requestExit() }
                    )
                }
            }
        }
    }
}

// ─── One author's stories ─────────────────────────────────────────────────────

@Composable
private fun StoryPage(
    username: String,
    me: String,
    isActive: Boolean,
    onFinished: () -> Unit,
    onPrevUser: () -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val isMe = username.equals(me, ignoreCase = true)

    var stories by remember(username) { mutableStateOf<List<NetworkModule.Story>?>(null) }
    var index by remember(username) { mutableIntStateOf(0) }
    var pressing by remember { mutableStateOf(false) }
    var replyFocused by remember { mutableStateOf(false) }
    var replyText by remember(username) { mutableStateOf("") }
    var commentMode by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }

    LaunchedEffect(username) {
        val loaded = NetworkModule.getStories(username)
        stories = loaded
        loaded.maxByOrNull { it.createdAt }?.createdAt?.let { StoryFeedState.markSeen(username, it) }
    }

    fun updateStory(updated: NetworkModule.Story) {
        stories = stories?.map { if (it.id == updated.id) updated else it }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        val list = stories
        when {
            list == null -> {
                CircularProgressIndicator(
                    color = Color.White, strokeWidth = 2.dp,
                    modifier = Modifier.align(Alignment.Center).size(30.dp)
                )
            }
            list.isEmpty() -> {
                // Everything expired/deleted while we were looking — move on.
                LaunchedEffect(Unit) { onFinished() }
            }
            else -> {
                val safeIndex = index.coerceIn(0, list.lastIndex)
                val story = list[safeIndex]
                val paused = pressing || commentMode || showComments || replyFocused || !isActive

                // ── Media ──
                // The real clip length (ms), reported by the player — the
                // progress bar runs for EXACTLY this long. Null until known.
                var videoDurMs by remember(story.id) { mutableStateOf<Long?>(null) }
                key(story.id) {
                    if (story.mediaType == "video") {
                        StoryVideoPlayer(
                            url = NetworkModule.absoluteUrl(story.mediaUrl),
                            modifier = Modifier.fillMaxSize(),
                            paused = paused,
                            onDuration = { videoDurMs = it }
                        )
                    } else {
                        AsyncImage(
                            model = NetworkModule.absoluteUrl(story.mediaUrl),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }
                }

                // ── Hold-to-pause + tap zones (under the chrome) ──
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 84.dp, bottom = 104.dp)
                        .pointerInput(story.id, list.size) {
                            detectTapGestures(
                                onPress = {
                                    pressing = true
                                    try { tryAwaitRelease() } finally { pressing = false }
                                },
                                onTap = { offset ->
                                    if (offset.x < size.width * 0.33f) {
                                        if (safeIndex > 0) index = safeIndex - 1 else onPrevUser()
                                    } else {
                                        if (safeIndex < list.lastIndex) index = safeIndex + 1 else onFinished()
                                    }
                                }
                            )
                        }
                )

                // ── Progress segments (animated even for images) ──
                val progress = remember(story.id) { Animatable(0f) }
                LaunchedEffect(story.id, paused, videoDurMs) {
                    if (paused) return@LaunchedEffect
                    // Cube-swiping back to an author whose story already ran to
                    // completion restarts it instead of instantly re-advancing.
                    if (progress.value >= 1f) progress.snapTo(0f)
                    // Videos: the bar runs for the clip's REAL length (wait for
                    // the player to report it). Images: 5s.
                    val durMs: Long = if (story.mediaType == "video")
                        (videoDurMs ?: return@LaunchedEffect)
                    else 5_000L
                    val remaining = ((1f - progress.value) * durMs).toInt().coerceAtLeast(60)
                    val result = progress.animateTo(1f, tween(remaining, easing = LinearEasing))
                    if (result.endReason == AnimationEndReason.Finished) {
                        if (safeIndex < list.lastIndex) index = safeIndex + 1 else onFinished()
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    list.forEachIndexed { i, _ ->
                        Box(
                            Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp))
                                .background(Color.White.copy(0.3f))
                        ) {
                            val fill = when {
                                i < safeIndex -> 1f
                                i == safeIndex -> progress.value
                                else -> 0f
                            }
                            if (fill > 0f) {
                                Box(
                                    Modifier.fillMaxHeight().fillMaxWidth(fill)
                                        .clip(RoundedCornerShape(2.dp)).background(Color.White)
                                )
                            }
                        }
                    }
                }

                // ── Header: author + time (left) · delete + close (top-RIGHT) ──
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 22.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val entry = StoryFeedState.entryFor(username)
                    LiquidAvatar(
                        name = entry?.displayName?.ifBlank { username } ?: username,
                        avatarUrl = entry?.avatar,
                        modifier = Modifier.size(34.dp),
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.width(9.dp))
                    // Fixed max width (no weight) so the lone weighted Spacer
                    // below owns ALL leftover space — pinning ✕ hard right.
                    Text(
                        text = if (isMe) "Your Story" else (entry?.displayName?.ifBlank { username } ?: username),
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        fontFamily = SFFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 190.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = storyTimeAgo(story.createdAt),
                        color = Color.White.copy(0.65f), fontSize = 12.sp, fontFamily = SFFontFamily
                    )
                    Spacer(Modifier.weight(1f))
                    if (isMe) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(0.4f))
                                .clickable {
                                    scope.launch {
                                        if (NetworkModule.deleteStory(story.id)) {
                                            val remaining = NetworkModule.getStories(username)
                                            stories = remaining
                                            index = 0
                                            if (remaining.isEmpty()) onExit()
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) { Icon(AppIcons.DeleteOutline, "Delete story", tint = Color.White, modifier = Modifier.size(17.dp)) }
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color.Black.copy(0.4f))
                            .clickable { onExit() },
                        contentAlignment = Alignment.Center
                    ) { Icon(AppIcons.Close, "Close", tint = Color.White, modifier = Modifier.size(16.dp)) }
                }

                // ── Cycling comment bubbles (bottom-right, 3s rotation) ──
                if (story.comments.isNotEmpty() && !commentMode && !showComments) {
                    var bubbleIdx by remember(story.id) { mutableIntStateOf(0) }
                    LaunchedEffect(story.id, story.comments.size, paused) {
                        if (story.comments.size <= 1) return@LaunchedEffect
                        while (true) {
                            delay(3000)
                            if (!paused) bubbleIdx += 1
                        }
                    }
                    val visible = story.comments[bubbleIdx % story.comments.size]
                    AnimatedContent(
                        targetState = visible,
                        transitionSpec = {
                            (slideInVertically(tween(260)) { it / 2 } + fadeIn(tween(260)))
                                .togetherWith(slideOutVertically(tween(220)) { -it / 2 } + fadeOut(tween(200)))
                        },
                        label = "storyCommentBubble",
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 112.dp)
                    ) { c ->
                        Column(
                            modifier = Modifier
                                .widthIn(max = 230.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.Black.copy(0.35f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { showComments = true }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                c.sender, color = Color.White.copy(0.85f), fontSize = 11.sp,
                                fontWeight = FontWeight.Bold, fontFamily = SFFontFamily
                            )
                            Text(
                                c.text, color = Color.White, fontSize = 13.sp, fontFamily = SFFontFamily,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // ── Bottom bar: Reply privately… + like + comment ──
                // The bar rises with the keyboard ONLY while typing a private
                // reply (its own field must stay visible). Opening the COMMENT
                // composer must NOT push these controls up — the composer is
                // its own overlay above the keyboard.
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .then(if (replyFocused) Modifier.imePadding() else Modifier)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!isMe) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .border(1.dp, Color.White.copy(0.55f), RoundedCornerShape(percent = 50))
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (replyText.isEmpty()) {
                                Text(
                                    "Reply privately...", color = Color.White.copy(0.6f),
                                    fontSize = 14.sp, fontFamily = SFFontFamily
                                )
                            }
                            BasicTextField(
                                value = replyText,
                                onValueChange = { replyText = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = Color.White, fontSize = 14.sp, fontFamily = SFFontFamily
                                ),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { replyFocused = it.isFocused }
                            )
                            if (replyText.isNotBlank()) {
                                Icon(
                                    AppIcons.Send, "Send reply", tint = Color.White,
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .size(20.dp)
                                        .clickable {
                                            val text = replyText.trim()
                                            replyText = ""
                                            focusManager.clearFocus()
                                            scope.launch {
                                                val ok = sendStoryReply(context, me, username, "↩️ Story reply: $text")
                                                android.widget.Toast.makeText(
                                                    context,
                                                    if (ok) "Reply sent" else "Couldn't send reply",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        // Like — instant optimistic toggle.
                        Icon(
                            imageVector = if (story.myLiked) AppIcons.HeartFill else AppIcons.Heart,
                            contentDescription = "Like story",
                            tint = if (story.myLiked) Color(0xFFFF3B5C) else Color.White,
                            modifier = Modifier
                                .size(27.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    val optimistic = story.copy(
                                        myLiked = !story.myLiked,
                                        likes = (story.likes + if (story.myLiked) -1 else 1).coerceAtLeast(0)
                                    )
                                    updateStory(optimistic)
                                    scope.launch {
                                        NetworkModule.likeStory(story.id)?.let { r ->
                                            updateStory(optimistic.copy(myLiked = r.liked, likes = r.likes))
                                        }
                                    }
                                }
                        )
                        Spacer(Modifier.width(14.dp))
                    } else {
                        Spacer(Modifier.weight(1f))
                        if (story.likes > 0) {
                            Icon(AppIcons.HeartFill, null, tint = Color(0xFFFF3B5C), modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("${story.likes}", color = Color.White, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
                            Spacer(Modifier.width(14.dp))
                        }
                    }
                    // Comment — opens the slide-up composer with the keyboard.
                    Box {
                        Icon(
                            AppIcons.ChatBubble, "Comment", tint = Color.White,
                            modifier = Modifier
                                .size(26.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { commentMode = true }
                        )
                        if (story.comments.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 7.dp, y = (-5).dp)
                                    .clip(RoundedCornerShape(percent = 50))
                                    .background(AppTheme.accent)
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    "${story.comments.size}", color = Color.White, fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold, fontFamily = SFFontFamily
                                )
                            }
                        }
                    }
                }

                // ── Slide-up comment composer ──
                StoryCommentComposer(
                    visible = commentMode,
                    onDismiss = { commentMode = false },
                    onSend = { text ->
                        scope.launch {
                            val c = NetworkModule.addStoryComment(story.id, text)
                            if (c != null) {
                                updateStory(story.copy(comments = story.comments + c))
                            } else {
                                android.widget.Toast.makeText(context, "Couldn't comment", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                        commentMode = false
                    }
                )

                // ── All-comments sheet (with per-comment likes) ──
                StoryCommentsSheet(
                    visible = showComments,
                    story = story,
                    onDismiss = { showComments = false },
                    onToggleCommentLike = { comment ->
                        val updated = story.comments.map {
                            if (it.id == comment.id)
                                it.copy(
                                    myLiked = !it.myLiked,
                                    likes = (it.likes + if (it.myLiked) -1 else 1).coerceAtLeast(0)
                                )
                            else it
                        }
                        updateStory(story.copy(comments = updated))
                        scope.launch {
                            NetworkModule.likeStoryComment(story.id, comment.id)?.let { r ->
                                updateStory(
                                    story.copy(comments = story.comments.map {
                                        if (it.id == comment.id) it.copy(myLiked = r.liked, likes = r.likes) else it
                                    })
                                )
                            }
                        }
                    },
                    onSend = { text ->
                        scope.launch {
                            val c = NetworkModule.addStoryComment(story.id, text)
                            if (c != null) updateStory(story.copy(comments = story.comments + c))
                        }
                    }
                )
            }
        }
    }
}

// ─── Comment composer (keyboard slides it up) ────────────────────────────────

@Composable
private fun StoryCommentComposer(
    visible: Boolean,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit
) {
    var text by remember(visible) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(150))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(0.35f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = onDismiss
                    )
            )
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(160))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 46.dp, max = 120.dp)
                        .clip(RoundedCornerShape(23.dp))
                        .background(Color(0xFF1C1C1E).copy(0.92f))
                        .padding(horizontal = 16.dp, vertical = 13.dp)
                ) {
                    if (text.isEmpty()) {
                        Text("Add a comment…", color = Color.White.copy(0.5f), fontSize = 14.sp, fontFamily = SFFontFamily)
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it },
                        textStyle = TextStyle(color = Color.White, fontSize = 14.sp, fontFamily = SFFontFamily),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(if (text.isNotBlank()) AppTheme.accent else Color.White.copy(0.18f))
                        .clickable(enabled = text.isNotBlank()) {
                            val t = text.trim()
                            if (t.isNotEmpty()) onSend(t)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppIcons.Send, "Send comment", tint = Color.White, modifier = Modifier.size(19.dp))
                }
            }
        }
    }
    LaunchedEffect(visible) {
        if (visible) {
            delay(120)   // let the slide-in start before pulling the keyboard
            runCatching { focusRequester.requestFocus() }
        }
    }
}

// ─── Comments sheet ──────────────────────────────────────────────────────────

@Composable
private fun StoryCommentsSheet(
    visible: Boolean,
    story: NetworkModule.Story,
    onDismiss: () -> Unit,
    onToggleCommentLike: (NetworkModule.StoryComment) -> Unit,
    onSend: (String) -> Unit
) {
    var text by remember(visible) { mutableStateOf("") }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(170))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = onDismiss
                    )
            )
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(220)),
            exit = slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(170))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.62f)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Color(0xFF141416))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Box(
                    Modifier.padding(top = 9.dp).align(Alignment.CenterHorizontally)
                        .size(width = 36.dp, height = 5.dp).clip(CircleShape)
                        .background(Color.White.copy(0.22f))
                )
                Text(
                    text = "Comments" + if (story.comments.isNotEmpty()) " (${story.comments.size})" else "",
                    color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    fontFamily = SFFontFamily,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)
                )
                if (story.comments.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            "No comments yet — say something",
                            color = Color.White.copy(0.45f), fontSize = 13.sp, fontFamily = SFFontFamily
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(story.comments, key = { it.id }) { c ->
                            Row(verticalAlignment = Alignment.Top) {
                                LiquidAvatar(
                                    name = c.sender, avatarUrl = null,
                                    modifier = Modifier.size(32.dp), fontSize = 13.sp
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            c.sender, color = Color.White, fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold, fontFamily = SFFontFamily
                                        )
                                        Spacer(Modifier.width(7.dp))
                                        Text(
                                            storyTimeAgo(c.at), color = Color.White.copy(0.4f),
                                            fontSize = 11.sp, fontFamily = SFFontFamily
                                        )
                                    }
                                    Text(
                                        c.text, color = Color.White.copy(0.92f), fontSize = 14.sp,
                                        fontFamily = SFFontFamily
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { onToggleCommentLike(c) }
                                ) {
                                    Icon(
                                        imageVector = if (c.myLiked) AppIcons.HeartFill else AppIcons.Heart,
                                        contentDescription = "Like comment",
                                        tint = if (c.myLiked) Color(0xFFFF3B5C) else Color.White.copy(0.6f),
                                        modifier = Modifier.size(17.dp)
                                    )
                                    if (c.likes > 0) {
                                        Text(
                                            "${c.likes}", color = Color.White.copy(0.6f),
                                            fontSize = 10.sp, fontFamily = SFFontFamily
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // Inline input at the bottom of the sheet.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(21.dp))
                            .background(Color.White.copy(0.08f))
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (text.isEmpty()) {
                            Text("Add a comment…", color = Color.White.copy(0.45f), fontSize = 13.sp, fontFamily = SFFontFamily)
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontFamily = SFFontFamily),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.width(9.dp))
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (text.isNotBlank()) AppTheme.accent else Color.White.copy(0.14f))
                            .clickable(enabled = text.isNotBlank()) {
                                val t = text.trim()
                                if (t.isNotEmpty()) { onSend(t); text = "" }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.Send, "Send comment", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

// ─── Helpers ─────────────────────────────────────────────────────────────────

/** "3m" / "2h" / "1d" from an ISO timestamp (minSdk-safe SimpleDateFormat). */
private fun storyTimeAgo(iso: String): String {
    val then = runCatching {
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .parse(iso)?.time
    }.getOrNull() ?: return ""
    val mins = ((System.currentTimeMillis() - then) / 60_000L).coerceAtLeast(0)
    return when {
        mins < 1 -> "now"
        mins < 60 -> "${mins}m"
        mins < 60 * 24 -> "${mins / 60}h"
        else -> "${mins / (60 * 24)}d"
    }
}

/**
 * "Reply privately…" — a normal 1:1 DM to the story's author, E2E-encrypted
 * to their trusted devices exactly like a chat send (plaintext fallback only
 * when neither side has published device keys, mirroring ChatScreen).
 */
private suspend fun sendStoryReply(
    context: android.content.Context,
    me: String,
    recipient: String,
    text: String
): Boolean {
    val socket = NetworkModule.activeSocket() ?: return false
    val payload = withContext(Dispatchers.IO) {
        runCatching {
            (SecureSend.sealDirect(context, me, recipient, text, false) as? SecureSend.Result.Ok)?.wire
        }.getOrNull()
    } ?: return false   // never a story reply in the clear
    socket.emit("send_message", JSONObject().apply {
        put("sender", me)
        put("recipient", recipient)
        put("text", payload)
    })
    return true
}
