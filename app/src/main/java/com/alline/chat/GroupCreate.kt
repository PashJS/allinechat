package com.alline.chat

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.components.GlassIconButton

/**
 * Group creation — a tall liquid-glass sheet that slides up over the chat
 * list (rendered in-composition like ForwardSheet so the glass header
 * buttons sample the real backdrop). Two steps:
 *   1. Pick ≥2 Alline users (rounded white picker card; glass check advances).
 *   2. Name + photo, then the glass check creates.
 *
 * E2EE is handled in ChatScreen (wrap to the union of all members' device
 * keys); this only builds the member list + metadata.
 */
@Composable
fun GroupCreateSheet(
    currentUser: UserInfo,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onCreated: (ChatPreview) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Slide-in on appear; slide-out then dismiss when the user backs out.
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    fun close() { visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) onDismiss()
    }

    var step by remember { mutableStateOf(0) }
    var directory by remember { mutableStateOf<List<UserInfo>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateMapOf<String, UserInfo>() }

    var groupName by remember { mutableStateOf("") }
    var avatarBytes by remember { mutableStateOf<ByteArray?>(null) }
    var avatarPreview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var creating by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var visibility by remember { mutableStateOf("private") }  // "private" or "public"

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes != null) {
                avatarBytes = bytes
                avatarPreview = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
            }
        }
    }

    LaunchedEffect(Unit) {
        directory = NetworkModule.getUsers().filter { it.id != currentUser.id }
    }

    val visibleUsers = remember(query, directory) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) directory else directory.filter { it.username.lowercase().contains(q) }
    }

    Box(modifier = Modifier.fillMaxSize().zIndex(50f)) {
        // Scrim.
        AnimatedVisibility(visibleState = visibleState, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() }
            )
        }

        // The sheet.
        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it },
            exit = slideOutVertically(tween(260)) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(AppTheme.screenBg)
                    .navigationBarsPadding()
            ) {
                // Grab handle.
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(width = 38.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(AppTheme.textPrimary.copy(alpha = 0.18f))
                )

                // Header: back/close + centered title + glass check, over a
                // white→transparent fade (top to bottom).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pageHeaderBackground()
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconButton(
                        onClick = { if (step == 1) step = 0 else close() },
                        backdrop = masterBackdrop,
                        icon = if (step == 1) AppIcons.ArrowBackIosNew else AppIcons.Close,
                        contentDescription = null,
                        size = 42.dp,
                        iconSize = 18.dp
                    )
                    Text(
                        if (step == 0) "New Group" else "Group Details",
                        color = AppTheme.textPrimary, fontSize = 22.sp,
                        fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    val canAdvance = if (step == 0) selected.size >= 2 else groupName.isNotBlank()
                    if (creating) {
                        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AppTheme.accent)
                        }
                    } else {
                        GlassIconButton(
                            onClick = {
                                if (!canAdvance) return@GlassIconButton
                                if (step == 0) { step = 1; return@GlassIconButton }
                                creating = true
                                errorText = null
                                scope.launch {
                                    val avatarUrl = avatarBytes?.let { NetworkModule.uploadImage(it, "image/jpeg") }
                                    val created = NetworkModule.createGroup(
                                        name = groupName.trim(),
                                        members = selected.values.map { it.username },
                                        avatar = avatarUrl,
                                        visibility = visibility,
                                        isChannel = false
                                    )
                                    if (created != null) onCreated(created)
                                    else { creating = false; errorText = "Couldn't create the group. Make sure everyone is on Alline." }
                                }
                            },
                            backdrop = masterBackdrop,
                            icon = AppIcons.Check,
                            contentDescription = null,
                            style = if (canAdvance) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular,
                            size = 42.dp,
                            iconSize = 20.dp,
                            enabled = canAdvance
                        )
                    }
                }

                if (step == 0) {
                    StepMembers(visibleUsers, selected, query, { query = it })
                } else {
                    StepDetails(
                        groupName, { groupName = it },
                        selected.size + 1,
                        avatarPreview, { picker.launch("image/*") },
                        errorText,
                        visibility, { visibility = it }
                    )
                }
            }
        }
    }
}

