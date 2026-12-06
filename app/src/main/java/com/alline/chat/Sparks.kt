package com.alline.chat

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassIconTile
import com.alline.liquidglass.components.GlassTextField
import com.alline.liquidglass.components.GlassToggle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ═════════════════════════════════════════════════════════════════════
//  Alline Sparks — the in-app currency (server/src/sparks.ts holds the
//  ledger; this file only ever shows what the server says).
//
//  1 Spark = $0.01. Today Sparks pay for Paid messages: a Plus subscriber
//  can charge a fee for message requests, and the sender pays it in
//  Sparks. Purchases are in TEST MODE until real payments are wired —
//  every screen that sells Sparks says so.
// ═════════════════════════════════════════════════════════════════════

/** The Spark colour: warm gold, distinct from Plus blue→magenta. */
val SparkGold = Color(0xFFF5A800)

object SparksState {
    var balance by mutableIntStateOf(0)
        private set

    fun apply(b: Int) { balance = b }

    suspend fun refresh(): NetworkModule.SparksInfo? =
        NetworkModule.getSparks()?.also { balance = it.balance }
}

private val sparkCount = java.text.NumberFormat.getIntegerInstance()
fun formatSparks(n: Int): String = sparkCount.format(n)
fun sparksUsd(n: Int): String = String.format(java.util.Locale.US, "$%.2f", n * 0.01)

/** Short form for tight spots like the send button: 950, 9,999, 12.5K, 100K. */
fun compactSparks(n: Int): String = when {
    n < 10_000 -> formatSparks(n)
    n % 1000 == 0 -> "${n / 1000}K"
    else -> String.format(java.util.Locale.US, "%.1fK", n / 1000.0).replace(".0K", "K")
}

/** The Spark mark, inline with text: a gold bolt. */
@Composable
fun SparkGlyph(size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Icon(SFIcons.BoltFill, contentDescription = "Sparks", tint = SparkGold, modifier = modifier.size(size))
}

// ─── Shared page chrome ───────────────────────────────────────────────

@Composable
internal fun SparksPage(title: String, onBack: () -> Unit, masterBackdrop: GlassBackdrop, content: @Composable ColumnScope.() -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, top = 118.dp, bottom = 40.dp),
            content = content
        )
        Box(modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(onClick = onBack, backdrop = masterBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp))
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.textPrimary,
                    modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary.copy(0.4f),
        letterSpacing = 0.6.sp, modifier = Modifier.padding(start = 8.dp, top = 26.dp, bottom = 8.dp))
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card), content = content)
}

