package com.alline.chat

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.withTimeoutOrNull
import android.os.Bundle
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.zIndex
import androidx.compose.material3.*
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import com.kyant.shapes.Capsule

import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.glassSource

// FragmentActivity (not plain ComponentActivity) so androidx.biometric's
// BiometricPrompt can attach — required by the App Lock feature.
class MainActivity : androidx.fragment.app.FragmentActivity() {

    /**
     * Let the ringing screen appear over the lock screen, and wake the display.
     *
     * Scoped to an incoming call and cleared the moment it is over — NOT set
     * once at startup. These flags make the activity visible without unlocking,
     * so leaving them on would put the whole app, chats included, in front of
     * anyone who picked up the phone.
     *
     * Without them the full-screen intent still launches this activity, but it
     * lands behind the keyguard and the user sees nothing but the notification.
     */
    fun setShowOverLockScreen(enabled: Boolean) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(enabled)
                setTurnScreenOn(enabled)
            } else {
                @Suppress("DEPRECATION")
                val flags = android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                if (enabled) window.addFlags(flags) else window.clearFlags(flags)
            }
        }
    }

    /**
     * Ask the system to take down the keyguard, after the user has answered.
     *
     * Only ever called from a deliberate answer: it can prompt for the PIN, and
     * doing that unasked would be its own kind of alarming.
     */
    fun dismissKeyguardForCall() {
        runCatching {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && km != null) {
                km.requestDismissKeyguard(this, null)
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Calls tell us when the PiP window's buttons or auto-enter change.
        CallStateHolder.onChanged = { runOnUiThread { refreshPip() } }
        // A live location share must outlive the process. Android kills app
        // processes routinely, and a phone in a pocket is the normal case here.
        runCatching { LiveLocation.restoreIfNeeded(this) }

        // Hydrate the persistent Chat Settings store before any UI reads it.
        ChatSettings.init(this)
        FooterSettings.init(this)
        Betas.init(this)
        DataSettings.init(this)
        CallSettings.init(this)
        SettingsChoices.init(this)
        LanguageStore.init(this)
        // App-wide theme (light/dark) — read by every screen.
        AppTheme.init(this)
        // Notification preferences (gated when posting alerts).
        NotificationSettings.init(this)
        // Battery prefs + the live charge / power-save receivers, and the
        // process-lifecycle observer that measures foreground time.
        BatterySettings.init(this)
        // Age assurance verdict (mirrors the server; refreshed after login).
        AgeVerification.init(this)
        // "Notify my devices when opened" security-alert prefs.
        DeviceAlerts.init(this)
        // App Lock (biometric gate) preference.
        AppLock.init(this)
        // Locally-persisted "seen story" state for the story rings.
        StoryFeedState.init(this)
        // FOMO preview (Settings → Tests) — local demo overlay toggle.
        FomoState.init(this)
        // Privacy toggles that map to OS behavior (e.g. block screenshots).
        PrivacySettings.init(this)
        // Media playback prefs (autoplay, voice speed, looping, …).
        MediaSettings.init(this)
        // Security prefs. maxEncryption is mirrored from /me after login, but
        // seed it from disk first so the very first outgoing message on a cold
        // start already uses the cascade rather than briefly downgrading.
        SecuritySettings.init(this)
        // Lets NetworkModule surface app-wide upload errors (storage full).
        NetworkModule.appContext = applicationContext
        // Remote screen-block state (device render alerts).
        DeviceBlockState.init(this)
        // A tapped "opened elsewhere" notification carries the render-alert.
        handleRenderAlertIntent(intent)
        // Paint the window background to match the theme so there's no white
        // flash on cold start before Compose draws.
        window.decorView.setBackgroundColor(
            if (AppTheme.dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        )

        // Register a global Coil ImageLoader with:
        //  - VideoFrameDecoder for mp4 thumbnails (gallery tiles, chat bubble thumbs).
        //  - A 50%-of-app-heap in-memory bitmap cache (Coil's default is 25%) so
        //    chat media that the user has opened once stays decoded in RAM for the
        //    rest of the session and reopens render synchronously from cache.
        //  - An explicit 5%-of-disk byte cache so the underlying network fetch is
        //    only paid once even across process restarts.
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(this)
                // Use our shared OkHttp instance so image/video frame
                // loads go through the same Cloudflare-pinned DNS
                // resolver as the rest of the app. Without this Coil
                // builds its own default OkHttpClient that uses the OS
                // resolver — which during DNS-propagation windows
                // still hands back the stale Namecheap A record and
                // every old [IMAGE]/[VIDEO] payload fails to load.
                .okHttpClient { NetworkModule.sharedOkHttp }
                .memoryCache {
                    coil.memory.MemoryCache.Builder(this)
                        .maxSizePercent(0.50)
                        .build()
                }
                .diskCache {
                    coil.disk.DiskCache.Builder()
                        .directory(this.cacheDir.resolve("coil_image_cache"))
                        .maxSizePercent(0.05)
                        .build()
                }
                .components {
                    add(coil.decode.VideoFrameDecoder.Factory())
                    // Animated GIF/WebP. Registered unconditionally — the
                    // Media Controlling → "Autoplay GIFs" switch is applied
                    // per-request (see gifEnabledRequest), because the
                    // ImageLoader is built once at startup and the user can
                    // flip that toggle at any point afterwards.
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        add(coil.decode.ImageDecoderDecoder.Factory())
                    } else {
                        add(coil.decode.GifDecoder.Factory())
                    }
                }
                .respectCacheHeaders(false)
                .build()
        )

        // 1. Stretch Content Behind System Bars (Edge-to-Edge)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // The manifest sets `@android:style/Theme.NoTitleBar`, whose
        // default windowBackground is OPAQUE BLACK. With edge-to-edge
        // enabled and statusBarColor = TRANSPARENT, that black peeks
        // through the status bar area whenever a screen's Compose root
        // doesn't actively paint behind the bars — looking like a hard
        // black band above the white content. Override the window
        // background to white so the transparent status bar shows
        // white instead.
        window.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)
        )
        
        // 2. STRETCH OVER NOTCH (Short Edges Mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = 
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        
        // 3. Make System Bars Transparent
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        
        // Ensure system icons are visible but background is transparent.
        // Both contrast-enforced flags default to TRUE on API 29+. With
        // statusBarColor = TRANSPARENT and `setDecorFitsSystemWindows(false)`,
        // the OS would otherwise paint an opaque scrim over the status bar
        // (and nav bar) to "guarantee readability" — which is the black
        // band the user saw at the top of every screen even after the
        // window background was set to white. Turning the flag off lets
        // our Compose content show through.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true

        // We stay edge-to-edge (content draws BEHIND the bars) but the
        // bars themselves are always shown. The previous build called
        // controller.hide(systemBars()) + BEHAVIOR_SHOW_TRANSIENT_BARS,
        // which is immersive-sticky mode: the status bar and gesture
        // pill disappeared until the user swiped them in. With those
        // gone, the bars are visible on every screen — Compose's
        // statusBarsPadding / navigationBarsPadding / windowInsetsPadding
        // modifiers (which we use throughout) keep content from sliding
        // under them.
        controller.show(WindowInsetsCompat.Type.systemBars())

        // Notification channels are idempotent; safe to call every onCreate.
        Notifications.ensureChannels(this)

        // Intent may carry a call action from a notification tap (Accept / HangUp).
        // Surfaced via CallIntentBus so MainApp can react in Compose-land.
        handleCallIntent(intent)
        // …or a WatchTogether invite (cold start from its notification).
        handleWatchIntent(intent)
        // …or an event to open (event notification, or "Open event" on an alarm).
        handleEventIntent(intent)
        // Intent may carry a deep link for group invite codes (allinechat://invite/{code}).
        handleDeepLink(intent)
        // Intent may also be an OS share (text from another app). Capture
        // the payload so HomeScreen can show a forward picker once composed.
        ShareIntentBus.consumeIntent(intent)

        // Small, synchronous, and read during composition — so it has to be
        // populated before the first screen draws.
        ProfileCache.init(this)
        GlassSettings.init(this)

        setContent {
            KMPCatalogTheme {
                // Keep the system bar icon contrast in sync with the app theme
                // (light icons on the dark surface, dark icons on light).
                androidx.compose.runtime.LaunchedEffect(AppTheme.dark) {
                    val c = WindowCompat.getInsetsController(window, window.decorView)
                    c.isAppearanceLightStatusBars = !AppTheme.dark
                    c.isAppearanceLightNavigationBars = !AppTheme.dark
                }
                CompositionLocalProvider(
                    LocalRippleConfiguration provides null,
                    // our glass follows the app's own light / dark setting, not the system's
                    com.alline.liquidglass.LocalGlassDark provides AppTheme.dark
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier.fillMaxSize()
                    ) {
                        MainApp(onSaveLogo = { saveLogoToGallery(this@MainActivity) })
                        // our menus, over every screen
                        AppMenuHosts()

                        // Alline's edge guard blocked this network or account.
                        // Without this the app just fails every request
                        // silently; with it the person has a code to send to
                        // support, which the admin panel turns into the full
                        // record of what happened.
                        val aisCode = NetworkModule.aisBlock.collectAsState().value
                        if (aisCode != null) {
                            val dismiss = {
                                NetworkModule.aisDismissed = aisCode
                                NetworkModule.aisBlock.value = null
                            }
                            AlertDialog(
                                onDismissRequest = dismiss,
                                confirmButton = { TextButton(onClick = dismiss) { Text("OK") } },
                                title = { Text("Blocked by Alline security") },
                                text = {
                                    Text(
                                        "Requests from this network were blocked because something on it " +
                                            "looked automated or hostile.\n\nReference: $aisCode\n\n" +
                                            "If this is a mistake, email support@allinechat.com with this code."
                                    )
                                },
                            )
                        }

                        // Over the app, not instead of it: MainApp composes and
                        // loads underneath, so when this fades there is a
                        // finished screen behind it rather than the start of one.
                        var showLaunch by androidx.compose.runtime.remember {
                            androidx.compose.runtime.mutableStateOf(AppLaunchState.shouldShow())
                        }
                        if (showLaunch) {
                            // Never hangs: whatever happens to the cache or the
                            // network, the launch screen leaves on a timer.
                            androidx.compose.runtime.LaunchedEffect(Unit) {
                                withTimeoutOrNull(AppLaunchState.MAX_HOLD_MS) {
                                    snapshotFlow { AppLaunchState.ready }.first { it }
                                }
                                AppLaunchState.forceReady()
                            }
                            val launchAlpha by androidx.compose.animation.core.animateFloatAsState(
                                targetValue = if (AppLaunchState.ready) 0f else 1f,
                                animationSpec = androidx.compose.animation.core.tween(
                                    durationMillis = 380,
                                    easing = androidx.compose.animation.core.FastOutSlowInEasing
                                ),
                                finishedListener = { if (it == 0f) showLaunch = false },
                                label = "launch-fade"
                            )
                            LaunchScreen(modifier = androidx.compose.ui.Modifier.alpha(launchAlpha))
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Activity is already alive — the system delivers fresh intents (e.g. from a
        // notification action) here instead of onCreate. Forward to the bus.
        setIntent(intent)
        handleCallIntent(intent)
        handleWatchIntent(intent)
        handleEventIntent(intent)
        handleDeepLink(intent)
        handleRenderAlertIntent(intent)
        ShareIntentBus.consumeIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        // Starts the Auto-lock clock (and locks immediately if that's the
        // chosen grace period). onStart decides whether enough time passed.
        AppLock.onBackground()
    }

    override fun onStart() {
        super.onStart()
        AppLock.onForeground()
    }

    // Tapping an "opened elsewhere" notification takes the user to
    // Settings → Active Sessions, where they can see every signed-in device.
    private fun handleRenderAlertIntent(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra("render_alert", false) != true) return
        PendingNav.openSessions = true
    }

    /**
     * The PiP window a call gets when Alline is left: portrait, with a mute and a
     * hang-up button. From Android 12 it also opens BY ITSELF as the app goes home
     * (swipe or button), growing out of the call instead of popping up after it.
     */
    private fun pipParams(): android.app.PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val inCall = CallStateHolder.inCall
        fun action(icon: Int, title: String, act: String, code: Int): android.app.RemoteAction {
            val pi = android.app.PendingIntent.getBroadcast(
                this, code,
                Intent(this, CallActionReceiver::class.java).setAction(act)
                    .putExtra(CallActionReceiver.EXTRA_PEER, CallStateHolder.peer),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
            return android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, icon), title, title, pi)
        }
        val mic = CallStateHolder.micOn
        val b = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational(9, 16))
            .setActions(
                if (!inCall) emptyList() else listOf(
                    action(if (mic) R.drawable.ic_sf_mic_fill else R.drawable.ic_sf_mic_slash,
                        if (mic) "Mute" else "Unmute", CallActionReceiver.ACTION_PIP_MUTE, 7101),
                    action(R.drawable.ic_sf_phone_down_fill, "Hang up", CallActionReceiver.ACTION_HANGUP, 7102),
                )
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(inCall)
            b.setSeamlessResizeEnabled(false)   // live video: no cross-fade between sizes
        }
        return b.build()
    }

    private fun refreshPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching { pipParams()?.let { setPictureInPictureParams(it) } }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Before Android 12 there is no auto-enter: going home is the moment to ask.
        if (CallStateHolder.inCall &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            !isInPictureInPictureMode
        ) {
            runCatching { pipParams()?.let { enterPictureInPictureMode(it) } }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        CallStateHolder.setInPipMode(isInPictureInPictureMode)
    }

    /** Hand an event deep link to HomeScreen (opens the group) → ChatScreen (opens the event). */
    private fun handleEventIntent(intent: Intent?) {
        val chat = intent?.getStringExtra(Notifications.EXTRA_EVENT_CHAT) ?: return
        val ev = intent.getStringExtra(Notifications.EXTRA_EVENT_ID) ?: ""
        intent.removeExtra(Notifications.EXTRA_EVENT_CHAT)
        intent.removeExtra(Notifications.EXTRA_EVENT_ID)
        if (chat.isNotBlank()) EventNav.pending = chat to ev
    }

    /**
     * A WatchTogether notification was tapped. "show" only brings up the ring
     * screen (it is what the lock-screen full-screen intent fires, unattended);
     * "accept" — the Join button — is the only path that joins.
     */
    private fun handleWatchIntent(intent: Intent?) {
        val i = intent ?: return
        val action = i.getStringExtra(com.alline.chat.watch.WatchNotifications.EXTRA_ACTION) ?: return
        val id = i.getStringExtra(com.alline.chat.watch.WatchNotifications.EXTRA_ID) ?: return
        val from = i.getStringExtra(com.alline.chat.watch.WatchNotifications.EXTRA_FROM).orEmpty()
        val title = i.getStringExtra(com.alline.chat.watch.WatchNotifications.EXTRA_TITLE).orEmpty()
        i.removeExtra(com.alline.chat.watch.WatchNotifications.EXTRA_ACTION)
        com.alline.chat.watch.WatchManager.init(this)
        com.alline.chat.watch.WatchNotifications.cancelInvite(this)
        com.alline.chat.watch.WatchManager.showIncomingFromPush(id, from, title)
        if (action == com.alline.chat.watch.WatchNotifications.ACTION_ACCEPT) {
            val mic = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            com.alline.chat.watch.WatchManager.accept(id, mic)
        }
    }

    private fun handleCallIntent(intent: Intent?) {
        val intent = intent ?: return
        val action = intent.getStringExtra(CallActionReceiver.EXTRA_CALL_ACTION) ?: return
        val peer = intent.getStringExtra(CallActionReceiver.EXTRA_PEER) ?: ""
        val kind = intent.getStringExtra(CallActionReceiver.EXTRA_KIND) ?: "video"
        val chatId = intent.getStringExtra(CallActionReceiver.EXTRA_CHAT_ID) ?: ""
        val title = intent.getStringExtra(CallActionReceiver.EXTRA_TITLE) ?: ""
        // Strip the extras so we don't re-fire on the next recomposition.
        intent.removeExtra(CallActionReceiver.EXTRA_CALL_ACTION)
        intent.removeExtra(CallActionReceiver.EXTRA_PEER)
        intent.removeExtra(CallActionReceiver.EXTRA_KIND)
        intent.removeExtra(CallActionReceiver.EXTRA_CHAT_ID)
        intent.removeExtra(CallActionReceiver.EXTRA_TITLE)
        // tryEmit is non-suspending and safe to call from onCreate/onNewIntent.
        CallIntentBus.events.tryEmit(CallIntentBus.Event(action, peer, kind, chatId, title))
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        // Deep link format: allinechat://invite/{code}
        if (uri.scheme == "allinechat" && uri.host == "invite") {
            val code = uri.lastPathSegment ?: return
            GroupInviteBus.code.tryEmit(code)
        }
    }

    private fun saveLogoToGallery(context: Context) {
        // Run off the main thread — bitmap decode + I/O on UI thread freezes the app.
        Thread {
            val bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.newapplogo)
            try {
                val filename = "alline_chat_logo_${System.currentTimeMillis()}.png"
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }

                val resolver = context.contentResolver
                val uri: Uri? = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)

                if (uri != null) {
                    resolver.openOutputStream(uri).use { outputStream ->
                        if (outputStream != null) {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        contentValues.clear()
                        contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        resolver.update(uri, contentValues, null, null)
                    }
                    runOnUiThread { Toast.makeText(context, "Logo saved to gallery", Toast.LENGTH_SHORT).show() }
                } else {
                    runOnUiThread { Toast.makeText(context, "Failed to save logo", Toast.LENGTH_SHORT).show() }
                }
            } catch (e: Throwable) {
                runOnUiThread { Toast.makeText(context, "Failed to save logo", Toast.LENGTH_SHORT).show() }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }.apply { name = "AllineSaveLogo"; isDaemon = true }.start()
    }
}

