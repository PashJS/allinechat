package com.alline.chat

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import com.alline.chat.miniapp.LocalMiniAppBackdrop
import com.alline.chat.miniapp.LocalMiniAppScroll
import com.alline.chat.miniapp.LocalMiniAppViewport
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.alline.chat.miniapp.MiniAppContent
import com.alline.chat.miniapp.MiniAppRegistry
import com.alline.chat.miniapp.MiniAppTree
import com.alline.chat.miniapp.MiniAppWarmup
import com.alline.chat.miniapp.MiniAppBackControlContent
import com.alline.chat.miniapp.BACK_PLACEMENTS
import com.alline.chat.miniapp.findBack
import com.alline.chat.miniapp.findFooter
import com.alline.chat.miniapp.MiniAppFooterBar
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import org.json.JSONObject
import com.alline.liquidglass.components.GlassBackButton

/**
 * Hosts an Alline Mini App.
 *
 * The Mini App's JavaScript never runs here. It runs inside a sandboxed iframe
 * inside this WebView, with no network and an opaque origin, and reaches Alline
 * only through the bridge below (see miniapps/runtime/src/index.ts). This class
 * is the last checkpoint before a Mini App touches the device.
 *
 * Layering, outermost first:
 *
 *   MiniAppScreen (this)         Android capabilities, real permissions
 *     └ WebView                  loads the runtime page from assets
 *        └ MiniAppHost (JS)      validates the protocol, enforces permissions
 *           └ iframe sandbox     the Mini App's own code
 *
 * Every permission is checked in MiniAppHost AND again here, because the JS side
 * shares a process with nothing trustworthy. `isGranted` is asked per call rather
 * than cached, so revoking a permission takes effect immediately.
 */

/** What the WebView needs to start a Mini App. */
data class MiniAppPackage(
    /** The approved manifest, verbatim JSON. Never read from the bundle itself. */
    val manifestJson: String,
    val appId: String,
    val name: String,
    /** Permissions the approved manifest declared. */
    val permissions: Set<String>,
    /** The Mini App's built bundle. */
    val bundle: String
)

/**
 * Loads the Phase-0 Mini App shipped in assets.
 *
 * Real Mini Apps will arrive from the server as signed, review-approved packages
 * whose bundle hash is verified before this point; assets stand in until that
 * pipeline exists so the runtime can be exercised end to end.
 */
/**
 * A Mini App published through dev.allinechat.com and approved in review.
 *
 * Fetched rather than read from assets, so an app accepted this morning is in
 * the store this morning — no app update involved. Suspend because it is a
 * network call; [loadBundledMiniApp] stays synchronous for the ones we ship.
 */
suspend fun loadRemoteMiniApp(slug: String): MiniAppPackage? = runCatching {
    val base = NetworkModule.getServerUrl()
    val manifestJson: String =
        NetworkModule.ktorClient.get("$base/miniapps/apps/$slug.json").bodyAsText()
    val bundle: String =
        NetworkModule.ktorClient.get("$base/miniapps/apps/$slug.js").bodyAsText()
    if (bundle.isBlank()) return@runCatching null
    val manifest = JSONObject(manifestJson)
    MiniAppPackage(
        manifestJson = manifestJson,
        appId = manifest.optString("id", slug),
        name = manifest.optString("name", slug),
        permissions = manifest.optJSONArray("permissions")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
        } ?: emptySet(),
        bundle = bundle
    )
}.getOrNull()

fun loadBundledMiniApp(context: Context, appId: String): MiniAppPackage? = runCatching {
    val assets = context.assets
    val manifestJson = assets.open("miniapps/examples/$appId.json").bufferedReader().use { it.readText() }
    val manifest = JSONObject(manifestJson)
    val permissions = manifest.optJSONArray("permissions")?.let { arr ->
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
    } ?: emptySet()
    MiniAppPackage(
        manifestJson = manifestJson,
        appId = manifest.optString("id", appId),
        name = manifest.optString("name", appId),
        permissions = permissions,
        bundle = assets.open("miniapps/examples/$appId.js").bufferedReader().use { it.readText() }
    )
}.getOrNull()

