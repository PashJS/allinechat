package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassSearchField
import com.alline.liquidglass.components.GlassToggle

/**
 * Fullscreen replacement for the inbox shown when this device's status with
 * the server is "pending" — i.e. it just registered but no trusted device of
 * the same account has approved it yet. Blocks every chat flow that would
 * try to send/receive: the device has no decrypted history and no chat key
 * set is wrapped to it yet, so letting the user navigate around would only
 * produce "[unable to decrypt]" rows. The 6-digit SAS shown here is what
 * the user reads aloud to / from the approving device.
 *
 * Listens to [DeviceTrustState.status] — when MainActivity's
 * `device:approved` socket listener flips it to "trusted" the screen
 * collapses on its own.
 */
@Composable
fun NewDeviceOnboardingScreen(onLogout: () -> Unit) {
    val fingerprint = DeviceTrustState.fingerprint.orEmpty()
    // Hardware back is a no-op here. A back press from the onboarding
    // screen used to drop the user straight into the inbox (because no
    // BackHandler claimed it and the OS popped the activity), but the
    // inbox isn't usable until the trusted device approves us — chats
    // can't decrypt to a pending device. Make the user choose: wait
    // for approval, or tap "Cancel / Log out".
    androidx.activity.compose.BackHandler { /* no-op — require explicit choice */ }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF7F9FF))
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
            .padding(horizontal = 24.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(AppTheme.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Lock,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Approve this device",
                color = AppTheme.textPrimary,
                fontSize = 22.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Open Alline Chat on one of your existing devices and approve this one. " +
                    "Make sure the code below matches what you see there.",
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            // Fingerprint in a big legible card — the part the user reads.
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppTheme.card)
                    .padding(horizontal = 28.dp, vertical = 18.dp)
            ) {
                Text(
                    text = if (fingerprint.length == 6)
                        "${fingerprint.substring(0, 3)}  ${fingerprint.substring(3, 6)}"
                    else fingerprint,
                    color = AppTheme.textPrimary,
                    fontSize = 36.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(28.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.cardAlt)
                    .clickable(onClick = onLogout)
                    .padding(horizontal = 24.dp, vertical = 12.dp)
            ) {
                Text(
                    "Cancel / Log out",
                    color = AppTheme.accent,
                    fontSize = 15.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Hard kick screen — server told us our device has been revoked. The local
 * private key still exists so old [E2E2] messages stored locally remain
 * readable on this device, but the user can't send anything new and won't
 * appear in any peer's wrap-map for new sends.
 *
 * Account-takeover defence: this screen is the obvious phishing trap. An
 * attacker who tricks the user into approving a rogue device can then
 * revoke every legitimate device from inside, leaving the victim staring
 * at a "device revoked" screen with no way back. We make it loud and clear
 * that the user should contact support BEFORE accepting any explanation
 * for why their device was removed — the email below is rendered as a
 * tappable mailto link so the user isn't tempted to type it into whatever
 * Telegram/WhatsApp message just told them to.
 */
@Composable
fun DeviceRevokedScreen(onLogout: () -> Unit) {
    val context = LocalContext.current
    // Hardware back can't bypass the revoke. Same reasoning as onboarding
    // — the only useful action from this screen is "Log Out & Re-verify"
    // (or the support email link), so we eat the press.
    androidx.activity.compose.BackHandler { /* no-op — require explicit choice */ }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.card)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "Device revoked",
                color = Color(0xFFFF3B30),
                fontSize = 22.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Another device on this account has revoked this device. You'll need to log out and back in to register a new approval.",
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )

            // === Event context card ===
            // Subtle metadata showing which device revoked us, when, and
            // from where. Renders whatever the server gave us — if any
            // field is missing (e.g. revoke happened on the old server
            // build before this code shipped) we just skip that segment
            // so the card never reads as truncated. Card itself only
            // appears if we have at least one piece of metadata.
            RevokeMetadataCard()

            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(Color(0xFFFF3B30))
                    .clickable(onClick = onLogout)
                    .padding(horizontal = 28.dp, vertical = 12.dp)
            ) {
                Text(
                    "Log Out & Re-verify",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            // Quiet anti-phishing note below the Log Out button. Single
            // paragraph with the email rendered inline as a blue bold
            // underlined link; tapping it opens the mail app with a
            // pre-filled subject for support triage. We render the
            // address verbatim (banks-print-phone-numbers reasoning) so
            // the user can compare it against any message that claims
            // to come from support.
            Spacer(Modifier.height(16.dp))
            val emailLink = androidx.compose.ui.text.LinkAnnotation.Clickable(
                tag = "support-email",
                linkInteractionListener = { _ ->
                    val intent = android.content.Intent(
                        android.content.Intent.ACTION_SENDTO,
                        android.net.Uri.parse("mailto:support.allinechat@gmail.com")
                    ).apply {
                        putExtra(
                            android.content.Intent.EXTRA_SUBJECT,
                            "Suspicious device revoke on my Alline Chat account"
                        )
                    }
                    runCatching {
                        context.startActivity(intent)
                    }.onFailure {
                        android.widget.Toast.makeText(
                            context,
                            "No email app found — write to support.allinechat@gmail.com",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            )
            val annotated = androidx.compose.ui.text.buildAnnotatedString {
                append("If someone else revoked your access to your account, immediately contact ")
                withLink(emailLink) {
                    withStyle(
                        androidx.compose.ui.text.SpanStyle(
                            color = AppTheme.accent,
                            fontWeight = FontWeight.ExtraBold,
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
                        )
                    ) {
                        append("support.allinechat@gmail.com")
                    }
                }
            }
            Text(
                text = annotated,
                color = AppTheme.textPrimary.copy(alpha = 0.55f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Modal that pops up on a trusted device when the server tells us another
 * device of the same account wants to join. The fingerprint shown here must
 * match what the user sees on the new device — out-of-band SAS comparison
 * is the entire defence against a malicious server injecting a rogue device.
 *
 * Approve → POST /devices/:deviceId/approve (server flips status, emits
 * device:approved to the new device).
 * Reject → POST /devices/:deviceId/revoke (server marks revoked).
 */
@Composable
fun DeviceApprovalDialog(
    request: PendingDeviceRequest,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var typed by remember(request.deviceId) { mutableStateOf("") }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(AppTheme.card)
                .padding(horizontal = 22.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "New device wants to join",
                color = AppTheme.textPrimary,
                fontSize = 18.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                request.label,
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppTheme.cardAlt)
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            ) {
                val fp = request.fingerprint
                Text(
                    if (fp.length == 6) "${fp.substring(0, 3)}  ${fp.substring(3, 6)}" else fp,
                    color = AppTheme.textPrimary,
                    fontSize = 28.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Type this code as it appears on the NEW device. Only approve if they match.",
                color = AppTheme.textPrimary.copy(alpha = 0.55f),
                fontSize = 12.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(14.dp))

            // Typing the code, rather than tapping a button, is the whole
            // point of this screen.
            //
            // The device LABEL is attacker-controlled — whoever is signing in
            // chooses it, so a hostile device can call itself "Pavel's
            // iPhone". The fingerprint cannot be chosen: it is derived from
            // the device's public key. An approval prompt that can be
            // satisfied by one reflexive tap is therefore only as strong as
            // the user's willingness to stop and compare two numbers, and
            // under a push notification that willingness is close to zero.
            // Requiring the digits converts a reflex into a deliberate act,
            // and an attacker who cannot show you the code cannot pass it.
            OutlinedTextField(
                value = typed,
                onValueChange = { input ->
                    typed = input.filter { it.isDigit() }.take(6)
                },
                placeholder = {
                    Text(
                        "000000",
                        color = AppTheme.textPrimary.copy(alpha = 0.3f),
                        fontFamily = SFFontFamily
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                textStyle = LocalTextStyle.current.copy(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    letterSpacing = 6.sp,
                    color = AppTheme.textPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.cardAlt)
                        .clickable(enabled = !working) {
                            working = true
                            scope.launch {
                                NetworkModule.revokeDevice(request.deviceId)
                                onDismiss()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Reject",
                        color = Color(0xFFFF3B30),
                        fontSize = 15.sp,
                        fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
                val codeMatches = typed.length == 6 && typed == request.fingerprint
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(
                            if (codeMatches) AppTheme.accent
                            else AppTheme.accent.copy(alpha = 0.3f)
                        )
                        .clickable(enabled = !working && codeMatches) {
                            working = true
                            scope.launch {
                                val ok = NetworkModule.approveDevice(request.deviceId)
                                if (ok) {
                                    // Pre-warm: drop our local cache for the
                                    // peer's username (= our own username for
                                    // a self-add) so the next encrypt fetches
                                    // the now-trusted device list including
                                    // the just-approved one.
                                    TrustedDeviceKeysCache.invalidate(context, "")
                                }
                                onDismiss()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Approve",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * Pending action that's queued up for password confirmation. Sits in
 * DevicesScreen state — the action only fires once the user submits the
 * password through [PasswordConfirmDialog].
 */
private sealed interface PendingDeviceAction {
    val deviceId: String
    val deviceLabel: String
    data class Revoke(override val deviceId: String, override val deviceLabel: String) : PendingDeviceAction
    data class Unrevoke(override val deviceId: String, override val deviceLabel: String) : PendingDeviceAction
    /** Bulk clean-up: every trusted device unused for 30+ days. */
    data class RevokeIdle(val count: Int) : PendingDeviceAction {
        override val deviceId: String get() = ""
        override val deviceLabel: String get() = ""
    }
}

private const val IDLE_DAYS = 30
private const val DAY_MS = 86_400_000L

/** "Active 3h ago", "Active 5 months ago" — coarse on purpose. */
private fun activeText(millis: Long): String {
    if (millis <= 0) return "Activity unknown"
    val d = (System.currentTimeMillis() - millis) / DAY_MS
    return when {
        d < 1 -> "Active " + relativeTime(millis)
        d < 30 -> "Active ${d}d ago"
        d < 365 -> "Active ${d / 30} mo ago"
        else -> "Active ${d / 365}y ago"
    }
}

/**
 * Settings → Devices: list of all device records on this account, with
 * status badges and approve/revoke/unrevoke pills. Refreshes when
 * `DeviceTrustState.devicesListVersion` ticks (driven by socket events).
 *
 * Revoke + Unrevoke are gated behind a password prompt — the server
 * checks `bcrypt.compare` against the account hash before doing anything.
 * Approving a pending device stays password-free because the SAS
 * fingerprint comparison is the auth on that path.
 */
@Composable
fun DevicesScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = DeviceTrustState.devicesListVersion
    var devices by remember { mutableStateOf<List<NetworkModule.MyDeviceDTO>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var pendingAction by remember { mutableStateOf<PendingDeviceAction?>(null) }
    var reload by remember { mutableStateOf(0) }
    // UI-only device security preferences (not yet persisted).
    val requireApproval = remember { mutableStateOf(true) }
    val signInAlerts = remember { mutableStateOf(true) }
    val autoRevoke = remember { mutableStateOf(false) }
    LaunchedEffect(version, reload) {
        loading = true
        devices = NetworkModule.getMyDevices()
        loading = false
    }
    // Hardware back: dismiss the password dialog first if open, else
    // bubble up to Settings.
    androidx.activity.compose.BackHandler(enabled = pendingAction != null) {
        pendingAction = null
    }
    androidx.activity.compose.BackHandler(enabled = pendingAction == null) {
        onBack()
    }
    // Same shell as every other settings sub-page: content owns the whole
    // screen and scrolls UNDER a pinned header that fades out, rather than
    // starting below a header laid out in the flow.
    val contentBackdrop = rememberGlassBackdrop()
    var deviceQuery by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.screenBg)
    ) {
      Box(modifier = Modifier.fillMaxSize().glassSource(contentBackdrop)) {
        if (loading && devices.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Loading…", color = AppTheme.textPrimary.copy(alpha = 0.4f))
            }
        } else {
            val q = deviceQuery.trim()
            val matching = if (q.isEmpty()) devices else devices.filter {
                it.label.contains(q, true)
            }
            val activeDevices = matching.filter { it.status != "revoked" }
            val revokedDevices = matching.filter { it.status == "revoked" }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    // Clears the pinned header, same as the other sub-pages.
                    top = 118.dp,
                    bottom = 120.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Link a new device (UI-only placeholder for now).
                item(key = "link") {
                    DeviceLinkCard(onClick = { scanning = true })
                }

                // Security preferences.
                item(key = "sec-label") { DeviceSectionLabel("SECURITY", topPadding = 6.dp) }
                item(key = "sec-card") {
                    DeviceSecurityCard(
                        requireApproval = requireApproval,
                        signInAlerts = signInAlerts,
                        autoRevoke = autoRevoke,
                        backdrop = masterBackdrop
                    )
                }

                // Encryption status + clean-up. Chats move to E2E3 only when
                // every device on both sides supports it, and every trusted
                // device gets a copy of every message — so unused devices are
                // both a risk and what holds the account on the old protocol.
                val trusted = devices.filter { it.status == "trusted" }
                val idle = trusted.filter {
                    !it.isThisDevice && it.lastActiveAt > 0 &&
                        System.currentTimeMillis() - it.lastActiveAt > IDLE_DAYS * DAY_MS
                }
                if (trusted.isNotEmpty()) {
                    item(key = "enc-label") { DeviceSectionLabel("ENCRYPTION", topPadding = 6.dp) }
                    item(key = "enc-card") {
                        EncryptionStatusCard(
                            onE2E3 = trusted.count { it.e2e == 3 },
                            total = trusted.size,
                            idleCount = idle.size,
                            onRevokeIdle = { pendingAction = PendingDeviceAction.RevokeIdle(idle.size) }
                        )
                    }
                }

                item(key = "active-label") { DeviceSectionLabel("YOUR DEVICES", topPadding = 6.dp) }
                items(activeDevices, key = { it.deviceId }) { dev ->
                    DeviceCard(
                        dev = dev,
                        scope = scope,
                        onRequestRevoke = { pendingAction = PendingDeviceAction.Revoke(dev.deviceId, dev.label) },
                        onRequestUnrevoke = { pendingAction = PendingDeviceAction.Unrevoke(dev.deviceId, dev.label) }
                    )
                }
                if (revokedDevices.isNotEmpty()) {
                    item(key = "revoked-header") { DeviceSectionLabel("REVOKED", topPadding = 6.dp) }
                    items(revokedDevices, key = { it.deviceId }) { dev ->
                        DeviceCard(
                            dev = dev,
                            scope = scope,
                            onRequestRevoke = { pendingAction = PendingDeviceAction.Revoke(dev.deviceId, dev.label) },
                            onRequestUnrevoke = { pendingAction = PendingDeviceAction.Unrevoke(dev.deviceId, dev.label) }
                        )
                    }
                }
            }
        }

        // Password-confirmation dialog floats over the device list. Single
        // instance for both Revoke and Unrevoke — the same UI shape, only
        // the label and tint differ. The server bcrypt-checks the supplied
        // password and 401s on mismatch; we surface that as a Toast and
        // leave the dialog open for retry.
        pendingAction?.let { action ->
            PasswordConfirmDialog(
                title = when (action) {
                    is PendingDeviceAction.Revoke -> "Revoke ${action.deviceLabel}?"
                    is PendingDeviceAction.Unrevoke -> "Restore ${action.deviceLabel}?"
                    is PendingDeviceAction.RevokeIdle ->
                        if (action.count == 1) "Revoke 1 unused device?" else "Revoke ${action.count} unused devices?"
                },
                subtitle = when (action) {
                    is PendingDeviceAction.Revoke ->
                        "Enter your account password to revoke trust from this device."
                    is PendingDeviceAction.Unrevoke ->
                        "Enter your account password to restore trust to this device."
                    is PendingDeviceAction.RevokeIdle ->
                        "Not used in ${IDLE_DAYS}+ days. They'll be signed out and stop getting your messages. You can restore them later."
                },
                confirmLabel = when (action) {
                    is PendingDeviceAction.Revoke -> "Revoke"
                    is PendingDeviceAction.Unrevoke -> "Unrevoke"
                    is PendingDeviceAction.RevokeIdle -> "Revoke all"
                },
                confirmIsDestructive = action !is PendingDeviceAction.Unrevoke,
                onDismiss = { pendingAction = null },
                onConfirm = { password ->
                    val ok = when (action) {
                        is PendingDeviceAction.Revoke ->
                            NetworkModule.revokeDevice(action.deviceId, password)
                        is PendingDeviceAction.Unrevoke ->
                            NetworkModule.approveDevice(action.deviceId, password)
                        is PendingDeviceAction.RevokeIdle -> {
                            val n = NetworkModule.revokeIdleDevices(password, IDLE_DAYS)
                            if (n >= 0) {
                                android.widget.Toast.makeText(
                                    context,
                                    if (n == 1) "Revoked 1 device" else "Revoked $n devices",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            n >= 0
                        }
                    }
                    if (ok) {
                        pendingAction = null
                        reload++
                    } else {
                        android.widget.Toast.makeText(
                            context,
                            "Wrong password — try again",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    ok
                }
            )
        }
      }

        // Floating liquid-glass search bar — fixed above the nav bar, same
        // placement and component as the other settings sub-pages.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 22.dp, start = 24.dp, end = 24.dp)
                .fillMaxWidth()
        ) {
            GlassSearchField(
                value = deviceQuery,
                onValueChange = { deviceQuery = it },
                backdrop = contentBackdrop,
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Search devices",
                accent = AppTheme.accent
            )
        }

        // Pinned header — glass chevron + centered title, identical to the
        // other settings sub-pages.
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
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Devices",
                    fontSize = 24.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        // ─── Scan to link ───
        // Slides in from the right like the other pushed pages, and takes the
        // whole screen so the camera isn't boxed inside the settings chrome.
        androidx.compose.animation.AnimatedVisibility(
            visible = scanning,
            enter = androidx.compose.animation.slideInHorizontally(
                animationSpec = androidx.compose.animation.core.tween(320)
            ) { it },
            exit = androidx.compose.animation.slideOutHorizontally(
                animationSpec = androidx.compose.animation.core.tween(260)
            ) { it }
        ) {
            DeviceLinkScanScreen(
                onBack = { scanning = false },
                onScanned = { code ->
                    scanning = false
                    scope.launch {
                        // The QR carries a pairing nonce the browser registered
                        // and is polling on; claiming it mints a session there.
                        val nonce = code.substringAfterLast('/').trim()
                        val err = if (nonce.isBlank()) "That isn't a sign-in code"
                                  else NetworkModule.claimLinkCode(nonce)
                        android.widget.Toast.makeText(
                            context,
                            err ?: "Signed in on the other device",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }
    }
}

/**
 * Active Sessions — every place the account is currently logged in. Each row
 * shows the device, its IP/last-seen, and a Sign out action; "Sign out all
 * other sessions" (password-gated) is the recovery lever if a token was
 * stolen. Backed by GET /sessions, POST /sessions/:id/revoke, /revoke-all.
 */
@Composable
fun SessionsScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<NetworkModule.Session>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableStateOf(0) }
    var showSignOutAll by remember { mutableStateOf(false) }
    var blockingSession by remember { mutableStateOf<NetworkModule.Session?>(null) }

    LaunchedEffect(refresh) {
        loading = true
        sessions = NetworkModule.getSessions()
        loading = false
    }
    // Poll every few seconds so the live status (Displaying/Background/Offline)
    // stays current while the page is open, without a manual reopen.
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(4000)
            val fresh = NetworkModule.getSessions()
            if (fresh.isNotEmpty()) sessions = fresh
        }
    }
    androidx.activity.compose.BackHandler(enabled = blockingSession != null) { blockingSession = null }
    androidx.activity.compose.BackHandler(enabled = showSignOutAll) { showSignOutAll = false }
    androidx.activity.compose.BackHandler(enabled = !showSignOutAll) { onBack() }

    // Same chrome as every other settings sub-page: content on its own capture
    // layer scrolling under a pinned liquid-glass header (glass chevron +
    // centered 24sp title). See AccountScreen / SettingsDetailScreen.
    val contentBackdrop = rememberGlassBackdrop()
    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().glassSource(contentBackdrop),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp, end = 20.dp, top = 112.dp, bottom = 120.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (loading && sessions.isEmpty()) {
                item { Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                    Text("Loading…", color = AppTheme.textPrimary.copy(alpha = 0.4f), fontFamily = SFFontFamily)
                } }
            } else if (sessions.isEmpty()) {
                // Say WHY rather than showing a blank page — an empty list and a
                // failed request used to look exactly the same.
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 40.dp, start = 8.dp, end = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Couldn't load your sessions",
                            color = AppTheme.textPrimary.copy(alpha = 0.55f),
                            fontFamily = SFFontFamily, fontSize = 15.sp
                        )
                        NetworkModule.lastSessionsError?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                it,
                                color = AppTheme.textPrimary.copy(alpha = 0.35f),
                                fontFamily = SFFontFamily, fontSize = 12.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                item(key = "label") { DeviceSectionLabel("ACTIVE SESSIONS", topPadding = 0.dp) }
                items(sessions, key = { it.tokenId }) { s ->
                    SessionCard(
                        session = s,
                        onSignOut = {
                            scope.launch { if (NetworkModule.revokeSession(s.tokenId)) refresh++ }
                        },
                        onBlock = { blockingSession = s }
                    )
                }
                item(key = "signout-all") {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFFFF3B30).copy(alpha = 0.1f))
                            .clickable { showSignOutAll = true }
                            .padding(vertical = 15.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Sign out all other sessions", color = Color(0xFFFF3B30), fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
                    }
                }
            }
        }

        // Pinned liquid-glass header (matches every other settings page).
        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Active Sessions", fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
                )
            }
        }

        if (showSignOutAll) {
            PasswordConfirmDialog(
                title = "Sign out everywhere?",
                subtitle = "Enter your account password to sign out of every other session. This one stays signed in.",
                confirmLabel = "Sign out others",
                confirmIsDestructive = true,
                onDismiss = { showSignOutAll = false },
                onConfirm = { password ->
                    val ok = NetworkModule.revokeAllSessions(password)
                    if (ok) { showSignOutAll = false; refresh++ }
                    else android.widget.Toast.makeText(context, "Wrong password — try again", android.widget.Toast.LENGTH_SHORT).show()
                    ok
                }
            )
        }

        blockingSession?.let { s ->
            SessionBlockSheet(session = s, onDismiss = { blockingSession = null })
        }
    }
}

/** Colored status pill: Displaying (green) / Background (amber) / Offline (grey). */
@Composable
private fun StatusPill(status: String) {
    val (label, dot, fg, bg) = when (status) {
        "displaying" -> Quad("Displaying", Color(0xFF23C965), Color(0xFF1E7E25), Color(0xFFE3F8E5))
        "background" -> Quad("Background", Color(0xFFFF9500), Color(0xFF9A5B00), Color(0xFFFFF0DA))
        else -> Quad("Offline", Color(0xFF8E8E93), Color(0xFF6B6B70), Color(0xFFECECEE))
    }
    Row(
        modifier = Modifier.clip(RoundedCornerShape(percent = 50)).background(bg).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(percent = 50)).background(dot))
        Spacer(Modifier.width(5.dp))
        Text(label, color = fg, fontSize = 12.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold)
    }
}
private data class Quad(val a: String, val b: Color, val c: Color, val d: Color)

@Composable
private fun SessionCard(session: NetworkModule.Session, onSignOut: () -> Unit, onBlock: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AppTheme.card).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Devices, null, tint = AppTheme.textPrimary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                session.deviceLabel, color = AppTheme.textPrimary, fontSize = 16.sp,
                fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (session.isMain) {
                Spacer(Modifier.width(6.dp))
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(AppTheme.accent.copy(0.15f)).padding(horizontal = 7.dp, vertical = 3.dp)) {
                    Text("MAIN", color = AppTheme.accent, fontSize = 10.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            StatusPill(session.status)
        }
        Spacer(Modifier.height(8.dp))
        // Location + last-seen line.
        val meta = buildList {
            session.location.takeIf { it.isNotBlank() }?.let { add(it) }
            session.ip?.takeIf { it.isNotBlank() && session.location.isBlank() }?.let { add(it) }
            add(
                when {
                    session.current -> "This device"
                    // Someone is on that session right now — say so plainly
                    // rather than making the user read a timestamp for it.
                    session.status == "displaying" -> "In use right now"
                    session.status == "background" -> "In the background"
                    else -> "Active ${relativeTime(session.lastSeenAt)}"
                }
            )
        }.joinToString("  •  ")
        Text(meta, color = AppTheme.textPrimary.copy(alpha = 0.55f), fontSize = 13.sp, fontFamily = SFFontFamily)

        // Actions — Block screen is the primary; Sign out is secondary. Neither
        // applies to the current device.
        if (!session.current) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.accent).clickable(onClick = onBlock).padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Lock, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("Block screen", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(percent = 50)).background(Color(0xFFFF3B30).copy(0.12f))
                        .clickable(onClick = onSignOut).padding(horizontal = 18.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) { Text("Sign out", color = Color(0xFFFF3B30), fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily) }
            }
        }
    }
}