/** A dialog with one message and one button. */
@Composable
fun SparksNoticeDialog(title: String, message: String, button: String = "OK", onDismiss: () -> Unit) {
    if (com.alline.liquidglass.GlassMaterial.flat) {
        FlatAlert(title, message, listOf(FlatAlertAction(button, preferred = true, onClick = onDismiss)), onDismiss)
        return
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogCard {
            Text(title, color = AppTheme.textPrimary, fontSize = 20.sp, fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Text(message, color = AppTheme.textPrimary.copy(alpha = 0.7f), fontSize = 14.sp, fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 20.sp, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(20.dp))
            GroupPill(button, AppTheme.accent, Color.White, onClick = onDismiss)
        }
    }
}

// ─── Settings → Alline Sparks ─────────────────────────────────────────

@Composable
fun SparksScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<NetworkModule.SparksInfo?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var buying by remember { mutableStateOf<NetworkModule.SparkPack?>(null) }
    var notice by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(Unit) {
        val got = SparksState.refresh()
        if (got == null) loadFailed = true else info = got
    }

    SparksPage("Alline Sparks", onBack, masterBackdrop) {
        // Balance
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card).padding(vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            GlassIconTile(SFIcons.BoltFill, SparkGold, size = 64.dp)
            Spacer(Modifier.height(14.dp))
            Text(formatSparks(SparksState.balance), fontSize = 38.sp, fontWeight = FontWeight.ExtraBold,
                fontFamily = SFRoundedFontFamily, color = AppTheme.textPrimary, letterSpacing = (-1).sp)
            Text(if (SparksState.balance == 1) "Spark" else "Sparks", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.55f))
            Spacer(Modifier.height(4.dp))
            Text("Worth ${sparksUsd(SparksState.balance)}", fontSize = 12.5.sp, color = AppTheme.textPrimary.copy(0.4f))
        }

        if (loadFailed) {
            Spacer(Modifier.height(14.dp))
            Text("Couldn't load your Sparks. Check your connection and open this page again.",
                fontSize = 13.sp, color = Color(0xFFE5484D), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }

        // Test mode, said plainly before anything that looks like a purchase.
        val i = info
        if (i != null && i.testMode) {
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(SparkGold.copy(0.12f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SparkGlyph(18.dp)
                Spacer(Modifier.width(10.dp))
                Text("Test mode: buying is free and no payment is taken. Test Sparks will be reset when real purchases open.",
                    fontSize = 12.5.sp, color = AppTheme.textPrimary.copy(0.75f), lineHeight = 17.sp)
            }
        }

        SectionLabel("GET SPARKS")
        Card {
            val packs = i?.packs.orEmpty()
            if (packs.isEmpty()) {
                Text(if (loadFailed) "Unavailable right now." else "Loading…", fontSize = 14.sp,
                    color = AppTheme.textPrimary.copy(0.45f), modifier = Modifier.padding(18.dp))
            }
            packs.forEachIndexed { idx, p ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { buying = p }
                        .padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SparkGlyph(22.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("${formatSparks(p.sparks)} Sparks", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                        color = AppTheme.textPrimary, modifier = Modifier.weight(1f))
                    Text(sparksUsd(p.sparks), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.accent,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(AppTheme.accent.copy(0.12f))
                            .padding(horizontal = 14.dp, vertical = 6.dp))
                }
                if (idx < packs.lastIndex) HorizontalDivider(color = AppTheme.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 50.dp))
            }
        }

        SectionLabel("WHAT ARE SPARKS?")
        Card {
            Text(
                "Sparks are Alline's own currency. 1 Spark is worth $0.01.\n\n" +
                    "Some people charge Sparks for message requests: the first message from someone they haven't talked to yet. " +
                    "When you message them, you'll see the price before anything is sent, and the Sparks go to them.",
                fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.7f), lineHeight = 20.sp, modifier = Modifier.padding(18.dp)
            )
        }

        val history = i?.history.orEmpty()
        if (history.isNotEmpty()) {
            SectionLabel("HISTORY")
            Card {
                history.forEachIndexed { idx, t ->
                    val label = when (t.kind) {
                        "purchase" -> if (t.test) "Bought Sparks (test)" else "Bought Sparks"
                        "paid_message_sent" -> "Message request to @${t.other ?: ""}"
                        "paid_message_received" -> "Message request from @${t.other ?: ""}"
                        "adjustment" -> "Test Sparks reset"
                        else -> t.kind
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label, fontSize = 15.sp, color = AppTheme.textPrimary)
                            Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                .format(java.util.Date(t.at)), fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f))
                        }
                        Text((if (t.delta > 0) "+" else "−") + formatSparks(kotlin.math.abs(t.delta)), fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold, color = if (t.delta > 0) Color(0xFF34C759) else AppTheme.textPrimary)
                        Spacer(Modifier.width(4.dp))
                        SparkGlyph(14.dp)
                    }
                    if (idx < history.lastIndex) HorizontalDivider(color = AppTheme.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 16.dp))
                }
            }
        }
    }

    buying?.let { p ->
        GroupConfirmDialog(
            title = "Buy ${formatSparks(p.sparks)} Sparks?",
            message = "Price: ${sparksUsd(p.sparks)}.\nTest mode — no payment will be taken.",
            confirmLabel = "Buy",
            confirmColor = AppTheme.accent,
            onConfirm = {
                buying = null
                scope.launch {
                    val newBalance = NetworkModule.testPurchaseSparks(p.sparks)
                    if (newBalance == null) {
                        notice = "Purchase failed" to "Nothing was added. Try again in a moment."
                    } else {
                        SparksState.apply(newBalance)
                        info = SparksState.refresh() ?: info
                        notice = "Sparks added" to "${formatSparks(p.sparks)} test Sparks are in your balance."
                    }
                }
            },
            onDismiss = { buying = null }
        )
    }
    notice?.let { (t, m) -> SparksNoticeDialog(t, m) { notice = null } }
}

