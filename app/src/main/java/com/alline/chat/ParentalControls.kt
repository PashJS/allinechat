package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.launch
import com.alline.liquidglass.components.GlassBackButton

/**
 * Settings → Age Restrictions → PARENTAL CONTROLS → "+ Add a child account".
 *
 * Step 0 offers the two routes; step 1 is the matching form.
 *
 *  - **Create** registers a fresh account through the same validation as normal
 *    signup and links it immediately — there is no existing owner to ask.
 *  - **Link** proves the parent knows the child's username, email and password.
 *    That only *requests* the link. It stays pending until the child accepts on
 *    their own device, behind biometrics and their password. Credentials alone
 *    are deliberately not enough: otherwise a phished password would let anyone
 *    silently attach themselves as guardian to a stranger's account.
 */
@Composable
fun AddChildAccountScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit, onDone: () -> Unit) {
    val contentBackdrop = rememberGlassBackdrop()
    val scope = rememberCoroutineScope()

    // 0 = choose route, 1 = create form, 2 = link form
    var step by remember { mutableStateOf(0) }
    var username by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }

    fun goBack() {
        if (step == 0) onBack() else { step = 0; error = null; sent = false }
    }
    androidx.activity.compose.BackHandler { goBack() }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val forward = targetState > initialState
                    val dx = if (forward) 1 else -1
                    (slideInHorizontally(tween(280)) { dx * it / 4 } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(280)) { -dx * it / 4 } + fadeOut(tween(160)))
                },
                label = "add-child-step"
            ) { s ->
                when (s) {
                    0 -> RouteChooser(
                        onCreate = { step = 1; error = null },
                        onLink = { step = 2; error = null }
                    )

                    1 -> Column {
                        FormHeading(
                            "Create a child account",
                            "You'll set the login details. The account is supervised from the moment it exists."
                        )
                        FamilyField("Username", username, { username = it; error = null }, "child_username")
                        FamilyField("Email", email, { email = it; error = null }, "name@example.com", KeyboardType.Email)
                        FamilyField("Password", password, { password = it; error = null }, "At least 6 characters", KeyboardType.Password, secret = true)
                        FormFooter(
                            label = "Create account",
                            enabled = username.isNotBlank() && email.isNotBlank() && password.length >= 6 && !busy,
                            busy = busy,
                            error = error
                        ) {
                            busy = true
                            scope.launch {
                                error = NetworkModule.familyCreateChild(username.trim(), email.trim(), password)
                                busy = false
                                if (error == null) { FamilyState.refresh(); onDone() }
                            }
                        }
                    }

                    else -> Column {
                        FormHeading(
                            "Link an existing account",
                            "Enter the account's details. They'll need to accept on their own phone before " +
                                "supervision starts."
                        )
                        FamilyField("Username", username, { username = it; error = null; sent = false }, "their_username")
                        FamilyField("Email", email, { email = it; error = null; sent = false }, "name@example.com", KeyboardType.Email)
                        FamilyField("Password", password, { password = it; error = null; sent = false }, "Their password", KeyboardType.Password, secret = true)

                        if (sent) {
                            Spacer(Modifier.height(16.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(AppTheme.accent.copy(0.12f))
                                    .padding(16.dp)
                            ) {
                                Text(
                                    "Request sent. Open Alline Chat on their phone and tap Accept — " +
                                        "they'll need their fingerprint and password.",
                                    fontSize = 13.sp, lineHeight = 18.sp, color = AppTheme.textPrimary
                                )
                            }
                        }

                        FormFooter(
                            label = if (sent) "Send again" else "Send request",
                            enabled = username.isNotBlank() && email.isNotBlank() && password.isNotBlank() && !busy,
                            busy = busy,
                            error = error
                        ) {
                            busy = true
                            scope.launch {
                                error = NetworkModule.familyLinkRequest(username.trim(), email.trim(), password)
                                busy = false
                                if (error == null) {
                                    sent = true
                                    // Don't keep it in memory a moment longer
                                    // than the request needs it.
                                    password = ""
                                    FamilyState.refresh()
                                }
                            }
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = { goBack() },
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Add a Child",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

/**
 * Child side. Shown wherever the child is in the app the moment a guardian
 * request arrives.
 *
 * Accepting takes three things, in order: possession of the unlocked device
 * (biometric / device credential), then knowledge of the account password,
 * then the server's own re-check of that password. The client-side biometric
 * is a real barrier against someone who grabs an unlocked phone; the password
 * is what the server actually enforces, because a server that trusts the
 * client to have prompted isn't enforcing anything.
 */
@Composable
fun ChildLinkRequestDialog(request: FamilyMember, onResolved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var passwordStage by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = { /* deliberate: must explicitly accept or decline */ },
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(AppTheme.card)
                .padding(24.dp)
        ) {
            Box(
                modifier = Modifier.size(46.dp).clip(CircleShape).background(AppTheme.accent.copy(0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.Shield, null, tint = AppTheme.accent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Supervision request",
                fontSize = 20.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.Bold,
                color = AppTheme.textPrimary, letterSpacing = (-0.4).sp
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "@${request.parent} wants to supervise this account. They'll be able to manage your " +
                    "age restrictions and content limits. You can remove this later in Settings.",
                fontSize = 14.sp, lineHeight = 20.sp, color = AppTheme.textPrimary.copy(0.6f)
            )

            if (passwordStage) {
                Spacer(Modifier.height(18.dp))
                FamilyField(
                    label = "Confirm your password",
                    value = password,
                    onValueChange = { password = it; error = null },
                    placeholder = "Your password",
                    keyboard = KeyboardType.Password,
                    secret = true
                )
            }

            error?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, fontSize = 13.sp, color = Color(0xFFE5484D))
            }

            Spacer(Modifier.height(18.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(
                        if (!passwordStage || password.isNotBlank()) AppTheme.accent
                        else AppTheme.accent.copy(0.35f)
                    )
                    .clickable(
                        enabled = !busy && (!passwordStage || password.isNotBlank()),
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (!passwordStage) {
                            // Must unwrap: inside a Compose Dialog, LocalContext
                            // is often a ContextWrapper rather than the Activity,
                            // so a plain cast returns null and would silently
                            // skip the biometric step entirely.
                            val activity = context.findFragmentActivity()
                            if (activity == null) {
                                // Genuinely no biometric host (no lock screen at
                                // all). Fall through to the password stage rather
                                // than making the account unacceptable — the
                                // server's password check is the real gate.
                                passwordStage = true
                            } else {
                                AppLock.prompt(
                                    activity,
                                    "Confirm it's you",
                                    "Verify to accept supervision of this account"
                                ) { ok ->
                                    if (ok) passwordStage = true
                                    else error = "Verification cancelled."
                                }
                            }
                        } else {
                            busy = true
                            scope.launch {
                                error = NetworkModule.familyAccept(request.parent, password)
                                busy = false
                                password = ""
                                if (error == null) { FamilyState.refresh(); onResolved() }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (busy) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                } else {
                    Text(
                        if (passwordStage) "Confirm" else "Accept",
                        fontSize = 16.sp, fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold, color = Color.White
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clickable(
                        enabled = !busy,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        scope.launch {
                            NetworkModule.familyDecline(request.parent)
                            FamilyState.refresh()
                            onResolved()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Decline", fontSize = 16.sp, fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold, color = AppTheme.textPrimary.copy(0.55f)
                )
            }
        }
    }
}

private tailrec fun android.content.Context.findFragmentActivity(): androidx.fragment.app.FragmentActivity? =
    when (this) {
        is androidx.fragment.app.FragmentActivity -> this
        is android.content.ContextWrapper -> baseContext.findFragmentActivity()
        else -> null
    }

@Composable
private fun RouteChooser(onCreate: () -> Unit, onLink: () -> Unit) {
    Column {
        Text(
            "Supervise another account's settings and content limits.",
            fontSize = 14.sp, lineHeight = 19.sp,
            color = AppTheme.textPrimary.copy(0.5f),
            modifier = Modifier.padding(start = 6.dp, bottom = 18.dp)
        )
        RouteCard(
            title = "Create a new account",
            body = "Set up a fresh account for your child. Supervision starts immediately.",
            icon = AppIcons.PersonAdd,
            onClick = onCreate
        )
        Spacer(Modifier.height(12.dp))
        RouteCard(
            title = "Link an existing account",
            body = "They keep their account. You'll need their login details, and they must accept on their phone.",
            icon = AppIcons.Shield,
            onClick = onLink
        )
    }
}

@Composable
private fun RouteCard(
    title: String,
    body: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AppTheme.card)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }
            .padding(18.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape).background(AppTheme.accent.copy(0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = AppTheme.accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary)
            Spacer(Modifier.height(3.dp))
            Text(body, fontSize = 13.sp, lineHeight = 18.sp, color = AppTheme.textPrimary.copy(0.5f))
        }
    }
}

@Composable
private fun FormHeading(title: String, body: String) {
    Column(Modifier.padding(start = 6.dp, bottom = 18.dp)) {
        Text(
            title,
            fontSize = 20.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.Bold,
            color = AppTheme.textPrimary, letterSpacing = (-0.4).sp
        )
        Spacer(Modifier.height(6.dp))
        Text(body, fontSize = 13.sp, lineHeight = 18.sp, color = AppTheme.textPrimary.copy(0.5f))
    }
}

@Composable
private fun FamilyField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboard: KeyboardType = KeyboardType.Text,
    secret: Boolean = false
) {
    Column(Modifier.padding(bottom = 14.dp)) {
        Text(
            label.uppercase(),
            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp,
            color = AppTheme.textPrimary.copy(0.4f),
            modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, color = AppTheme.textPrimary.copy(0.32f)) },
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            shape = RoundedCornerShape(999.dp),
            textStyle = LocalTextStyle.current.copy(fontSize = 16.sp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = AppTheme.textPrimary,
                unfocusedTextColor = AppTheme.textPrimary,
                focusedContainerColor = AppTheme.card,
                unfocusedContainerColor = AppTheme.card,
                cursorColor = AppTheme.accent,
                focusedBorderColor = AppTheme.accent,
                unfocusedBorderColor = AppTheme.divider
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun FormFooter(
    label: String,
    enabled: Boolean,
    busy: Boolean,
    error: String?,
    onClick: () -> Unit
) {
    if (error != null) {
        Text(
            error,
            fontSize = 13.sp, color = Color(0xFFE5484D),
            modifier = Modifier.padding(start = 6.dp, bottom = 10.dp)
        )
    }
    Spacer(Modifier.height(6.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(CircleShape)
            .background(if (enabled) AppTheme.accent else AppTheme.accent.copy(0.35f))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (busy) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        } else {
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
    }
}
