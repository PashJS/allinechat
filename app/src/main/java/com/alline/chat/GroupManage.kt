package com.alline.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassSearchField

// ─────────────────────────────────────────────────────────────────────────
//  Shared building blocks for the group-management dialogs / sheets.
// ─────────────────────────────────────────────────────────────────────────

@Composable
internal fun GroupPill(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Flat: a plain text button, red when the action is, accent otherwise.
    val flat = com.alline.liquidglass.GlassMaterial.flat
    val flatFg = if (bg == Color(0xFFFF3B30) || fg == Color(0xFFFF3B30)) Color(0xFFFF3B30) else AppTheme.accent
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(if (flat) 44.dp else 50.dp)
            .clip(RoundedCornerShape(if (flat) 10.dp else 25.dp))
            .background(if (flat) Color.Transparent else bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        // SF Rounded Bold, like every other popup action button. Bold is the
        // only cut in that family, so a heavier weight would only be synthetic.
        Text(label, color = if (flat) flatFg else fg, fontSize = 17.sp, fontFamily = SFRoundedFontFamily,
            fontWeight = if (flat && bg.alpha < 0.5f) FontWeight.Normal else FontWeight.Bold)
    }
}

@Composable
internal fun DialogCard(content: @Composable ColumnScope.() -> Unit) {
    // Every group dialog pops in rather than appearing at full size.
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 420f))
    }
    Column(
        modifier = Modifier
            .graphicsLayer {
                val v = appear.value
                scaleX = 0.9f + 0.1f * v
                scaleY = 0.9f + 0.1f * v
                alpha = v.coerceIn(0f, 1f)
            }
            .then(if (com.alline.liquidglass.GlassMaterial.flat) Modifier.widthIn(max = 340.dp) else Modifier)
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clip(RoundedCornerShape(if (com.alline.liquidglass.GlassMaterial.flat) 14.dp else 34.dp))
            .animateContentSize(androidx.compose.animation.core.tween(240))
            .background(if (com.alline.liquidglass.GlassMaterial.flat) (if (AppTheme.dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F4)) else AppTheme.card)
            .padding(horizontal = 22.dp, vertical = if (com.alline.liquidglass.GlassMaterial.flat) 18.dp else 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

// ─── Text edit dialog (rename / description) ───────────────────────────────

@Composable
fun GroupTextEditDialog(
    title: String,
    initialText: String,
    placeholder: String,
    singleLine: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(initialText) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                title,
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(18.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (singleLine) 0.dp else 96.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(AppTheme.cardAlt)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                contentAlignment = Alignment.TopStart
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = singleLine,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily),
                    decorationBox = { inner ->
                        if (text.isEmpty()) {
                            Text(placeholder, color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 16.sp, fontFamily = SFFontFamily)
                        }
                        inner()
                    }
                )
            }
            Spacer(Modifier.height(20.dp))
            GroupPill("Save", AppTheme.accent, Color.White, onClick = { onConfirm(text.trim()) })
            Spacer(Modifier.height(10.dp))
            GroupPill("Cancel", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss)
        }
    }
}

// ─── Confirm dialog (remove member) ────────────────────────────────────────

@Composable
fun GroupConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: () -> Unit = {},
    // Red by default: most of these confirm something destructive.
    confirmColor: Color = Color(0xFFFF3B30)
) {
    if (com.alline.liquidglass.GlassMaterial.flat) {
        val destructive = confirmColor == Color(0xFFFF3B30)
        FlatAlert(title, message, buildList {
            add(FlatAlertAction("Cancel", onClick = onDismiss))
            add(FlatAlertAction(confirmLabel, destructive = destructive, preferred = !destructive, onClick = onConfirm))
            if (secondaryLabel != null) add(FlatAlertAction(secondaryLabel, destructive = true, onClick = onSecondary))
        }, onDismiss)
        return
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                title,
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Text(
                message,
                color = AppTheme.textPrimary.copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(20.dp))
            GroupPill(confirmLabel, confirmColor, Color.White, onClick = onConfirm)
            if (secondaryLabel != null) {
                Spacer(Modifier.height(10.dp))
                GroupPill(secondaryLabel, Color(0xFFFF3B30).copy(alpha = 0.12f), Color(0xFFFF3B30), onClick = onSecondary)
            }
            Spacer(Modifier.height(10.dp))
            GroupPill("Cancel", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss)
        }
    }
}