// ─── Chat Settings → Paid messages ────────────────────────────────────

@Composable
fun PaidMessagesScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop, onOpenPlus: () -> Unit) {
    val scope = rememberCoroutineScope()
    val isPlus = PlusState.active
    var loaded by remember { mutableStateOf<NetworkModule.PaidMessagesInfo?>(null) }
    var enabled by remember { mutableStateOf(false) }
    var feeText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showIntro by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val got = NetworkModule.getPaidMessages()
        loaded = got
        enabled = got?.enabled == true
        feeText = (got?.fee ?: 0).takeIf { it > 0 }?.toString() ?: ""
        saved = got?.fee
        // Explain it every time the page opens while it's off — that is when
        // someone is deciding whether to turn it on.
        if (got != null && !got.enabled) showIntro = true
    }

    val min = loaded?.min ?: 1
    val max = loaded?.max ?: 100_000
    val fee = feeText.toIntOrNull()
    val feeValid = fee != null && fee in min..max

    // Save a valid fee shortly after typing stops.
    LaunchedEffect(feeText, enabled) {
        if (!enabled || !feeValid || fee == saved) return@LaunchedEffect
        delay(700)
        val (res, err) = NetworkModule.setPaidMessages(true, fee)
        if (res != null) { saved = res.fee; error = null } else error = feeError(err, min, max)
    }

    SparksPage("Paid messages", onBack, masterBackdrop) {
        val shimmer = rememberInfiniteTransition(label = "paidGlow")
        val shift by shimmer.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "paidGlowShift")
        val sweep = if (AppTheme.motionReduced) 0.5f else shift

        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(AppTheme.card)
                .padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Paid messages", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    style = LocalTextStyle.current.copy(brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF0062FF), Color(0xFFDD00FF), Color(0xFF00E0FF), Color(0xFF0062FF)),
                        start = Offset(-600f + sweep * 900f, 0f), end = Offset(sweep * 900f, 0f))))
                Text("Charge a fee for message requests", fontSize = 12.5.sp, color = AppTheme.textPrimary.copy(0.45f),
                    modifier = Modifier.padding(top = 3.dp))
            }
            GlassToggle(
                checked = enabled && isPlus,
                onCheckedChange = { want ->
                    if (!isPlus) { onOpenPlus(); return@GlassToggle }
                    if (busy || loaded == null) return@GlassToggle
                    enabled = want
                    busy = true
                    scope.launch {
                        val startFee = if (want) (fee?.takeIf { it in min..max } ?: 10) else null
                        val (res, err) = NetworkModule.setPaidMessages(want, startFee)
                        busy = false
                        if (res == null) { enabled = !want; error = feeError(err, min, max) }
                        else {
                            enabled = res.enabled; saved = res.fee; error = null
                            if (res.enabled && feeText.isBlank()) feeText = res.fee.toString()
                        }
                    }
                },
                backdrop = masterBackdrop,
                accent = AppTheme.accent
            )
        }

        if (!isPlus) {
            Spacer(Modifier.height(14.dp))
            Text("Paid messages is an Alline Plus feature. Turn it on to open Alline Plus.",
                fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.5f), textAlign = TextAlign.Center,
                lineHeight = 18.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        }

        if (enabled && isPlus) {
            SectionLabel("FEE")
            Card {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SparkGlyph(24.dp)
                        Spacer(Modifier.width(10.dp))
                        GlassTextField(
                            value = feeText,
                            onValueChange = { v -> feeText = v.filter { it.isDigit() }.take(6) },
                            backdrop = masterBackdrop,
                            placeholder = "10",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            accent = AppTheme.accent,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val hint = when {
                        feeText.isBlank() -> "Between ${formatSparks(min)} and ${formatSparks(max)} Sparks"
                        !feeValid -> "Enter between ${formatSparks(min)} and ${formatSparks(max)} Sparks"
                        fee == saved -> "${formatSparks(fee!!)} ${if (fee == 1) "Spark" else "Sparks"} (${sparksUsd(fee)}) per request · Saved"
                        else -> "${formatSparks(fee!!)} ${if (fee == 1) "Spark" else "Sparks"} (${sparksUsd(fee)}) per request"
                    }
                    Text(hint, fontSize = 12.5.sp,
                        color = if (feeText.isNotBlank() && !feeValid) Color(0xFFE5484D) else AppTheme.textPrimary.copy(0.5f))
                }
            }
        }

        error?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, fontSize = 13.sp, color = Color(0xFFE5484D), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }

        SectionLabel("HOW IT WORKS")
        Card {
            Text(
                "A message request is the first message from someone you have no chat with yet. " +
                    "When paid messages is on, they see your fee and confirm it before sending, and the Sparks go straight to you.\n\n" +
                    "People you already talk to, replies, and groups are never charged.",
                fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.7f), lineHeight = 20.sp, modifier = Modifier.padding(18.dp)
            )
        }
    }

    if (showIntro) {
        SparksNoticeDialog(
            title = "Paid messages",
            message = "Charge a fee in Sparks for message requests, so the people who reach out first are the ones who mean it. " +
                "Your existing chats are never affected, and every Spark paid goes to you.",
            onDismiss = { showIntro = false }
        )
    }
}