/**
 * Bottom sheet to remotely block a device's screen. The MAIN device is
 * confirmed with biometrics (max 1 hour); every other device needs the account
 * password (up to 24 hours). Emits device:block over the shared socket.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SessionBlockSheet(session: NetworkModule.Session, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? androidx.fragment.app.FragmentActivity
    val options = remember(session.isMain) {
        if (session.isMain) listOf(15 to "15 min", 30 to "30 min", 60 to "1 hour")
        else listOf(60 to "1 hour", 8 * 60 to "8 hours", 24 * 60 to "24 hours")
    }
    var selected by remember { mutableStateOf(options.first().first) }
    var pw by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun sendBlock(password: String?) {
        val s = NetworkModule.activeSocket()
        if (s == null) { working = false; error = "Not connected"; return }
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        s.once("device:block_result", io.socket.emitter.Emitter.Listener { args ->
            if (!once.compareAndSet(false, true)) return@Listener
            val d = args.firstOrNull() as? org.json.JSONObject
            mainHandler.post {
                working = false
                if (d?.optBoolean("ok", false) == true) onDismiss()
                else error = d?.optString("error", "Couldn't block") ?: "Failed"
            }
        })
        s.emit("device:block", org.json.JSONObject().apply {
            put("targetDeviceId", session.deviceId)
            put("minutes", selected)
            put("byLabel", android.os.Build.MODEL ?: "another device")
            if (password != null) put("password", password)
        })
    }

    val confirm: () -> Unit = {
        error = null
        working = true
        if (session.isMain) {
            if (activity == null) { working = false; error = "Biometrics unavailable" }
            else AppLock.prompt(activity, "Block your main device", "Confirm it's you") { ok ->
                mainHandler.post { if (ok) sendBlock(null) else working = false }
            }
        } else {
            if (pw.isBlank()) { working = false; error = "Enter your account password" }
            else sendBlock(pw)
        }
    }

    androidx.activity.compose.BackHandler { onDismiss() }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(0.55f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(AppTheme.screenBg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(24.dp).imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(percent = 50)).background(AppTheme.accent.copy(0.15f)), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Lock, null, tint = AppTheme.accent, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text("Block ${session.deviceLabel}", color = AppTheme.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
            Spacer(Modifier.height(6.dp))
            Text(
                if (session.isMain) "This is your main device — confirm with biometrics. Max 1 hour."
                else "Enter your account password to block this device.",
                color = AppTheme.textPrimary.copy(0.55f), fontSize = 13.sp, fontFamily = SFFontFamily,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(18.dp))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { (mins, label) ->
                    val on = selected == mins
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(percent = 50))
                            .background(if (on) AppTheme.accent else AppTheme.card)
                            .clickable { selected = mins }.padding(horizontal = 16.dp, vertical = 10.dp)
                    ) { Text(label, color = if (on) Color.White else AppTheme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily) }
                }
            }
            if (!session.isMain) {
                Spacer(Modifier.height(16.dp))
                PasswordField(value = pw, onValue = { pw = it; error = null }, placeholder = "Account password")
            }
            error?.let { Spacer(Modifier.height(10.dp)); Text(it, color = Color(0xFFFF3B30), fontSize = 13.sp, fontFamily = SFFontFamily) }
            Spacer(Modifier.height(18.dp))
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(percent = 50))
                    .background(if (working) AppTheme.accent.copy(0.5f) else AppTheme.accent)
                    .clickable(enabled = !working, onClick = confirm).padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) { Text(if (working) "Blocking…" else "Block screen", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = SFRoundedFontFamily) }
            Spacer(Modifier.height(8.dp))
            Text("Cancel", color = AppTheme.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = SFRoundedFontFamily, modifier = Modifier.clickable(onClick = onDismiss).padding(8.dp))
        }
    }
}

/** "just now" / "5m ago" / "3h ago" / "2d ago" from an epoch-ms timestamp. */
private fun relativeTime(millis: Long): String {
    if (millis <= 0) return "recently"
    val diff = System.currentTimeMillis() - millis
    val m = diff / 60_000
    val h = diff / 3_600_000
    val d = diff / 86_400_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "${m}m ago"
        h < 24 -> "${h}h ago"
        else -> "${d}d ago"
    }
}