/** Payload for the `device:opened` security emit — this device's platform + model name. */
private fun deviceOpenedPayload(): JSONObject =
    JSONObject().apply {
        put("platform", "Android")
        put("label", Build.MODEL ?: "")
        NetworkModule.currentDeviceId()?.let { put("deviceId", it) }
    }

@Immutable
object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): Modifier.Node {
        return NoIndicationNode()
    }

    override fun equals(other: Any?) = other === this
    override fun hashCode() = 0

    class NoIndicationNode : Modifier.Node(), DrawModifierNode {
        override fun ContentDrawScope.draw() {
            drawContent()
        }
    }
}

@Composable
fun MainApp(onSaveLogo: () -> Unit) {
    val context = LocalContext.current
    val masterBackdrop = rememberGlassBackdrop()

    // Privacy → "Block screenshots": apply/clear FLAG_SECURE the moment the
    // toggle changes. FLAG_SECURE blocks screenshots + screen recording AND
    // blanks the app-switcher preview.
    androidx.compose.runtime.LaunchedEffect(PrivacySettings.blockScreenshots) {
        (context as? android.app.Activity)?.window?.let { w ->
            if (PrivacySettings.blockScreenshots)
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else
                w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // Privacy → "Hide preview in app switcher". A genuinely separate control
    // from the one above: this hides only the recents thumbnail and still
    // allows screenshots. Android 13+ has a dedicated API for exactly that;
    // below 13 the only mechanism is FLAG_SECURE, which would also block
    // screenshots — so rather than silently do more than the row promises,
    // the row is hidden entirely on older devices (see settingsPageContent).
    androidx.compose.runtime.LaunchedEffect(
        PrivacySettings.hideRecentsPreview,
        PrivacySettings.blockScreenshots
    ) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            (context as? android.app.Activity)?.let { a ->
                // FLAG_SECURE already blanks recents; don't fight it.
                runCatching {
                    a.setRecentsScreenshotEnabled(
                        !PrivacySettings.hideRecentsPreview && !PrivacySettings.blockScreenshots
                    )
                }
            }
        }
    }

    // Restore the persisted auth token *synchronously* before anything else, so
    // remember(currentUser) { getSocket(...) } below sees the token and can attach it
    // to the Socket.IO handshake. LaunchedEffect runs after composition — too late.
    val initialUser = remember {
        DebugState.load(context)
        SessionManager.ensureValidSession(context)
    }

    var currentUser by remember { mutableStateOf(initialUser) }


    // First-run "your phone kills background apps" nudge for known-problem OEMs.
    // Fires once per install AFTER the user logs in, only if battery opt isn't already
    // disabled. Marked-as-shown so we don't badger them on every launch.
    var showOemNudge by remember { mutableStateOf(false) }
    LaunchedEffect(currentUser) {
        val u = currentUser ?: return@LaunchedEffect
        if (OemKeepAlive.isProblemOem() &&
            !OemKeepAlive.hasBeenNudged(context) &&
            !OemKeepAlive.isBatteryOptimizationDisabled(context)
        ) {
            kotlinx.coroutines.delay(1500) // small delay so it doesn't pop the moment login completes
            showOemNudge = true
        }
    }

    // Auto-clear the session if the server rejects our token (connect_error: Unauthorized
    // or HTTP 401). This is the *only* place we force a re-login automatically — never on
    // generic network errors, never on cold start. Without this, a stale token leaves the
    // user "logged in" with everything silently failing.
    androidx.compose.runtime.DisposableEffect(Unit) {
        NetworkModule.onSessionInvalidated {
            // Marshal back to main thread; this fires from socket / network threads.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (currentUser != null) {
                    Toast.makeText(context, "Session expired. Please log in again.", Toast.LENGTH_LONG).show()
                    SessionManager.clear(context)
                    currentUser = null
                }
            }
        }
        onDispose { NetworkModule.onSessionInvalidated(null) }
    }

    // ═══════════════ GLOBAL CALL STATE ═══════════════
    var callState by remember { mutableStateOf(CallState.IDLE) }
    var callRecipient by remember { mutableStateOf("") }
    var callIsCaller by remember { mutableStateOf(false) }
    // "video" or "audio". Drives which call UI the CallScreen renders.
    // Outbound: set before emitting start_call; carried in the socket
    // payload so the receiver shows the matching UI. Inbound: read from
    // incoming_call payload.
    var callKind by remember { mutableStateOf("video") }
    // Multi-party: usernames already on the call when this device was
    // invited (excludes both the caller and us). Drives the INCOMING
    // status text — "{caller} and {other} are calling" vs single-caller.
    // Empty for a normal 1:1 call.
    var callOtherParticipants by remember { mutableStateOf<List<String>>(emptyList()) }
    val callVideoState = rememberCallVideoState()
    val socket = remember(currentUser) { currentUser?.let { NetworkModule.getSocket(it.id, it.username) } }
    val scope = rememberCoroutineScope()

    LaunchedEffect(callState) {
        if (callState == CallState.IDLE) callVideoState.reset()
    }

    // Battery: measure real connected-call time (the expensive state — camera,
    // encoder and radio all at once), and honour "Dim video in calls".
    val inCall = callState == CallState.ACTIVE
    androidx.compose.runtime.DisposableEffect(inCall) {
        if (inCall) BatterySettings.callStarted()
        onDispose { if (inCall) BatterySettings.callEnded() }
    }
    DimScreenDuringCall(active = inCall && callKind == "video" && BatterySettings.dimVideoCalls)

    // Reset call state when the active user changes (logout / different login).
    // Also start/stop the foreground messaging service so the socket survives backgrounding,
    // and register/unregister the FCM token so server-side push delivery follows the user.
    LaunchedEffect(currentUser) {
        val u = currentUser
        if (u == null) {
            callState = CallState.IDLE
            callRecipient = ""
            callIsCaller = false
            callVideoState.reset()
            MessagingService.stop(context)
            FcmHelper.unregisterToken(context)
            DeviceTrustState.clear()
            FamilyState.clear()
            ScreenTimeState.clear()
            SupportChatState.clear()
            PrivacySettings.clear()
        } else {
            // Service is idempotent — calling start when already running just re-attaches
            // listeners against the latest socket.
            MessagingService.start(context, u.id, u.username)
            FcmHelper.registerToken(context, u.username)
            // Age verdict lives on the account, so pull the authoritative one
            // rather than trusting whatever this device last saw. A lapsed Plus
            // subscription re-covers 18+ media here, not at the next launch.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { AgeVerification.refresh() }
                // Parental-control links, so a pending supervision request is
                // waiting on screen the moment the child opens the app.
                runCatching { FamilyState.refresh() }
                // Screen-time limits that apply to THIS account.
                runCatching { ScreenTimeState.refreshMine() }
                // Privacy audiences live on the server — pull the authoritative
                // copy rather than trusting whatever this device last wrote.
                runCatching { PrivacySettings.refresh() }
                // Same for Maximum encryption: the server decides, since it's
                // what enforces the single-device rule.
                runCatching {
                    NetworkModule.getMe()?.let {
                        SecuritySettings.applyMaxEncryption(it.maxEncryption)
                        it.betas?.let { ids -> Betas.apply(ids) }
                    }
                }
            }
            // E2E multi-device setup: every install identifies itself with a
            // per-device deviceId + RSA keypair. The first device registered
            // for an account is TOFU-trusted; subsequent ones come back as
            // `pending` and must be approved by an already-trusted device.
            // We persist the result into DeviceTrustState so the rest of the
            // UI (e.g. NewDeviceOnboardingScreen) can react to it.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val deviceId = CryptoKeyStore.ownDeviceId(context)
                    val pub = CryptoKeyStore.ownPublicKeyBase64(context)
                    val label = CryptoKeyStore.defaultDeviceLabel()
                    // Register the device signer so the socket key-proof and the
                    // X-Device-Proof REST header can sign server nonces with the
                    // AndroidKeyStore private key (session hardening).
                    NetworkModule.setDeviceSigner(deviceId) { nonce ->
                        E2EEncrypt.signChallenge(CryptoKeyStore.ownPrivateKey(context), nonce)
                    }
                    val resp = NetworkModule.registerDevice(deviceId, pub, label) { nonce ->
                        // Proof-of-possession: sign the server's nonce with
                        // our private key. Routed through CryptoKeyStore so
                        // a future Keystore-backed implementation can do
                        // this without ever exposing key bytes.
                        E2EEncrypt.signChallenge(
                            CryptoKeyStore.ownPrivateKey(context),
                            nonce
                        )
                    }
                    if (resp != null) {
                        DeviceTrustState.status = resp.status
                        DeviceTrustState.fingerprint = resp.fingerprint
                        if (resp.status == "revoked") {
                            DeviceTrustState.revokedBy = resp.revokedBy.ifBlank { null }
                            DeviceTrustState.revokedAt = resp.revokedAt.takeIf { it > 0L }
                            DeviceTrustState.revokedLocation = resp.revokedLocation.ifBlank { null }
                        }
                    } else {
                        // Network or server error — leave status as null so
                        // the UI doesn't lock the user out, but the next
                        // foreground transition will retry registration.
                        DeviceTrustState.status = null
                    }
                }
            }
        }
    }

    // ═══════════════ EVENT ALARMS ═══════════════
    // Mirror my alarms from the account and arm them here, so an alarm set on
    // the web (or before a reinstall) rings on this phone too.
    LaunchedEffect(currentUser) {
        if (currentUser == null) return@LaunchedEffect
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { EventAlarms.sync(context) }
        }
    }

    // A device waiting for approval asks again every 15 s. The server lets it in
    // as soon as none of the account's trusted devices is connected to approve
    // it — the other install was deleted, or its connection only just timed out.
    LaunchedEffect(currentUser, DeviceTrustState.status) {
        if (currentUser == null || DeviceTrustState.status != "pending") return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(15_000)
            val resp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    NetworkModule.registerDevice(
                        CryptoKeyStore.ownDeviceId(context),
                        CryptoKeyStore.ownPublicKeyBase64(context),
                        CryptoKeyStore.defaultDeviceLabel()
                    ) { nonce -> E2EEncrypt.signChallenge(CryptoKeyStore.ownPrivateKey(context), nonce) }
                }.getOrNull()
            } ?: continue
            if (resp.status == "pending") continue
            if (resp.status == "revoked") {
                DeviceTrustState.revokedBy = resp.revokedBy.ifBlank { null }
                DeviceTrustState.revokedAt = resp.revokedAt.takeIf { it > 0L }
                DeviceTrustState.revokedLocation = resp.revokedLocation.ifBlank { null }
            }
            DeviceTrustState.status = resp.status
            return@LaunchedEffect
        }
    }

    // Trusted at last (approved, or auto-approved): prove the device key on
    // the live socket NOW. The proof sent at connect time was refused while
    // the device was pending, and without this the socket stays untrusted —
    // calls and WatchTogether refused — until it happens to reconnect.
    LaunchedEffect(DeviceTrustState.status) {
        if (DeviceTrustState.status == "trusted") NetworkModule.reproveSocket()
    }

    // ═══════════════ E2E3 ═══════════════
    // What this device can read it reads from the start: its keys and what it
    // has already read come off its own storage, before any server round trip.
    LaunchedEffect(currentUser) {
        val u = currentUser ?: return@LaunchedEffect
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { E2E3Android.open(context, u.username, CryptoKeyStore.ownDeviceId(context)) }
                .onFailure { android.util.Log.w("E2E3", "keys not opened: ${it.message}") }
        }
    }
    // Forward-secret keys are published once this device is TRUSTED (publishing
    // them needs the device proof). Any failure leaves messaging on E2E2.
    LaunchedEffect(currentUser, DeviceTrustState.status) {
        val u = currentUser ?: return@LaunchedEffect
        if (DeviceTrustState.status != "trusted") return@LaunchedEffect
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            E2E3Android.start(context, u.username, CryptoKeyStore.ownDeviceId(context)) { nonce ->
                E2EEncrypt.signChallenge(CryptoKeyStore.ownPrivateKey(context), nonce)
            }
            // Key transparency: our own verified copy of the public device log.
            KeyTransparency.sync(context, u.username, CryptoKeyStore.ownDeviceId(context))
        }
    }

    // A key-transparency alert about OUR account (or the log itself) is a
    // security event: a dialog, not a toast that slides away unread.
    KeyTransparency.alert?.let { msg ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { KeyTransparency.alert = null },
            title = { androidx.compose.material3.Text("Security alert") },
            text = {
                androidx.compose.material3.Text(
                    msg + " If you don't recognise this, remove unknown devices in Settings → Devices and change your password."
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { KeyTransparency.alert = null }) {
                    androidx.compose.material3.Text("OK")
                }
            }
        )
    }

    // ═══════════════ NOTIFICATION PERMISSION (Android 13+) ═══════════════
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* nothing to do — Notifications.notify checks at post-time */ }

    LaunchedEffect(currentUser) {
        if (currentUser != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ═══════════════ PERMISSIONS ═══════════════
    val permissionsToRequest = remember {
        arrayOf(
            android.Manifest.permission.CAMERA,
            android.Manifest.permission.RECORD_AUDIO
        )
    }

    // State-backed permission status so dependent UI recomposes on grant.
    var mediaPermissionsGranted by remember {
        mutableStateOf(
            permissionsToRequest.all { p ->
                ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = permissionsToRequest.all { p ->
            results[p] == true || ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
        }
        mediaPermissionsGranted = granted
        if (!granted) {
            Toast.makeText(context, "Camera and microphone permissions are required for calls", Toast.LENGTH_LONG).show()
        }
    }

    // Recheck permission state on each composition triggered by activity resume / settings return.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val refresh = {
            mediaPermissionsGranted = permissionsToRequest.all { p ->
                ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
            }
        }
        refresh()
        onDispose {}
    }

    // Picture-in-picture-style minimize: when true, slide the full CallScreen out of view
    // and show a small "On call · tap to return" banner at the top instead, so the user
    // can keep using chat/home while the call audio continues running through the
    // foreground service. CallScreen stays *composed* off-screen so its WebRTC state
    // (camera, mic, peer connection) survives.
    var callMinimized by remember { mutableStateOf(false) }
    LaunchedEffect(callState) {
        // A new incoming call must always be visible — never silently stuck minimized.
        if (callState == CallState.INCOMING) callMinimized = false
        // Whenever the incoming-call screen leaves the INCOMING state, take the system
        // call notification down with it. Otherwise the Answer/Decline buttons linger on
        // an already-accepted call and tapping Decline would emit reject_call mid-call —
        // crashing or at minimum disconnecting the conversation.
        if (callState != CallState.INCOMING) {
            Notifications.cancelCall(context)
            IncomingRinger.stop()   // whatever screen started it
        }
        if (callState == CallState.IDLE) {
            Notifications.cancelOngoingCall(context)
        }
    }

    // Mirror call-active state into the holder so MainActivity's onUserLeaveHint can
    // decide whether to enter Picture-in-Picture when the user backgrounds the app.
    LaunchedEffect(callState, callRecipient) {
        CallStateHolder.peer = callRecipient
        CallStateHolder.hasActiveCall =
            callState == CallState.ACTIVE || callState == CallState.RINGING
        CallStateHolder.hasIncomingCall = callState == CallState.INCOMING
    }
    val inPipMode by CallStateHolder.inPipMode.collectAsState()

    // Recipient avatar fetched at call start, shared between CallScreen and CallBackground
    // so both paths show the PNG instead of falling back to the first-letter chip.
    var callRecipientAvatarUrl by remember(callRecipient) { mutableStateOf<String?>(null) }
    LaunchedEffect(callRecipient) {
        callRecipientAvatarUrl = if (callRecipient.isBlank()) null
            else runCatching { NetworkModule.searchUser(callRecipient).user?.avatar }.getOrNull()
    }
    // Local-side elapsed counter so the in-app banner can show the duration without
    // reaching into CallScreen's internal state. Reset on every call lifecycle.
    var bannerElapsedSec by remember { mutableStateOf(0L) }
    LaunchedEffect(callState) {
        if (callState == CallState.ACTIVE) {
            bannerElapsedSec = 0
            while (callState == CallState.ACTIVE) {
                kotlinx.coroutines.delay(1000)
                bannerElapsedSec++
            }
        } else {
            bannerElapsedSec = 0
        }
    }

    // Foreground-service lifecycle: while there's an active call, run CallForegroundService
    // so the OS keeps the process around (audio routing + protection from background-kill)
    // and posts the ongoing-call notification with a Hang Up action.
    LaunchedEffect(callState, callRecipient) {
        when (callState) {
            CallState.ACTIVE -> {
                CallForegroundService.start(context, callRecipient)
            }
            CallState.IDLE -> {
                CallForegroundService.stop(context)
                callMinimized = false
            }
            else -> { /* RINGING / INCOMING / ENDED handled by the call notification path */ }
        }
    }

    // Single cleanup coroutine ref to dedupe call_ended / hangup / reject / call_rejected races.
    val cleanupJob = remember { kotlinx.coroutines.flow.MutableStateFlow<kotlinx.coroutines.Job?>(null) }
    // (declared first so the bus collector below can call it)
    fun startCallCleanup(toState: CallState) {
        cleanupJob.value?.cancel()
        val wasOnScreen = callState == CallState.ACTIVE || callState == CallState.RINGING
        cleanupJob.value = scope.launch {
            // Brief tick in the terminal state (ENDED/DECLINED) so listeners see the
            // transition, then drop straight to IDLE. The 3-second hold here used to show
            // a "Call ended" frame, but with the controls hidden during ENDED it produced
            // an awkward stuck-on-camera-without-UI moment. AnimatedVisibility on the call
            // overlay handles the slide-down when state becomes IDLE.
            callState = toState
            // A call that was showing says "Call ended" in its header for two
            // seconds, then the whole screen fades away. A declined incoming
            // ring just goes.
            delay(if (wasOnScreen && toState != CallState.IDLE) 2000 else 120)
            if (callState != toState) return@launch
            callState = CallState.IDLE
            // CallScreen is still composed during AnimatedVisibility's exit
            // animation. If we cleared callRecipient / callKind right now,
            // the inner remember() that builds WebRtcCallManager would
            // re-key (recipient → "", isAudioCall → false) and construct a
            // fresh manager with the camera pipeline enabled — which
            // briefly opens the camera at the tail end of an audio call.
            // Wait for the exit to actually unmount the content first.
            delay(600)
            // If a new call arrived during the exit animation, bail —
            // resetting these fields would clobber the new call's state.
            if (callState != CallState.IDLE) return@launch
            callRecipient = ""
            callIsCaller = false
            callKind = "video"
            callOtherParticipants = emptyList()
        }
    }

    // Nobody picked up: stop ringing after 45 seconds, as a phone does.
    LaunchedEffect(callState, callIsCaller) {
        if (callState != CallState.RINGING || !callIsCaller) return@LaunchedEffect
        delay(45_000)
        if (callState != CallState.RINGING) return@LaunchedEffect
        currentUser?.let { u ->
            socket?.emit("end_call", JSONObject().apply {
                put("sender", u.username)
                put("recipient", callRecipient)
            })
        }
        startCallCleanup(CallState.ENDED)
    }

    // NB: the client does NOT write call-history messages. The server
    // already records every call's outcome in its reject_call / end_call /
    // disconnect handlers, so anything sent from here would be a duplicate
    // bubble in the thread.

    // ── Full-screen-intent permission ────────────────────────────────────
    // Without it a locked phone cannot show the ringing screen at all — Android
    // demotes the notification to a banner and never launches the activity, so
    // every window flag below is moot. Asked at the moment it bites (a call
    // actually arriving) rather than on first launch, where it would be one
    // more permission prompt with no context.
    var askFullScreen by remember { mutableStateOf(false) }
    // Asked when the app is open and nothing is ringing: asking in the middle
    // of a ring (as this once did) is the worst moment, and asking only once
    // ever left calls off the lock screen for good after one dismissal. Now:
    // at most once a week, until it's allowed.
    LaunchedEffect(currentUser != null) {
        if (currentUser == null) return@LaunchedEffect
        kotlinx.coroutines.delay(1500)
        if (callState != CallState.IDLE || GroupCalls.incoming != null) return@LaunchedEffect
        if (Notifications.canUseFullScreenIntent(context)) return@LaunchedEffect
        val p = context.getSharedPreferences("call_prefs", Context.MODE_PRIVATE)
        val last = p.getLong("fsi_asked_at", 0L)
        if (System.currentTimeMillis() - last < 7L * 24 * 3600 * 1000) return@LaunchedEffect
        p.edit().putLong("fsi_asked_at", System.currentTimeMillis()).apply()
        askFullScreen = true
    }
    if (askFullScreen) {
        GroupConfirmDialog(
            title = "Let calls ring on your lock screen",
            message = "Android needs your permission for Alline to show incoming " +
                "calls over the lock screen. Without it, calls only appear as a " +
                "notification and can be easy to miss.",
            confirmLabel = "Open settings",
            onConfirm = {
                askFullScreen = false
                Notifications.fullScreenIntentSettings(context)?.let {
                    runCatching { context.startActivity(it) }
                }
            },
            onDismiss = { askFullScreen = false }
        )
    }

    // The keyguard flags follow the call, so the app is only reachable without
    // unlocking while the phone is actually ringing. At composable scope: a
    // LaunchedEffect is a composable and cannot be nested inside a coroutine.
    LaunchedEffect(callState, GroupCalls.incoming != null, GroupCalls.session != null) {
        val act = (context as? MainActivity)
        // A group call ringing or under way shows over the lock screen too.
        if (callState == CallState.IDLE && (GroupCalls.incoming != null || GroupCalls.session != null)) {
            act?.setShowOverLockScreen(true)
            return@LaunchedEffect
        }
        when (callState) {
            CallState.INCOMING, CallState.RINGING -> act?.setShowOverLockScreen(true)
            CallState.ACTIVE -> {
                act?.setShowOverLockScreen(true)
                // Answered: a deliberate session now, so take the lock screen
                // down rather than making them use the call through it.
                act?.dismissKeyguardForCall()
            }
            else -> act?.setShowOverLockScreen(false)
        }
    }

    // Safety net: an unanswered ring never lasts more than a minute, even if
    // no cancel ever reaches this phone (a group ring has no cancel at all).
    LaunchedEffect(callState) {
        if (callState != CallState.INCOMING) return@LaunchedEffect
        kotlinx.coroutines.delay(Notifications.RING_TIMEOUT_MS)
        if (callState == CallState.INCOMING) {
            Notifications.cancelCall(context)
            startCallCleanup(CallState.IDLE)
        }
    }

    // React to call actions arriving from the notification (Accept / HangUp) — translate
    // into the same state changes the in-app buttons would trigger.
    LaunchedEffect(currentUser) {
        CallIntentBus.events.collect { evt ->
            val active = currentUser ?: return@collect
            when (evt.action) {
                // Opened from the lock screen / notification body: show who is
                // calling and let the user decide. Emits NOTHING — the call is
                // not answered until they press Answer.
                CallActionReceiver.ACTION_SHOW_INCOMING -> {
                    if (callState != CallState.ACTIVE && evt.peer.isNotBlank()) {
                        // Only seed if the socket event has not already done it
                        // with the fuller payload (participants, real kind).
                        if (callState != CallState.INCOMING) {
                            callRecipient = evt.peer
                            callIsCaller = false
                            callKind = evt.kind
                            callOtherParticipants = emptyList()
                        }
                        callMinimized = false
                        callState = CallState.INCOMING
                    }
                }
                CallActionReceiver.ACTION_ACCEPT -> {
                    // Two ways in:
                    //  • Warm: incoming_call already set callState=INCOMING with the
                    //    full payload (recipient/kind/participants) — answer as-is.
                    //  • Cold start (app was killed; answered straight from the
                    //    notification): the incoming_call socket event was never
                    //    delivered to this activity, so callState is still IDLE and
                    //    callRecipient is empty. Seed the call from the notification
                    //    intent so we actually mount the call screen AND send
                    //    accept_call — otherwise the caller hangs on "Calling…" and
                    //    our screen never appears.
                    val wasIncoming = callState == CallState.INCOMING
                    val peer = if (wasIncoming) callRecipient else evt.peer
                    if (peer.isNotBlank() && callState != CallState.ACTIVE) {
                        callMinimized = false
                        if (!wasIncoming) {
                            callRecipient = peer
                            callIsCaller = false
                            callKind = evt.kind
                            callOtherParticipants = emptyList()
                        }
                        if (!mediaPermissionsGranted) {
                            permissionLauncher.launch(permissionsToRequest)
                        }
                        callState = CallState.ACTIVE
                        val others = callOtherParticipants
                        val payload = JSONObject().apply {
                            put("sender", active.username)
                            put("recipient", peer)
                            if (others.isNotEmpty()) put("otherParticipants", org.json.JSONArray(others))
                        }
                        scope.launch {
                            // Cold start: don't emit accept_call until CallScreen has
                            // attached its webrtc_offer listener, or the caller's offer
                            // (sent right after call_accepted) races ahead of us and is
                            // dropped — leaving both sides stuck on "Connecting". On the
                            // warm path the listeners are already up, so this returns at
                            // once. Bounded so a stuck mount can't strand the answer.
                            kotlinx.coroutines.withTimeoutOrNull(4000) {
                                CallStateHolder.signalingReady.first { it }
                            }
                            val s = socket ?: return@launch
                            // The socket may still be connecting on a cold start — emit
                            // now if we can, otherwise once the connection is up.
                            if (s.connected()) {
                                s.emit("accept_call", payload)
                            } else {
                                s.once(io.socket.client.Socket.EVENT_CONNECT) { _ -> s.emit("accept_call", payload) }
                                try { s.connect() } catch (_: Throwable) {}
                            }
                        }
                    }
                }
                CallActionReceiver.ACTION_HANGUP -> {
                    if (callState != CallState.IDLE) {
                        startCallCleanup(CallState.ENDED)
                    }
                }
                // Pushed when the ring is over elsewhere. Only an unanswered
                // ring from that person is touched; a call in progress is not.
                CallActionReceiver.ACTION_SHOW_GROUP_INCOMING, CallActionReceiver.ACTION_GROUP_JOIN -> {
                    if (evt.chatId.isNotBlank() && callState == CallState.IDLE && GroupCalls.session?.chatId != evt.chatId) {
                        val ring = GroupCallRing(
                            chatId = evt.chatId,
                            title = evt.title.ifBlank { "Group" },
                            from = evt.peer,
                            video = evt.kind != "audio",
                        )
                        if (evt.action == CallActionReceiver.ACTION_GROUP_JOIN) {
                            Notifications.cancelCall(context)
                            GroupCalls.incoming = null
                            (context as? MainActivity)?.dismissKeyguardForCall()
                            GroupCalls.start(ring.chatId, ring.title, ProfileCache.avatar(ring.chatId), ring.video, ring = false)
                        } else {
                            GroupCalls.incoming = ring
                        }
                    }
                }
                CallActionReceiver.ACTION_REMOTE_CANCEL -> {
                    if (callState == CallState.INCOMING && callRecipient.equals(evt.peer, ignoreCase = true)) {
                        Notifications.cancelCall(context)
                        startCallCleanup(CallState.IDLE)
                    }
                }
            }
        }
    }

    androidx.compose.runtime.DisposableEffect(socket) {
        val s = socket
        if (s == null) {
            return@DisposableEffect onDispose { }
        }

        // Activity-level listeners drive UI state (showing CallScreen, etc.).
        // Notification posting lives in MessagingService — the service runs even when this
        // activity is destroyed, so it's the only path to notifications when the app is
        // closed. Posting from both layers would just give the user duplicates.
        val incomingListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val recipient = data.optString("recipient", "")
            val sender = data.optString("sender", "Unknown")
            // Default to video for back-compat with older clients that
            // don't include `kind` in the payload.
            val kind = data.optString("kind", "video")
            if (recipient.lowercase() == currentUser?.username?.lowercase()) {
                // A ring whose sender is ME is my own call echoing back: the
                // account is signed in on another device and the server fanned
                // the invite to every socket in the room. Answering or
                // declining it would fight the call this device just placed.
                if (sender.lowercase() == currentUser?.username?.lowercase()) return@Listener
                // THIS call, already on screen? Nothing to do.
                //
                // On a locked phone the notification's full-screen intent opens
                // the ringing UI first, and the socket's incoming_call arrives
                // afterwards. The busy check below then saw INCOMING and
                // declined the very call it was displaying — so a locked device
                // rejected everything instead of ringing.
                val sameCall = callRecipient.equals(sender, ignoreCase = true) &&
                    (callState == CallState.INCOMING || callState == CallState.RINGING ||
                        callState == CallState.ACTIVE)
                if (sameCall) return@Listener

                // A DIFFERENT caller while busy: decline, and do not replace the
                // call in progress with an incoming prompt.
                if (callState == CallState.ACTIVE || callState == CallState.RINGING ||
                    callState == CallState.INCOMING
                ) {
                    socket?.emit("reject_call", org.json.JSONObject().apply {
                        put("sender", currentUser!!.username)
                        put("recipient", sender)
                    })
                    return@Listener
                }
                // Caller on the 5-min silence list? Auto-reject so the
                // dialog never appears and the caller sees declined.
                if (CallSilenceStore.isSilenced(sender)) {
                    socket?.emit("reject_call", org.json.JSONObject().apply {
                        put("sender", currentUser!!.username)
                        put("recipient", sender)
                    })
                    Notifications.cancelCall(context)
                    return@Listener
                }
                // Multi-party: server tacks on the list of usernames
                // already on the call (besides the caller) so we can
                // render "{caller} and {other} are calling" / "& N more".
                val others: List<String> = run {
                    val arr = data.optJSONArray("otherParticipants") ?: return@run emptyList()
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optString(i, "").takeIf { it.isNotBlank() }
                    }
                }
                scope.launch {
                    callRecipient = sender
                    callIsCaller = false
                    callKind = kind
                    callOtherParticipants = others
                    callState = CallState.INCOMING
                }
            }
        }
        // All three of these used to ignore the payload and act on ANY event of
        // that name. That is fine while a device is in exactly one call and
        // nothing arrives late — and wrong the moment either is untrue: a
        // `call_rejected` left over from a previous call would tear down a new
        // one, and an echo of my own event would end the call I just started.
        //
        // `concernsMe` answers "is this about the call this device is in".
        fun concernsThisCall(args: Array<out Any>): Boolean {
            val d = args.firstOrNull() as? org.json.JSONObject ?: return true // no payload: legacy server
            val me = currentUser?.username?.lowercase() ?: return false
            val from = d.optString("sender", "").lowercase()
            // My own username as the sender is an echo of something I emitted.
            if (from == me) return false
            // Otherwise it must be the person this device is actually on a call
            // with. An empty peer means we are not in a call at all.
            val peer = callRecipient?.lowercase().orEmpty()
            if (peer.isEmpty()) return false
            return from.isEmpty() || from == peer
        }

        val acceptedListener = io.socket.emitter.Emitter.Listener { args ->
            if (!concernsThisCall(args)) return@Listener
            scope.launch { callState = CallState.ACTIVE }
        }
        val rejectedListener = io.socket.emitter.Emitter.Listener { args ->
            if (!concernsThisCall(args)) return@Listener
            scope.launch { startCallCleanup(CallState.DECLINED) }
        }
        val endedListener = io.socket.emitter.Emitter.Listener { args ->
            if (!concernsThisCall(args)) return@Listener
            scope.launch { startCallCleanup(CallState.ENDED) }
        }
        // Another of my devices answered or declined this call: drop the
        // incoming prompt here without emitting anything. The device that
        // handled it has already told the caller; a second reject from here
        // would hang up a call somebody just answered elsewhere.
        val handledListener = io.socket.emitter.Emitter.Listener {
            scope.launch {
                if (callState == CallState.INCOMING) {
                    Notifications.cancelCall(context)
                    startCallCleanup(CallState.IDLE)
                }
            }
        }
        // No "User is not online": the call keeps saying "Calling…" until the
        // caller hangs up or the ring times out, like an ordinary phone call.
        val unavailableListener = io.socket.emitter.Emitter.Listener {
            android.util.Log.d("AllineChat", "call_unavailable (kept ringing)")
        }

        // ─── Multi-device E2E listeners ─────────────────────────────────
        // These run at activity scope, not HomeScreen scope, so the events
        // still arrive when the user is parked on the NewDeviceOnboarding
        // screen (which suspends every other in-app flow until approval).
        val devicePendingListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val deviceId = data.optString("deviceId", "")
            val label = data.optString("label", "Unnamed device")
            val fingerprint = data.optString("fingerprint", "")
            // Don't show ourselves the approval prompt for our OWN pending
            // registration — we already know.
            if (deviceId.isEmpty() || deviceId == CryptoKeyStore.ownDeviceId(context)) return@Listener
            scope.launch {
                DeviceTrustState.pendingDeviceRequest = PendingDeviceRequest(
                    deviceId = deviceId,
                    label = label,
                    fingerprint = fingerprint
                )
            }
        }
        val deviceApprovedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val deviceId = data.optString("deviceId", "")
            // If WE were the one approved (our pending-onboarding session is
            // waiting for this), flip into the trusted state so the UI lets
            // chat in. If someone else's device was approved, just clear any
            // matching pending-approval dialog this device might have open.
            if (deviceId == CryptoKeyStore.ownDeviceId(context)) {
                scope.launch { DeviceTrustState.status = "trusted" }
            }
            scope.launch {
                val curReq = DeviceTrustState.pendingDeviceRequest
                if (curReq != null && curReq.deviceId == deviceId) {
                    DeviceTrustState.pendingDeviceRequest = null
                }
            }
        }
        val deviceRevokedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val deviceId = data.optString("deviceId", "")
            if (deviceId == CryptoKeyStore.ownDeviceId(context)) {
                val by = data.optString("revokedBy", "")
                val at = data.optLong("revokedAt", 0L)
                val loc = data.optString("revokedLocation", "")
                scope.launch {
                    DeviceTrustState.status = "revoked"
                    DeviceTrustState.revokedBy = by.ifBlank { null }
                    DeviceTrustState.revokedAt = at.takeIf { it > 0L }
                    DeviceTrustState.revokedLocation = loc.ifBlank { null }
                }
            }
            scope.launch {
                val curReq = DeviceTrustState.pendingDeviceRequest
                if (curReq != null && curReq.deviceId == deviceId) {
                    DeviceTrustState.pendingDeviceRequest = null
                }
            }
        }
        val deviceListUpdatedListener = io.socket.emitter.Emitter.Listener {
            // Bump the Compose-observable counter so the Devices screen
            // refetches `/devices/me` next time it's composed. The counter
            // change forces a LaunchedEffect key invalidation.
            scope.launch { DeviceTrustState.devicesListVersion++ }
        }
        val peerDeviceListListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val peerUsername = data.optString("username", "")
            if (peerUsername.isNotEmpty()) {
                scope.launch {
                    // Privacy → "Key change alerts". A contact's device set
                    // changing means a new key can now read their messages —
                    // usually a new phone, occasionally something worse. The
                    // cache refresh below always runs (correctness); only the
                    // user-visible warning is opt-out.
                    if (PrivacySettings.keyChangeAlerts) {
                        Toast.makeText(
                            context,
                            "@$peerUsername's security code changed — they added or replaced a device",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    TrustedDeviceKeysCache.invalidate(context, peerUsername)
                    // Bump the same counter we use for our own device-list
                    // changes so any open ChatScreen re-runs its
                    // LaunchedEffect(recipient, devicesListVersion) and
                    // refreshes `peerDevices` against the latest set.
                    DeviceTrustState.devicesListVersion++
                }
            }
        }

        // Peer tapped "Camera" while on an audio call. Both ends flip to
        // the video UI; WebRTC video tracks were already negotiated at
        // call start (camera was just disabled), so the renderer picks
        // them up automatically on the next composition.
        val promoteVideoListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val from = data.optString("sender", "").trim().lowercase()
            val me = currentUser?.username?.trim()?.lowercase() ?: return@Listener
            if (data.optString("recipient").trim().lowercase() != me) return@Listener
            if (from != callRecipient.trim().lowercase()) return@Listener
            scope.launch { callKind = "video" }
        }

        // Admin moderation pushed live from the server.
        val bannedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            scope.launch {
                BanState.ban = BanInfo(
                    type = data.optString("type", "ban"),
                    reason = data.optString("reason", ""),
                    until = data.optString("until", "").ifBlank { null },
                    appealable = data.optBoolean("appealable", true),
                )
            }
        }
        val mutedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val reason = data.optString("reason", "")
            scope.launch {
                android.widget.Toast.makeText(
                    context,
                    "You've been muted" + (if (reason.isNotBlank()) ": $reason" else ""),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }

        s.on("incoming_call", incomingListener)
        s.on("call_accepted", acceptedListener)
        s.on("call_rejected", rejectedListener)
        s.on("call_ended", endedListener)
        s.on("call_handled", handledListener)
        s.on("call_unavailable", unavailableListener)
        s.on("call_promote_to_video", promoteVideoListener)
        s.on("device:pending", devicePendingListener)
        s.on("device:approved", deviceApprovedListener)
        s.on("device:revoked", deviceRevokedListener)
        s.on("device:list-updated", deviceListUpdatedListener)
        s.on("peer:device-list-updated", peerDeviceListListener)
        s.on("banned", bannedListener)
        s.on("muted", mutedListener)
        // Remote screen-block (foreground). MessagingService persists the same
        // event in the background; both funnel into DeviceBlockState.
        val deviceBlockedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val until = data.optLong("until", 0L)
            if (until > System.currentTimeMillis()) DeviceBlockState.block(until, data.optString("byLabel", "another device"))
        }
        val deviceUnblockedListener = io.socket.emitter.Emitter.Listener { DeviceBlockState.unblock() }
        s.on("device:blocked", deviceBlockedListener)
        s.on("device:unblocked", deviceUnblockedListener)
        // Another device revoked THIS session (Sessions → Sign out) → log out now.
        val signedOutListener = io.socket.emitter.Emitter.Listener { NetworkModule.invalidateSession() }
        s.on("session:signed_out", signedOutListener)
        // Alline Plus entitlement — server-verified, pushed the instant it
        // changes on ANY platform (purchase, renewal, cancellation, refund).
        val plusStatusListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            PlusState.applyJson(data)
        }
        s.on("plus:status", plusStatusListener)
        // btw betas joined or left on any device / the web → switch here now.
        val betasListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            Betas.applyJson(data)
            // Joined a beta: the server now offers this account the beta build.
            if ((data.optJSONArray("betas")?.length() ?: 0) > 0) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { AppUpdates.check(context, false) }
            }
        }
        s.on("betas", betasListener)
        // Chat folders changed on another device (or the web).
        val foldersListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            android.os.Handler(android.os.Looper.getMainLooper()).post { ChatOrganizer.applyRemote(data) }
        }
        s.on("folders", foldersListener)
        // My status changed on another device (or here, echoed back).
        val statusListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            android.os.Handler(android.os.Looper.getMainLooper()).post { MyStatus.applyRemote(data) }
        }
        s.on("status_changed", statusListener)
        // Someone's status changed (or they came online / went offline): the
        // chat header shows it in place of "online" (PeerStatuses).
        val peerStatusListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val who = data.optString("username")
            if (who.isNotEmpty()) PeerStatuses.set(who, data.optJSONObject("status"))
        }
        s.on("presence_update", peerStatusListener)
        // My event alarms changed — set on another device, or an event moved.
        val eventAlarmsListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val list = EventAlarms.fromJson(data)
            scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { EventAlarms.applyServer(context, list) } }
        }
        s.on("event_alarms", eventAlarmsListener)
        // Parental controls. One listener covers every transition — a request
        // arriving, an accept, a decline, an unlink — because each just means
        // "the link set changed, re-read it". The child's prompt appears (or
        // disappears) as a consequence of that refresh.
        val familyListener = io.socket.emitter.Emitter.Listener {
            scope.launch { runCatching { FamilyState.refresh() } }
        }
        s.on("family:request", familyListener)
        s.on("family:linked", familyListener)
        s.on("family:declined", familyListener)
        s.on("family:unlinked", familyListener)
        // A guardian changing a limit takes effect on the child's device now,
        // not at next launch.
        val screenTimeListener = io.socket.emitter.Emitter.Listener {
            scope.launch { runCatching { ScreenTimeState.refreshMine() } }
        }
        s.on("screentime:updated", screenTimeListener)
        // Identity change. The server renames the account, migrates every
        // reference, and emits this — but nothing used to listen, so a client
        // kept asking the API under its OLD username. /chats (and friends)
        // compare the query name against the token's identity and answer 403,
        // which surfaced as "my chats don't load" with no error anywhere.
        val usernameChangedListener = io.socket.emitter.Emitter.Listener { args ->
            val data = args.firstOrNull() as? org.json.JSONObject ?: return@Listener
            val to = data.optString("to").takeIf { it.isNotBlank() } ?: return@Listener
            val cur = currentUser ?: return@Listener
            if (cur.username.equals(to, ignoreCase = true)) return@Listener
            val updated = cur.copy(username = to)
            SessionManager.saveUser(context, updated)
            currentUser = updated
            PlusBadgeState.setSelf(to)
            DebugState.log("Account", "username changed → $to; identity refreshed")
        }
        s.on("username_changed", usernameChangedListener)
        // Seed entitlement once at startup. The socket event above only fires
        // when status CHANGES, so without this cold start leaves PlusState
        // false everywhere outside the Alline Plus screen (which refreshes it
        // itself) — and every Plus-gated affordance in the app stays hidden
        // for a paying subscriber until they happen to visit that page.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            PlusState.refresh()
            // Reconcile identity with the server on every start.
            //
            // The `username_changed` socket event only fires at the moment of a
            // rename — it cannot repair a client that was already offline, or
            // already stale, when it happened. Such a client keeps calling the
            // API under a name the token no longer maps to and gets 403s that
            // surface as empty screens. /me is the authority, so trust it.
            val server = NetworkModule.getMe()
            // /me is the authority on the current photo — the session's copy is
            // a login-time snapshot that goes stale the first time it changes.
            server?.let {
                MyProfileState.set(context, it.avatar)
                MyProfileState.setName(context, it.name?.takeIf { n -> n.isNotBlank() })
            }
            val serverName = server?.username?.takeIf { it.isNotBlank() }
            val local = currentUser
            if (serverName != null && local != null && !local.username.equals(serverName, ignoreCase = true)) {
                val updated = local.copy(username = serverName)
                SessionManager.saveUser(context, updated)
                withContext(kotlinx.coroutines.Dispatchers.Main) { currentUser = updated }
                PlusBadgeState.setSelf(serverName)
                DebugState.log("Account", "identity was stale (${local.username}) → $serverName")
            }
        }
        // Lets PlusBadgeState answer for the signed-in account from live
        // entitlement rather than a cached server field.
        PlusBadgeState.setSelf(currentUser?.username)
        s.connect()

        onDispose {
            s.off("username_changed", usernameChangedListener)
            s.off("incoming_call", incomingListener)
            s.off("call_accepted", acceptedListener)
            s.off("call_rejected", rejectedListener)
            s.off("call_ended", endedListener)
            s.off("call_handled", handledListener)
            s.off("call_unavailable", unavailableListener)
            s.off("call_promote_to_video", promoteVideoListener)
            s.off("device:pending", devicePendingListener)
            s.off("device:approved", deviceApprovedListener)
            s.off("device:revoked", deviceRevokedListener)
            s.off("device:list-updated", deviceListUpdatedListener)
            s.off("peer:device-list-updated", peerDeviceListListener)
            s.off("banned", bannedListener)
            s.off("muted", mutedListener)
            s.off("device:blocked", deviceBlockedListener)
            s.off("device:unblocked", deviceUnblockedListener)
            s.off("session:signed_out", signedOutListener)
            s.off("plus:status", plusStatusListener)
            s.off("betas", betasListener)
            s.off("folders", foldersListener)
            s.off("status_changed", statusListener)
            s.off("presence_update", peerStatusListener)
            s.off("event_alarms", eventAlarmsListener)
            s.off("family:request", familyListener)
            s.off("family:linked", familyListener)
            s.off("family:declined", familyListener)
            s.off("family:unlinked", familyListener)
            s.off("screentime:updated", screenTimeListener)
        }
    }

    // Child side: a pending supervision request blocks the UI wherever the
    // user is, because ignoring it and carrying on isn't a meaningful answer.
    FamilyState.incomingRequest?.let { req ->
        ChildLinkRequestDialog(request = req, onResolved = { })
    }

    // ─── Foreground / background presence ─────────────────────────────────
    // Tells the server when this Android process is actually in the
    // foreground (MainActivity STARTED/RESUMED) vs backgrounded. The
    // MessagingService keeps the socket alive across the latter, so
    // without this signal the server would keep showing us as "Online"
    // forever — which is the "active after they left the app" bug.
    //
    // We also re-emit foreground on every socket connect so a reconnect
    // (e.g. after network blip) immediately restores online state when
    // the user is still in the app.
    androidx.compose.runtime.DisposableEffect(socket) {
        val s = socket
        if (s == null) return@DisposableEffect onDispose { }
        val processLifecycle = androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle
        // Privacy → "Notify my devices when opened": broadcast device:opened
        // EXACTLY ONCE per foreground session (reset when we go to background),
        // so a cold start that connects a moment after onStart still fires, but
        // network-blip reconnects while staying foregrounded don't re-alert.
        // Touched from both the main thread (lifecycle) and the socket thread
        // (connect callback) → AtomicBoolean.
        val broadcastedThisFg = java.util.concurrent.atomic.AtomicBoolean(false)
        fun maybeBroadcastOpen() {
            if (DeviceAlerts.shouldBroadcast(context) && broadcastedThisFg.compareAndSet(false, true)) {
                s.emit("device:opened", deviceOpenedPayload())
            }
        }
        val observer = object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                if (s.connected()) {
                    s.emit("app:foreground")
                    maybeBroadcastOpen()
                }
            }
            override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                broadcastedThisFg.set(false)   // next foreground re-broadcasts
                if (s.connected()) s.emit("app:background")
            }
        }
        val connectListener = io.socket.emitter.Emitter.Listener {
            // After a connect (initial or reconnect), tell the server our
            // current foreground state. The server treats a brand-new
            // socket as background until told otherwise, so without this
            // emit the first foreground window after reconnect would be
            // misread as offline.
            if (processLifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                s.emit("app:foreground")
                // Covers cold start: the socket often isn't connected yet at
                // onStart, so broadcast here once it comes up while foregrounded.
                maybeBroadcastOpen()
            } else {
                s.emit("app:background")
            }
        }
        processLifecycle.addObserver(observer)
        s.on(io.socket.client.Socket.EVENT_CONNECT, connectListener)
        // If we're already foregrounded when this effect runs (e.g. app
        // launched into foreground and socket is already up), fire once.
        if (s.connected() &&
            processLifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        ) {
            s.emit("app:foreground")
            maybeBroadcastOpen()
        }
        onDispose {
            processLifecycle.removeObserver(observer)
            s.off(io.socket.client.Socket.EVENT_CONNECT, connectListener)
        }
    }

    // When the system flips us into PiP, the existing CallScreen needs to stay composed
    // (otherwise WebRTC's local renderer + peer-connection lifecycle tied to CallScreen
    // tear down, killing video for the peer too) and unblocked by the minimize offset
    // (otherwise the PiP window shows just the home/chat behind it). We let the same
    // Compose tree render — the system snapshots the activity surface into the PiP
    // window — and rely on CallScreen + CallBackground being on-screen.
    LaunchedEffect(inPipMode) {
        if (inPipMode) callMinimized = false
    }

    // Banner only shows on the home root. Everywhere else (chat, search) the OS-level
    // ongoing-call notification owns the call indicator.
    val showCallBanner = callMinimized && callState != CallState.IDLE && CallStateHolder.isOnHomeRoot
    // Space the banner consumes when visible. Screens add this to their scrollable
    // content's top padding so the banner sits above content rather than overlapping it.
    val callBannerSpace = if (showCallBanner) 64.dp else 0.dp

    androidx.compose.runtime.CompositionLocalProvider(LocalCallBannerSpace provides callBannerSpace) {
    Box(modifier = Modifier.fillMaxSize()) {
        // ═══════════════ GLOBAL CAPTURE LAYER (Background + Orbs + Call Video) ═══════════════
        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(masterBackdrop)
        ) {
            // Slight grey wash globally so white rounded cards (Settings,
            // sheets, etc.) lift off the page instead of disappearing into it.
            // masterBackdrop captures this layer, so liquid-glass surfaces
            // that sample it also pick up the tint.
            Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg))
            // FloatingLiquidOrbs removed — the radial blue/cyan gradient
            // bled through everywhere `masterBackdrop` is sampled, including
            // the home inbox where the user wanted a clean white surface.
            
            // Render the video stage inside the backdrop so it's capturable for glass
            // effects. AnimatedVisibility's fade matches the CallScreen overlay's enter
            // and exit transitions — without it the backdrop would pop on/off instantly
            // while CallScreen is still sliding, leaving a one-frame white flash from
            // the capture layer's white fill underneath.
            AnimatedVisibility(
                visible = currentUser != null &&
                    !callMinimized &&
                    callState != CallState.IDLE,
                // Pop in instantly so the backdrop is fully painted before home fades
                // out — otherwise the capture layer's white fill flashes through. On
                // exit, fade out gently so the home fade-in covers it.
                enter = EnterTransition.None,
                exit = fadeOut(animationSpec = tween(320))
            ) {
                // The call screen (DirectCallUi) draws its own video; this is
                // only the dark stage, so nothing white shows while it fades.
                Box(Modifier.fillMaxSize().background(CallStageBg))
            }
        }

        // Home and the open chat stay composed under a call, only faded out.
        // Removing them (as this did) meant rebuilding the whole chat, messages
        // and glass, at the moment the call screen fades away: the lag on
        // hang-up. Visible again when the call is minimized or over.
        val homeShown = callState == CallState.IDLE || callMinimized
        val homeAlpha by androidx.compose.animation.core.animateFloatAsState(
            if (homeShown) 1f else 0f,
            androidx.compose.animation.core.tween(if (homeShown) 420 else 220),
            label = "homeAlpha"
        )
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = homeAlpha }.then(
                // Hidden under a call: no taps reach it, and screen readers skip it.
                if (homeShown) Modifier else Modifier
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                .changes.forEach { it.consume() }
                        }
                    }
                    .clearAndSetSemantics { }
            )
        ) {
            AnimatedContent(
                targetState = currentUser,
                transitionSpec = {
                    fadeIn(tween(800)) togetherWith fadeOut(tween(800))
                },
                label = "Navigation"
            ) { user ->
                if (user == null) {
                    LoginScreen(
                        masterBackdrop = masterBackdrop,
                        onSaveLogo = onSaveLogo,
                        onLoginSuccess = { newUser, token ->
                            SessionManager.saveUser(context, newUser, token)
                            currentUser = newUser
                        }
                    )
                } else {
                    // Multi-device gate: any logged-in user whose CURRENT
                    // device is still pending approval gets the onboarding
                    // screen instead of the inbox — chat send/receive is
                    // blocked because no peer wrap-map includes this device
                    // yet. Revoked devices get the hard-kick screen and
                    // can only log out.
                    val doLogout = {
                        scope.launch { NetworkModule.logout() }
                        SessionManager.clear(context)
                        MyProfileState.clear()
                        BanState.clear()
                        currentUser = null
                    }
                    val activeBan = BanState.ban
                    when {
                        activeBan != null -> BannedScreen(ban = activeBan, onLogout = { doLogout() })
                        DeviceTrustState.status == "pending" -> NewDeviceOnboardingScreen(onLogout = { doLogout() })
                        DeviceTrustState.status == "revoked" -> DeviceRevokedScreen(onLogout = { doLogout() })
                        else -> HomeScreen(
                            user = user,
                            masterBackdrop = masterBackdrop,
                            onLogout = { doLogout() },
                            onUsernameChanged = { newName ->
                                val cur = currentUser
                                if (cur != null && !cur.username.equals(newName, ignoreCase = true)) {
                                    val updated = cur.copy(username = newName)
                                    SessionManager.saveUser(context, updated)
                                    currentUser = updated
                                    PlusBadgeState.setSelf(newName)
                                }
                            },
                            // Swapping the active identity re-seats the token and
                            // the socket; setting currentUser rebuilds the tree
                            // beneath us with the new user's data.
                            onSwitchAccount = { acc ->
                                SessionManager.switchTo(context, acc)
                                MyProfileState.clear()
                                BanState.clear()
                                PlusBadgeState.setSelf(acc.user.username)
                                currentUser = acc.user
                            },
                            // Back to the login screen WITHOUT forgetting the
                            // accounts already on the device — they're still in
                            // the roster once the new one signs in.
                            onAddAccount = {
                                SessionManager.clearActiveOnly(context)
                                MyProfileState.clear()
                                BanState.clear()
                                currentUser = null
                            },
                            onStartCall = onStartCall@ { recipient ->
                                if (!mediaPermissionsGranted) {
                                    permissionLauncher.launch(permissionsToRequest)
                                    Toast.makeText(context, "Allow camera and microphone, then tap call again", Toast.LENGTH_SHORT).show()
                                    return@onStartCall
                                }
                                android.util.Log.d("AllineChat", "Starting call to $recipient")
                                Toast.makeText(context, "Calling $recipient...", Toast.LENGTH_SHORT).show()
                                callRecipient = recipient
                                callIsCaller = true
                                callKind = "video"
                                callState = CallState.RINGING
                                socket?.emit("start_call", org.json.JSONObject().apply {
                                    put("sender", user.username)
                                    put("recipient", recipient)
                                    put("kind", "video")
                                })
                            },
                            onStartVoiceCall = onStartVoice@ { recipient ->
                                // Audio call only needs mic — but check both
                                // permissions still since the server contract
                                // expects them together for the WebRTC manager.
                                if (!mediaPermissionsGranted) {
                                    permissionLauncher.launch(permissionsToRequest)
                                    Toast.makeText(context, "Allow microphone, then tap call again", Toast.LENGTH_SHORT).show()
                                    return@onStartVoice
                                }
                                android.util.Log.d("AllineChat", "Starting voice call to $recipient")
                                Toast.makeText(context, "Calling $recipient...", Toast.LENGTH_SHORT).show()
                                callRecipient = recipient
                                callIsCaller = true
                                callKind = "audio"
                                callState = CallState.RINGING
                                socket?.emit("start_call", org.json.JSONObject().apply {
                                    put("sender", user.username)
                                    put("recipient", recipient)
                                    put("kind", "audio")
                                })
                            }
                        )
                    }
                }
            }
            // Global approval dialog: fires whenever the server pushes a
            // `device:pending` event for one of our other devices. Sits on
            // top of every screen so the user can act on it without
            // navigating elsewhere.
            DeviceTrustState.pendingDeviceRequest?.let { req ->
                DeviceApprovalDialog(
                    request = req,
                    onDismiss = { DeviceTrustState.pendingDeviceRequest = null }
                )
            }
        }

        // ═══════════════ GLOBAL CALL OVERLAY (UI ONLY) ═══════════════
        // Mount the CallScreen for the entire call lifecycle (callState != IDLE). Minimize
        // does NOT unmount — it slides the content off-screen with an animated translation
        // so WebRTC / camera / mic / peer connection state is preserved. AnimatedVisibility
        // handles the initial slide-in when a call starts and the slide-out when it ends.
        AnimatedVisibility(
            visible = callState != CallState.IDLE,
            enter = fadeIn(tween(220)) + androidx.compose.animation.scaleIn(tween(320), initialScale = 0.96f),
            exit = fadeOut(tween(420)) + androidx.compose.animation.scaleOut(tween(420), targetScale = 0.96f)
        ) {
            // BoxWithConstraints gives us the *actual* layout height — `screenHeightDp`
            // omits the system bar insets when drawing edge-to-edge, so offsetting by
            // it would leave the bottom controls peeking through the navigation bar area.
            androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val fullHeight = maxHeight
                val minimizeOffset by animateDpAsState(
                    targetValue = if (callMinimized) fullHeight + 80.dp else 0.dp,
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                    label = "minimize"
                )
                Box(modifier = Modifier.fillMaxSize().offset(y = minimizeOffset)) {
                currentUser?.let { activeUser ->
                    CallScreen(
                        currentUser = activeUser,
                        recipient = callRecipient,
                        state = callState,
                        isCaller = callIsCaller,
                        mediaPermissionsGranted = mediaPermissionsGranted,
                        socket = socket,
                        backdrop = masterBackdrop,
                        videoState = callVideoState,
                        recipientAvatarUrl = callRecipientAvatarUrl,
                        inPipMode = inPipMode,
                        isAudioCall = (callKind == "audio"),
                        otherParticipants = callOtherParticipants,
                        onMinimize = { callMinimized = true },
                        onAccept = {
                            // If permissions haven't been granted yet, request them now —
                            // the user has already chosen to accept, so the prompt is in-flow.
                            if (!mediaPermissionsGranted) {
                                permissionLauncher.launch(permissionsToRequest)
                            }
                            Notifications.cancelCall(context)
                            callState = CallState.ACTIVE
                            // Multi-party: ship the other already-on-call
                            // participants in the payload so the server can
                            // emit `participant_joined` to each — they need
                            // to open a fresh WebRTC peer connection to us.
                            socket?.emit("accept_call", JSONObject().apply {
                                put("sender", activeUser.username)
                                put("recipient", callRecipient)
                                if (callOtherParticipants.isNotEmpty()) {
                                    put(
                                        "otherParticipants",
                                        org.json.JSONArray(callOtherParticipants)
                                    )
                                }
                            })
                        },
                        onReject = {
                            Notifications.cancelCall(context)
                            socket?.emit("reject_call", JSONObject().apply {
                                put("sender", activeUser.username)
                                put("recipient", callRecipient)
                            })
                            startCallCleanup(CallState.DECLINED)
                        },
                        onHangUp = { _, others ->
                            Notifications.cancelCall(context)
                            // Multi-party leaver: ship the remaining
                            // participants in `otherParticipants` so
                            // the server fans out `participant_left`
                            // to each instead of `call_ended` (which
                            // would tear everyone's UI down). Empty
                            // list = legacy 1:1 hangup behaviour.
                            socket?.emit("end_call", JSONObject().apply {
                                put("sender", activeUser.username)
                                put("recipient", callRecipient)
                                if (others.isNotEmpty()) {
                                    put(
                                        "otherParticipants",
                                        org.json.JSONArray(others)
                                    )
                                }
                            })
                            startCallCleanup(CallState.ENDED)
                        },
                        onCameraToggle = { enabled ->
                            socket?.emit("camera_toggle", JSONObject().apply {
                                put("sender", activeUser.username)
                                put("recipient", callRecipient)
                                put("enabled", enabled)
                            })
                        },
                        onPromoteToVideo = {
                            // Flip the activity-level callKind so the next
                            // recomposition renders the video CallScreen
                            // instead of AudioCallContent. The peer is
                            // signaled from inside CallScreen.
                            callKind = "video"
                        }
                    )
                }
            }
            }
        }

        // ═══════════════ IN-APP "ON CALL" BANNER ═══════════════
        // Visible only when an active call is minimized. Sits at the top edge of the
        // screen — tapping expands the CallScreen back. Hangup button hangs up without
        // re-opening the overlay.
        AnimatedVisibility(
            visible = showCallBanner,
            enter = fadeIn(tween(200)) + androidx.compose.animation.scaleIn(spring(dampingRatio = 0.7f, stiffness = 420f), initialScale = 0.6f),
            exit = fadeOut(tween(160)) + androidx.compose.animation.scaleOut(tween(160), targetScale = 0.6f),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 6.dp)
        ) {
            CallPill(
                title = ProfileCache.name(callRecipient.lowercase()) ?: callRecipient,
                status = when (callState) {
                    CallState.ACTIVE -> if (bannerElapsedSec > 0) clock(bannerElapsedSec * 1000) else "Calling…"
                    CallState.ENDED, CallState.DECLINED -> "Call ended"
                    else -> "Calling…"
                },
                backdrop = masterBackdrop,
                onExpand = { callMinimized = false },
            )
        }

        // ═══════════════ UPDATE DIALOG ═══════════════
        // Software Update: checks on launch, the update sheet, "What's new" (UpdateUi.kt).
        AppUpdateHost()

        // ═══════════════ GROUP CALLS ═══════════════
        // Voice and video calls in groups, on the SFU (GroupCall.kt).
        currentUser?.let { GroupCallHost(socket, it.username.lowercase(), masterBackdrop) }

        // ═══════════════ OEM KEEP-ALIVE NUDGE ═══════════════
        if (showOemNudge) {
            val oemLabel = remember { OemKeepAlive.oemLabel() }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = {
                    OemKeepAlive.markNudged(context)
                    showOemNudge = false
                },
                title = { androidx.compose.material3.Text("Keep Alline Chat alive") },
                text = {
                    androidx.compose.material3.Text(
                        "$oemLabel aggressively kills background apps to save battery, which means " +
                        "calls and messages may not reach you when the app is closed.\n\n" +
                        "Tap \"Open Settings\" to allow Alline Chat to run in the background. " +
                        "You'll only need to do this once."
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        OemKeepAlive.markNudged(context)
                        showOemNudge = false
                        OemKeepAlive.requestBatteryOptimizationDisable(context)
                    }) { androidx.compose.material3.Text("Open Settings") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        OemKeepAlive.markNudged(context)
                        showOemNudge = false
                    }) { androidx.compose.material3.Text("Not now") }
                }
            )
        }

        // ═══════════════ APP LOCK OVERLAY ═══════════════
        // Full-screen biometric gate above everything (incl. calls) whenever
        // App Lock is on and the app is locked. Auto-prompts on appear.
        if (AppLock.locked) {
            val activity = context as? androidx.fragment.app.FragmentActivity
            LaunchedEffect(Unit) { activity?.let { AppLock.authenticate(it) } }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1000f)
                    .background(AppTheme.screenBg),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(AppIcons.Lock, null, tint = AppTheme.accent, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(16.dp))
                    Text("Alline is locked", color = AppTheme.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
                    Spacer(Modifier.height(20.dp))
                    Box(
                        modifier = Modifier
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(percent = 50))
                            .background(AppTheme.accent)
                            .clickable { activity?.let { AppLock.authenticate(it) } }
                            .padding(horizontal = 28.dp, vertical = 13.dp)
                    ) {
                        Text("Unlock", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
                    }
                }
            }
        }

        // ═══════════════ REMOTE SCREEN-BLOCK OVERLAY ═══════════════
        // Another of the account's devices blocked this screen — gate everything
        // until the timer runs out or the user unlocks with the account password.
        if (DeviceBlockState.isBlocked()) {
            DeviceBlockOverlay(onUnblock = { password, onResult ->
                val s = socket
                if (s == null) { onResult("Not connected"); return@DeviceBlockOverlay }
                val once = java.util.concurrent.atomic.AtomicBoolean(false)
                val listener = io.socket.emitter.Emitter.Listener { args ->
                    if (!once.compareAndSet(false, true)) return@Listener
                    val d = args.firstOrNull() as? org.json.JSONObject
                    if (d?.optBoolean("ok", false) == true) onResult(null)
                    else onResult(d?.optString("error", "Wrong password") ?: "Failed")
                }
                s.once("device:unblock_result", listener)
                s.emit("device:unblock", org.json.JSONObject().apply { put("password", password) })
            })
        }

        // ═══════════════ SCREEN TIME ═══════════════
        // A limit in force covers everything. Sits below the remote device
        // block deliberately — a guardian's block is the more urgent of the two.
        ScreenTimeState.blocking()?.let { rule ->
            ScreenTimeBlockOverlay(
                rule = rule,
                onLift = {
                    scope.launch { ScreenTimeState.remove(rule.id, null) }
                },
                // The escape hatch. A guardian-set limit can't be lifted here,
                // so on a shared phone signing out is the only way back to the
                // guardian's account — without it the lockout has no recovery
                // path from the device at all.
                onLogout = {
                    scope.launch { NetworkModule.logout() }
                    SessionManager.clear(context)
                    BanState.clear()
                    ScreenTimeState.clear()
                    currentUser = null
                }
            )
        }

        // ═══════════════ RENDER ALERT (block sheet) ═══════════════
        // Opened when the user taps the "opened elsewhere" notification.
        RenderAlertState.pending?.let { alert ->
            RenderAlertScreen(
                alert = alert,
                onBlock = { minutes, password, onResult ->
                    val s = socket
                    if (s == null) { onResult("Not connected"); return@RenderAlertScreen }
                    val once = java.util.concurrent.atomic.AtomicBoolean(false)
                    val listener = io.socket.emitter.Emitter.Listener { args ->
                        if (!once.compareAndSet(false, true)) return@Listener
                        val d = args.firstOrNull() as? org.json.JSONObject
                        if (d?.optBoolean("ok", false) == true) onResult(null)
                        else onResult(d?.optString("error", "Couldn't block") ?: "Failed")
                    }
                    s.once("device:block_result", listener)
                    s.emit("device:block", org.json.JSONObject().apply {
                        put("targetDeviceId", alert.deviceId)
                        put("minutes", minutes)
                        put("byLabel", android.os.Build.MODEL ?: "another device")
                        if (password != null) put("password", password)
                    })
                },
                onDismiss = { RenderAlertState.pending = null }
            )
        }

        // ═══════════════ WATCHTOGETHER ═══════════════
        // Over everything except the debug overlay: the ring screens, the
        // landscape watch screen and the video picker all live here.
        com.alline.chat.watch.WatchHost(user = currentUser, socket = socket, masterBackdrop = masterBackdrop)

        // ═══════════════ DEBUG OVERLAY (FPS + LOG) ═══════════════
        // Drawn last so it sits on top of everything. Only mounted when toggled on, so
        // there's zero overhead when off (no FPS coroutine, no recompositions).
        if (DebugState.isDebug) {
            DebugOverlay()
        }
    }
    }
}