/** A prompt the Mini App asked Alline to show. Alline draws it — never the app. */
private data class MiniAppPrompt(
    val requestId: Int,
    val title: String?,
    val message: String,
    val confirmLabel: String,
    val cancelLabel: String?
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MiniAppScreen(
    pkg: MiniAppPackage,
    /** Your chats, for Chat.share's picker. */
    chats: List<ChatPreview> = emptyList(),
    /** Opened from a song card: the song to show (Alline.on('music'), action "open"). */
    launchSong: JSONObject? = null,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val user = remember { SessionManager.getUser(context) }
    var title by remember { mutableStateOf(pkg.name) }
    var prompt by remember { mutableStateOf<MiniAppPrompt?>(null) }
    var permissionAsk by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    // The UI tree the Mini App builds. Compose renders it — the WebView draws nothing.
    val tree = remember(pkg) { MiniAppTree() }
    val miniAppBackdrop = rememberGlassBackdrop()
    val miniAppScroll = rememberScrollState()
    // The visible area the content scrolls inside — what a `following` header pins to.
    var viewportCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    // Real safe-area insets. Alline already applies these to the content below; they
    // are reported to the Mini App so it can reason about the screen it is on, not so
    // it can pad again.
    val density = LocalDensity.current
    val systemBars = WindowInsets.systemBars
    val insetTop = with(density) { systemBars.getTop(this).toDp().value.toInt() }
    val insetBottom = with(density) { systemBars.getBottom(this).toDp().value.toInt() }

    val dark = AppTheme.dark
    val bg = AppTheme.screenBg
    val scope = rememberCoroutineScope()

    // Read from the live tree, so they appear the moment the Mini App adds one
    // and recompose when their props change.
    val footerNode = findFooter(tree.root)
    val backNode = findBack(tree.root)

    // Which pick is in flight: the request to resolve, and whether it wanted
    // images or video. Held here because the launcher callback has no arguments
    // of its own to carry them in.
    var pending by remember { mutableStateOf<Pair<Int, String>?>(null) }
    // Assigned below, once the bridge exists. The launcher is declared first
    // because the bridge needs to be able to start it.
    var bridgeRef by remember { mutableStateOf<MiniAppBridge?>(null) }
    // Chat.share waiting on the user to pick a chat: (request, text).
    var shareAsk by remember { mutableStateOf<Pair<Int, String>?>(null) }

    val pickLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris: List<android.net.Uri> ->
        val (requestId, kind) = pending ?: return@rememberLauncherForActivityResult
        pending = null
        // An empty list is a cancel, and a cancel is a legitimate answer — the
        // Mini App gets an empty array, never an error it has to special-case.
        bridgeRef?.rememberPicked(uris)
        bridgeRef?.resolvePick(requestId, uris, kind)
    }

    BackHandler { onClose() }

    // Torn down on leave so a Mini App cannot keep running behind other screens.
    DisposableEffect(Unit) {
        onDispose {
            // A preview never outlives the Mini App that started it — and the
            // closing app is no longer told about the player.
            com.alline.chat.miniapp.MiniAppMusic.onState = null
            com.alline.chat.miniapp.MiniAppMusic.stop()
            webView?.let {
                it.evaluateJavascript("window.__allineStop && window.__allineStop()", null)
                it.destroy()
            }
        }
    }

    val bridge = remember(pkg, user) {
        MiniAppBridge(
            context = context.applicationContext,
            pkg = pkg,
            user = user,
            dark = dark,
            insetTop = insetTop,
            insetBottom = insetBottom,
            evaluate = { js -> webView?.post { webView?.evaluateJavascript(js, null) } },
            onTitle = { title = it },
            onPrompt = { prompt = it },
            onPermissionAsk = { id, perm -> permissionAsk = id to perm },
            onPickMedia = { requestId, kind, max ->
                pending = requestId to kind
                pickLauncher.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        if (kind == "video") {
                            androidx.activity.result.contract.ActivityResultContracts
                                .PickVisualMedia.VideoOnly
                        } else {
                            androidx.activity.result.contract.ActivityResultContracts
                                .PickVisualMedia.ImageOnly
                        }
                    )
                )
                // `max` is advisory on Android: PickMultipleVisualMedia fixes its
                // limit at construction, so the extra files are trimmed rather
                // than the picker being rebuilt per call.
                if (max < 1) Unit
            },
            onShare = { requestId, text -> shareAsk = requestId to text },
            scope = scope,
            onClose = onClose
        )
    }

    // The launcher above needs the bridge, and the bridge needs the launcher.
    // One of them has to learn about the other after construction.
    LaunchedEffect(bridge) { bridgeRef = bridge }

    val render = remember(pkg) {
        MiniAppRenderBridge(
            tree = tree,
            onTitle = { title = it },
            onFault = { reason ->
                DebugState.log("MiniApp", "protocol fault: $reason")
                onClose()
            },
            onReady = { sdk ->
                // Refuse a bundle built for an SDK this build cannot render, loudly,
                // rather than drawing three quarters of an interface.
                if (sdk.substringBefore('.') != MiniAppRegistry.SDK_VERSION.substringBefore('.')) {
                    DebugState.log("MiniApp", "SDK mismatch: bundle $sdk, host ${MiniAppRegistry.SDK_VERSION}")
                    onClose()
                } else {
                    webView?.post {
                        webView?.evaluateJavascript(
                            "window.__allineInit && window.__allineInit(${JSONObject.quote(bridge.initJson())})",
                            null
                        )
                        launchSong?.let { song -> showLaunchSong(song) { js -> webView?.evaluateJavascript(js, null) } }
                    }
                }
            },
            invoke = { id, api, args -> bridge.invoke(id, api, args) }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // The layer Mini App glass controls refract. It is a SIBLING BELOW the
        // content, never the content itself — a glass control sampling the layer it
        // lives in is a render-tree cycle and crashes.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(miniAppBackdrop)
                .background(bg)
        )

        Box(modifier = Modifier.fillMaxSize()) {
            // ── The Mini App's UI, in real Compose ──
            //
            // Safe areas are applied HERE, once, for every Mini App. A developer
            // should never think about notches, status bars or gesture handles —
            // exactly the platform detail Alline promised to own.
            CompositionLocalProvider(
                LocalMiniAppBackdrop provides miniAppBackdrop,
                LocalMiniAppScroll provides miniAppScroll,
                // A lambda, not the coordinates themselves: reading it inside
                // onGloballyPositioned gets the latest value without making every
                // consumer recompose when the viewport is first measured.
                LocalMiniAppViewport provides { viewportCoords }
            ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // The viewport a `following` header pins to. It starts at the top of
                // the screen — the same place the overlaying header sits — so pinned
                // section headers slide up to just under the header, exactly like the
                // settings pages behave.
                .onGloballyPositioned { viewportCoords = it }
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(miniAppScroll)
                // Keeps content clear of the keyboard as it rises, so a field a Mini
                // App put near the bottom stays visible while it is being typed into.
                .imePadding()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp)
                // No header to clear any more — just the status bar and the
                // floating back control above the first row. The bottom clearance
                // grows when the Mini App has a tab bar, so its last row is never
                // trapped underneath one.
                // 106dp clears the floating back control, which sits at top=50dp
                // and is 44dp tall. At 74dp the content started 20dp INSIDE it, so
                // the first thing a Mini App drew — usually its title — was printed
                // under the button.
                .padding(top = 106.dp, bottom = if (footerNode != null) 116.dp else 32.dp)
        ) {
            MiniAppContent(
                tree = tree,
                onEvent = { nodeId, event, payload ->
                    val json = JSONObject(payload.mapValues { it.value ?: JSONObject.NULL }).toString()
                    webView?.post {
                        webView?.evaluateJavascript(
                            "window.__allineEvent && window.__allineEvent($nodeId, ${JSONObject.quote(event)}, ${JSONObject.quote(json)})",
                            null
                        )
                    }
                }
            )
        }
        }
        }

            // ── Leaving the Mini App ──
            //
            // Alline no longer draws a header. A Mini App owns its whole canvas,
            // and whether it has a title bar is the developer's call — they can
            // draw one with AllineText(style = "title"), or nothing at all.
            //
            // What stays is the way out: a bare back control, because system back
            // is a gesture people miss and a Mini App must never be a dead end.
            //
            // Unless the Mini App declares its own AllineBackButton, in which case
            // this one steps aside — placing your own should not leave you with
            // two. A corner-placed one is drawn here, over the content; an inline
            // one is drawn by the renderer, where it was added.
            when {
                backNode == null ->
                    MiniAppBackControl(backdrop = miniAppBackdrop, onBack = onClose)

                backNode.props["visible"] != false &&
                    backNode.oneOf("placement", BACK_PLACEMENTS, "inline") == "corner" ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 20.dp, top = 50.dp)
                    ) {
                        MiniAppBackControlContent(backNode) { nodeId, event, payload ->
                            val json = JSONObject(payload.mapValues { it.value ?: JSONObject.NULL }).toString()
                            webView?.post {
                                webView?.evaluateJavascript(
                                    "window.__allineEvent && window.__allineEvent($nodeId, ${JSONObject.quote(event)}, ${JSONObject.quote(json)})",
                                    null
                                )
                            }
                        }
                    }
            }

            // ── The tab bar ──
            //
            // Outside the scrolling column, pinned to the bottom of the screen. A
            // tab bar that scrolls away with the content is not a tab bar — and as
            // flow content inside a verticalScroll it collapsed to zero height,
            // which is exactly why a footer Mini App showed a bar at the TOP and
            // no pages at all.
            footerNode?.let { footer ->
                Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                    MiniAppFooterBar(
                        node = footer,
                        tree = tree,
                        backdrop = miniAppBackdrop,
                        onEvent = { nodeId, event, payload ->
                            val json = JSONObject(payload.mapValues { it.value ?: JSONObject.NULL }).toString()
                            webView?.post {
                                webView?.evaluateJavascript(
                                    "window.__allineEvent && window.__allineEvent($nodeId, ${JSONObject.quote(event)}, ${JSONObject.quote(json)})",
                                    null
                                )
                            }
                        }
                    )
                }
            }
        }

        // ── The sandbox ──
        //
        // Zero-sized and invisible. The WebView is kept ONLY as a hardened JS engine
        // (opaque origin, CSP `default-src 'none'`, no network); it draws nothing.
        AndroidView(
            factory = { ctx ->
                // A page warmed earlier, if there is one: the WebView already
                // exists, the runtime is already parsed, and it is sitting idle
                // waiting for __allineStart(). That is the whole difference
                // between a Mini App appearing at once and a user watching
                // nothing while a browser engine boots.
                val warm = MiniAppWarmup.take(ctx)
                if (warm != null) {
                    // Point the stable holders at THIS app before starting it.
                    warm.native.manifestJson = pkg.manifestJson
                    warm.native.sdkJs = MiniAppWarmup.sdkBundle(ctx)
                    warm.native.appJs = pkg.bundle
                    warm.native.contextJson = bridge.context()
                    warm.render.onReady = { sdk -> render.ready(sdk) }
                    warm.render.onFault = { reason -> render.fault(reason) }
                    warm.render.onPatch = { json -> render.patch(json) }
                    warm.render.onCall = { id, api, args -> render.call(id, api, args) }
                    webView = warm.webView
                    warm.whenReady {
                        warm.webView.evaluateJavascript(
                            "window.__allineStart && window.__allineStart()", null
                        )
                    }
                    warm.webView
                } else {
                    // Cold path, unchanged. Warming can legitimately fail — no
                    // WebView provider, an asset that would not read — and a Mini
                    // App that refuses to open because an optimisation was
                    // unavailable is a far worse bug than a slow one.
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        // Nothing is loaded from disk or over the network: the page
                        // is supplied as a string and the sandbox blocks the rest.
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.domStorageEnabled = false
                        settings.setSupportMultipleWindows(false)
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.mediaPlaybackRequiresUserGesture = true
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)

                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                                // Mini App console output goes to Alline's debug log,
                                // so a developer can see it without a debugger.
                                DebugState.log("MiniApp", "${m.messageLevel()}: ${m.message()} (${m.lineNumber()})")
                                return true
                            }
                        }

                        addJavascriptInterface(bridge, "AllineNative")
                        addJavascriptInterface(render, "AllineRender")
                        loadDataWithBaseURL(null, buildHostPage(ctx), "text/html", "utf-8", null)
                        // The cold page has no separate warm step, so it starts
                        // itself the moment the runtime is up.
                        webView = this
                    }
                }
            },
            modifier = Modifier.size(0.dp)
        )

        // Alline Music's mini player, over the Mini App and above its tab bar.
        com.alline.chat.miniapp.MiniAppNowPlaying(
            backdrop = miniAppBackdrop,
            aboveTabs = com.alline.chat.miniapp.hasFooter(tree.root),
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // Sheets last, so they cover everything — the mini player included.
        CompositionLocalProvider(LocalMiniAppBackdrop provides miniAppBackdrop) {
            com.alline.chat.miniapp.MiniAppModals(tree) { nodeId, event, payload ->
                val json = JSONObject(payload.mapValues { it.value ?: JSONObject.NULL }).toString()
                webView?.post {
                    webView?.evaluateJavascript(
                        "window.__allineEvent && window.__allineEvent($nodeId, ${JSONObject.quote(event)}, ${JSONObject.quote(json)})",
                        null
                    )
                }
            }
        }
    }

    // ── Alline-drawn prompts ────────────────────────────────────────────────
    //
    // UI.alert / UI.confirm are APIs rather than components precisely so they land
    // here: a Mini App must never be able to draw something that looks like an
    // Alline system prompt.
    // Chat.share: Alline's own picker (the Mini App never learns which chats
    // exist or which was picked), then an end-to-end encrypted send. 1:1 chats,
    // like forwarding a message.
    shareAsk?.let { (requestId, text) ->
        ForwardSheet(
            messageText = text,
            chats = chats.filter { !it.isGroup && !it.secret },
            masterBackdrop = miniAppBackdrop,
            onDismiss = {
                shareAsk = null
                bridgeRef?.resolveShare(requestId, false)
            },
            onForwardToChat = { target ->
                shareAsk = null
                scope.launch { bridgeRef?.resolveShare(requestId, miniAppSend(context, user, target.name, text)) }
            },
            onForwardToSelf = {
                shareAsk = null
                scope.launch { bridgeRef?.resolveShare(requestId, miniAppSend(context, user, user?.username ?: "", text)) }
            }
        )
    }

    prompt?.let { p ->
        MiniAppPromptDialog(
            title = p.title ?: pkg.name,
            message = p.message,
            confirmLabel = p.confirmLabel,
            cancelLabel = p.cancelLabel,
            onConfirm = {
                prompt = null
                // UI.alert resolves to null; UI.confirm resolves to the answer.
                bridge.resolve(p.requestId, true, if (p.cancelLabel == null) "null" else "true")
            },
            onCancel = {
                prompt = null
                bridge.resolve(p.requestId, true, if (p.cancelLabel == null) "null" else "false")
            }
        )
    }

    permissionAsk?.let { (_, permission) ->
        val info = MiniAppRegistry.PERMISSIONS[permission]
        MiniAppPromptDialog(
            title = "Allow ${pkg.name} to ${info?.prompt?.replaceFirstChar { it.lowercase() } ?: permission}?",
            message = info?.detail ?: "This Mini App is asking for the \"$permission\" permission.",
            confirmLabel = "Allow",
            cancelLabel = "Don't allow",
            // grant() replays every call parked behind this permission, so the Mini
            // App sees the answer rather than a failure for having asked first.
            onConfirm = { permissionAsk = null; bridge.grant(permission, true) },
            onCancel = { permissionAsk = null; bridge.grant(permission, false) }
        )
    }
}