/**
 * Change the account password. On success the server evicts every OTHER
 * session (so a leaked old token dies) and this device keeps its session.
 */
@Composable
fun ChangePasswordScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler { onBack() }

    val valid = current.isNotEmpty() && next.length >= 8 && next == confirm

    Column(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassBackButton(
                onClick = onBack,
                backdrop = masterBackdrop
            )
            Spacer(Modifier.width(14.dp))
            Text(
                "Password", color = AppTheme.textPrimary, fontSize = 30.sp,
                fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
        }
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PasswordField(value = current, onValue = { current = it; error = null }, placeholder = "Current password")
            PasswordField(value = next, onValue = { next = it; error = null }, placeholder = "New password (min 8 chars)")
            PasswordField(value = confirm, onValue = { confirm = it; error = null }, placeholder = "Confirm new password")
            if (next.isNotEmpty() && confirm.isNotEmpty() && next != confirm) {
                Text("Passwords don't match", color = Color(0xFFFF3B30), fontSize = 13.sp, fontFamily = SFFontFamily)
            }
            error?.let { Text(it, color = Color(0xFFFF3B30), fontSize = 13.sp, fontFamily = SFFontFamily) }
            Text(
                "Changing your password signs out all your other sessions.",
                color = AppTheme.textPrimary.copy(0.5f), fontSize = 12.sp, fontFamily = SFFontFamily
            )
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth().clip(RoundedCornerShape(percent = 50))
                    .background(if (valid && !working) AppTheme.accent else AppTheme.accent.copy(0.4f))
                    .clickable(enabled = valid && !working) {
                        working = true
                        scope.launch {
                            val err = NetworkModule.changePassword(current, next)
                            working = false
                            if (err == null) {
                                android.widget.Toast.makeText(context, "Password changed", android.widget.Toast.LENGTH_SHORT).show()
                                onBack()
                            } else error = err
                        }
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(if (working) "Changing…" else "Change Password", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
            }
        }
    }
}