// ═══════════════ GLOBAL TYPOGRAPHY ═══════════════
val SF_Regular = Font(R.font.san_francisco, FontWeight.Normal)
val SF_Bold = Font(R.font.san_francisco, FontWeight.Bold)
val SF_Extrabold = Font(R.font.san_francisco_extrabold, FontWeight.ExtraBold)
val AppleEmoji = Font(R.font.apple_emoji, FontWeight.Thin) // Map emojis to Thin weight

val SFFontFamily = FontFamily(AppleEmoji, SF_Regular, SF_Bold, SF_Extrabold)
val SFRoundedFontFamily = FontFamily(Font(R.font.sf_rounded_bold, FontWeight.Bold))

private val AppTypography = Typography(
    displayLarge = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    displayMedium = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    displaySmall = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    headlineLarge = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    headlineMedium = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    headlineSmall = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    titleLarge = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    titleMedium = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    titleSmall = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    bodyLarge = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    bodyMedium = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    bodySmall = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    labelLarge = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    labelMedium = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
    labelSmall = TextStyle(fontFamily = SFFontFamily, platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
)

@Composable
fun KMPCatalogTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            background = Color.White,
            surface = Color(0xFFFFFFFF),
            primary = AppTheme.accent,
            onBackground = Color(0xFF1C1C1E),
            onSurface = Color(0xFF1C1C1E)
        ),
        typography = AppTypography,
        content = content
    )
}

