package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/**
 * Remote screen-block state (Privacy → device render alerts). Another of the
 * account's devices can block THIS device's screen for a chosen duration; the
 * block is persisted so it survives an app relaunch and re-asserted by the
 * server on reconnect. Compose-observable so [MainApp] can gate the whole UI.
 */
object DeviceBlockState {
    private const val PREFS = "alline_device_block"
    private const val KEY_UNTIL = "until"
    private const val KEY_BY = "by"

    var blockedUntil by mutableStateOf(0L); private set
    var blockedBy by mutableStateOf(""); private set
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        blockedUntil = p.getLong(KEY_UNTIL, 0L)
        blockedBy = p.getString(KEY_BY, "") ?: ""
    }

    fun isBlocked(): Boolean = blockedUntil > System.currentTimeMillis()

    fun block(until: Long, by: String) {
        blockedUntil = until
        blockedBy = by
        prefs?.edit()?.putLong(KEY_UNTIL, until)?.putString(KEY_BY, by)?.apply()
    }

    fun unblock() {
        blockedUntil = 0L
        blockedBy = ""
        prefs?.edit()?.putLong(KEY_UNTIL, 0L)?.putString(KEY_BY, "")?.apply()
    }
}

/** In-memory "render alert to act on" — set when the user taps the notification. */
object RenderAlertState {
    var pending by mutableStateOf<RenderAlert?>(null)
}

/** Cross-screen navigation requests raised from notification taps. */
object PendingNav {
    /** Open Settings → Active Sessions (tapping a device-render alert). */
    var openSessions by mutableStateOf(false)
}

data class RenderAlert(
    val deviceId: String,
    val label: String,
    val location: String,
    val targetIsMain: Boolean
)

private fun blockClock(untilMs: Long, nowMs: Long): String {
    val rem = (untilMs - nowMs).coerceAtLeast(0L)
    val totalSec = rem / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

/**
 * Full-screen block overlay shown while this device is remotely blocked. The
 * user can wait it out or lift it early with the account password.
 */
@Composable
fun DeviceBlockOverlay(onUnblock: (password: String, onResult: (String?) -> Unit) -> Unit) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(DeviceBlockState.blockedUntil) {
        while (DeviceBlockState.isBlocked()) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
        // Time elapsed → auto-lift locally.
        DeviceBlockState.unblock()
    }
    var showPw by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier.fillMaxSize().zIndex(2000f).background(Color(0xFF0B0B0F)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(72.dp).clip(CircleShape).background(Color.White.copy(0.08f)),
                contentAlignment = Alignment.Center
            ) { Icon(AppIcons.Lock, null, tint = Color.White, modifier = Modifier.size(34.dp)) }
            Spacer(Modifier.height(20.dp))
            Text("Screen blocked", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
            Spacer(Modifier.height(8.dp))
            Text(
                "This device was blocked by ${DeviceBlockState.blockedBy.ifBlank { "another device" }}.",
                color = Color.White.copy(0.6f), fontSize = 14.sp, fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            Text(blockClock(DeviceBlockState.blockedUntil, now), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = SFRoundedFontFamily)
            Spacer(Modifier.height(28.dp))
            if (!showPw) {
                Text(
                    "Unlock with password",
                    color = AppTheme.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily,
                    modifier = Modifier.clickable { showPw = true }.padding(8.dp)
                )
            } else {
                Box(
                    modifier = Modifier.width(260.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(0.08f)).padding(horizontal = 14.dp, vertical = 13.dp)
                ) {
                    BasicTextField(
                        value = pw, onValueChange = { pw = it; error = null }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(color = Color.White, fontSize = 15.sp, fontFamily = SFFontFamily),
                        cursorBrush = SolidColor(AppTheme.accent),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (pw.isEmpty()) Text("Account password", color = Color.White.copy(0.4f), fontSize = 15.sp, fontFamily = SFFontFamily)
                            inner()
                        }
                    )
                }
                error?.let { Spacer(Modifier.height(6.dp)); Text(it, color = Color(0xFFFF6B6B), fontSize = 12.sp, fontFamily = SFFontFamily) }
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier.width(260.dp).clip(RoundedCornerShape(percent = 50))
                        .background(if (pw.isBlank() || working) AppTheme.accent.copy(0.4f) else AppTheme.accent)
                        .clickable(enabled = pw.isNotBlank() && !working) {
                            working = true
                            onUnblock(pw) { err -> working = false; if (err == null) DeviceBlockState.unblock() else error = err }
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) { Text(if (working) "Unlocking…" else "Unlock", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily) }
            }
        }
    }
}