@Composable
private fun PasswordField(value: String, onValue: (String) -> Unit, placeholder: String) {
    Box(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AppTheme.card)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = value, onValueChange = onValue, singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                imeAction = androidx.compose.ui.text.input.ImeAction.Next
            ),
            textStyle = TextStyle(color = AppTheme.textPrimary, fontSize = 16.sp, fontFamily = SFFontFamily),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = AppTheme.textPrimary.copy(0.35f), fontSize = 16.sp, fontFamily = SFFontFamily)
                inner()
            }
        )
    }
}

@Composable
private fun DeviceSectionLabel(text: String, topPadding: Dp = 0.dp) {
    Text(
        text,
        color = AppTheme.textPrimary.copy(0.4f),
        fontSize = 12.sp,
        fontFamily = SFFontFamily,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 6.dp, top = topPadding, bottom = 2.dp)
    )
}

@Composable
private fun DeviceLinkCard(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(AppTheme.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(AppTheme.accent),
            contentAlignment = Alignment.Center
        ) {
            Icon(AppIcons.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Link a Device", color = AppTheme.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text("Scan a code to add a new device", color = AppTheme.textPrimary.copy(0.45f), fontSize = 12.sp)
        }
        Icon(AppIcons.ChevronRight, contentDescription = null, tint = AppTheme.textPrimary.copy(0.22f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun DeviceSecurityCard(
    requireApproval: androidx.compose.runtime.MutableState<Boolean>,
    signInAlerts: androidx.compose.runtime.MutableState<Boolean>,
    autoRevoke: androidx.compose.runtime.MutableState<Boolean>,
    backdrop: GlassBackdrop
) {
    val context = LocalContext.current
    // Real App Lock toggle, backed by AppLock (biometric gate). Only offered
    // when the device can actually do biometric/device-credential auth.
    val appLockState = remember { mutableStateOf(AppLock.enabled) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(AppTheme.card)
            .padding(vertical = 4.dp)
    ) {
        if (AppLock.available(context)) {
            DeviceToggleRow(
                "App Lock",
                "Require biometrics or device PIN to open Alline",
                appLockState, backdrop, showDivider = true,
                onChange = { v ->
                    if (v && !AppLock.available(context)) {
                        android.widget.Toast.makeText(context, "Set up a screen lock first", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        AppLock.setEnabled(context, v)
                        appLockState.value = AppLock.enabled
                    }
                }
            )
        }
        DeviceToggleRow("Require approval for new devices", "New devices must be approved before they can read chats", requireApproval, backdrop, showDivider = true)
        DeviceToggleRow("Alert on new sign-in", "Notify me whenever a device signs in", signInAlerts, backdrop, showDivider = true)
        DeviceToggleRow("Auto-revoke inactive devices", "Remove devices inactive for 30 days", autoRevoke, backdrop, showDivider = false)
    }
}

@Composable
private fun DeviceToggleRow(
    title: String,
    subtitle: String,
    state: androidx.compose.runtime.MutableState<Boolean>,
    backdrop: GlassBackdrop,
    showDivider: Boolean,
    onChange: ((Boolean) -> Unit)? = null
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, color = AppTheme.textPrimary, fontSize = 16.sp)
                Text(subtitle, color = AppTheme.textPrimary.copy(0.45f), fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            }
            GlassToggle(
                checked = state.value,
                onCheckedChange = { v -> if (onChange != null) onChange(v) else state.value = v },
                backdrop = backdrop,
                accent = AppTheme.accent
            )
        }
        if (showDivider) {
            HorizontalDivider(
                color = Color(0xFFC6C6C8).copy(alpha = 0.45f),
                thickness = 0.5.dp,
                modifier = Modifier.padding(start = 16.dp)
            )
        }
    }
}

@Composable
private fun DeviceCard(
    dev: NetworkModule.MyDeviceDTO,
    scope: kotlinx.coroutines.CoroutineScope,
    onRequestRevoke: () -> Unit,
    onRequestUnrevoke: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.card)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                AppIcons.Devices,
                contentDescription = null,
                tint = AppTheme.textPrimary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                dev.label,
                color = AppTheme.textPrimary,
                fontSize = 16.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.weight(1f))
            StatusBadge(dev.status, isThisDevice = dev.isThisDevice)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (dev.fingerprint.length == 6)
                "Code ${dev.fingerprint.substring(0, 3)} ${dev.fingerprint.substring(3, 6)}"
            else "Code ${dev.fingerprint}",
            color = AppTheme.textPrimary.copy(alpha = 0.55f),
            fontSize = 13.sp,
            fontFamily = SFFontFamily
        )
        if (dev.status != "revoked") {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (dev.isThisDevice) "Active now" else activeText(dev.lastActiveAt),
                    color = if (dev.stale) Color(0xFFE08600) else AppTheme.textPrimary.copy(alpha = 0.55f),
                    fontSize = 13.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = if (dev.stale) FontWeight.Bold else FontWeight.Normal
                )
                Text(
                    "  ·  ",
                    color = AppTheme.textPrimary.copy(alpha = 0.35f),
                    fontSize = 13.sp,
                    fontFamily = SFFontFamily
                )
                Text(
                    if (dev.e2e == 3) "Lockstep" else "Older encryption",
                    color = if (dev.e2e == 3) AppTheme.accent else AppTheme.textPrimary.copy(alpha = 0.45f),
                    fontSize = 13.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        // Action pills — never offer to act on ourselves (can't approve or
        // revoke the device you're using). For revoked entries we offer
        // Unrevoke (server-side this is just the approve endpoint, which
        // accepts revoked → trusted transitions when the caller itself is
        // trusted).
        if (!dev.isThisDevice) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (dev.status) {
                    "pending" -> {
                        // Pending approval skips the password gate — the
                        // SAS fingerprint comparison is the auth here.
                        DeviceActionPill(
                            label = "Approve",
                            bg = AppTheme.accent,
                            fg = Color.White
                        ) {
                            scope.launch { NetworkModule.approveDevice(dev.deviceId) }
                        }
                        DeviceActionPill(
                            label = "Revoke",
                            bg = Color(0xFFFF3B30),
                            fg = Color.White,
                            onClick = onRequestRevoke
                        )
                    }
                    "trusted" -> {
                        DeviceActionPill(
                            label = "Revoke",
                            bg = Color(0xFFFF3B30),
                            fg = Color.White,
                            onClick = onRequestRevoke
                        )
                    }
                    "revoked" -> {
                        DeviceActionPill(
                            label = "Unrevoke",
                            bg = AppTheme.accent,
                            fg = Color.White,
                            onClick = onRequestUnrevoke
                        )
                    }
                }
            }
        }
    }
}