/**
 * The popup Alline shows on a Mini App's behalf.
 *
 * Same shape and controls as [BlockUserDialog] — deliberately, because a Mini App's
 * prompt must read as Alline speaking, not as the Mini App drawing its own chrome.
 */
@Composable
private fun MiniAppPromptDialog(
    title: String,
    message: String,
    confirmLabel: String,
    cancelLabel: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(36.dp))
                .background(AppTheme.card)
                .padding(horizontal = 24.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            if (message.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = message,
                    color = AppTheme.textSecondary,
                    fontSize = 14.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(22.dp))

            AppPillButton(
                label = confirmLabel,
                bgColor = AppTheme.accent,
                pressedBgColor = AppTheme.accent.copy(alpha = 0.8f),
                textColor = Color.White,
                onClick = onConfirm
            )

            if (cancelLabel != null) {
                Spacer(Modifier.height(10.dp))
                AppPillButton(
                    label = cancelLabel,
                    bgColor = AppTheme.cardAlt,
                    pressedBgColor = Color(0xFFCBCBD1),
                    textColor = AppTheme.accent,
                    onClick = onCancel
                )
            }
        }
    }
}

/**
 * The header Alline draws over every Mini App.
 *
 * Uses [LiquidBackButton] so it follows Personalization exactly like the rest of the
 * app, and carries the status-bar inset itself so the title clears the notch. Sits
 * outside the scrolling content, so it is pinned by construction rather than by
 * chasing the scroll offset.
 */
