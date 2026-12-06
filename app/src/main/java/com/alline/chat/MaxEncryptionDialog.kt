package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/**
 * The gate in front of **Maximum encryption**.
 *
 * Three steps, in this order, because each answers a different question:
 *  1. **Consequences** — this is a destructive, one-device change; the user
 *     needs to know what breaks before authenticating, not after.
 *  2. **Biometrics** — is the person holding the phone the owner?
 *  3. **Password** — does the person know the account secret? Re-verified
 *     server-side, so a patched client can't skip it.
 *
 * Turning it OFF asks for the same proof. It weakens the account's protection,
 * which is exactly when someone who grabbed an unlocked phone would want it.
 */
@Composable
fun MaxEncryptionDialog(
    enabling: Boolean,
    onDismiss: () -> Unit,
    onDone: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 0 = consequences, 1 = password (reached only after biometrics pass)
    var step by remember { mutableIntStateOf(0) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !busy, dismissOnClickOutside = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(AppTheme.card)
                .padding(24.dp)
        ) {
            Box(
                modifier = Modifier.size(46.dp).clip(CircleShape)
                    .background(if (enabling) AppTheme.accent.copy(0.15f) else Color(0xFFE5484D).copy(0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Lock, null,
                    tint = if (enabling) AppTheme.accent else Color(0xFFE5484D),
                    modifier = Modifier.size(23.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                if (enabling) "Turn on Maximum encryption" else "Turn off Maximum encryption",
                fontSize = 20.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.Bold,
                color = AppTheme.textPrimary, letterSpacing = (-0.4).sp,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
            Spacer(Modifier.height(10.dp))

            if (step == 0) {
                Text(
                    if (enabling)
                        "Messages you send get a second, independent cipher layer underneath the " +
                            "normal one, and are padded to a fixed size so their length gives nothing away.\n\n" +
                            "This account will be limited to THIS device. Every other device you're " +
                            "signed in on will be signed out immediately and won't be able to read " +
                            "messages sent from now on.\n\n" +
                            "Messages become several times larger, and sending uses noticeably more " +
                            "battery."
                    else
                        "Your messages go back to the standard single-cipher format, and you'll be " +
                            "able to sign in on more than one device again.\n\n" +
                            "Messages already sent under maximum encryption stay readable on this device.",
                    fontSize = 14.sp, lineHeight = 20.sp, color = AppTheme.textPrimary.copy(0.6f)
                )
            } else {
                Text(
                    "Enter your account password to confirm.",
                    fontSize = 14.sp, color = AppTheme.textPrimary.copy(0.6f)
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(AppTheme.cardAlt)
                        .padding(horizontal = 18.dp, vertical = 13.dp)
                ) {
                    if (password.isEmpty()) {
                        Text("Password", color = AppTheme.textPrimary.copy(0.35f), fontSize = 15.sp)
                    }
                    BasicTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = TextStyle(color = AppTheme.textPrimary, fontSize = 15.sp),
                        cursorBrush = SolidColor(AppTheme.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            error?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, fontSize = 13.sp, color = Color(0xFFE5484D))
            }

            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(
                        if (step == 1 && password.isBlank()) AppTheme.accent.copy(0.35f)
                        else if (enabling) AppTheme.accent else Color(0xFFE5484D)
                    )
                    .clickable(
                        enabled = !busy && (step == 0 || password.isNotBlank()),
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (step == 0) {
                            val activity = context.findFragmentActivityForSecurity()
                            if (activity == null || !AppLock.available(context)) {
                                // No enrolled biometric/PIN at all. The server
                                // password check still runs, so this stays
                                // authenticated — just note the weaker gate
                                // rather than blocking the user entirely.
                                error = "No screen lock on this device — password only."
                                step = 1
                            } else {
                                AppLock.prompt(
                                    activity,
                                    if (enabling) "Turn on Maximum encryption" else "Turn off Maximum encryption",
                                    "Verify it's you to change how your messages are encrypted"
                                ) { ok ->
                                    if (ok) { error = null; step = 1 }
                                    else error = "Verification cancelled."
                                }
                            }
                        } else {
                            busy = true
                            scope.launch {
                                val err = NetworkModule.setMaxEncryption(enabling, password)
                                busy = false
                                password = ""
                                if (err == null) {
                                    SecuritySettings.applyMaxEncryption(enabling)
                                    onDone(enabling)
                                } else {
                                    error = when (err) {
                                        "Incorrect password." -> "Incorrect password."
                                        else -> err
                                    }
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (busy) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                } else {
                    Text(
                        if (step == 0) "Continue" else if (enabling) "Turn on" else "Turn off",
                        fontSize = 16.sp, fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold, color = Color.White
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clickable(
                        enabled = !busy,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Cancel", fontSize = 16.sp, fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold, color = AppTheme.textPrimary.copy(0.55f)
                )
            }
        }
    }
}

// Inside a Compose Dialog, LocalContext is often a ContextWrapper rather than
// the Activity — a plain cast returns null and would silently skip biometrics.
private tailrec fun android.content.Context.findFragmentActivityForSecurity():
    androidx.fragment.app.FragmentActivity? = when (this) {
    is androidx.fragment.app.FragmentActivity -> this
    is android.content.ContextWrapper -> baseContext.findFragmentActivityForSecurity()
    else -> null
}
