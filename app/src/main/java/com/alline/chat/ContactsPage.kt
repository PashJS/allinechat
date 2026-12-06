package com.alline.chat

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.components.GlassSearchField

/** A unified list entry: either a saved contact ([saved] != null) or a read-only phone contact. */
private data class ContactEntry(
    val key: String,
    val name: String,
    val username: String,
    val phone: String,
    val avatar: String?,
    val favorite: Boolean,
    val saved: Contact?
)

/**
 * Contacts tab — a personal address book that blends the user's saved contacts
 * (editable/deletable) with their phone's contacts (read-only, importable).
 * Create, edit, favourite, filter (All / Alline / Favourites), search, delete.
 * Matches the Chats/Discover visual language and animates rows via animateItem.
 */
@Composable
fun ContactsPage(
    backdrop: GlassBackdrop,
    bannerSpace: Dp,
    deviceContacts: List<DeviceContact>,
    hasContactPermission: Boolean,
    onRequestPermission: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (Contact) -> Unit,
    onImport: (Contact) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenStory: (String) -> Unit = {}
) {
    val saved = ContactStore.contacts
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") } // All / Alline / Favourites

    // Merge saved contacts with (deduped) phone contacts.
    val entries = remember(saved, deviceContacts) {
        val savedPhones = saved.map { it.phone.filter(Char::isDigit) }.filter { it.isNotEmpty() }.toSet()
        val savedNames = saved.map { it.name.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val savedEntries = saved.map {
            ContactEntry(it.id, it.name, it.username, it.phone, it.avatar, it.favorite, it)
        }
        val deviceEntries = deviceContacts
            .filter { dc ->
                val dphone = dc.phone.filter(Char::isDigit)
                (dphone.isEmpty() || dphone !in savedPhones) &&
                    dc.name.trim().lowercase() !in savedNames
            }
            .map { ContactEntry("dev_${it.name}_${it.phone}", it.name, "", it.phone, it.avatar, false, null) }
        // Phones frequently list the same name+number more than once; dedupe by
        // key so the LazyColumn never sees a duplicate key (which would crash).
        (savedEntries + deviceEntries).distinctBy { it.key }
    }

    val visible = remember(entries, query, filter) {
        val ql = query.trim().lowercase()
        entries.filter { e ->
            val kindOk = when (filter) {
                "Alline" -> e.username.isNotBlank()
                "Favourites" -> e.favorite
                else -> true
            }
            val textOk = ql.isEmpty() ||
                e.name.lowercase().contains(ql) ||
                e.username.lowercase().contains(ql) ||
                e.phone.contains(ql)
            kindOk && textOk
        }.sortedWith(compareByDescending<ContactEntry> { it.favorite }.thenBy { it.name.lowercase().ifBlank { it.username.lowercase() } })
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // ─── Large-title header ───
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 82.dp, start = 24.dp, end = 20.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column {
                Text(
                    stringResource(R.string.contacts_title),
                    fontSize = 39.sp,
                    fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-1.1).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
                )
                Row(modifier = Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    FolderTab(stringResource(R.string.contacts_filter_all), filter == "All") { filter = "All" }
                    FolderTab(stringResource(R.string.contacts_filter_alline), filter == "Alline") { filter = "Alline" }
                    FolderTab(stringResource(R.string.contacts_filter_favourites), filter == "Favourites") { filter = "Favourites" }
                }
            }
            GlassIconButton(
                onClick = onCreate,
                backdrop = backdrop,
                icon = AppIcons.PersonAdd,
                contentDescription = null,
                size = 46.dp,
                iconSize = 22.dp
            )
        }

        // ─── Search ───
        GlassSearchField(
            value = query,
            onValueChange = { query = it },
            backdrop = backdrop,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 6.dp),
            placeholder = stringResource(R.string.contacts_search_contacts),
            accent = AppTheme.accent
        )

        // ─── Body ───
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (visible.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        AppIcons.Person,
                        null,
                        tint = AppTheme.textPrimary.copy(0.1f),
                        modifier = Modifier.size(80.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(
                            if (query.isNotBlank() || filter != "All") R.string.contacts_no_match
                            else R.string.contacts_none_yet
                        ),
                        color = AppTheme.textPrimary.copy(0.3f),
                        fontSize = 18.sp,
                        fontFamily = SFFontFamily
                    )
                    if (query.isBlank() && filter == "All") {
                        Spacer(Modifier.height(6.dp))
                        // Offer phone-contacts access if not granted yet.
                        if (!hasContactPermission) {
                            Text(
                                stringResource(R.string.contacts_show_phone_contacts),
                                color = AppTheme.textPrimary.copy(0.4f),
                                fontSize = 14.sp,
                                fontFamily = SFFontFamily,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(14.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(percent = 50))
                                    .background(AppTheme.accent)
                                    .clickable { onRequestPermission() }
                                    .padding(horizontal = 22.dp, vertical = 11.dp)
                            ) {
                                Text(stringResource(R.string.contacts_allow_contacts), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
                            }
                            Spacer(Modifier.height(10.dp))
                            Text("or tap + to add someone", color = AppTheme.textPrimary.copy(0.25f), fontSize = 13.sp, fontFamily = SFFontFamily)
                        } else {
                            Text(
                                "Tap + to add someone",
                                color = AppTheme.textPrimary.copy(0.25f),
                                fontSize = 14.sp,
                                fontFamily = SFFontFamily
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = if (bannerSpace > 0.dp) bannerSpace + 8.dp else 6.dp,
                        bottom = 130.dp
                    )
                ) {
                    items(items = visible, key = { it.key }) { entry ->
                        ContactRow(
                            entry = entry,
                            modifier = Modifier.animateItem(),
                            onClick = {
                                when {
                                    entry.username.isNotBlank() -> onOpenChat(entry.username)
                                    entry.saved != null -> onEdit(entry.saved)
                                    else -> onImport(Contact(id = ContactStore.newId(), name = entry.name, phone = entry.phone, avatar = entry.avatar))
                                }
                            },
                            onAction = {
                                if (entry.saved != null) onEdit(entry.saved)
                                else onImport(Contact(id = ContactStore.newId(), name = entry.name, phone = entry.phone, avatar = entry.avatar))
                            },
                            onToggleFavorite = { entry.saved?.let { ContactStore.toggleFavorite(it.id) } },
                            onOpenStory = if (entry.username.isNotBlank() && StoryFeedState.hasStory(entry.username))
                                { { onOpenStory(entry.username) } } else null
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactRow(
    entry: ContactEntry,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onAction: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenStory: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onOpenStory != null) {
            StoryRingAvatar(
                name = entry.name.ifBlank { entry.username.ifBlank { "?" } },
                avatarUrl = entry.avatar,
                hasStory = true,
                seen = !StoryFeedState.isUnseen(entry.username),
                size = 54.dp,
                fontSize = 20.sp,
                onClick = onOpenStory
            )
        } else {
            LiquidAvatar(
                name = entry.name.ifBlank { entry.username.ifBlank { "?" } },
                avatarUrl = entry.avatar,
                modifier = Modifier.size(54.dp),
                fontSize = 20.sp
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                entry.name.ifBlank { "@${entry.username}" },
                fontSize = 17.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                color = AppTheme.textPrimary,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
            val subtitle = when {
                entry.username.isNotBlank() -> "@${entry.username.lowercase()}"
                entry.phone.isNotBlank() -> entry.phone
                else -> stringResource(R.string.contacts_no_details)
            }
            Spacer(Modifier.height(3.dp))
            Text(
                subtitle,
                fontSize = 15.sp,
                color = Color(0xFF8E8E93),
                fontFamily = SFFontFamily,
                maxLines = 1
            )
        }
        // Favourite star (saved contacts only) — pops when toggled.
        if (entry.saved != null) {
            val favScale by animateFloatAsState(
                targetValue = if (entry.favorite) 1f else 0.9f,
                animationSpec = spring(dampingRatio = 0.4f, stiffness = 500f),
                label = "favScale"
            )
            Icon(
                if (entry.favorite) AppIcons.Bookmark else AppIcons.BookmarkBorder,
                contentDescription = stringResource(R.string.contacts_favourite),
                tint = if (entry.favorite) AppTheme.accent else AppTheme.textPrimary.copy(0.35f),
                modifier = Modifier
                    .scale(favScale)
                    .size(22.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleFavorite
                    )
            )
            Spacer(Modifier.width(16.dp))
        }
        // Edit (saved) or import (phone contact).
        Icon(
            if (entry.saved != null) AppIcons.Edit else AppIcons.PersonAdd,
            contentDescription = stringResource(if (entry.saved != null) R.string.contacts_edit else R.string.contacts_add),
            tint = AppTheme.textPrimary.copy(0.4f),
            modifier = Modifier
                .size(20.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onAction
                )
        )
    }
}

/**
 * Create / edit a contact — a slide-up sheet (same chrome as GroupCreateSheet).
 * Pick a photo, set name / username / phone, favourite, save. In edit mode a
 * destructive "Delete contact" row (with confirm) appears. At least one of
 * username or phone is required.
 */
@Composable
fun ContactEditSheet(
    existing: Contact?,
    prefill: Contact?,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onSaved: (Contact) -> Unit,
    onDeleted: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val seed = existing ?: prefill
    val isEdit = existing != null

    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    fun close() { visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) onDismiss()
    }

    var name by remember { mutableStateOf(seed?.name ?: "") }
    var username by remember { mutableStateOf(seed?.username ?: "") }
    var phone by remember { mutableStateOf(seed?.phone ?: "") }
    var favorite by remember { mutableStateOf(seed?.favorite ?: false) }
    var avatarUrl by remember { mutableStateOf(seed?.avatar) }
    var avatarPreview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            uploading = true
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes != null) {
                avatarPreview = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                avatarUrl = NetworkModule.uploadImage(bytes, "image/jpeg")
            }
            uploading = false
        }
    }

    // At least one of username / phone must be present.
    val canSave = username.trim().isNotBlank() || phone.trim().isNotBlank()
    // Theme-aware glass discs for the header buttons — dark in dark mode.
    val headerBtnSurface = if (AppTheme.dark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.6f)

    Box(modifier = Modifier.fillMaxSize().zIndex(60f)) {
        AnimatedVisibility(visibleState = visibleState, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { close() }
            )
        }

        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it },
            exit = slideOutVertically(tween(260)) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(AppTheme.screenBg)
                    // Lift the whole sheet above the keyboard so the input fields
                    // are never covered; navigation-bar inset when no IME.
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 12.dp)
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

                // Header.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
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
                    Text(
                        stringResource(if (!isEdit) R.string.contacts_new_title else R.string.contacts_edit_title),
                        color = AppTheme.textPrimary, fontSize = 22.sp,
                        fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    GlassIconButton(
                        onClick = {
                            if (!canSave) return@GlassIconButton
                            val base = existing ?: Contact(id = ContactStore.newId(), name = "")
                            val c = base.copy(
                                name = name.trim().ifBlank { username.trim().removePrefix("@").ifBlank { phone.trim() } },
                                username = username.trim().removePrefix("@"),
                                phone = phone.trim(),
                                avatar = avatarUrl,
                                favorite = favorite
                            )
                            onSaved(c)
                            close()
                        },
                        backdrop = masterBackdrop,
                        icon = AppIcons.Check,
                        contentDescription = null,
                        style = if (canSave) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular,
                        size = 42.dp,
                        iconSize = 20.dp,
                        enabled = canSave
                    )
                }

                // Avatar.
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(104.dp)
                        .clip(CircleShape)
                        .background(AppTheme.card)
                        .clickable { picker.launch("image/*") },
                    contentAlignment = Alignment.Center
                ) {
                    val preview = avatarPreview
                    when {
                        preview != null -> Image(bitmap = preview, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        avatarUrl != null -> LiquidAvatar(name = name.ifBlank { "?" }, avatarUrl = avatarUrl, modifier = Modifier.fillMaxSize(), fontSize = 39.sp)
                        else -> Icon(AppIcons.PhotoCamera, null, tint = AppTheme.accent, modifier = Modifier.size(34.dp))
                    }
                    if (uploading) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.3f)), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                        }
                    }
                }
                Text(
                    stringResource(R.string.contacts_add_photo),
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                    fontSize = 13.sp, color = AppTheme.accent, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold
                )

                Spacer(Modifier.height(18.dp))

                // Fields.
                Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ContactField(value = name, onValue = { name = it }, placeholder = stringResource(R.string.contacts_field_name), icon = AppIcons.Person)
                    ContactField(value = username, onValue = { username = it }, placeholder = stringResource(R.string.contacts_field_username), icon = AppIcons.ChatBubble)
                    ContactField(value = phone, onValue = { phone = it }, placeholder = stringResource(R.string.contacts_field_phone), icon = AppIcons.Call, keyboardType = KeyboardType.Phone)

                    Text(
                        stringResource(R.string.contacts_need_identifier),
                        fontSize = 12.sp,
                        color = if (canSave) AppTheme.textPrimary.copy(0.4f) else Color(0xFFFF3B30).copy(0.9f),
                        fontFamily = SFFontFamily,
                        modifier = Modifier.padding(start = 6.dp)
                    )

                    // Favourite toggle row.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(AppTheme.card)
                            .clickable { favorite = !favorite }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(AppIcons.Bookmark, null, tint = AppTheme.accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(stringResource(R.string.contacts_favourite), fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily, modifier = Modifier.weight(1f))
                        ContactMiniSwitch(checked = favorite, onChange = { favorite = it })
                    }

                    // Delete (edit mode only).
                    if (isEdit && existing != null) {
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFFFF3B30).copy(alpha = 0.1f))
                                .clickable { confirmDelete = true }
                                .padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(stringResource(R.string.contacts_delete), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF3B30), fontFamily = SFFontFamily)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
            }
        }

        // Delete confirm.
        if (confirmDelete && existing != null) {
            GroupConfirmDialog(
                title = stringResource(R.string.contacts_delete_title, existing.name.ifBlank { existing.username }),
                message = stringResource(R.string.contacts_delete_message),
                confirmLabel = stringResource(R.string.common_delete),
                onConfirm = {
                    confirmDelete = false
                    onDeleted(existing.id)
                    close()
                },
                onDismiss = { confirmDelete = false }
            )
        }
    }
}

@Composable
private fun ContactField(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.card)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = AppTheme.textPrimary.copy(0.4f), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 16.sp, fontFamily = SFFontFamily)
            }
            BasicTextField(
                value = value,
                onValueChange = onValue,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

/** Compact theme-aware animated switch (favourite toggle). */
@Composable
private fun ContactMiniSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val frac by animateFloatAsState(if (checked) 1f else 0f, tween(180), label = "contactSwitch")
    val track = androidx.compose.ui.graphics.lerp(AppTheme.textPrimary.copy(alpha = 0.18f), AppTheme.accent, frac)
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
