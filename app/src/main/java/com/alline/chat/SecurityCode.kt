package com.alline.chat

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Account-level security codes: the 30 digits two people compare.
 *
 * The algorithm is E2E3P.accountFingerprint / securityCode (tested against the
 * web reference). This file is the Android side around it: loading both device
 * lists, remembering what the user verified, and noticing when the contact's
 * devices change underneath them.
 */
object SecurityCode {
    class Info(
        val code: String, val myFp: String, val peerFp: String, val myDevices: Int, val peerDevices: Int,
        /** Both lists match the public key log; null = no verified log yet. */
        val logOk: Boolean? = null,
    )

    private fun devices(list: List<NetworkModule.TrustedDeviceDTO>) =
        list.map { E2E3P.AccountDevice(it.deviceId, it.publicKey, it.ikSign, it.ikDh, it.pq) }

    /**
     * Fresh from the server, both sides. Null if either list can't be fetched —
     * never compute a code from a partial picture, or a network blip would read
     * as "their devices changed".
     */
    suspend fun load(me: String, peer: String, context: android.content.Context? = null): Info? = withContext(Dispatchers.IO) {
        var mine = NetworkModule.getTrustedDeviceDtos(me)
        var theirs = NetworkModule.getTrustedDeviceDtos(peer)
        if (mine.isEmpty() || theirs.isEmpty()) return@withContext null
        // Key transparency: both lists must be exactly what the public log says.
        // A mismatch may be a change landing between fetches — re-sync, re-fetch
        // once, then believe it.
        fun logOk(): Boolean? {
            val a = KeyTransparency.matches(peer, devices(theirs)) ?: return null
            val b = KeyTransparency.matches(me, devices(mine)) ?: return null
            return a && b
        }
        var ok = logOk()
        if (ok == false && context != null) {
            KeyTransparency.sync(context, me, CryptoKeyStore.ownDeviceId(context))
            mine = NetworkModule.getTrustedDeviceDtos(me)
            theirs = NetworkModule.getTrustedDeviceDtos(peer)
            ok = logOk()
        }
        val myFp = E2E3P.accountFingerprint(me, devices(mine))
        val peerFp = E2E3P.accountFingerprint(peer, devices(theirs))
        Info(E2E3P.displaySecurityCode(me, myFp, peer, peerFp), myFp, peerFp, mine.size, theirs.size, ok)
    }

    fun grouped(code: String) = code.chunked(5).joinToString(" ")
}

/**
 * What this account has verified, per contact. Stored against the CONTACT's
 * fingerprint only: re-verifying is needed when their devices change, not when
 * you clean up your own.
 */
object SafetyStore {
    enum class Status { VERIFIED, CHANGED, UNVERIFIED }
    class Notice(val wasVerified: Boolean)

    private fun prefs(ctx: Context, me: String) =
        ctx.applicationContext.getSharedPreferences("alline_safety_" + me.lowercase(), Context.MODE_PRIVATE)

    @Suppress("UNCHECKED_CAST")
    private fun read(ctx: Context, me: String, peer: String): MutableMap<String, Any?> =
        prefs(ctx, me).getString(peer.lowercase(), null)
            ?.let { runCatching { LinkedHashMap(E2E3P.Json.parse(it) as Map<String, Any?>) }.getOrNull() }
            ?: LinkedHashMap()

    private fun write(ctx: Context, me: String, peer: String, m: Map<String, Any?>) {
        prefs(ctx, me).edit().putString(peer.lowercase(), E2E3P.Json.stringify(m)).apply()
    }

    fun status(ctx: Context, me: String, peer: String, peerFp: String): Status {
        val v = read(ctx, me, peer)["v"] as String? ?: return Status.UNVERIFIED
        return if (v == peerFp) Status.VERIFIED else Status.CHANGED
    }

    /**
     * Record the contact's current fingerprint. The first sighting is silent
     * (trust on first use); any later difference raises a notice that stays
     * until dismissed or re-verified.
     */
    fun observe(ctx: Context, me: String, peer: String, peerFp: String) {
        val m = read(ctx, me, peer)
        val seen = m["s"] as String?
        if (seen == peerFp) return
        if (seen != null) {
            m["c"] = System.currentTimeMillis()
            m["wv"] = m["v"] != null
        }
        m["s"] = peerFp
        write(ctx, me, peer, m)
    }

    fun notice(ctx: Context, me: String, peer: String): Notice? {
        val m = read(ctx, me, peer)
        if (m["c"] == null) return null
        return Notice(m["wv"] == true)
    }

