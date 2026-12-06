package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray

/*
 * Bot chats (server: server/src/bots.ts) — the same pieces as the web app:
 *   • the accent menu button with a white icon at the bottom-left of the
 *     composer, opening the bot's commands;
 *   • see-through pill buttons under a bot's message, each running a command;
 *   • a Start button in place of the composer before the first message;
 *   • an intro at the top that says the chat is not end-to-end encrypted.
 */

/**
 * A bot chat's state, kept out of ChatScreen (which is at the JVM's 64 KB
 * method limit): who the bot is, whether its command menu is open, and how to
 * run a command.
 */
class BotChatState {
    var info by mutableStateOf<NetworkModule.BotInfo?>(null)
    var menuOpen by mutableStateOf(false)
    internal var send: (String) -> Unit = {}
    fun run(command: String) { menuOpen = false; send(command) }
    fun commandOrNull(): ((String) -> Unit)? = if (info != null) ::run else null
}

/** Bot usernames always end in "bot", so only those are ever looked up. */
@Composable
fun rememberBotChat(recipient: String, enabled: Boolean, send: (String) -> Unit): BotChatState {
    val st = remember(recipient) { BotChatState() }
    st.send = send
    LaunchedEffect(recipient, enabled) {
        st.info = if (enabled && recipient.endsWith("bot", ignoreCase = true)) NetworkModule.botInfo(recipient) else null
    }
    return st
}

/** Runs a bot command as if typed. Provided by ChatScreen around the thread. */
val LocalBotCommand = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** `buttons` off a socket message (server shape: [{label, command}]). */
fun botButtonsFromJson(arr: JSONArray?): List<BotButtonDto> {
    if (arr == null) return emptyList()
    val out = ArrayList<BotButtonDto>()
    for (i in 0 until minOf(arr.length(), 12)) {
        val o = arr.optJSONObject(i) ?: continue
        val label = o.optString("label")
        val command = o.optString("command")
        if (label.isNotBlank() && command.isNotBlank()) out.add(BotButtonDto(label, command))
    }
    return out
}

/** Who the bot is, what it does, and that its chat isn't end-to-end encrypted. */
@Composable
fun BotIntro(info: NetworkModule.BotInfo, showDescription: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 18.dp, start = 12.dp, end = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LiquidAvatar(
            name = info.name.ifBlank { info.username },
            avatarUrl = info.avatar,
            modifier = Modifier.size(84.dp),
            fontSize = 32.sp
        )
        Spacer(Modifier.height(10.dp))
        Text(
            info.name.ifBlank { info.username },
            color = AppTheme.textPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = SFFontFamily
        )
        if (info.about.isNotBlank()) {
            Text(info.about, color = AppTheme.textPrimary.copy(0.55f), fontSize = 14.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center)
        }
        if (showDescription && info.description.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                info.description,
                color = AppTheme.textPrimary,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontFamily = SFFontFamily,
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppTheme.textPrimary.copy(0.06f))
                    .padding(horizontal = 16.dp, vertical = 13.dp)
            )
        }
        if (info.testing) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Only you can use this bot until Alline approves it.",
                color = Color(0xFFB26A00),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = SFFontFamily,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x24FF9F0A))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Chats with bots aren't end-to-end encrypted. The bot's developer can read what you send.",
            color = AppTheme.textPrimary.copy(0.5f),
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            fontFamily = SFFontFamily,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp)
        )
    }
}

/** A bot message's buttons: see-through pills, two per row, each runs its command. */
@Composable
fun BotButtonsRow(buttons: List<BotButtonDto>) {
    val run = LocalBotCommand.current ?: return
    val rows = buttons.chunked(2)
    Column(
        modifier = Modifier
            .widthIn(max = 340.dp)
            .padding(start = 2.dp, top = 6.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { b ->
                    BotPill(b.label, Modifier.weight(1f)) { run(b.command) }
                }
            }
        }
    }
}

@Composable
private fun BotPill(label: String, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.96f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "botPill")
    Box(
        modifier = modifier
            .scale(s)
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.accent.copy(alpha = 0.10f))
            .border(1.dp, AppTheme.accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = AppTheme.accent,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = SFFontFamily,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

/** The command menu: an accent circle with a white icon, bottom-left of the composer. */
@Composable
fun BotMenuButton(open: Boolean, onClick: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val appear by animateFloatAsState(if (shown) 1f else 0.6f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), label = "botMenuIn")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.92f else 1f, tween(120), label = "botMenuPress")
    Box(
        modifier = Modifier
            .scale(appear * press)
            .size(42.dp)
            .clip(CircleShape)
            .background(if (open) AppTheme.accent.copy(alpha = 0.85f) else AppTheme.accent)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (open) "Close bot commands" else "Bot commands" },
        contentAlignment = Alignment.Center
    ) {
        Icon(SFIcons.Line3Horizontal, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
    }
}

/** The bot's commands, rising from the menu button. */
@Composable
fun BotCommandSheet(visible: Boolean, commands: List<NetworkModule.BotCommand>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(160)) + scaleIn(
            spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
            initialScale = 0.92f,
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f)
        ) + slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 8 },
        exit = fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.95f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 1f))
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .shadow(18.dp, RoundedCornerShape(24.dp), clip = false)
                .clip(RoundedCornerShape(24.dp))
                .background(AppTheme.card)
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState())
                .padding(6.dp)
        ) {
            commands.forEach { c ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button) { onPick("/" + c.command) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("/" + c.command, color = AppTheme.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
                    if (c.description.isNotBlank()) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            c.description,
                            color = AppTheme.textPrimary.copy(0.6f),
                            fontSize = 14.sp,
                            fontFamily = SFFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * The command sheet over the chat, anchored above the menu button. A tap
 * anywhere else (or Back) closes it. Its own composable: ChatScreen is at the
 * JVM's 64 KB method limit.
 */
@Composable
fun BotCommandOverlay(state: BotChatState) {
    val info = state.info ?: return
    val open = state.menuOpen
    val onClose = { state.menuOpen = false }
    val onPick: (String) -> Unit = { state.run(it) }
    if (open) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
        BotCommandSheet(
            visible = open,
            commands = info.commands,
            onPick = onPick,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = if (com.alline.liquidglass.GlassMaterial.flat) 66.dp else 92.dp)
        )
    }
    androidx.activity.compose.BackHandler(enabled = open, onBack = onClose)
}

/** The menu button bound to a bot chat's state. */
@Composable
fun BotMenuButton(state: BotChatState, beforeOpen: () -> Unit) {
    BotMenuButton(open = state.menuOpen) {
        if (!state.menuOpen) beforeOpen()
        state.menuOpen = !state.menuOpen
    }
}

/** Start, bound to a bot chat's state. */
@Composable
fun BotStartBar(modifier: Modifier, state: BotChatState) {
    BotStartBar(modifier) { state.run("/start") }
}

/** Before the first message: one Start button instead of a composer. */
@Composable
fun BotStartBar(modifier: Modifier = Modifier, onStart: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.98f else 1f, tween(120), label = "botStart")
    Box(
        modifier = modifier
            .scale(s)
            .height(50.dp)
            .clip(RoundedCornerShape(50))
            .background(AppTheme.accent)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onStart),
        contentAlignment = Alignment.Center
    ) {
        Text("Start", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
    }
}