@Composable
/**
 * The only chrome Alline draws over a Mini App: one back button, floating.
 *
 * No bar, no fade, no title — nothing that competes with what the Mini App drew.
 * It sits above the content rather than reserving a strip of it.
 */
private fun BoxScope.MiniAppBackControl(
    backdrop: com.alline.liquidglass.GlassBackdrop,
    onBack: () -> Unit
) {
    GlassBackButton(
        onClick = onBack,
        backdrop = backdrop,
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(start = 20.dp, top = 50.dp)
    )
}

/** User-facing text for a permission. Mirrors PERMISSIONS in the SDK registry. */
private fun permissionPrompt(permission: String): String = when (permission) {
    "contacts" -> "This Mini App wants to see the names and usernames of people in your contacts."
    "notifications" -> "This Mini App wants to send you notifications."
    "storage" -> "This Mini App wants to store its own data. It cannot read Alline's data or other Mini Apps'."
    "media" -> "This Mini App wants to see photos and videos you pick for it."
    "camera" -> "This Mini App wants to use your camera while you are using it."
    "microphone" -> "This Mini App wants to record audio while you are using it."
    "location" -> "This Mini App wants to see where you are while you are using it."
    "chat" -> "This Mini App wants to work with chats you explicitly pick."
    else -> "This Mini App is asking for the \"$permission\" permission."
}

/**
 * The page the WebView runs: Alline's runtime and stylesheet, and nothing else.
 *
 * Both come from assets rather than the network so a Mini App cannot be served a
 * different runtime than the one shipped in this build.
 */