/**
 * Thin "On call · 0:12 · Tap to return" pill anchored to the top of the screen while the
 * user has minimized the CallScreen. Tap the body to expand; tap the hang-up to end.
 *
 * Sits inside MainApp's outer Box with `align(TopCenter)`, so it visually overlays the
 * very top edge of whatever screen is below — same pattern as Android's own "Touch to
 * return to call" banner, never a floating window.
 */
@Composable
fun CallReturnBanner(
    peer: String,
    state: CallState,
    elapsedSec: Long,
    onExpand: () -> Unit,
    onHangUp: () -> Unit
) {
    val label = when (state) {
        CallState.RINGING -> "Calling $peer"
        CallState.ACTIVE -> {
            val m = elapsedSec / 60
            val s = elapsedSec % 60
            "On call · $peer · %d:%02d".format(m, s)
        }
        CallState.INCOMING -> "Incoming call · $peer"
        else -> "Call · $peer"
    }
    androidx.compose.material3.Surface(
        // Sit below the typical header (title + folder tabs on Home, the chat header on
        // ChatScreen). Fixed top offset keeps the banner anchored at the same spot across
        // all pages, well clear of the punch hole / clock. Horizontal margin so the pill
        // feels separated from the screen edges.
        modifier = androidx.compose.ui.Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 150.dp, start = 16.dp, end = 16.dp, bottom = 8.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        color = Color(0xFF23C965),
        shadowElevation = 6.dp
    ) {
        androidx.compose.foundation.layout.Row(
            modifier = androidx.compose.ui.Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpand)
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            androidx.compose.material3.Icon(
                AppIcons.Videocam,
                contentDescription = null,
                tint = Color.White,
                modifier = androidx.compose.ui.Modifier.size(20.dp)
            )
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.size(10.dp))
            androidx.compose.material3.Text(
                text = label,
                color = Color.White,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp),
                modifier = androidx.compose.ui.Modifier.weight(1f),
                maxLines = 1
            )
            androidx.compose.foundation.layout.Box(
                modifier = androidx.compose.ui.Modifier
                    .size(32.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.White.copy(alpha = 0.25f))
                    .clickable(onClick = onHangUp),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                androidx.compose.material3.Icon(
                    AppIcons.CallEnd,
                    contentDescription = "Hang up",
                    tint = Color.White,
                    modifier = androidx.compose.ui.Modifier.size(16.dp)
                )
            }
        }
    }
}