/**
 * How many devices can take E2E3, and a one-tap clean-up of unused ones.
 * The copy is plain on purpose: what E2E3 buys, and why an old tablet in a
 * drawer is what's holding every chat back.
 */
@Composable
private fun EncryptionStatusCard(onE2E3: Int, total: Int, idleCount: Int, onRevokeIdle: () -> Unit) {
    val allReady = onE2E3 == total
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.card)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                AppIcons.Lock,
                contentDescription = null,
                tint = if (allReady) AppTheme.accent else AppTheme.textPrimary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (allReady) "Forward secrecy is on" else "Lockstep on $onE2E3 of $total devices",
                color = AppTheme.textPrimary,
                fontSize = 16.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (allReady)
                "Every device on your account uses Lockstep, so a stolen key can't unlock past messages."
            else
                "Your chats switch to Lockstep — where a stolen key can't unlock past messages — once every device supports it. Remove the ones you don't use.",
            color = AppTheme.textPrimary.copy(alpha = 0.6f),
            fontSize = 13.sp,
            fontFamily = SFFontFamily
        )
        if (idleCount > 0) {
            Spacer(Modifier.height(12.dp))
            DeviceActionPill(
                label = if (idleCount == 1) "Revoke 1 unused device" else "Revoke $idleCount unused devices",
                bg = Color(0xFFFF3B30),
                fg = Color.White,
                onClick = onRevokeIdle
            )
        }
    }
}