private fun buildHostPage(context: Context): String {
    val js = context.assets.open("miniapps/alline-runtime.js").bufferedReader().use { it.readText() }
    // No stylesheet and no stage: nothing is drawn in here. The page exists purely to
    // host the sandbox and forward patches to Compose.
    return """<!doctype html>
<html><head><meta charset="utf-8"></head><body>
<script>${js.replace("</script", "<\\/script")}</script>
<!-- The cold path has no separate warm step, so it starts immediately.
     startHeadless() only installs the runtime now; __allineStart() creates the
     guest frame and runs the Mini App. -->
<script>AllineRuntime.startHeadless(); window.__allineStart();</script>
</body></html>"""
}

/**
 * The JS-facing render bridge: patches and calls in, nothing out.
 *
 * Runs on a WebView-owned background thread, so anything touching Compose state hops
 * back through the callbacks the composable supplies. Patch application is safe here
 * because [MiniAppTree] wraps each batch in a Compose snapshot.
 */
private class MiniAppRenderBridge(
    private val tree: MiniAppTree,
    private val onTitle: (String) -> Unit,
    private val onFault: (String) -> Unit,
    private val onReady: (String) -> Unit,
    private val invoke: (Int, String, String) -> Unit
) {
    @JavascriptInterface
    fun ready(sdk: String) = onReady(sdk)

    @JavascriptInterface
    fun fault(reason: String) = onFault(reason)

    @JavascriptInterface
    fun patch(json: String) {
        try {
            tree.apply(JSONArray(json))
        } catch (err: Throwable) {
            // A rejected batch means the guest and the host no longer agree on the
            // tree. Tearing down beats rendering against a model neither believes in.
            onFault(err.message ?: "invalid UI update")
        }
    }

    @JavascriptInterface
    fun call(id: Int, api: String, argsJson: String) = invoke(id, api, argsJson)

    @Suppress("unused")
    fun titleChanged(title: String) = onTitle(title)
}

/**
 * The JavaScript-facing bridge.
 *
 * Every method here runs on a WebView-owned background thread, never the main
 * thread — so anything touching Compose state or the WebView hops back via the
 * callbacks supplied by the composable.
 */