// ─── Banned keywords (owner edits, everyone can see) ──────────────────────

/**
 * Android port of iOS's BannedKeywordsView. A message containing any of these
 * words is blocked from sending in this group — enforced on the sender's
 * device, since group messages are end-to-end encrypted.
 *
 * [keywords] is always the server-confirmed list: [onChange] hands the edited
 * list to the caller, which saves it and passes the confirmed result back in.
 * An edit that failed to save therefore never looks like it worked.
 */
@Composable
fun BannedKeywordsDialog(
    keywords: List<String>,
    isOwner: Boolean,
    onChange: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    val addDraft = {
        val w = draft.trim().lowercase()
        if (w.isNotEmpty() && w !in keywords) onChange(keywords + w)
        draft = ""
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                "Banned Keywords",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Messages containing any of these words are blocked from sending in this group.",
                color = AppTheme.textPrimary.copy(alpha = 0.55f),
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(AppTheme.cardAlt)
                    .verticalScroll(rememberScrollState())
            ) {
                if (keywords.isEmpty()) {
                    Text(
                        "No banned keywords.",
                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                        fontSize = 15.sp,
                        fontFamily = SFFontFamily,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                } else {
                    keywords.forEachIndexed { i, word ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp)
                                .height(46.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                word,
                                color = AppTheme.textPrimary,
                                fontSize = 15.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isOwner) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { onChange(keywords - word) }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        AppIcons.Close,
                                        contentDescription = "Remove $word",
                                        tint = Color(0xFFFF3B30),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                        if (i < keywords.lastIndex) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp)
                                    .height(0.5.dp)
                                    .background(AppTheme.divider)
                            )
                        }
                    }
                }
            }
            if (isOwner) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(AppTheme.cardAlt)
                        .padding(start = 14.dp, end = 6.dp)
                        .height(48.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it.take(40) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily),
                        decorationBox = { inner ->
                            if (draft.isEmpty()) {
                                Text("Word or phrase", color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 16.sp, fontFamily = SFFontFamily)
                            }
                            inner()
                        }
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (draft.isBlank()) AppTheme.textPrimary.copy(alpha = 0.12f) else AppTheme.accent)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = addDraft
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.Add, contentDescription = "Add keyword", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            } else {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Only the owner can change this list.",
                    color = AppTheme.textPrimary.copy(alpha = 0.45f),
                    fontSize = 13.sp,
                    fontFamily = SFFontFamily,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(20.dp))
            GroupPill("Done", AppTheme.accent, Color.White, onClick = onDismiss)
        }
    }
}

/** The first banned keyword [text] contains, or null. Case-insensitive, like iOS. */
fun bannedKeywordHit(text: String, keywords: List<String>): String? {
    if (keywords.isEmpty()) return null
    val lower = text.lowercase()
    return keywords.firstOrNull { it.isNotBlank() && lower.contains(it.lowercase()) }
}

// ─── Permissions dialog (All Members / Only Owner) ─────────────────────────

@Composable
fun GroupPermissionsDialog(
    adminOnly: Boolean,
    onSelect: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                "Who can edit this group?",
                color = AppTheme.textPrimary,
                fontSize = 19.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Controls who can rename the group, change the photo, edit the description, and add members.",
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(18.dp))
            PermissionChoice("All Members", !adminOnly) { onSelect(false) }
            Spacer(Modifier.height(8.dp))
            PermissionChoice("Only Owner", adminOnly) { onSelect(true) }
            Spacer(Modifier.height(16.dp))
            GroupPill("Done", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss)
        }
    }
}

@Composable
private fun PermissionChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(
        if (selected) AppTheme.accent.copy(alpha = 0.10f) else AppTheme.cardAlt,
        androidx.compose.animation.core.tween(200),
        label = "choiceBg"
    )
    val tick by androidx.compose.animation.core.animateFloatAsState(
        if (selected) 1f else 0f,
        androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "choiceTick"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            color = AppTheme.textPrimary,
            fontSize = 16.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.SemiBold
        )
        Icon(
            AppIcons.Check, null, tint = AppTheme.accent,
            modifier = Modifier.size(20.dp).graphicsLayer {
                scaleX = tick; scaleY = tick; alpha = tick.coerceIn(0f, 1f)
            }
        )
    }
}