@Composable
private fun StatusBadge(status: String, isThisDevice: Boolean) {
    val (bg, fg, label) = when (status) {
        "trusted" -> Triple(Color(0xFFE3F8E5), Color(0xFF1E7E25), if (isThisDevice) "This device" else "Trusted")
        "pending" -> Triple(Color(0xFFFFF4D6), Color(0xFFB07300), "Pending")
        "revoked" -> Triple(Color(0xFFFEE1DE), Color(0xFFB3261E), "Revoked")
        else -> Triple(AppTheme.cardAlt, AppTheme.textPrimary.copy(alpha = 0.6f), status)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(label, color = fg, fontSize = 12.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold)
    }
}

/**
 * Subtle metadata strip rendered above the Log Out button on the revoked
 * screen. Reads from [DeviceTrustState] — set by the registerDevice
 * response (cold start) and by the device:revoked socket event (live).
 * Skips itself entirely if nothing is known so the screen falls back to
 * the simple "Device revoked / Log Out" layout.
 *
 * Format mirrors the request: "Revoked by: <label> • <when> • <where>".
 * Missing pieces are omitted rather than padded — a card that reads
 * "Revoked by: Mac Studio • Today at 9:03 PM" is fine when we don't know
 * the city.
 */
@Composable
private fun RevokeMetadataCard() {
    val by = DeviceTrustState.revokedBy
    val at = DeviceTrustState.revokedAt
    val loc = DeviceTrustState.revokedLocation
    if (by.isNullOrEmpty() && at == null && loc.isNullOrEmpty()) return

    val parts = buildList {
        if (!by.isNullOrEmpty()) add("Revoked by: $by")
        if (at != null) add(formatRevokeTimestamp(at))
        if (!loc.isNullOrEmpty()) add(loc)
    }
    if (parts.isEmpty()) return

    Spacer(Modifier.height(16.dp))
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(AppTheme.cardAlt)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = parts.joinToString("  •  "),
            color = AppTheme.textPrimary.copy(alpha = 0.55f),
            fontSize = 12.sp,
            fontFamily = SFFontFamily,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * "Today at 9:03 PM" / "Yesterday at 9:03 PM" / "Mar 15 at 9:03 PM".
 * Pure presentation — the millisecond timestamp is what the server sent.
 */
private fun formatRevokeTimestamp(millis: Long): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    val timeFmt = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
    val time = timeFmt.format(java.util.Date(millis))
    val sameYear = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)
    val sameDay = sameYear && now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    val yesterday = sameYear && now.get(java.util.Calendar.DAY_OF_YEAR) - 1 == then.get(java.util.Calendar.DAY_OF_YEAR)
    return when {
        sameDay -> "Today at $time"
        yesterday -> "Yesterday at $time"
        else -> {
            val dateFmt = java.text.SimpleDateFormat(
                if (sameYear) "MMM d" else "MMM d, yyyy",
                java.util.Locale.getDefault()
            )
            "${dateFmt.format(java.util.Date(millis))} at $time"
        }
    }
}