/**
 * Shown when the user taps the "Alline Chat is being rendered on …" alert. Lets
 * them remotely block that device's screen for a chosen duration. Blocking the
 * account's MAIN device from a non-main device requires the password and is
 * capped at 1 hour (server-enforced; the UI mirrors it).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RenderAlertScreen(
    alert: RenderAlert,
    onBlock: (minutes: Int, password: String?, onResult: (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    // Work out whether THIS device is the account's main device, so we know if
    // blocking main will require a password + the 1-hour cap.
    var iAmMain by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        val devices = NetworkModule.getMyDevices()
        val main = devices.filter { it.status == "trusted" }.minByOrNull { it.addedAt }
        iAmMain = main != null && main.isThisDevice
    }
    val needsPassword = alert.targetIsMain && (iAmMain == false)
    val maxMinutes = if (needsPassword) 60 else 24 * 60
    val options = remember(needsPassword) {
        if (needsPassword) listOf(5 to "5 min", 15 to "15 min", 30 to "30 min", 60 to "1 hour")
        else listOf(15 to "15 min", 60 to "1 hour", 8 * 60 to "8 hours", 24 * 60 to "24 hours")
    }
    var selected by remember(needsPassword) { mutableStateOf(options.first().first) }
    var pw by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    androidx.activity.compose.BackHandler { onDismiss() }

    Box(
        modifier = Modifier.fillMaxSize().zIndex(1500f).background(Color.Black.copy(0.6f)),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                .background(AppTheme.screenBg)
                .padding(24.dp)
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(54.dp).clip(CircleShape).background(AppTheme.accent.copy(0.15f)),
                contentAlignment = Alignment.Center
            ) { Icon(AppIcons.Eye, null, tint = AppTheme.accent, modifier = Modifier.size(26.dp)) }
            Spacer(Modifier.height(14.dp))
            Text("Alline is open elsewhere", color = AppTheme.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
            Spacer(Modifier.height(6.dp))
            val where = listOf(alert.label, alert.location).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "another device" }
            Text(
                "Alline Chat is being rendered on $where right now." + if (alert.targetIsMain) "  (main device)" else "",
                color = AppTheme.textPrimary.copy(0.6f), fontSize = 14.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
            Text("BLOCK THAT SCREEN FOR", color = AppTheme.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily, letterSpacing = 0.8.sp)
            Spacer(Modifier.height(10.dp))
            // Duration chips.
            androidx.compose.foundation.layout.FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { (mins, label) ->
                    val on = selected == mins
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(percent = 50))
                            .background(if (on) AppTheme.accent else AppTheme.card)
                            .then(if (!on) Modifier.border(1.dp, AppTheme.textPrimary.copy(0.1f), RoundedCornerShape(percent = 50)) else Modifier)
                            .clickable { selected = mins }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) { Text(label, color = if (on) Color.White else AppTheme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily) }
                }
            }
            if (needsPassword) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "This is your main device — enter your password to block it (max 1 hour).",
                    color = AppTheme.textPrimary.copy(0.5f), fontSize = 12.sp, fontFamily = SFFontFamily, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.card).padding(horizontal = 14.dp, vertical = 13.dp)
                ) {
                    BasicTextField(
                        value = pw, onValueChange = { pw = it; error = null }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(color = AppTheme.textPrimary, fontSize = 15.sp, fontFamily = SFFontFamily),
                        cursorBrush = SolidColor(AppTheme.accent),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (pw.isEmpty()) Text("Account password", color = AppTheme.textSecondary.copy(0.5f), fontSize = 15.sp, fontFamily = SFFontFamily)
                            inner()
                        }
                    )
                }
            }
            error?.let { Spacer(Modifier.height(8.dp)); Text(it, color = Color(0xFFFF3B30), fontSize = 13.sp, fontFamily = SFFontFamily) }
            Spacer(Modifier.height(18.dp))
            val canSubmit = iAmMain != null && (!needsPassword || pw.isNotBlank()) && !working
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(percent = 50))
                    .background(if (canSubmit) Color(0xFFFF3B30) else Color(0xFFFF3B30).copy(0.4f))
                    .clickable(enabled = canSubmit) {
                        working = true
                        onBlock(selected.coerceAtMost(maxMinutes), if (needsPassword) pw else null) { err ->
                            working = false
                            if (err == null) onDismiss() else error = err
                        }
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) { Text(if (working) "Blocking…" else "Block screen", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily) }
            Spacer(Modifier.height(8.dp))
            Text("Not now", color = AppTheme.textSecondary, fontSize = 14.sp, fontFamily = SFFontFamily, modifier = Modifier.clickable { onDismiss() }.padding(8.dp))
            Spacer(Modifier.height(6.dp))
        }
    }
}