/** The member picker — shared with chat folders' "Select contacts" (ChatFolders.kt). */
@Composable
internal fun ColumnScope.StepMembers(
    visibleUsers: List<UserInfo>,
    selected: MutableMap<String, UserInfo>,
    query: String,
    onQuery: (String) -> Unit,
    hint: String = "Pick at least 2 people",
) {
    // Search bar (iOS rounded field).
    Box(
        modifier = Modifier
            .fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(22.dp)).background(AppTheme.card)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Search, null, tint = AppTheme.textPrimary.copy(alpha = 0.4f), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query, onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Search by @username", color = AppTheme.textPrimary.copy(alpha = 0.4f), fontSize = 16.sp, fontFamily = SFFontFamily)
                        inner()
                    }
                }
            )
        }
    }

    // Selected chips.
    if (selected.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            selected.values.forEach { u ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(58.dp)) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        LiquidAvatar(name = u.username, avatarUrl = u.avatar, modifier = Modifier.size(54.dp), fontSize = 20.sp)
                        Box(
                            modifier = Modifier.size(20.dp).clip(CircleShape).background(AppTheme.card)
                                .clickable { selected.remove(u.username.lowercase()) },
                            contentAlignment = Alignment.Center
                        ) { Icon(AppIcons.Close, null, tint = AppTheme.textPrimary.copy(alpha = 0.6f), modifier = Modifier.size(15.dp)) }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text("@${u.username}", fontSize = 11.sp, color = Color(0xFF8E8E93), maxLines = 1, fontFamily = SFFontFamily)
                }
            }
        }
    }

    Text(
        hint,
        modifier = Modifier.padding(start = 22.dp, top = 10.dp, bottom = 6.dp),
        fontSize = 13.sp, color = Color(0xFF8E8E93), fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold
    )

    // Rounded white picker card.
    Box(
        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(26.dp)).background(AppTheme.card)
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize().padding(vertical = 6.dp)) {
            itemsIndexed(visibleUsers, key = { _, u -> u.id }) { index, u ->
                val key = u.username.lowercase()
                val isSel = selected.containsKey(key)
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable { if (isSel) selected.remove(key) else selected[key] = u }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiquidAvatar(name = u.username, avatarUrl = u.avatar, modifier = Modifier.size(46.dp), fontSize = 18.sp)
                    Spacer(Modifier.width(14.dp))
                    Text("@${u.username}", modifier = Modifier.weight(1f), color = AppTheme.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
                    Box(
                        modifier = Modifier.size(24.dp).clip(CircleShape)
                            .background(if (isSel) AppTheme.accent else Color.Black.copy(alpha = 0.06f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSel) Icon(AppIcons.Check, null, tint = Color.White, modifier = Modifier.size(11.dp))
                    }
                }
                if (index < visibleUsers.lastIndex) {
                    Box(Modifier.padding(start = 76.dp).fillMaxWidth().height(0.5.dp).background(Color.Black.copy(alpha = 0.06f)))
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.StepDetails(
    groupName: String,
    onName: (String) -> Unit,
    memberCount: Int,
    avatarPreview: androidx.compose.ui.graphics.ImageBitmap?,
    onPickPhoto: () -> Unit,
    errorText: String?,
    visibility: String,
    onVisibilityChange: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(104.dp).clip(CircleShape).background(AppTheme.card).clickable { onPickPhoto() },
            contentAlignment = Alignment.Center
        ) {
            if (avatarPreview != null) {
                Image(bitmap = avatarPreview, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(AppIcons.PhotoCamera, null, tint = AppTheme.accent, modifier = Modifier.size(34.dp))
            }
        }
        Text("Add photo", modifier = Modifier.padding(top = 8.dp), fontSize = 13.sp, color = AppTheme.accent, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold)

        Spacer(Modifier.height(22.dp))

        // Name field in a rounded white card.
        Box(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AppTheme.card)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = groupName, onValueChange = onName, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 17.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (groupName.isEmpty()) Text("Group name", color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 17.sp, fontFamily = SFFontFamily)
                        inner()
                    }
                }
            )
        }

        Text(
            "$memberCount members",
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 12.dp),
            fontSize = 13.sp, color = Color(0xFF8E8E93), fontFamily = SFFontFamily, textAlign = TextAlign.Start
        )

        // Visibility toggle (animated Private/Public segmented control).
        Spacer(Modifier.height(20.dp))
        VisibilitySegmentedToggle(
            visibility = visibility,
            onChange = onVisibilityChange,
            privateSub = "Invite only",
            publicSub = "In Discover"
        )
        Text(
            if (visibility == "public") "Anyone can find and join this group from Discover."
            else "Only people you add or invite can join.",
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 10.dp),
            fontSize = 12.sp, color = Color(0xFF8E8E93), fontFamily = SFFontFamily, textAlign = TextAlign.Start
        )

        if (errorText != null) {
            Spacer(Modifier.height(14.dp))
            Text(errorText, color = Color(0xFFFF3B30), fontSize = 14.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center)
        }
    }
}