private fun feeError(code: String?, min: Int, max: Int): String = when (code) {
    "plus_required" -> "Paid messages needs Alline Plus."
    "fee_out_of_range" -> "The fee must be between ${formatSparks(min)} and ${formatSparks(max)} Sparks."
    "network" -> "Couldn't reach Alline. Check your connection."
    else -> "Couldn't save. Try again."
}

// ─── In a chat: paying for a message request ──────────────────────────

/**
 * Shown before the first message to someone who charges for requests.
 * [onPay] sends with the fee agreed; nothing is charged until the server
 * accepts the message.
 */
@Composable
fun PaidMessageDialog(recipient: String, fee: Int, balance: Int, onPay: () -> Unit, onDismiss: () -> Unit) {
    val feeLabel = "${formatSparks(fee)} ${if (fee == 1) "Spark" else "Sparks"}"
    if (balance >= fee) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            DialogCard {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { GlassIconTile(SFIcons.BoltFill, SparkGold, size = 52.dp) }
                Spacer(Modifier.height(14.dp))
                Text("Send a paid message?", color = AppTheme.textPrimary, fontSize = 20.sp, fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                Text("@$recipient charges $feeLabel (${sparksUsd(fee)}) to receive message requests.\nYour balance: ${formatSparks(balance)} Sparks.",
                    color = AppTheme.textPrimary.copy(alpha = 0.7f), fontSize = 14.sp, fontFamily = SFFontFamily,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = 20.sp, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(20.dp))
                GroupPill("Pay $feeLabel & send", AppTheme.accent, Color.White, onClick = onPay)
                Spacer(Modifier.height(10.dp))
                GroupPill("Cancel", AppTheme.cardAlt, AppTheme.accent, onClick = onDismiss)
            }
        }
    } else {
        SparksNoticeDialog(
            title = "Not enough Sparks",
            message = "@$recipient charges $feeLabel to receive message requests, and you have ${formatSparks(balance)}. " +
                "Get more in Settings → Alline Sparks.",
            onDismiss = onDismiss
        )
    }
}