private class MiniAppBridge(
    private val context: Context,
    private val pkg: MiniAppPackage,
    private val user: UserInfo?,
    private val dark: Boolean,
    private val insetTop: Int,
    private val insetBottom: Int,
    private val evaluate: (String) -> Unit,
    private val onTitle: (String) -> Unit,
    private val onPrompt: (MiniAppPrompt) -> Unit,
    private val onPermissionAsk: (Int, String) -> Unit,
    /** Ask the composable to run the system picker. It resolves the request. */
    private val onPickMedia: (Int, String, Int) -> Unit,
    /** Ask the composable to show the chat picker for Chat.share. It resolves the request. */
    private val onShare: (Int, String) -> Unit,
    /** Where network work runs. Owned by the composable so it dies with it. */
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val onClose: () -> Unit
) {
    /** Per-app, per-user storage. A Mini App can never see another's keys. */
    private val store = context.getSharedPreferences(
        "alline_miniapp_${pkg.appId}_${user?.username ?: "anon"}",
        Context.MODE_PRIVATE
    )

    /** Permissions the user has answered this session. */
    private val granted = mutableMapOf<String, Boolean>()

    /** Calls parked while the user answers a permission prompt, replayed after. */
    private val awaitingPermission = mutableMapOf<String, MutableList<Triple<Int, String, String>>>()

    /** Permissions already asked about, so a burst of calls prompts only once. */
    private val askedFor = mutableSetOf<String>()

    private fun fail(requestId: Int, code: String, message: String) = resolve(
        requestId, false,
        JSONObject().apply { put("code", code); put("message", message) }.toString()
    )

    private fun contextMap(): Map<String, Any> = mapOf(
        "platform" to "android",
        "theme" to if (dark) "dark" else "light",
        "language" to java.util.Locale.getDefault().language,
        "insets" to JSONObject(
            mapOf("top" to insetTop, "bottom" to insetBottom, "left" to 0, "right" to 0)
        )
    )

    private val sdkBundle by lazy {
        context.assets.open("miniapps/alline-sdk.js").bufferedReader().use { it.readText() }
    }

    @JavascriptInterface
    fun manifest(): String = pkg.manifestJson

    @JavascriptInterface
    fun sdkBundle(): String = sdkBundle

    @JavascriptInterface
    fun appBundle(): String = pkg.bundle

    @JavascriptInterface
    fun context(): String = JSONObject().apply {
        put("platform", "android")
        put("theme", if (dark) "dark" else "light")
        put("language", java.util.Locale.getDefault().language)
        // Insets are applied by the Compose layer around the WebView, so the page
        // itself starts at zero rather than double-padding.
        put("insets", JSONObject().apply {
            put("top", 0); put("bottom", 0); put("left", 0); put("right", 0)
        })
    }.toString()

    @JavascriptInterface
    fun isGranted(permission: String): Boolean {
        // Never granted unless the APPROVED manifest declared it — a Mini App that
        // did not pass review for a capability does not get it, whatever the user taps.
        if (permission !in pkg.permissions) return false
        return granted[permission] == true
    }

    @JavascriptInterface
    fun requestPermission(requestId: Int, permission: String) {
        if (permission !in pkg.permissions) {
            resolve(requestId, true, "false")
            return
        }
        granted[permission]?.let {
            resolve(requestId, true, it.toString())
            return
        }
        onPermissionAsk(requestId, permission)
    }

    /** The user answered. Record it, then replay everything that was waiting. */
    fun grant(permission: String, allowed: Boolean) {
        granted[permission] = allowed
        val queued = awaitingPermission.remove(permission) ?: return
        for ((id, api, args) in queued) invoke(id, api, args)
    }

    @JavascriptInterface
    fun close() {
        onClose()
    }

    /** Granted permissions + host context, for the guest's init handshake. */
    fun initJson(): String = JSONObject().apply {
        // What the APPROVED manifest asked for. The SDK uses this to tell a
        // missing manifest entry (a developer mistake it can name) apart from a
        // permission the user simply has not been asked about yet — without it,
        // the SDK refuses the call before it arrives and the sheet can never be
        // shown, which made every runtime permission unreachable on Android.
        put("declared", JSONArray(pkg.permissions.toList()))
        put("granted", JSONArray(pkg.permissions.filter { granted[it] == true }))
        put("context", JSONObject(contextMap()))
    }.toString()

    /**
     * Execute an API call. THE SECURITY BOUNDARY.
     *
     * Three independent checks, re-evaluated every single call and never cached in
     * the guest: the API exists in this SDK, the APPROVED manifest declared the
     * permission, and the user grants it right now.
     */
    fun invoke(requestId: Int, api: String, argsJson: String) {
        val args = runCatching { JSONArray(argsJson) }.getOrNull() ?: JSONArray()

        // 1. Does it exist? A missing entry means "no such API", never "no permission".
        if (!MiniAppRegistry.exists(api)) {
            fail(requestId, "unknown_api", "Alline.$api does not exist in SDK ${MiniAppRegistry.SDK_VERSION}.")
            return
        }

        val needed = MiniAppRegistry.permissionFor(api)
        if (needed != null) {
            // 2. Did the approved manifest declare it? A Mini App that never passed
            //    review for a capability does not get it, whatever the user taps.
            if (needed !in pkg.permissions) {
                fail(requestId, "permission_not_declared",
                    "Alline.$api needs the \"$needed\" permission, which this Mini App did not declare.")
                return
            }
            // 3. Does the user grant it right now?
            when (granted[needed]) {
                true -> Unit
                false -> {
                    fail(requestId, "permission_denied", "The user did not allow \"$needed\".")
                    return
                }
                null -> {
                    // Queue the call and ask. Replayed once the user answers, so the
                    // Mini App never sees a spurious failure just for asking first.
                    awaitingPermission.getOrPut(needed) { mutableListOf() }
                        .add(Triple(requestId, api, argsJson))
                    if (askedFor.add(needed)) onPermissionAsk(-1, needed)
                    return
                }
            }
        }

        // UI.alert / UI.confirm resolve only once the user answers, so they are handed
        // to the composable rather than completed inline. Alline draws them — that is
        // why they are APIs and not components a Mini App could imitate.
        if (api == "UI.alert" || api == "UI.confirm") {
            promptFor(requestId, api, args)
            return
        }

        // Waits on the user, exactly like a prompt does.
        if (api == "Media.pickImage" || api == "Media.pickVideo") {
            val max = (args.optJSONObject(0)?.optInt("max") ?: 1).coerceIn(1, 10)
            onPickMedia(requestId, if (api == "Media.pickVideo") "video" else "image", max)
            return
        }

        // Alline.Music (miniapp/MiniAppMusic.kt): the catalogue waits on the
        // network, previews resolve when they end.
        if (api.startsWith("Music.")) {
            music(requestId, api, args)
            return
        }

        // Waits on the user picking a chat, like a prompt.
        if (api == "Chat.share") {
            val content = args.optJSONObject(0)
            // A song goes as a song card (SongShare), built here from a checked
            // song — never from text the Mini App wrote, so it can't forge one.
            val song = SongShare.from(content?.optJSONObject("song"))
            val text = if (song != null) SongShare.encode(song)
                else content?.optString("text").orEmpty().trim().take(4000)
            if (text.isEmpty()) {
                fail(requestId, "failed", "Nothing to share.")
                return
            }
            onShare(requestId, text)
            return
        }

        // Waits on the network. Off the WebView thread, and every failure is
        // reported to the Mini App rather than thrown into a coroutine nobody
        // is watching.
        if (api.startsWith("Shared.") || api == "Media.upload") {
            scope.launch {
                try {
                    val json = networkDispatch(api, args)
                    resolve(requestId, true, json)
                } catch (err: Throwable) {
                    val code = (err as? MiniAppFailure)?.code ?: "failed"
                    val message = err.message ?: "Alline.$api failed."
                    resolve(
                        requestId, false,
                        JSONObject().apply { put("code", code); put("message", message) }.toString()
                    )
                }
            }
            return
        }

        runCatching { dispatch(api, args) }
            .onSuccess { resolve(requestId, true, it) }
            .onFailure { err ->
                resolve(
                    requestId, false,
                    JSONObject().apply {
                        put("code", (err as? MiniAppFailure)?.code ?: "failed")
                        put("message", err.message ?: "Alline.$api failed.")
                    }.toString()
                )
            }
    }

    private fun music(requestId: Int, api: String, args: JSONArray) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        fun failWith(err: Throwable) = resolve(
            requestId, false,
            JSONObject().apply {
                put("code", "failed")
                put("message", err.message ?: "Alline.$api failed.")
            }.toString()
        )
        val music = com.alline.chat.miniapp.MiniAppMusic
        when (api) {
            "Music.search", "Music.lookup", "Music.charts" -> scope.launch {
                try {
                    val json = when (api) {
                        "Music.search" -> music.search(args.optString(0), args.optJSONObject(1))
                        "Music.lookup" -> music.lookup(args.optString(0))
                        else -> music.charts(args.optJSONObject(0))
                    }
                    resolve(requestId, true, json)
                } catch (err: Throwable) {
                    failWith(err)
                }
            }
            "Music.play" -> main.post {
                try {
                    // Every change goes to the app (Alline.on('music')).
                    music.onState = { json -> evaluate("window.__allineMusic && window.__allineMusic(${JSONObject.quote(json)})") }
                    music.play(args.optJSONObject(0), args.optJSONObject(1)) { why -> resolve(requestId, true, JSONObject.quote(why)) }
                } catch (err: Throwable) {
                    failWith(err)
                }
            }
            "Music.stop" -> main.post { resolve(requestId, true, if (music.stop()) "true" else "false") }
            "Music.pause" -> main.post { resolve(requestId, true, if (music.pause()) "true" else "false") }
            "Music.resume" -> main.post { resolve(requestId, true, if (music.resume()) "true" else "false") }
            "Music.next" -> main.post { resolve(requestId, true, if (music.next()) "true" else "false") }
            "Music.previous" -> main.post { resolve(requestId, true, if (music.previous()) "true" else "false") }
            "Music.open" -> main.post {
                try {
                    resolve(requestId, true, if (music.open(context, args.optJSONObject(0))) "true" else "false")
                } catch (err: Throwable) {
                    failWith(err)
                }
            }
            else -> fail(requestId, "unknown_api", "Alline.$api does not exist in SDK ${MiniAppRegistry.SDK_VERSION}.")
        }
    }

    /** Chat.share answered: true if it went to a chat, false if the user backed out. */
    fun resolveShare(requestId: Int, sent: Boolean) = resolve(requestId, true, if (sent) "true" else "false")

    private fun promptFor(requestId: Int, api: String, args: JSONArray) {
        val options = args.optJSONObject(1)
        val confirming = api == "UI.confirm"
        onPrompt(
            MiniAppPrompt(
                requestId = requestId,
                title = options?.optString("title")?.takeIf { it.isNotBlank() },
                message = args.optString(0),
                confirmLabel = options
                    ?.optString(if (confirming) "confirm" else "button")
                    ?.takeIf { it.isNotBlank() } ?: "OK",
                cancelLabel = if (confirming) {
                    options?.optString("cancel")?.takeIf { it.isNotBlank() } ?: "Cancel"
                } else null
            )
        )
    }

    /** Returns the result already encoded as JSON, since that is what crosses back. */
    private fun dispatch(api: String, args: JSONArray): String = when (api) {
        "User.getUserId" -> JSONObject.quote(scopedUserId())
        "User.getUsername" -> JSONObject.quote(user?.username ?: "")
        "User.getDisplayName" -> JSONObject.quote(MyProfileState.nameOr(user?.username ?: ""))
        "User.getAvatar" -> MyProfileState.avatarOr(user?.avatar)?.let { JSONObject.quote(it) } ?: "null"
        "User.getLanguage" -> JSONObject.quote(java.util.Locale.getDefault().language)
        "User.getTheme" -> JSONObject.quote(if (dark) "dark" else "light")

        "Storage.get" -> store.getString(storageKey(args), null) ?: "null"
        "Storage.set" -> {
            val value = if (args.isNull(1)) "null" else jsonValue(args.opt(1))
            if (value.length > MAX_VALUE_BYTES) throw MiniAppFailure("failed", "That value is too large to store.")
            store.edit().putString(storageKey(args), value).apply()
            "null"
        }
        "Storage.remove" -> {
            store.edit().remove(storageKey(args)).apply()
            "null"
        }
        "Storage.keys" -> JSONArray(store.all.keys.toList()).toString()

        "UI.setTitle" -> {
            onTitle(args.optString(0))
            "null"
        }
        "UI.close" -> {
            onClose()
            "null"
        }

        else -> throw MiniAppFailure(
            "failed",
            "Alline.$api is not available on Android yet."
        )
    }

    /**
     * Resolve a media pick into what the Mini App receives.
     *
     * Called by the composable once the user has chosen. Files stay local until
     * Media.upload is called: a picked file is the user's, and shipping it to a
     * server merely because it was picked is not what they agreed to.
     */
    fun resolvePick(requestId: Int, uris: List<android.net.Uri>, kind: String) {
        val out = JSONArray()
        for (uri in uris) {
            val (w, h, duration) = mediaDimensions(uri, kind)
            out.put(JSONObject().apply {
                put("url", uri.toString())
                put("kind", kind)
                put("width", w)
                put("height", h)
                put("size", fileSize(uri))
                put("duration", duration)
                put("poster", JSONObject.NULL)
            })
        }
        resolve(requestId, true, out.toString())
    }

    private fun fileSize(uri: android.net.Uri): Long =
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull()?.takeIf { it >= 0 } ?: 0L

    /** width, height, duration-in-seconds. Zeroes when the file will not describe itself. */
    private fun mediaDimensions(uri: android.net.Uri, kind: String): Triple<Int, Int, Int> =
        runCatching {
            if (kind == "video") {
                android.media.MediaMetadataRetriever().use { r ->
                    r.setDataSource(context, uri)
                    fun meta(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
                    Triple(
                        meta(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                        meta(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT),
                        (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L).let { (it / 1000).toInt() }
                    )
                }
            } else {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, opts)
                }
                Triple(opts.outWidth.coerceAtLeast(0), opts.outHeight.coerceAtLeast(0), 0)
            }
        }.getOrElse { Triple(0, 0, 0) }

    /** Everything that has to touch the network. Runs on IO, never the main thread. */
    private suspend fun networkDispatch(api: String, args: JSONArray): String = when (api) {
        "Media.upload" -> uploadPicked(args.optJSONObject(0))
        "Shared.add" -> {
            val body = JSONObject().put("value", args.opt(1) ?: JSONObject.NULL)
            val res = NetworkModule.miniAppShared("POST", sharedPath(args), body)
            res.optJSONObject("item")?.toString() ?: "null"
        }
        "Shared.list" -> {
            val opts = args.optJSONObject(1)
            val limit = (opts?.optInt("limit") ?: 50).coerceIn(1, 100)
            val offset = (opts?.optInt("offset") ?: 0).coerceAtLeast(0)
            val res = NetworkModule.miniAppShared("GET", "${sharedPath(args)}?limit=$limit&offset=$offset", null)
            (res.optJSONArray("items") ?: JSONArray()).toString()
        }
        "Shared.remove" -> {
            val id = args.optString(1).take(64)
            val res = NetworkModule.miniAppShared("DELETE", "${sharedPath(args)}/$id", null)
            if (res.optBoolean("removed")) "true" else "false"
        }
        else -> throw MiniAppFailure("failed", "Alline.$api is not available on Android yet.")
    }

    private fun sharedPath(args: JSONArray): String {
        val collection = args.optString(0)
        if (!Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$").matches(collection)) {
            throw MiniAppFailure("failed", "\"$collection\" is not a valid collection name.")
        }
        // appId rather than a slug: the runtime package knows its appId, and the
        // store slug is a catalog concern that never reaches this layer.
        return "/miniapps/${pkg.appId}/shared/$collection"
    }

    /**
     * Upload a picked file and hand back a durable Alline URL.
     *
     * Goes through NetworkModule's own upload path, so it inherits encryption at
     * rest, the 18+ classification and the turbo route rather than opening a
     * second, unmoderated way into the same storage.
     */
    private suspend fun uploadPicked(picked: JSONObject?): String {
        val file = picked ?: throw MiniAppFailure("failed", "Nothing to upload.")
        val raw = file.optString("url").orEmpty()
        if (raw.isBlank()) throw MiniAppFailure("failed", "Nothing to upload.")
        // Only a file the user actually picked this session. Without this a Mini
        // App could name any content:// URI and have Alline read it with Alline's
        // permissions and upload it to the Mini App's own feed.
        if (!pickedUris.contains(raw)) {
            throw MiniAppFailure("failed", "Upload only accepts a file from pickImage or pickVideo.")
        }
        val uri = android.net.Uri.parse(raw)
        val kind = file.optString("kind").ifBlank { "image" }
        val bytes = withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        } ?: throw MiniAppFailure("failed", "That file could not be read.")

        val mime = context.contentResolver.getType(uri)
            ?: if (kind == "video") "video/mp4" else "image/jpeg"
        val url = if (kind == "video") {
            NetworkModule.uploadVideo(bytes, mime)
        } else {
            NetworkModule.uploadImage(bytes, mime)
        } ?: throw MiniAppFailure("failed", "The upload failed.")
        val absolute = if (url.startsWith("/")) NetworkModule.getServerUrl().trimEnd('/') + url else url

        return JSONObject(file.toString()).apply { put("url", absolute) }.toString()
    }

    /** Uris this session's picker actually returned — the allow-list for upload. */
    private val pickedUris = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun rememberPicked(uris: List<android.net.Uri>) {
        for (u in uris) pickedUris.add(u.toString())
    }

    private fun storageKey(args: JSONArray): String = args.optString(0).take(256)

    /** Per-Mini-App scoped id: the same person is a different id in a different Mini
     *  App, so two developers cannot correlate their users. */
    private fun scopedUserId(): String {
        val raw = "${pkg.appId}|${user?.username ?: "anon"}"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    private fun jsonValue(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is String -> JSONObject.quote(v)
        is JSONObject, is JSONArray -> v.toString()
        else -> v.toString()
    }

    /** Send a result back into the page. Always hops to the main thread. */
    fun resolve(requestId: Int, ok: Boolean, json: String) {
        // Handed over as JSON TEXT: __allineResolve parses it once. Parsing here too
        // turned a string result ("stopped") back into bare text, which the second
        // parse then threw on.
        val payload = JSONObject.quote(json)
        evaluate("window.__allineResolve && window.__allineResolve($requestId, $ok, $payload)")
    }

    companion object {
        private const val MAX_VALUE_BYTES = 256 * 1024
        private const val MAX_UPLOAD_BYTES = 64 * 1024 * 1024
    }
}