    fun dismissNotice(ctx: Context, me: String, peer: String) {
        val m = read(ctx, me, peer)
        m.remove("c"); m.remove("wv")
        write(ctx, me, peer, m)
    }

    fun markVerified(ctx: Context, me: String, peer: String, peerFp: String) {
        val m = read(ctx, me, peer)
        m["v"] = peerFp
        m["s"] = peerFp
        m.remove("c"); m.remove("wv")
        write(ctx, me, peer, m)
    }

    fun clearVerified(ctx: Context, me: String, peer: String) {
        val m = read(ctx, me, peer)
        m.remove("v")
        write(ctx, me, peer, m)
    }
}

/**
 * The verify screen: 30 digits, a QR for the other person to scan, a scanner
 * for theirs, and a manual "mark as verified" for comparing out loud.
 */
@Composable
fun SecurityCodeScreen(me: String, peer: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var info by remember(peer) { mutableStateOf<SecurityCode.Info?>(null) }
    var failed by remember(peer) { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var bump by remember { mutableIntStateOf(0) }   // re-read status after a change
    var proto by remember(peer) { mutableStateOf<SecureSend.Protocol?>(null) }
    LaunchedEffect(peer) {
        proto = runCatching { SecureSend.protocol(context, me, peer) }.getOrNull()
    }
    LaunchedEffect(peer) {
        info = SecurityCode.load(me, peer, context)
        failed = info == null
        info?.let { SafetyStore.observe(context, me, peer, it.peerFp) }
    }
    androidx.activity.compose.BackHandler(enabled = !scanning) { onBack() }

    Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.fillMaxWidth().height(56.dp)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(40.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.card)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppIcons.ArrowBackIosNew, "Back", tint = AppTheme.textPrimary, modifier = Modifier.size(17.dp))
                }
                Text(
                    "Security code",
                    modifier = Modifier.align(Alignment.Center),
                    color = AppTheme.textPrimary,
                    fontSize = 20.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            val i = info
            if (i == null) {
                Spacer(Modifier.height(120.dp))
                Text(
                    if (failed) "Couldn't load the device lists. Check your connection." else "Loading…",
                    color = AppTheme.textPrimary.copy(0.5f),
                    fontSize = 15.sp,
                    fontFamily = SFFontFamily,
                    textAlign = TextAlign.Center
                )
                return@Column
            }

            // Keyed on `bump` so marking/clearing re-reads the stored status.
            val status = remember(bump, i.peerFp) { SafetyStore.status(context, me, peer, i.peerFp) }
            Spacer(Modifier.height(8.dp))
            val (chipBg, chipFg, chipText) = when (status) {
                SafetyStore.Status.VERIFIED -> Triple(Color(0xFFE3F8E5), Color(0xFF1E7E25), "Verified")
                SafetyStore.Status.CHANGED -> Triple(Color(0xFFFEE1DE), Color(0xFFB3261E), "Changed since you verified")
                SafetyStore.Status.UNVERIFIED -> Triple(AppTheme.card, AppTheme.textPrimary.copy(0.6f), "Not verified")
            }
            Text(
                chipText,
                color = chipFg,
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(chipBg)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            )
            // Which protocol this chat uses, and what (if anything) holds it back.
            proto?.let { pr ->
                Spacer(Modifier.height(8.dp))
                Text(
                    if (pr.e2e3) (if (pr.pq) "Lockstep · forward secrecy · post-quantum" else "Lockstep · forward secrecy")
                    else "Older encryption",
                    color = if (pr.e2e3) Color(0xFF1E7E25) else AppTheme.textPrimary.copy(0.7f),
                    fontSize = 13.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(if (pr.e2e3) Color(0xFFE3F8E5) else AppTheme.card)
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
                if (!pr.e2e3 && pr.blockers.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Because " + pr.blockers.take(4).joinToString(", ") +
                            (if (pr.blockers.size > 4) " and ${pr.blockers.size - 4} more" else "") +
                            " can't use Lockstep yet. Update or remove " + (if (pr.blockers.size == 1) "it." else "them."),
                        color = AppTheme.textPrimary.copy(0.55f),
                        fontSize = 12.sp,
                        fontFamily = SFFontFamily,
                        textAlign = TextAlign.Center
                    )
                }
            }
            i.logOk?.let { ok ->
                Spacer(Modifier.height(8.dp))
                Text(
                    if (ok) "Matches the public key log" else "Doesn't match the public key log",
                    color = if (ok) Color(0xFF1E7E25) else Color(0xFFB3261E),
                    fontSize = 13.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(if (ok) Color(0xFFE3F8E5) else Color(0xFFFEE1DE))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
            Spacer(Modifier.height(18.dp))

            val qr = remember(i.code) {
                qrBitmap(E2E3P.securityQr(me, peer, i.code), 640)?.asImageBitmap()
            }
            if (qr != null) {
                Box(
                    modifier = Modifier
                        .size(220.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.White)
                        .padding(14.dp)
                ) {
                    Image(qr, contentDescription = "Security code QR", modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.height(22.dp))

            // 6 groups of 5, three per line — easy to read aloud.
            val groups = i.code.chunked(5)
            for (row in 0 until 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    for (g in groups.subList(row * 3, row * 3 + 3)) {
                        Text(
                            g,
                            color = AppTheme.textPrimary,
                            fontSize = 24.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "If @${peer.lowercase()} sees the same numbers, nobody — Alline's servers included — has added a " +
                    "device to this conversation. Compare them in person or on a call, or scan their code.",
                color = AppTheme.textPrimary.copy(0.6f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Covers your ${i.myDevices} and their ${i.peerDevices} devices.",
                color = AppTheme.textPrimary.copy(0.4f),
                fontSize = 12.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))

            SecurityButton("Scan their code", primary = true) { scanning = true }
            Spacer(Modifier.height(10.dp))
            if (status == SafetyStore.Status.VERIFIED) {
                SecurityButton("Clear verification", primary = false) {
                    SafetyStore.clearVerified(context, me, peer); bump++
                }
            } else {
                SecurityButton("Numbers match — mark verified", primary = false) {
                    SafetyStore.markVerified(context, me, peer, i.peerFp); bump++
                }
            }
            Spacer(Modifier.height(30.dp))
        }

        if (scanning) {
            DeviceLinkScanScreen(
                onBack = { scanning = false },
                title = "Verify @${peer.lowercase()}",
                hint = "Point at the security code on their screen",
                onScanned = { raw ->
                    scanning = false
                    val cur = info ?: return@DeviceLinkScanScreen
                    val s = E2E3P.parseSecurityQr(raw)
                    val msg = when {
                        s == null -> "That isn't an Alline security code"
                        s.from != peer.lowercase() || s.to != me.lowercase() -> "That code isn't @${peer.lowercase()}'s code for you"
                        // Compare against the SAME version the scanned code is in:
                        // their app may show v2 while this one still shows v1.
                        s.code != E2E3P.securityCodeFor(s.version, me, cur.myFp, peer, cur.peerFp) ->
                            "The codes DON'T match. Don't send anything private until you know why."
                        else -> {
                            SafetyStore.markVerified(context, me, peer, cur.peerFp); bump++
                            "Verified"
                        }
                    }
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            )
        }
    }
}

@Composable
private fun SecurityButton(label: String, primary: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(if (primary) AppTheme.accent else AppTheme.card)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (primary) Color.White else AppTheme.accent,
            fontSize = 16.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * In-chat notice when the contact's devices changed. Neutral when you hadn't
 * verified them (devices come and go — a new phone, a browser picking up E2E3);
 * loud when you had, because then it undoes something you checked.
 */
@Composable
fun SecurityChangedNotice(
    peer: String, wasVerified: Boolean, onVerify: () -> Unit, onDismiss: () -> Unit,
    /** Overrides the text — used when the device lists don't match the key log. */
    textOverride: String? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(if (wasVerified) Color(0xFFFEE1DE) else AppTheme.textPrimary.copy(0.08f))
                .clickable(onClick = onVerify)
                .padding(horizontal = 16.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    AppIcons.Lock, null,
                    tint = if (wasVerified) Color(0xFFB3261E) else AppTheme.textPrimary.copy(0.6f),
                    modifier = Modifier.size(12.dp)
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    textOverride ?: if (wasVerified) "@${peer.lowercase()}'s devices changed since you verified them"
                    else "Your security code with @${peer.lowercase()} changed",
                    color = if (wasVerified) Color(0xFFB3261E) else AppTheme.textPrimary.copy(0.7f),
                    fontSize = 12.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = if (wasVerified) FontWeight.Bold else FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(3.dp))
            Row {
                Text(
                    "Verify",
                    color = AppTheme.accent,
                    fontSize = 12.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Bold
                )
                Text("   ·   ", color = AppTheme.textPrimary.copy(0.3f), fontSize = 12.sp)
                Text(
                    "Dismiss",
                    color = AppTheme.textPrimary.copy(0.5f),
                    fontSize = 12.sp,
                    fontFamily = SFFontFamily,
                    modifier = Modifier.clickable(onClick = onDismiss)
                )
            }
        }
    }
}