// ─── Single-choice dialog (who can send, slow mode) ─────────────────────────

@Composable
fun GroupChoiceDialog(
    title: String,
    message: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                title,
                color = AppTheme.textPrimary,
                fontSize = 19.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                message,
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(18.dp))
            options.forEachIndexed { i, label ->
                if (i > 0) Spacer(Modifier.height(8.dp))
                PermissionChoice(label, i == selectedIndex) { onSelect(i) }
            }
            Spacer(Modifier.height(16.dp))
            GroupPill("Done", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss)
        }
    }
}

// ─── Banned members (owner unbans) ──────────────────────────────────────────

/**
 * Everyone banned from the group. [bans] null means still loading. Unbanning
 * fades the row out straight away; [onUnban]'s callback brings it back if the
 * server refused.
 */
@Composable
fun BannedMembersDialog(
    bans: List<NetworkModule.BannedMember>?,
    onUnban: (String, (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var leaving by remember { mutableStateOf(setOf<String>()) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                "Banned members",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Banned people can't rejoin with the link or ask to join. Remove someone from the group to ban them.",
                color = AppTheme.textPrimary.copy(alpha = 0.55f),
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            val visible = bans?.filter { it.username !in leaving }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(AppTheme.cardAlt)
                    .verticalScroll(rememberScrollState())
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = visible != null && visible.isEmpty(),
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
                ) {
                    Text(
                        "Nobody is banned.",
                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                        fontSize = 15.sp,
                        fontFamily = SFFontFamily,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
                if (bans == null) {
                    Text(
                        "Loading…",
                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                        fontSize = 15.sp,
                        fontFamily = SFFontFamily,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
                bans.orEmpty().forEach { b ->
                    key(b.username) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = b.username !in leaving,
                            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(240)) +
                                androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(300))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                LiquidAvatar(name = b.displayName, avatarUrl = b.avatar, modifier = Modifier.size(38.dp), fontSize = 15.sp)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        b.displayName, color = AppTheme.textPrimary, fontSize = 15.sp,
                                        fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "@${b.username}", color = AppTheme.textPrimary.copy(alpha = 0.45f), fontSize = 12.sp,
                                        fontFamily = SFFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(percent = 50))
                                        .background(AppTheme.accent.copy(alpha = 0.12f))
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = {
                                                leaving = leaving + b.username
                                                onUnban(b.username) { ok -> if (!ok) leaving = leaving - b.username }
                                            }
                                        )
                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Text("Unban", color = AppTheme.accent, fontSize = 13.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            GroupPill("Done", AppTheme.accent, Color.White, onClick = onDismiss)
        }
    }
}

// ─── Add-members dialog ────────────────────────────────────────────────────

@Composable
fun AddMembersDialog(
    existing: List<String>,
    currentUsername: String,
    onAdd: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var directory by remember { mutableStateOf<List<UserInfo>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateMapOf<String, UserInfo>() }
    val existingLc = remember(existing) { existing.map { it.lowercase() }.toSet() }

    LaunchedEffect(Unit) {
        directory = NetworkModule.getUsers().filter {
            !existingLc.contains(it.username.lowercase())
        }
    }
    val visible = remember(query, directory) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) directory else directory.filter { it.username.lowercase().contains(q) }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .fillMaxHeight(0.78f)
                .clip(RoundedCornerShape(30.dp))
                .background(AppTheme.screenBg)
                .padding(16.dp)
        ) {
            Text(
                "Add Members",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            )
            Spacer(Modifier.height(10.dp))
            // Search field.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppTheme.card)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.Search, null, tint = AppTheme.textPrimary.copy(alpha = 0.4f), modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = query, onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily),
                        decorationBox = { inner ->
                            if (query.isEmpty()) Text("Search by @username", color = AppTheme.textPrimary.copy(alpha = 0.4f), fontSize = 16.sp, fontFamily = SFFontFamily)
                            inner()
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(AppTheme.card)
            ) {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(vertical = 6.dp)) {
                    items(visible, key = { it.id }) { u ->
                        val key = u.username.lowercase()
                        val isSel = selected.containsKey(key)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (isSel) selected.remove(key) else selected[key] = u }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LiquidAvatar(name = u.username, avatarUrl = u.avatar, modifier = Modifier.size(44.dp), fontSize = 17.sp)
                            Spacer(Modifier.width(13.dp))
                            Text("@${u.username}", modifier = Modifier.weight(1f), color = AppTheme.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(if (isSel) AppTheme.accent else Color.Black.copy(alpha = 0.06f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSel) Icon(AppIcons.Check, null, tint = Color.White, modifier = Modifier.size(10.5.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row {
                GroupPill("Cancel", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                GroupPill(
                    if (selected.isEmpty()) "Add" else "Add (${selected.size})",
                    if (selected.isEmpty()) AppTheme.accent.copy(alpha = 0.4f) else AppTheme.accent,
                    Color.White,
                    onClick = { if (selected.isNotEmpty()) onAdd(selected.values.map { it.username }) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ─── Event "it's time" alert ────────────────────────────────────────────────

@Composable
fun EventAlertDialog(
    eventTitle: String,
    groupName: String,
    onOk: () -> Unit
) {
    Dialog(onDismissRequest = onOk, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                eventTitle,
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "It's time for $eventTitle\nYou are receiving this alert because you are in $groupName group.",
                color = AppTheme.textPrimary.copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(20.dp))
            GroupPill("OK", AppTheme.accent, Color.White, onClick = onOk)
        }
    }
}

// ─── Add countdown event ───────────────────────────────────────────────────

@Composable
fun AddEventDialog(
    onAdd: (title: String, atMillis: String) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    // Default: tomorrow, top of the hour.
    var selected by remember {
        mutableStateOf(
            java.util.Calendar.getInstance().apply {
                add(java.util.Calendar.DAY_OF_MONTH, 1)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
        )
    }
    val canAdd = title.isNotBlank()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .fillMaxHeight(0.93f)
                .clip(RoundedCornerShape(34.dp))
                .background(AppTheme.card)
        ) {
            Text(
                "New Event",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 6.dp)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp)
            ) {
                Spacer(Modifier.height(10.dp))
                // Title field.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(AppTheme.cardAlt)
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = title,
                        onValueChange = { title = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily),
                        decorationBox = { inner ->
                            if (title.isEmpty()) Text("Event name", color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 16.sp, fontFamily = SFFontFamily)
                            inner()
                        }
                    )
                }

                Spacer(Modifier.height(18.dp))
                MonthCalendar(selected) { selected = it }

                Spacer(Modifier.height(16.dp))
                TimeStepper(selected) { selected = it }

                Spacer(Modifier.height(16.dp))
                // Or type the date/time directly with the keyboard.
                var manual by remember { mutableStateOf("") }
                var manualBad by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(AppTheme.cardAlt)
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = manual,
                        onValueChange = { v ->
                            manual = v
                            val parsed = runCatching {
                                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                                    .apply { isLenient = false }
                                    .parse(v.trim())
                            }.getOrNull()
                            if (parsed != null) { selected = parsed.time; manualBad = false }
                            else manualBad = v.isNotBlank()
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 15.sp, color = if (manualBad) Color(0xFFE5484D) else AppTheme.textPrimary, fontFamily = SFFontFamily),
                        decorationBox = { inner ->
                            if (manual.isEmpty()) Text("Or type: 2026-06-20 18:30", color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 15.sp, fontFamily = SFFontFamily)
                            inner()
                        }
                    )
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = java.text.SimpleDateFormat("EEEE, MMM d • HH:mm", java.util.Locale.getDefault())
                        .format(java.util.Date(selected)),
                    fontSize = 14.sp,
                    color = AppTheme.accent,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }

            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp)) {
                GroupPill(
                    "Add Event",
                    if (canAdd) AppTheme.accent else AppTheme.accent.copy(alpha = 0.4f),
                    Color.White,
                    onClick = { if (canAdd) onAdd(title.trim(), selected.toString()) }
                )
                Spacer(Modifier.height(10.dp))
                GroupPill("Cancel", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss)
            }
        }
    }
}

/** Custom month-grid date picker. Reports a new millis keeping the time-of-day. */
@Composable
private fun MonthCalendar(selectedMillis: Long, onSelect: (Long) -> Unit) {
    val sel = java.util.Calendar.getInstance().apply { timeInMillis = selectedMillis }
    val selYear = sel.get(java.util.Calendar.YEAR)
    val selMonth = sel.get(java.util.Calendar.MONTH)
    val selDay = sel.get(java.util.Calendar.DAY_OF_MONTH)

    var dispYear by remember { mutableStateOf(selYear) }
    var dispMonth by remember { mutableStateOf(selMonth) }

    val monthCal = java.util.Calendar.getInstance().apply {
        clear()
        set(java.util.Calendar.YEAR, dispYear)
        set(java.util.Calendar.MONTH, dispMonth)
        set(java.util.Calendar.DAY_OF_MONTH, 1)
    }
    val daysInMonth = monthCal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
    val leading = monthCal.get(java.util.Calendar.DAY_OF_WEEK) - 1 // Sunday-first offset
    val monthLabel = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.getDefault()).format(monthCal.time)

    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).clickable {
                    if (dispMonth == 0) { dispMonth = 11; dispYear-- } else dispMonth--
                },
                contentAlignment = Alignment.Center
            ) { Icon(AppIcons.ArrowBackIosNew, null, tint = AppTheme.textPrimary.copy(0.6f), modifier = Modifier.size(16.dp)) }
            Text(
                monthLabel,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = SFFontFamily,
                color = AppTheme.textPrimary
            )
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).clickable {
                    if (dispMonth == 11) { dispMonth = 0; dispYear++ } else dispMonth++
                },
                contentAlignment = Alignment.Center
            ) { Icon(AppIcons.ChevronRight, null, tint = AppTheme.textPrimary.copy(0.6f), modifier = Modifier.size(16.dp)) }
        }

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Text(it, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f), fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(4.dp))

        val totalCells = leading + daysInMonth
        val rows = (totalCells + 6) / 7
        for (r in 0 until rows) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val day = r * 7 + c - leading + 1
                    Box(modifier = Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                        if (day in 1..daysInMonth) {
                            val isSel = dispYear == selYear && dispMonth == selMonth && day == selDay
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(if (isSel) AppTheme.accent else Color.Transparent)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {
                                            val nc = java.util.Calendar.getInstance().apply {
                                                timeInMillis = selectedMillis
                                                set(java.util.Calendar.YEAR, dispYear)
                                                set(java.util.Calendar.MONTH, dispMonth)
                                                set(java.util.Calendar.DAY_OF_MONTH, day)
                                                set(java.util.Calendar.SECOND, 0)
                                                set(java.util.Calendar.MILLISECOND, 0)
                                            }
                                            onSelect(nc.timeInMillis)
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "$day",
                                    fontSize = 15.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSel) Color.White else AppTheme.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Custom HH : MM time stepper. */
@Composable
private fun TimeStepper(selectedMillis: Long, onSelect: (Long) -> Unit) {
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = selectedMillis }
    val h = cal.get(java.util.Calendar.HOUR_OF_DAY)
    val m = cal.get(java.util.Calendar.MINUTE)
    fun emit(newH: Int, newM: Int) {
        val c = java.util.Calendar.getInstance().apply {
            timeInMillis = selectedMillis
            set(java.util.Calendar.HOUR_OF_DAY, (newH + 24) % 24)
            set(java.util.Calendar.MINUTE, (newM + 60) % 60)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        onSelect(c.timeInMillis)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        StepBox("%02d".format(h), onUp = { emit(h + 1, m) }, onDown = { emit(h - 1, m) })
        Text(":", fontSize = 28.sp, fontWeight = FontWeight.Black, color = AppTheme.textPrimary, modifier = Modifier.padding(horizontal = 10.dp))
        StepBox("%02d".format(m), onUp = { emit(h, m + 1) }, onDown = { emit(h, m - 1) })
    }
}

@Composable
private fun StepBox(value: String, onUp: () -> Unit, onDown: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onUp
            ),
            contentAlignment = Alignment.Center
        ) { Icon(AppIcons.KeyboardArrowDown, null, tint = AppTheme.textPrimary.copy(0.5f), modifier = Modifier.size(22.dp).rotate(180f)) }
        Box(
            modifier = Modifier.size(width = 64.dp, height = 52.dp).clip(RoundedCornerShape(16.dp)).background(AppTheme.cardAlt),
            contentAlignment = Alignment.Center
        ) { Text(value, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.textPrimary, fontFamily = SFFontFamily) }
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDown
            ),
            contentAlignment = Alignment.Center
        ) { Icon(AppIcons.KeyboardArrowDown, null, tint = AppTheme.textPrimary.copy(0.5f), modifier = Modifier.size(22.dp)) }
    }
}

