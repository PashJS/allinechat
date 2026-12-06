package com.alline.chat.miniapp

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.alline.chat.DebugState

/**
 * A WebView with Alline's Mini App runtime already loaded, waiting.
 *
 * ── Why ──────────────────────────────────────────────────────────────────────
 * Opening a Mini App used to pay for all of this at the moment the user tapped:
 *
 *   1. constructing a WebView — the first one in a process spawns a renderer,
 *      which is by far the largest single cost;
 *   2. reading ~70KB of runtime JavaScript off disk, on the main thread, inside
 *      a Compose composition;
 *   3. parsing and evaluating it;
 *   4. only then creating the guest frame and starting the app.
 *
 * Steps 1–3 have nothing to do with WHICH Mini App is being opened, so they are
 * done ahead of time. What remains at tap time is one `__allineStart()` call.
 *
 * ── The interface problem ────────────────────────────────────────────────────
 * `addJavascriptInterface` only affects pages loaded AFTER it is called, so the
 * per-app bridges cannot simply be attached to an already-warm page. Instead a
 * stable pair of holders is attached at warm time and re-pointed at the real
 * bridges when an app is launched. Every JS-visible method forwards; before a
 * launch they forward to nothing, which is correct — nothing has started.
 *
 * ── Reuse and isolation ──────────────────────────────────────────────────────
 * A warm WebView is handed out ONCE and a fresh one is warmed behind it. No two
 * Mini Apps ever share a page, so no residue can cross between them, and the
 * only code that ever runs in this page is Alline's own runtime — guest code
 * lives in a sandboxed iframe the runtime creates.
 */
object MiniAppWarmup {

    /** Forwards `AllineNative` calls to whichever bridge is currently running. */
    class NativeHolder {
        @Volatile var target: Any? = null
        @Volatile var manifestJson: String = "{}"
        @Volatile var sdkJs: String = ""
        @Volatile var appJs: String = ""
        @Volatile var contextJson: String = "{}"
        @Volatile var onCall: ((Int, String, String) -> Unit)? = null

        @Volatile var onPageReady: (() -> Unit)? = null

        @JavascriptInterface fun manifest(): String = manifestJson
        @JavascriptInterface fun sdkBundle(): String = sdkJs
        @JavascriptInterface fun appBundle(): String = appJs
        @JavascriptInterface fun context(): String = contextJson

        /**
         * The host PAGE has finished evaluating the runtime.
         *
         * Distinct from AllineRender.ready, which is the GUEST reporting itself
         * — that only happens once a Mini App has been started, and is far too
         * late to tell us the page is warm.
         */
        @JavascriptInterface fun pageReady() { onPageReady?.invoke() }
    }

    /** Forwards `AllineRender` calls the same way. */
    class RenderHolder {
        @Volatile var onReady: ((String) -> Unit)? = null
        @Volatile var onFault: ((String) -> Unit)? = null
        @Volatile var onPatch: ((String) -> Unit)? = null
        @Volatile var onCall: ((Int, String, String) -> Unit)? = null

        @JavascriptInterface fun ready(sdk: String) { onReady?.invoke(sdk) }
        @JavascriptInterface fun fault(reason: String) { onFault?.invoke(reason) }
        @JavascriptInterface fun patch(json: String) { onPatch?.invoke(json) }
        @JavascriptInterface fun call(id: Int, api: String, argsJson: String) {
            onCall?.invoke(id, api, argsJson)
        }
    }

    class Warm(
        val webView: WebView,
        val native: NativeHolder,
        val render: RenderHolder
    ) {
        /** True once the host page has finished evaluating the runtime. */
        @Volatile var pageReady = false
        /** Work waiting on that, so a launch never races the warm-up it beat. */
        @Volatile var pending: (() -> Unit)? = null

        /** Run now if the page is up, otherwise as soon as it is. */
        fun whenReady(block: () -> Unit) {
            if (pageReady) block() else pending = block
        }
    }

    private var warm: Warm? = null

    /** The runtime JS, read once. It is identical for every Mini App. */
    @Volatile private var runtimeJs: String? = null
    @Volatile private var sdkJs: String? = null

    /**
     * Read both bundles off disk. Safe to call from a background thread, and
     * cheap after the first time.
     */
    fun preloadAssets(context: Context) {
        if (runtimeJs == null) {
            runtimeJs = runCatching {
                context.assets.open("miniapps/alline-runtime.js").bufferedReader().use { it.readText() }
            }.getOrNull()
        }
        if (sdkJs == null) {
            sdkJs = runCatching {
                context.assets.open("miniapps/alline-sdk.js").bufferedReader().use { it.readText() }
            }.getOrNull()
        }
    }

    fun sdkBundle(context: Context): String {
        preloadAssets(context)
        return sdkJs.orEmpty()
    }

    /**
     * Build and load a warm page. Must run on the main thread — WebView requires
     * it — and returns immediately; the page finishes loading in the background.
     */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun prewarm(context: Context) {
        if (warm != null) return
        val app = context.applicationContext
        preloadAssets(app)
        val runtime = runtimeJs ?: return

        val native = NativeHolder()
        val render = RenderHolder()
        val web = WebView(app).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.mediaPlaybackRequiresUserGesture = true
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    DebugState.log("MiniApp", "${m.messageLevel()}: ${m.message()} (${m.lineNumber()})")
                    return true
                }
            }
            addJavascriptInterface(native, "AllineNative")
            addJavascriptInterface(render, "AllineRender")
        }

        val holder = Warm(web, native, render)
        // The page reports its own readiness rather than the host inferring it
        // from onPageFinished. RenderHolder.onReady is deliberately left alone:
        // it belongs to whichever Mini App runs here.
        native.onPageReady = {
            holder.pageReady = true
            val queued = holder.pending
            holder.pending = null
            // Hop to the main thread — this arrives on a WebView-owned thread and
            // the work it releases touches Compose state and the WebView itself.
            if (queued != null) web.post(queued)
        }

        web.loadDataWithBaseURL(null, hostPage(runtime), "text/html", "utf-8", null)
        warm = holder
    }

    /**
     * Take the warm page, if there is one, and immediately start warming another
     * so the NEXT launch is instant too.
     */
    fun take(context: Context): Warm? {
        val taken = warm
        warm = null
        // Only bother warming a replacement if one was actually used; otherwise
        // this would build a WebView for a user who may never open a Mini App.
        if (taken != null) prewarm(context)
        return taken
    }

    /**
     * The page the WebView runs: Alline's runtime and nothing else.
     *
     * From assets rather than the network, so a Mini App can never be served a
     * different runtime than the one shipped in this build. Note there is no
     * `startHeadless()` call here any more — the runtime installs itself and
     * waits for `__allineStart()`.
     */
    private fun hostPage(runtime: String): String = """<!doctype html>
<html><head><meta charset="utf-8"></head><body>
<script>${runtime.replace("</script", "<\\/script")}</script>
<script>AllineRuntime.startHeadless(); AllineNative.pageReady();</script>
</body></html>"""
}
