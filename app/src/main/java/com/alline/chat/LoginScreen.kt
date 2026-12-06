package com.alline.chat

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.tooling.preview.Preview
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalDensity
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import kotlinx.coroutines.launch
import kotlin.math.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassTextField
import com.alline.liquidglass.components.GlassToggle
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.GlassBackdrop

enum class LoginStep {
    START,
    AUTH_SELECTION,
    SIGN_IN_EMAIL,
    SIGN_IN_PASSWORD,
    CREATE_ACCOUNT_NAME,
    CREATE_ACCOUNT_USERNAME,
    CREATE_ACCOUNT_EMAIL,
    CREATE_ACCOUNT_PHONE,
    CREATE_ACCOUNT_PASSWORD,
    SUCCESS
}

/** Small caps-ish label above a signup field. */
@Composable
private fun FieldLabel(text: String) {
    Text(
        text,
        color = AppTheme.textPrimary.copy(alpha = 0.5f),
        fontSize = 13.sp,
        fontFamily = SFFontFamily,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, bottom = 6.dp)
    )
}

private fun isValidEmail(email: String): Boolean {
    return email.contains("@") && email.contains(".") && email.indexOf("@") < email.lastIndexOf(".") && !email.startsWith("@") && !email.endsWith(".")
}

@Composable
fun LoginScreen(
    masterBackdrop: GlassBackdrop,
    onSaveLogo: () -> Unit,
    onLoginSuccess: (UserInfo, String?) -> Unit
) {
    var step by remember { mutableStateOf(LoginStep.START) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    // Username availability, checked as they type. Null = don't know yet, which
    // renders neutral rather than claiming a name is free.
    var usernameFree by remember { mutableStateOf<Boolean?>(null) }
    var usernameChecking by remember { mutableStateOf(false) }
    var phoneNumber by remember { mutableStateOf("") }
    var countryCode by remember { mutableStateOf("+1") }
    var countryName by remember { mutableStateOf("United States") }
    var isSwitcherOn by remember { mutableStateOf(false) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    // BACKEND STATE
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var currentUser by remember { mutableStateOf<UserInfo?>(null) }
    var currentToken by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Debounced so a fast typist doesn't fire a request per keystroke; the
    // 450ms wait is under the point where the answer feels detached from the
    // typing.
    LaunchedEffect(username) {
        val u = username.trim()
        usernameFree = null
        if (u.length < 3) { usernameChecking = false; return@LaunchedEffect }
        usernameChecking = true
        kotlinx.coroutines.delay(450)
        usernameFree = NetworkModule.usernameAvailablePublic(u)
        usernameChecking = false
    }

    data class Country(val name: String, val code: String, val flag: String)
    val countries = listOf(
        Country("Afghanistan", "+93", "🇦🇫"),
        Country("Albania", "+355", "🇦🇱"),
        Country("Algeria", "+213", "🇩🇿"),
        Country("Andorra", "+376", "🇦🇩"),
        Country("Angola", "+244", "🇦🇴"),
        Country("Argentina", "+54", "🇦🇷"),
        Country("Armenia", "+374", "🇦🇲"),
        Country("Australia", "+61", "🇦🇺"),
        Country("Austria", "+43", "🇦🇹"),
        Country("Azerbaijan", "+994", "🇦🇿"),
        Country("Bahamas", "+1-242", "🇧🇸"),
        Country("Bahrain", "+973", "🇧🇭"),
        Country("Bangladesh", "+880", "🇧🇩"),
        Country("Barbados", "+1-246", "🇧🇧"),
        Country("Belarus", "+375", "🇧🇾"),
        Country("Belgium", "+32", "🇧🇪"),
        Country("Belize", "+501", "🇧🇿"),
        Country("Benin", "+229", "🇧🇯"),
        Country("Bhutan", "+975", "🇧🇹"),
        Country("Bolivia", "+591", "🇧🇴"),
        Country("Bosnia and Herzegovina", "+387", "🇧🇦"),
        Country("Botswana", "+267", "🇧🇼"),
        Country("Brazil", "+55", "🇧🇷"),
        Country("Brunei", "+673", "🇧🇳"),
        Country("Bulgaria", "+359", "🇧🇬"),
        Country("Burkina Faso", "+226", "🇧🇫"),
        Country("Burundi", "+257", "🇧🇮"),
        Country("Cambodia", "+855", "🇰🇭"),
        Country("Cameroon", "+237", "🇨🇲"),
        Country("Canada", "+1", "🇨🇦"),
        Country("Cape Verde", "+238", "🇨🇻"),
        Country("Central African Republic", "+236", "🇨🇫"),
        Country("Chad", "+235", "🇹🇩"),
        Country("Chile", "+56", "🇨🇱"),
        Country("China", "+86", "🇨🇳"),
        Country("Colombia", "+57", "🇨🇴"),
        Country("Comoros", "+269", "🇰🇲"),
        Country("Congo", "+242", "🇨🇬"),
        Country("Costa Rica", "+506", "🇨🇷"),
        Country("Croatia", "+385", "🇭🇷"),
        Country("Cuba", "+53", "🇨🇺"),
        Country("Cyprus", "+357", "🇨🇾"),
        Country("Czech Republic", "+420", "🇨🇿"),
        Country("Denmark", "+45", "🇩🇰"),
        Country("Djibouti", "+253", "🇩🇯"),
        Country("Dominica", "+1-767", "🇩🇲"),
        Country("Dominican Republic", "+1-809", "🇩🇴"),
        Country("Ecuador", "+593", "🇪🇨"),
        Country("Egypt", "+20", "🇪🇬"),
        Country("El Salvador", "+503", "🇸🇻"),
        Country("Equatorial Guinea", "+240", "🇬🇶"),
        Country("Eritrea", "+291", "🇪🇷"),
        Country("Estonia", "+372", "🇪🇪"),
        Country("Ethiopia", "+251", "🇪🇹"),
        Country("Fiji", "+679", "🇫🇯"),
        Country("Finland", "+358", "🇫🇮"),
        Country("France", "+33", "🇫🇷"),
        Country("Gabon", "+241", "🇬🇦"),
        Country("Gambia", "+220", "🇬🇲"),
        Country("Georgia", "+995", "🇬🇪"),
        Country("Germany", "+49", "🇩🇪"),
        Country("Ghana", "+233", "🇬🇭"),
        Country("Greece", "+30", "🇬🇷"),
        Country("Grenada", "+1-473", "🇬🇩"),
        Country("Guatemala", "+502", "🇬🇹"),
        Country("Guinea", "+224", "🇬🇳"),
        Country("Guinea-Bissau", "+245", "🇬🇼"),
        Country("Guyana", "+592", "🇬🇾"),
        Country("Haiti", "+509", "🇭🇹"),
        Country("Honduras", "+504", "🇭🇳"),
        Country("Hungary", "+36", "🇭🇺"),
        Country("Iceland", "+354", "🇮🇸"),
        Country("India", "+91", "🇮🇳"),
        Country("Indonesia", "+62", "🇮🇩"),
        Country("Iran", "+98", "🇮🇷"),
        Country("Iraq", "+964", "🇮🇶"),
        Country("Ireland", "+353", "🇮🇪"),
        Country("Israel", "+972", "🇮🇱"),
        Country("Italy", "+39", "🇮🇹"),
        Country("Ivory Coast", "+225", "🇨🇮"),
        Country("Jamaica", "+1-876", "🇯🇲"),
        Country("Japan", "+81", "🇯🇵"),
        Country("Jordan", "+962", "🇯🇴"),
        Country("Kazakhstan", "+7", "🇰🇿"),
        Country("Kenya", "+254", "🇰🇪"),
        Country("Kiribati", "+686", "🇰🇮"),
        Country("Kosovo", "+383", "🇽🇰"),
        Country("Kuwait", "+965", "🇰🇼"),
        Country("Kyrgyzstan", "+996", "🇰🇬"),
        Country("Laos", "+856", "🇱🇦"),
        Country("Latvia", "+371", "🇱🇻"),
        Country("Lebanon", "+961", "🇱🇧"),
        Country("Lesotho", "+266", "🇱🇸"),
        Country("Liberia", "+231", "🇱🇷"),
        Country("Libya", "+218", "🇱🇾"),
        Country("Liechtenstein", "+423", "🇱🇮"),
        Country("Lithuania", "+370", "🇱🇹"),
        Country("Luxembourg", "+352", "🇱🇺"),
        Country("Macedonia", "+389", "🇲🇰"),
        Country("Madagascar", "+261", "🇲🇬"),
        Country("Malawi", "+265", "🇲🇼"),
        Country("Malaysia", "+60", "🇲🇾"),
        Country("Maldives", "+960", "🇲🇻"),
        Country("Mali", "+223", "🇲🇱"),
        Country("Malta", "+356", "🇲🇹"),
        Country("Marshall Islands", "+692", "🇲🇭"),
        Country("Mauritania", "+222", "🇲🇷"),
        Country("Mauritius", "+230", "🇲🇺"),
        Country("Mexico", "+52", "🇲🇽"),
        Country("Micronesia", "+691", "🇫🇲"),
        Country("Moldova", "+373", "🇲🇩"),
        Country("Monaco", "+377", "🇲🇨"),
        Country("Mongolia", "+976", "🇲🇳"),
        Country("Montenegro", "+382", "🇲🇪"),
        Country("Morocco", "+212", "🇲🇦"),
        Country("Mozambique", "+258", "🇲🇿"),
        Country("Myanmar", "+95", "🇲🇲"),
        Country("Namibia", "+264", "🇳🇦"),
        Country("Nauru", "+674", "🇳🇷"),
        Country("Nepal", "+977", "🇳🇵"),
        Country("Netherlands", "+31", "🇳🇱"),
        Country("New Zealand", "+64", "🇳🇿"),
        Country("Nicaragua", "+505", "🇳🇮"),
        Country("Niger", "+227", "🇳🇪"),
        Country("Nigeria", "+234", "🇳🇬"),
        Country("North Korea", "+850", "🇰🇵"),
        Country("Norway", "+47", "🇳🇴"),
        Country("Oman", "+968", "🇴🇲"),
        Country("Pakistan", "+92", "🇵🇰"),
        Country("Palau", "+680", "🇵🇼"),
        Country("Panama", "+507", "🇵🇦"),
        Country("Papua New Guinea", "+675", "🇵🇬"),
        Country("Paraguay", "+595", "🇵🇾"),
        Country("Peru", "+51", "🇵🇪"),
        Country("Philippines", "+63", "🇵🇭"),
        Country("Poland", "+48", "🇵🇱"),
        Country("Portugal", "+351", "🇵🇹"),
        Country("Qatar", "+974", "🇶🇦"),
        Country("Romania", "+40", "🇷🇴"),
        Country("Russia", "+7", "🇷🇺"),
        Country("Rwanda", "+250", "🇷🇼"),
        Country("Samoa", "+685", "🇼🇸"),
        Country("San Marino", "+378", "🇸🇲"),
        Country("Saudi Arabia", "+966", "🇸🇦"),
        Country("Senegal", "+221", "🇸🇳"),
        Country("Serbia", "+381", "🇷🇸"),
        Country("Seychelles", "+248", "🇸🇨"),
        Country("Sierra Leone", "+232", "🇸🇱"),
        Country("Singapore", "+65", "🇸🇬"),
        Country("Slovakia", "+421", "🇸🇰"),
        Country("Slovenia", "+386", "🇸🇮"),
        Country("Solomon Islands", "+677", "🇸🇧"),
        Country("Somalia", "+252", "🇸🇴"),
        Country("South Africa", "+27", "🇿🇦"),
        Country("South Korea", "+82", "🇰🇷"),
        Country("South Sudan", "+211", "🇸🇸"),
        Country("Spain", "+34", "🇪🇸"),
        Country("Sri Lanka", "+94", "🇱🇰"),
        Country("Sudan", "+249", "🇸🇩"),
        Country("Suriname", "+597", "🇸🇷"),
        Country("Swaziland", "+268", "🇸🇿"),
        Country("Sweden", "+46", "🇸🇪"),
        Country("Switzerland", "+41", "🇨🇭"),
        Country("Syria", "+963", "🇸🇾"),
        Country("Taiwan", "+886", "🇹🇼"),
        Country("Tajikistan", "+992", "🇹🇯"),
        Country("Tanzania", "+255", "🇹🇿"),
        Country("Thailand", "+66", "🇹🇭"),
        Country("Timor-Leste", "+670", "🇹🇱"),
        Country("Togo", "+228", "🇹🇬"),
        Country("Tonga", "+676", "🇹🇴"),
        Country("Trinidad and Tobago", "+1-868", "🇹🇹"),
        Country("Tunisia", "+216", "🇹🇳"),
        Country("Turkey", "+90", "🇹🇷"),
        Country("Turkmenistan", "+993", "🇹🇲"),
        Country("Tuvalu", "+688", "🇹🇻"),
        Country("Uganda", "+256", "🇺🇬"),
        Country("Ukraine", "+380", "🇺🇦"),
        Country("United Arab Emirates", "+971", "🇦🇪"),
        Country("United Kingdom", "+44", "🇬🇧"),
        Country("United States", "+1", "🇺🇸"),
        Country("Uruguay", "+598", "🇺🇾"),
        Country("Uzbekistan", "+998", "🇺🇿"),
        Country("Vanuatu", "+678", "🇻🇺"),
        Country("Vatican City", "+379", "🇻🇦"),
        Country("Venezuela", "+58", "🇻🇪"),
        Country("Vietnam", "+84", "🇻🇳"),
        Country("Yemen", "+967", "🇾🇪"),
        Country("Zambia", "+260", "🇿🇲"),
        Country("Zimbabwe", "+263", "🇿🇼")
    )

    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            onSaveLogo()
        }
    }

    val saveLogoAction = {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                onSaveLogo()
            } else {
                launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        } else {
            // Scoped storage handles this without permission
            onSaveLogo()
        }
    }

    val goBack = {
        errorMessage = null
        when (step) {
            LoginStep.AUTH_SELECTION -> step = LoginStep.START
            LoginStep.SIGN_IN_EMAIL -> step = LoginStep.AUTH_SELECTION
            LoginStep.SIGN_IN_PASSWORD -> step = LoginStep.SIGN_IN_EMAIL
            LoginStep.CREATE_ACCOUNT_NAME -> step = LoginStep.AUTH_SELECTION
            LoginStep.CREATE_ACCOUNT_USERNAME -> step = LoginStep.CREATE_ACCOUNT_NAME
            LoginStep.CREATE_ACCOUNT_EMAIL -> step = LoginStep.CREATE_ACCOUNT_USERNAME
            LoginStep.CREATE_ACCOUNT_PHONE -> step = LoginStep.CREATE_ACCOUNT_EMAIL
            LoginStep.CREATE_ACCOUNT_PASSWORD -> step = LoginStep.CREATE_ACCOUNT_PHONE
            LoginStep.SUCCESS -> {
                // Don't carry a stale "just-registered user" back into a fresh login attempt.
                currentUser = null
                currentToken = null
                NetworkModule.setAuthToken(null)
                step = LoginStep.START
            }
            else -> {}
        }
    }

    BackHandler(enabled = step != LoginStep.START) {
        goBack()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Back Button in Top-Left
        AnimatedVisibility(
            visible = step != LoginStep.START && step != LoginStep.SUCCESS,
            enter = fadeIn() + slideInHorizontally(),
            exit = fadeOut() + slideOutHorizontally(),
            // Below the status bar, not under it.
            modifier = Modifier
                .statusBarsPadding()
                .padding(start = 20.dp, top = 12.dp)
                .align(Alignment.TopStart)
                .zIndex(10f)
        ) {
            GlassBackButton(onClick = goBack, backdrop = masterBackdrop)
        }

        Box(modifier = Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(600, easing = EaseOutExpo)) +
                            slideInVertically(
                                animationSpec = tween(600, easing = EaseOutExpo),
                                initialOffsetY = { it / 2 }))
                        .togetherWith(
                            fadeOut(animationSpec = tween(400)) +
                                    slideOutVertically(
                                        animationSpec = tween(400),
                                        targetOffsetY = { -it / 2 })
                        )
                },
                label = "LoginStepTransition"
            ) { targetStep ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    // Display error message if present
                    errorMessage?.let { error ->
                        Text(
                            text = error,
                            color = Color(0xFFFF3B30), // iOS Red
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                    }

                    when (targetStep) {
                        LoginStep.START -> {
                            LiquidChatLogo()
                            Spacer(modifier = Modifier.height(24.dp))
                            Text(
                                "Alline Chat",
                                color = AppTheme.textPrimary,
                                fontSize = 44.sp,
                                fontFamily = SFRoundedFontFamily,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(letterSpacing = (-0.5).sp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.login_tagline),
                                color = AppTheme.textPrimary.copy(alpha = 0.55f),
                                fontSize = 15.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(44.dp))
                            GlassButton(
                                onClick = { step = LoginStep.AUTH_SELECTION },
                                backdrop = masterBackdrop
                            ) {
                                Text(
                                    stringResource(R.string.login_start),
                                    color = LocalGlassContentColor.current,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        LoginStep.AUTH_SELECTION -> {
                            Text(
                                stringResource(R.string.login_welcome_back),
                                color = AppTheme.textPrimary,
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(48.dp))
                            GlassButton(
                                onClick = { step = LoginStep.SIGN_IN_EMAIL },
                                backdrop = masterBackdrop,
                                style = GlassStyles.tinted(AppTheme.accent)
                            ) {
                                Text(
                                    stringResource(R.string.login_sign_in),
                                    color = LocalGlassContentColor.current,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            GlassButton(
                                onClick = { step = LoginStep.CREATE_ACCOUNT_NAME },
                                backdrop = masterBackdrop
                            ) {
                                Text(stringResource(R.string.login_create_account), color = LocalGlassContentColor.current)
                            }
                        }

                        LoginStep.CREATE_ACCOUNT_NAME -> {
                            AnimatedLiquidIcon(AppIcons.Person, masterBackdrop)
                            Spacer(modifier = Modifier.height(32.dp))
                            Text(
                                stringResource(R.string.login_name_title),
                                color = AppTheme.textPrimary,
                                fontSize = 26.sp,
                                fontFamily = SFRoundedFontFamily,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.login_name_sub),
                                color = AppTheme.textPrimary.copy(alpha = 0.5f),
                                fontSize = 14.sp,
                                fontFamily = SFFontFamily
                            )
                            Spacer(modifier = Modifier.height(22.dp))
                            FieldLabel("Name")
                            GlassTextField(
                                value = firstName,
                                onValueChange = { firstName = it },
                                backdrop = masterBackdrop,
                                placeholder = stringResource(R.string.login_name_hint),
                                accent = AppTheme.accent
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            FieldLabel(stringResource(R.string.login_last_name))
                            GlassTextField(
                                value = lastName,
                                onValueChange = { lastName = it },
                                backdrop = masterBackdrop,
                                placeholder = stringResource(R.string.login_last_name_hint),
                                accent = AppTheme.accent
                            )
                            Spacer(modifier = Modifier.height(28.dp))
                            GlassButton(
                                onClick = {
                                    errorMessage = null
                                    if (firstName.trim().isBlank()) errorMessage = context.getString(R.string.login_name_required)
                                    else step = LoginStep.CREATE_ACCOUNT_USERNAME
                                },
                                backdrop = masterBackdrop,
                                modifier = Modifier.width(160.dp),
                                style = if (firstName.trim().isNotBlank()) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular
                            ) {
                                Text(stringResource(R.string.login_continue), color = LocalGlassContentColor.current)
                                Icon(AppIcons.ArrowForward, null, tint = LocalGlassContentColor.current, modifier = Modifier.size(18.dp))
                            }
                        }

                        LoginStep.CREATE_ACCOUNT_USERNAME -> {
                            AnimatedLiquidIcon(AppIcons.Person, masterBackdrop)
                            Spacer(modifier = Modifier.height(32.dp))
                            Text(
                                stringResource(R.string.login_username_title),
                                color = AppTheme.textPrimary,
                                fontSize = 26.sp,
                                fontFamily = SFRoundedFontFamily,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.login_username_sub),
                                color = AppTheme.textPrimary.copy(alpha = 0.5f),
                                fontSize = 14.sp,
                                fontFamily = SFFontFamily
                            )
                            Spacer(modifier = Modifier.height(22.dp))
                            GlassTextField(
                                value = username,
                                onValueChange = { username = it.filter { c -> c.isLetterOrDigit() || c == '_' || c == '.' } },
                                backdrop = masterBackdrop,
                                placeholder = "username",
                                prefix = "u.allinechat.com/",
                                accent = AppTheme.accent
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            // Availability, checked as they type. Neutral while
                            // the answer is unknown — claiming a name is free
                            // when the server never answered is worse than
                            // saying nothing.
                            val uname = username.trim()
                            // Same status row as Change Username: same wording,
                            // same colours, same animated fade, same ringed
                            // Alline tick on a hit.
                            val localError: String? = run {
                                val lc = uname.lowercase()
                                when {
                                    uname.isEmpty() -> null
                                    lc.length < 3 -> stringResource(R.string.login_username_min)
                                    lc.length > 64 -> stringResource(R.string.login_username_max)
                                    !lc.matches(Regex("^[a-z0-9_.-]+$")) -> {
                                        val bad = lc.filterNot {
                                            it.isLetterOrDigit() || it == '_' || it == '.' || it == '-'
                                        }.toSet().joinToString(" ")
                                        "Not allowed: $bad — use letters, digits, _ . -"
                                    }
                                    else -> null
                                }
                            }
                            val statusText: String?
                            val statusColorTarget: Color
                            val isAvailableHit = usernameFree == true
                            when {
                                localError != null -> { statusText = localError; statusColorTarget = Color(0xFFE5484D) }
                                usernameChecking -> {
                                    statusText = stringResource(R.string.login_username_checking)
                                    statusColorTarget = AppTheme.textPrimary.copy(0.45f)
                                }
                                isAvailableHit -> { statusText = stringResource(R.string.login_username_free); statusColorTarget = AppTheme.accent }
                                usernameFree == false -> { statusText = stringResource(R.string.login_username_taken); statusColorTarget = Color(0xFFE5484D) }
                                else -> { statusText = null; statusColorTarget = Color.Transparent }
                            }
                            val statusColor by animateColorAsState(statusColorTarget, tween(220), label = "statusColor")
                            statusText?.let {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 6.dp, top = 8.dp)
                                ) {
                                    if (isAvailableHit) {
                                        Icon(
                                            AppIcons.AllineCheckCircle,
                                            contentDescription = null,
                                            tint = statusColor,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(
                                        it,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = statusColor
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(22.dp))
                            GlassButton(
                                onClick = {
                                    errorMessage = null
                                    if (uname.length < 3) errorMessage = context.getString(R.string.login_username_too_short)
                                    else if (usernameFree == false) errorMessage = context.getString(R.string.login_username_is_taken)
                                    else step = LoginStep.CREATE_ACCOUNT_EMAIL
                                },
                                backdrop = masterBackdrop,
                                modifier = Modifier.width(160.dp),
                                style = if (uname.length >= 3 && usernameFree != false) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular
                            ) {
                                Text(stringResource(R.string.login_continue), color = LocalGlassContentColor.current)
                                Icon(AppIcons.ArrowForward, null, tint = LocalGlassContentColor.current, modifier = Modifier.size(18.dp))
                            }
                        }

                        LoginStep.CREATE_ACCOUNT_EMAIL -> {
                            AnimatedLiquidIcon(AppIcons.Email, masterBackdrop)
                            Spacer(modifier = Modifier.height(32.dp))
                            Text(
                                stringResource(R.string.login_email_title),
                                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                                fontSize = 18.sp
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            GlassTextField(
                                value = email,
                                onValueChange = { email = it.trim() },
                                backdrop = masterBackdrop,
                                placeholder = "email@example.com",
                                accent = AppTheme.accent
                            )
                            Spacer(modifier = Modifier.height(32.dp))
                            GlassButton(
                                onClick = {
                                    errorMessage = null
                                    // Optional: blank walks straight past. Only
                                    // a malformed one is worth stopping for.
                                    if (email.isNotBlank() && !isValidEmail(email.trim())) {
                                        errorMessage = context.getString(R.string.login_email_invalid)
                                    } else {
                                        step = LoginStep.CREATE_ACCOUNT_PHONE
                                    }
                                },
                                backdrop = masterBackdrop,
                                modifier = Modifier.width(160.dp),
                                style = GlassStyles.tinted(AppTheme.accent)
                            ) {
                                Text(if (email.isBlank()) stringResource(R.string.login_skip) else stringResource(R.string.login_continue), color = LocalGlassContentColor.current)
                                Icon(AppIcons.ArrowForward, null, tint = LocalGlassContentColor.current, modifier = Modifier.size(18.dp))
                            }
                        }

                        LoginStep.CREATE_ACCOUNT_PHONE -> {
                            AnimatedLiquidIcon(AppIcons.Phone, masterBackdrop)
                            Spacer(modifier = Modifier.height(32.dp))
                            Text(
                                stringResource(R.string.login_phone_title),
                                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                                fontSize = 18.sp
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            
                            // Country Selection (Now Above Phone Number)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp)
                                    .glass(masterBackdrop, rememberGlassState(masterBackdrop), GlassShape.rounded(20.dp))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { showCountryPicker = true }
                                    .padding(horizontal = 24.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.login_region), color = AppTheme.textPrimary.copy(alpha = 0.4f), fontSize = 16.sp)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        countries.find { it.name == countryName }?.let { "${it.flag} ${CountryNames.tr(it.name)}" }
                                            ?: countries.find { it.code == countryCode }?.let { "${it.flag} ${CountryNames.tr(it.name)}" }
                                            ?: stringResource(R.string.login_select_country),
                                        color = AppTheme.textPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    Text(countryCode, color = AppTheme.accent, fontWeight = FontWeight.Bold)
                                }
                            }
                            
                            Spacer(modifier = Modifier.height(12.dp))
                            
                            GlassTextField(
                                value = phoneNumber,
                                onValueChange = { phoneNumber = it.filter { c -> c.isDigit() || c == ' ' } },
                                backdrop = masterBackdrop,
                                placeholder = "000 000 0000",
                                accent = AppTheme.accent
                            )
                            
                            Spacer(modifier = Modifier.height(24.dp))
                            
                            // Liquid Glass Switcher (LiquidToggle)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(stringResource(R.string.login_accept_terms), color = AppTheme.textPrimary.copy(alpha = 0.6f))
                                GlassToggle(
                                    checked = isSwitcherOn,
                                    onCheckedChange = { isSwitcherOn = it },
                                    backdrop = masterBackdrop,
                                    modifier = Modifier.padding(end = 4.dp),
                                    accent = AppTheme.accent
                                )
                            }
                            
                            Spacer(modifier = Modifier.height(32.dp))
                            GlassButton(
                                onClick = { step = LoginStep.CREATE_ACCOUNT_PASSWORD },
                                backdrop = masterBackdrop,
                                modifier = Modifier.fillMaxWidth(),
                                style = if (isSwitcherOn) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular
                            ) {
                                Text(stringResource(R.string.login_next_step), color = LocalGlassContentColor.current)
                            }
                        }

                        LoginStep.CREATE_ACCOUNT_PASSWORD -> {
                            AnimatedLiquidIcon(AppIcons.Security, masterBackdrop)
                            Spacer(modifier = Modifier.height(32.dp))
                            Text(
                                stringResource(R.string.login_password_title),
                                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                                fontSize = 18.sp
                            )
                            Text(
                                stringResource(R.string.login_password_min),
                                color = AppTheme.textPrimary.copy(alpha = 0.35f),
                                fontSize = 13.sp
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            GlassTextField(
                                value = password,
                                onValueChange = { password = it },
                                backdrop = masterBackdrop,
                                placeholder = stringResource(R.string.login_new_password),
                                password = true,
                                accent = AppTheme.accent
                            )
                            Spacer(modifier = Modifier.height(32.dp))
                            GlassButton(
                                onClick = {
                                    if (isLoading) return@GlassButton
                                    errorMessage = null
                                    if (password.length < 10) {
                                        errorMessage = context.getString(R.string.login_password_too_short)
                                        return@GlassButton
                                    }
                                    scope.launch {
                                        isLoading = true
                                        errorMessage = null
                                        try {
                                            val res = NetworkModule.register(username.trim(), email.trim(), phoneNumber.trim(), password)
                                            if (res.success && res.user != null && !res.token.isNullOrBlank()) {
                                                currentUser = res.user
                                                currentToken = res.token
                                                NetworkModule.setAuthToken(res.token)
                                                step = LoginStep.SUCCESS
                                            } else if (res.success && res.token.isNullOrBlank()) {
                                                errorMessage = context.getString(R.string.login_no_token)
                                            } else {
                                                errorMessage = res.error ?: context.getString(R.string.login_register_failed)
                                            }
                                        } catch (e: Exception) {
                                            errorMessage = e.message ?: context.getString(R.string.login_network_error)
                                        }
                                        isLoading = false
                                    }
                                },
                                backdrop = masterBackdrop,
                                modifier = Modifier.width(200.dp),
                                style = if (password.length >= 6) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular
                            ) {
                                if (isLoading) CircularProgressIndicator(color = LocalGlassContentColor.current, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                else Text(stringResource(R.string.login_complete_signup), color = LocalGlassContentColor.current)
                            }
                        }

                        LoginStep.SUCCESS -> {
                            AnimatedLiquidIcon(AppIcons.CheckCircle, masterBackdrop)
                            Spacer(modifier = Modifier.height(24.dp))
                            Text(
                                "Welcome, ${currentUser?.username ?: "User"}!",
                                color = AppTheme.textPrimary,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(32.dp))
                            GlassButton(
                                onClick = {
                                    val u = currentUser
                                    if (u != null) {
                                        // Push the name they gave us before
                                        // handing off, so the inbox opens
                                        // already showing it.
                                        val full = listOf(firstName.trim(), lastName.trim())
                                            .filter { it.isNotBlank() }.joinToString(" ")
                                        if (full.isNotBlank()) {
                                            scope.launch { NetworkModule.setDisplayName(full) }
                                        }
                                        SignupFlowState.justRegistered = full.isNotBlank() || true
                                        onLoginSuccess(u, currentToken)
                                    } else {
                                        step = LoginStep.START
                                    }
                                },
                                backdrop = masterBackdrop,
                                style = GlassStyles.tinted(Color(0xFF30D158))
                            ) {
                                Text(stringResource(R.string.login_get_started), color = LocalGlassContentColor.current)
                            }
                        }

                        LoginStep.SIGN_IN_EMAIL -> {
                            AnimatedLiquidIcon(AppIcons.Email, masterBackdrop)
                            Spacer(modifier = Modifier.height(32.dp))
                            Text(
                                stringResource(R.string.login_enter_email),
                                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                                fontSize = 18.sp
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            GlassTextField(
                                value = email,
                                onValueChange = { email = it.trim() },
                                backdrop = masterBackdrop,
                                placeholder = "email@example.com",
                                accent = AppTheme.accent
                            )
                            Spacer(modifier = Modifier.height(32.dp))
                            GlassButton(
                                onClick = {
                                    errorMessage = null
                                    val trimmed = email.trim()
                                    if (trimmed.isBlank()) {
                                        errorMessage = context.getString(R.string.login_email_required)
                                    } else if (!isValidEmail(trimmed)) {
                                        errorMessage = context.getString(R.string.login_email_invalid)
                                    } else {
                                        step = LoginStep.SIGN_IN_PASSWORD
                                    }
                                },
                                backdrop = masterBackdrop,
                                modifier = Modifier.width(120.dp),
                                style = if (isValidEmail(email.trim())) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular
                            ) {
                                Text(stringResource(R.string.login_next), color = LocalGlassContentColor.current)
                                Icon(
                                    AppIcons.ArrowForward,
                                    null,
                                    tint = LocalGlassContentColor.current,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        LoginStep.SIGN_IN_PASSWORD -> {
                            AnimatedLiquidIcon(AppIcons.Lock, masterBackdrop)
                            Spacer(modifier = Modifier.height(32.dp))
                            Text(
                                stringResource(R.string.login_account_password),
                                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                                fontSize = 18.sp
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            GlassTextField(
                                value = password,
                                onValueChange = { password = it },
                                backdrop = masterBackdrop,
                                placeholder = "••••••••",
                                password = true,
                                accent = AppTheme.accent
                            )
                            Spacer(modifier = Modifier.height(32.dp))
                            GlassButton(
                                onClick = {
                                    if (isLoading) return@GlassButton
                                    errorMessage = null
                                    if (password.isBlank()) {
                                        errorMessage = context.getString(R.string.login_password_required)
                                        return@GlassButton
                                    }
                                    scope.launch {
                                        isLoading = true
                                        errorMessage = null
                                        try {
                                            val res = NetworkModule.login(email.trim(), password)
                                            if (res.success && res.user != null && !res.token.isNullOrBlank()) {
                                                currentUser = res.user
                                                currentToken = res.token
                                                NetworkModule.setAuthToken(res.token)
                                                step = LoginStep.SUCCESS
                                            } else if (res.success && res.token.isNullOrBlank()) {
                                                errorMessage = context.getString(R.string.login_no_token)
                                            } else {
                                                errorMessage = res.error ?: context.getString(R.string.login_invalid_credentials)
                                            }
                                        } catch (e: Exception) {
                                            errorMessage = e.message ?: context.getString(R.string.login_network_error)
                                        }
                                        isLoading = false
                                    }
                                },
                                backdrop = masterBackdrop,
                                modifier = Modifier.width(140.dp),
                                style = if (password.isNotBlank()) GlassStyles.tinted(AppTheme.accent) else GlassStyles.Regular
                            ) {
                                if (isLoading) CircularProgressIndicator(
                                    color = LocalGlassContentColor.current,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                                else Text(stringResource(R.string.login_sign_in), color = LocalGlassContentColor.current)
                            }
                        }
                    }
                }
            }
        }

        // COUNTRY PICKER MODAL (Liquid Glass Overlay)
        AnimatedVisibility(
            visible = showCountryPicker,
            enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { it })
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 80.dp)
                    .glass(masterBackdrop, rememberGlassState(masterBackdrop, GlassStyles.Thick), GlassShape.rounded(32.dp), GlassStyles.Thick)
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.login_select_country), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.login_close),
                            color = AppTheme.accent,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { showCountryPicker = false }
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    GlassTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        backdrop = masterBackdrop,
                        placeholder = stringResource(R.string.login_search_countries),
                        accent = AppTheme.accent
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    androidx.compose.foundation.lazy.LazyColumn(modifier = Modifier.weight(1f)) {
                        // Match the translated name too, or searching "Росс"
                        // would find nothing on a Russian screen. The English
                        // name stays the stored value.
                        val filtered = countries.filter {
                            it.name.contains(searchQuery, ignoreCase = true) ||
                                CountryNames.tr(context, it.name).contains(searchQuery, ignoreCase = true) ||
                                it.code.contains(searchQuery)
                        }
                        items(filtered.size) { index ->
                            val country = filtered[index]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        countryCode = country.code
                                        countryName = country.name
                                        showCountryPicker = false
                                        searchQuery = ""
                                    }
                                    .padding(vertical = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${country.flag}  ${CountryNames.tr(country.name)}", fontSize = 16.sp)
                                Text(country.code, color = Color.Gray)
                            }
                            HorizontalDivider(color = AppTheme.textPrimary.copy(alpha = 0.05f))
                        }
                    }
                }
            }
        }
    }
}


@Preview(showBackground = true)
@Composable
fun PreviewLiquidChatLogo() {
    Surface(color = Color.LightGray) {
        Box(modifier = Modifier.padding(50.dp)) {
            LiquidChatLogo()
        }
    }
}

