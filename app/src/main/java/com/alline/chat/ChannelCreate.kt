package com.alline.chat

import android.content.Intent
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
 * Animated Private/Public segmented control. An accent pill slides between the
 * two segments with a soft spring, and the labels cross-fade between white
 * (selected) and the primary text color. Shared by the group and channel
 * creation sheets.
 */
@Composable
fun VisibilitySegmentedToggle(
    visibility: String,            // "private" | "public"
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    // Optional sub-labels under each option (e.g. explaining what each means).
    privateSub: String? = null,
    publicSub: String? = null
) = TwoOptionSegmentedToggle(
    options = listOf(Triple("Private", "private", privateSub), Triple("Public", "public", publicSub)),
    selected = visibility,
    onChange = onChange,
    modifier = modifier
)

/** The same sliding two-segment control, for any pair of (label, value, sub-label). */
@Composable
fun TwoOptionSegmentedToggle(
    options: List<Triple<String, String, String?>>,
    selected: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedIndex = if (options.getOrNull(1)?.second == selected) 1 else 0
    val indicator by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 340f),
        label = "segIndicator"
    )
    val rowHeight = if (options.any { it.third != null }) 54.dp else 42.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AppTheme.card)
            .padding(4.dp)
    ) {
        BoxWithConstraints {
            val segWidth = maxWidth / 2
            // Sliding accent pill behind the labels.
            Box(
                modifier = Modifier
                    .offset(x = segWidth * indicator)
                    .width(segWidth)
                    .height(rowHeight)
                    .clip(RoundedCornerShape(11.dp))
                    .background(AppTheme.accent)
            )
            Row(Modifier.fillMaxWidth().height(rowHeight)) {
                options.forEachIndexed { i, (label, value, sub) ->
                    val selected = i == selectedIndex
                    val labelColor by animateColorAsState(
                        targetValue = if (selected) Color.White else AppTheme.textPrimary,
                        animationSpec = tween(200), label = "segLabel"
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(11.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onChange(value) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            label,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = labelColor,
                            fontFamily = SFFontFamily
                        )
                        if (sub != null) {
                            Text(
                                sub,
                                fontSize = 10.sp,
                                color = labelColor.copy(alpha = 0.75f),
                                fontFamily = SFFontFamily,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Channel creation — a broadcast space. Unlike a group, there's NO member
 * picking: you create the channel, then invite people via its link / QR code.
 * Two steps in one sheet:
 *   1. Details — photo, name, description, and an animated Private/Public toggle.
 *   2. Invite — a QR code + shareable URL (copy / share), then Open.
 */
@Composable
fun ChannelCreateSheet(
    currentUser: UserInfo,
    masterBackdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onCreated: (ChatPreview) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    fun close() { visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) onDismiss()
    }

    var step by remember { mutableStateOf(0) } // 0 = details, 1 = invite
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var visibility by remember { mutableStateOf("public") }
    var avatarBytes by remember { mutableStateOf<ByteArray?>(null) }
    var avatarPreview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var creating by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var created by remember { mutableStateOf<GroupDetails?>(null) }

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

    Box(modifier = Modifier.fillMaxSize().zIndex(50f)) {
        AnimatedVisibility(visibleState = visibleState, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        // Once the channel exists, tapping the scrim just opens it.
                        val c = created
                        if (c != null) onCreated(c.toChatPreview()) else close()
                    }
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

                // Header.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pageHeaderBackground()
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassIconButton(
                        onClick = {
                            val c = created
                            if (step == 1 && c != null) onCreated(c.toChatPreview()) else close()
                        },
                        backdrop = masterBackdrop,
                        icon = AppIcons.Close,
                        contentDescription = null,
                        size = 42.dp,
                        iconSize = 18.dp
                    )
                    Text(
                        if (step == 0) "New Channel" else "Invite People",
                        color = AppTheme.textPrimary, fontSize = 22.sp,
                        fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    if (step == 0) {
                        val canCreate = name.isNotBlank()
                        if (creating) {
                            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AppTheme.accent)
                            }
                        } else {
                            GlassIconButton(
                                onClick = {
                                    if (!canCreate) return@GlassIconButton
                                    creating = true
                                    errorText = null
                                    scope.launch {
                                        val avatarUrl = avatarBytes?.let { NetworkModule.uploadImage(it, "image/jpeg") }
                                        val ch = NetworkModule.createChannel(
                                            name = name.trim(),
                                            description = description.trim().ifBlank { null },
                                            avatar = avatarUrl,
                                            visibility = visibility
                                        )
                                        creating = false
                                        if (ch != null) { created = ch; step = 1 }
                                        else errorText = "Couldn't create the channel. Please try again."
                                    }
                                },
                                backdrop = masterBackdrop,
                                icon = AppIcons.Check,
                                contentDescription = null,
                                style = if (canCreate) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular,
                                size = 42.dp,
                                iconSize = 20.dp,
                                enabled = canCreate
                            )
                        }
                    } else {
                        Spacer(Modifier.size(42.dp))
                    }
                }

                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        (slideInVertically(tween(300)) { it / 3 } + fadeIn(tween(300))) togetherWith
                            (fadeOut(tween(200)))
                    },
                    label = "channelStep"
                ) { s ->
                    if (s == 0) {
                        ChannelDetails(
                            name = name, onName = { name = it },
                            description = description, onDescription = { description = it },
                            avatarPreview = avatarPreview, onPickPhoto = { picker.launch("image/*") },
                            visibility = visibility, onVisibility = { visibility = it },
                            errorText = errorText
                        )
                    } else {
                        val c = created
                        if (c != null) {
                            ChannelInvite(
                                channel = c,
                                sizePx = with(density) { 220.dp.roundToPx() },
                                onOpen = { onCreated(c.toChatPreview()) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ChannelDetails(
    name: String,
    onName: (String) -> Unit,
    description: String,
    onDescription: (String) -> Unit,
    avatarPreview: androidx.compose.ui.graphics.ImageBitmap?,
    onPickPhoto: () -> Unit,
    visibility: String,
    onVisibility: (String) -> Unit,
    errorText: String?
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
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

        // Name.
        Box(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AppTheme.card)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = name, onValueChange = onName, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 17.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (name.isEmpty()) Text("Channel name", color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 17.sp, fontFamily = SFFontFamily)
                        inner()
                    }
                }
            )
        }

        Spacer(Modifier.height(12.dp))

        // Description.
        Box(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AppTheme.card)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = description, onValueChange = onDescription,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 15.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (description.isEmpty()) Text("Description (optional)", color = AppTheme.textPrimary.copy(alpha = 0.35f), fontSize = 15.sp, fontFamily = SFFontFamily)
                        inner()
                    }
                }
            )
        }

        Spacer(Modifier.height(20.dp))

        VisibilitySegmentedToggle(
            visibility = visibility,
            onChange = onVisibility,
            privateSub = "Invite only",
            publicSub = "In Discover"
        )

        Text(
            if (visibility == "public") "Anyone can find and join this channel from Discover."
            else "Only people with the invite link can join.",
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 10.dp),
            fontSize = 12.sp, color = Color(0xFF8E8E93), fontFamily = SFFontFamily, textAlign = TextAlign.Start
        )

        if (errorText != null) {
            Spacer(Modifier.height(14.dp))
            Text(errorText, color = Color(0xFFFF3B30), fontSize = 14.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ColumnScope.ChannelInvite(
    channel: GroupDetails,
    sizePx: Int,
    onOpen: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val code = channel.inviteCode ?: ""
    val link = inviteLinkFor(code)

    // Generate the QR off the main thread once per code.
    var qr by remember(code) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(code, sizePx) {
        if (code.isNotBlank()) {
            qr = withContext(Dispatchers.Default) {
                qrBitmap(link, sizePx)?.asImageBitmap()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LiquidAvatar(name = channel.name, avatarUrl = channel.avatar, modifier = Modifier.size(72.dp), fontSize = 28.sp)
        Spacer(Modifier.height(10.dp))
        Text(
            channel.name,
            fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.textPrimary,
            fontFamily = SFFontFamily, textAlign = TextAlign.Center
        )
        Text(
            (if (channel.visibility == "public") "Public channel" else "Private channel"),
            fontSize = 13.sp, color = Color(0xFF8E8E93), fontFamily = SFFontFamily
        )

        Spacer(Modifier.height(22.dp))

        // QR card — always on white so it scans in dark mode too.
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White)
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            val bmp = qr
            if (bmp != null) {
                Image(bitmap = bmp, contentDescription = "Invite QR code", modifier = Modifier.size(220.dp))
            } else {
                Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AppTheme.accent)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            "Scan to join, or share the link",
            fontSize = 13.sp, color = Color(0xFF8E8E93), fontFamily = SFFontFamily
        )
        Spacer(Modifier.height(14.dp))

        // Link row with a copy button.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(AppTheme.card)
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                link.removePrefix("https://"),
                fontSize = 14.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily,
                maxLines = 1, modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent)
                    .clickable {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(link))
                        Toast.makeText(context, "Invite link copied", Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Text("Copy", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
            }
        }

        Spacer(Modifier.height(10.dp))

        // Share + Open actions.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppTheme.card)
                    .clickable {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "Join \"${channel.name}\" on Alline: $link")
                        }
                        runCatching { context.startActivity(Intent.createChooser(send, "Share invite")) }
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.Share, null, tint = AppTheme.textPrimary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppTheme.textPrimary, fontFamily = SFFontFamily)
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppTheme.accent)
                    .clickable { onOpen() }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Open Channel", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

/** Adapt a freshly-created channel's details into the inbox's ChatPreview shape. */
private fun GroupDetails.toChatPreview(): ChatPreview = ChatPreview(
    id = id,
    name = name,
    avatar = avatar,
    isGroup = true,
    participants = participants
)