@Composable
private fun DeviceActionPill(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(label, color = fg, fontSize = 13.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold)
    }
}

/**
 * Modal that takes the account password before completing a trust-changing
 * action. The submit handler is suspending and returns true on success —
 * the caller leaves the dialog open on false (so the user can retry with
 * a corrected password) and pops it on true. Empty password keeps the
 * confirm button disabled so we don't blow rate-limit budget on no-ops.
 *
 * Used by the Devices screen for Revoke + Unrevoke; the server-side bcrypt
 * compare is the actual gate. We never store the password locally — it
 * exists only inside this dialog's `remember`d state and is dropped the
 * moment the dialog goes away.
 */
@Composable
private fun PasswordConfirmDialog(
    title: String,
    subtitle: String,
    confirmLabel: String,
    confirmIsDestructive: Boolean,
    onDismiss: () -> Unit,
    onConfirm: suspend (String) -> Boolean
) {
    var password by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Dialog(
        onDismissRequest = { if (!working) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(AppTheme.card)
                .padding(horizontal = 22.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                title,
                color = AppTheme.textPrimary,
                fontSize = 18.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                subtitle,
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppTheme.cardAlt)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    enabled = !working,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done
                    ),
                    textStyle = TextStyle(
                        color = AppTheme.textPrimary,
                        fontSize = 16.sp,
                        fontFamily = SFFontFamily
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (password.isEmpty()) {
                            Text(
                                "Password",
                                color = AppTheme.textPrimary.copy(alpha = 0.35f),
                                fontSize = 16.sp,
                                fontFamily = SFFontFamily
                            )
                        }
                        inner()
                    }
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(AppTheme.cardAlt)
                        .clickable(enabled = !working, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Cancel",
                        color = AppTheme.accent,
                        fontSize = 16.sp,
                        fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
                val canSubmit = password.isNotEmpty() && !working
                val confirmBg = when {
                    !canSubmit -> AppTheme.textPrimary.copy(alpha = 0.18f)
                    confirmIsDestructive -> Color(0xFFFF3B30)
                    else -> AppTheme.accent
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(confirmBg)
                        .clickable(enabled = canSubmit) {
                            working = true
                            scope.launch {
                                val ok = onConfirm(password)
                                working = false
                                if (!ok) password = ""
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (working) "Working…" else confirmLabel,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