/** Failure carrying a protocol error code the Mini App can branch on. */
private class MiniAppFailure(val code: String, message: String) : RuntimeException(message)

/**
 * Send a Mini App's shared text to [to], end-to-end encrypted like any message
 * (SecureSend: never plaintext). True if it went out.
 */
private suspend fun miniAppSend(context: Context, me: UserInfo?, to: String, text: String): Boolean {
    if (me == null || to.isBlank()) return false
    val s = NetworkModule.getSocket(me.id, me.username)
    if (s == null || !s.connected()) {
        android.widget.Toast.makeText(context, "Not connected — couldn't share", android.widget.Toast.LENGTH_SHORT).show()
        return false
    }
    return when (val r = SecureSend.sealDirect(context, me.username, to, text, false)) {
        is SecureSend.Result.Ok -> {
            s.emit("send_message", JSONObject().apply {
                put("sender", me.username)
                put("recipient", to)
                put("text", r.wire)
            })
            android.widget.Toast.makeText(context, "Sent to ${ContactStore.displayName(to)}", android.widget.Toast.LENGTH_SHORT).show()
            true
        }
        is SecureSend.Result.Refused -> {
            android.widget.Toast.makeText(context, SecureSend.message(r.reason), android.widget.Toast.LENGTH_LONG).show()
            false
        }
    }
}

/**
 * Opened from a song card: tell the Mini App to show the song, and let it
 * follow the player from now on. If that song is already playing (it was
 * started from the card), the real state goes; otherwise index -1, nothing
 * playing — the SDK's "show this song" (AllineMusicState.action).
 */
private fun showLaunchSong(song: JSONObject, evaluate: (String) -> Unit) {
    val music = com.alline.chat.miniapp.MiniAppMusic
    music.onState = { json -> evaluate("window.__allineMusic && window.__allineMusic(${JSONObject.quote(json)})") }
    val st = music.state
    val playingIt = st.song?.optString("id") == song.optString("id")
    val state = JSONObject().apply {
        put("song", if (playingIt) st.song else song)
        put("playing", playingIt && st.playing)
        put("index", if (playingIt) st.index else -1)
        put("count", if (playingIt) st.queue.size else 0)
        put("action", "open")
    }
    evaluate("window.__allineMusic && window.__allineMusic(${JSONObject.quote(state.toString())})")
}