// ─── Shared content (Media / Files / Links) ────────────────────────────────

fun groupContentCount(messages: List<ChatMessage>, type: String): Int =
    messages.count { !it.isDeleted && matchesContent(it.text, type) }

private fun matchesContent(text: String, type: String): Boolean = when (type) {
    "media" -> text.startsWith("[IMAGE]") || text.startsWith("[VIDEO]")
    "files" -> text.startsWith("[FILE]")
    "links" -> !text.startsWith("[") && (text.contains("http://") || text.contains("https://"))
    else -> false
}

private fun mediaUrlOf(text: String): String? = when {
    text.startsWith("[IMAGE]") -> text.removePrefix("[IMAGE]").substringBefore("|").trim()
    text.startsWith("[VIDEO]") -> text.removePrefix("[VIDEO]").substringBefore("|").trim()
    else -> null
}

private fun firstLinkOf(text: String): String? =
    Regex("https?://\\S+").find(text)?.value

/**
 * Full-screen list/grid of a group's shared Media / Files / Links, derived
 * from the (already-decrypted) message list. `type` is "media" | "files" | "links".
 */
@Composable
fun GroupSharedContentScreen(
    type: String,
    messages: List<ChatMessage>,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val pageBg = AppTheme.screenBg
    val title = when (type) { "media" -> "Media"; "files" -> "Files"; else -> "Links" }
    val all = remember(messages, type) {
        messages.filter { !it.isDeleted && matchesContent(it.text, type) }.reversed()
    }
    var query by remember { mutableStateOf("") }
    val entries = remember(all, query) {
        val qq = query.trim().lowercase()
        if (qq.isEmpty()) all
        else all.filter { m ->
            m.sender.lowercase().contains(qq) ||
                MessageDisplay.preview(m.text).lowercase().contains(qq) ||
                (firstLinkOf(m.text)?.lowercase()?.contains(qq) == true)
        }
    }
    // Capture the scrolling content so the header chevron + bottom search bar
    // can refract it — same chrome pattern as the settings detail pages.
    val contentBackdrop = rememberGlassBackdrop()

    Box(modifier = Modifier.fillMaxSize().background(pageBg)) {
        Box(modifier = Modifier.fillMaxSize().glassSource(contentBackdrop)) {
            when {
                entries.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            if (query.isBlank()) "No $title yet" else "No $title match \"${query.trim()}\"",
                            color = AppTheme.textPrimary.copy(alpha = 0.4f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                type == "media" -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(top = 108.dp, bottom = 150.dp)
                    ) {
                        items(entries, key = { it.id }) { msg ->
                            val url = mediaUrlOf(msg.text)
                            val isVideo = msg.text.startsWith("[VIDEO]")
                            Box(
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.06f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (url != null && !isVideo) {
                                    AsyncImage(
                                        model = NetworkModule.absoluteUrl(url),
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(AppIcons.PlayCircleOutline, null, tint = AppTheme.textPrimary.copy(alpha = 0.4f), modifier = Modifier.size(34.dp))
                                }
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                        contentPadding = PaddingValues(top = 108.dp, bottom = 150.dp)
                    ) {
                        items(entries, key = { it.id }) { msg ->
                            if (type == "links") {
                                val link = firstLinkOf(msg.text) ?: msg.text
                                val prev = rememberLinkPreview(link)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                                            }
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF34C759).copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val img = prev?.image
                                        if (!img.isNullOrEmpty()) {
                                            AsyncImage(model = img, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                                        } else {
                                            Icon(AppIcons.AttachFile, null, tint = Color(0xFF34C759), modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            prev?.title?.takeIf { it.isNotBlank() } ?: link,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = AppTheme.textPrimary.copy(0.85f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(link, fontSize = 12.sp, color = AppTheme.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            } else {
                                // Files
                                val f = parseFileMessage(msg.text)
                                val (fileIcon, fileTint) = fileTypeIcon(f.name)
                                val meta = listOfNotNull(
                                    fileExtLabel(f.name).ifEmpty { null },
                                    formatFileSize(f.size).ifEmpty { null }
                                ).joinToString(" • ").ifEmpty { "@${msg.sender.lowercase()}" }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (f.url.isNotEmpty()) runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NetworkModule.absoluteUrl(f.url))))
                                            }
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(fileTint.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (f.skin.isNotEmpty()) {
                                            AsyncImage(model = NetworkModule.absoluteUrl(f.skin), contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                                        } else {
                                            Icon(fileIcon, null, tint = fileTint, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(f.name, fontSize = 15.sp, color = AppTheme.textPrimary.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                        Text(meta, fontSize = 12.sp, color = AppTheme.textPrimary.copy(alpha = 0.4f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color.Black.copy(alpha = 0.06f)))
                        }
                    }
                }
            }
        }

        // Bottom white fade rising out of the page.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(150.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, pageBg.copy(alpha = 0.9f), pageBg)
                    )
                )
        )

        // Floating liquid-glass search bar (filters the list as you type).
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 22.dp, start = 24.dp, end = 24.dp)
                .fillMaxWidth()
        ) {
            GlassSearchField(
                value = query,
                onValueChange = { query = it },
                backdrop = contentBackdrop,
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Search $title",
                accent = AppTheme.accent
            )
        }

        // Pinned glass header — chevron + centered title, top white fade.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 50.dp, bottom = 14.dp)
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                GlassBackButton(
                    onClick = onClose,
                    backdrop = contentBackdrop,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 20.dp)
                )
                Text(
                    title,
                    fontSize = 24.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.5).sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

// ─── Slow mode choices ──────────────────────────────────────────────────────
// Must match the server's SLOW_MODE_CHOICES; it ignores anything else.

val SLOW_MODE_SECONDS = listOf(0, 10, 30, 60, 300, 900, 3600)

fun slowModeLabel(seconds: Int, short: Boolean = false): String = when {
    seconds <= 0 -> "Off"
    seconds < 60 -> if (short) "${seconds}s" else "$seconds seconds"
    seconds < 3600 -> (seconds / 60).let { if (short) "${it}m" else if (it == 1) "1 minute" else "$it minutes" }
    else -> (seconds / 3600).let { if (short) "${it}h" else if (it == 1) "1 hour" else "$it hours" }
}

// ─── Group quiet hours (From / To wheels) ───────────────────────────────────

/**
 * Pick this group's quiet window with the same time wheels the app-wide
 * Quiet Hours uses. From and To share one wheel slot and slide between.
 */
@Composable
fun GroupQuietHoursDialog(
    start: Int,
    end: Int,
    onSave: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var from by remember { mutableIntStateOf(start) }
    var to by remember { mutableIntStateOf(end) }
    var editingTo by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(
                "Quiet hours",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "This group stays silent in this window. @mentions still come through if Highlight @mentions is on.",
                color = AppTheme.textPrimary.copy(alpha = 0.55f),
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.cardAlt)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(false to "From  ${minuteOfDayLabel(from)}", true to "To  ${minuteOfDayLabel(to)}").forEach { (isTo, label) ->
                    val selected = editingTo == isTo
                    val bg by androidx.compose.animation.animateColorAsState(
                        if (selected) AppTheme.card else Color.Transparent,
                        androidx.compose.animation.core.tween(200),
                        label = "qhTab"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(bg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { editingTo = isTo }
                            )
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            color = if (selected) AppTheme.accent else AppTheme.textPrimary.copy(alpha = 0.6f),
                            fontSize = 14.sp,
                            fontFamily = SFRoundedFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            androidx.compose.animation.AnimatedContent(
                targetState = editingTo,
                transitionSpec = {
                    val dir = if (targetState) 1 else -1
                    (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(260)) { it * dir / 3 } +
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220))) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(260)) { -it * dir / 3 } +
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)))
                },
                label = "qhWheel"
            ) { isTo ->
                // key() so each side's wheel seeds from its own value.
                key(isTo) {
                    TimeWheel(
                        minuteOfDay = if (isTo) to else from,
                        onChange = { m -> if (isTo) to = m else from = m },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            GroupPill("Save", AppTheme.accent, Color.White, onClick = { onSave(from, to) })
            Spacer(Modifier.height(10.dp))
            GroupPill("Cancel", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss)
        }
    }
}
