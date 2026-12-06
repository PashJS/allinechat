package com.alline.chat

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.Request

/**
 * What the server says the newest build is (GET /version?channel=…).
 *
 * The legacy fields (downloadUrl, sha256) are what Alline 3.x reads, so one
 * file serves old and new clients alike.
 */
@Serializable
data class VersionInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String? = null,
    val sha256: String? = null,
    val mandatory: Boolean = false,
    /** "Tide" — the release's name, shown as "Alline 4 Tide". */
    val codename: String? = null,
    /** Bytes, for "38 MB" before the download starts. */
    val size: Long = 0,
    /** SHA-256 of the APK's signing certificate, lowercase hex. */
    val signer: String? = null,
    val minSdk: Int = 0,
    /** From the btw beta feed: only offered because this account joined a beta. */
    val beta: Boolean = false,
)

/**
 * Alline's software update — the whole flow, start to finish.
 *
 * Why it never ends in Android's "App not installed":
 *
 *  1. **One channel per signing key.** Release builds read the stable channel,
 *     debug builds the dev channel, and the server keeps them apart — so a
 *     phone is only ever offered an APK signed with its own key. A signer
 *     mismatch is the classic cause of that popup.
 *  2. **Nothing unverified reaches the installer.** The download's SHA-256 is
 *     checked, then the APK itself is opened: same package, higher version,
 *     same signing certificate. Any mismatch is an Alline message, and the
 *     file is deleted.
 *  3. **The session installer, not "open this APK".** PackageInstaller reports
 *     its result back to us, so a failure is explained here instead of in a
 *     system dialog. On Android 12+ it asks for no confirmation once Alline is
 *     the app's installer of record, which it becomes after its first
 *     self-update.
 */
object AppUpdates {
    private const val TAG = "Update"
    private const val PREFS = "alline_updates"
    private const val AUTO_CHECK_MS = 6 * 60 * 60 * 1000L     // a launch checks at most every 6 h
    private const val REMIND_MS = 24 * 60 * 60 * 1000L        // "Later" re-asks after a day
    const val ACTION_INSTALL_STATUS = "com.alline.chat.UPDATE_INSTALL_STATUS"

    enum class Phase { Idle, Checking, UpToDate, Available, Downloading, Verifying, NeedsPermission, Installing, Failed }

    var phase by mutableStateOf(Phase.Idle); private set
    var info by mutableStateOf<VersionInfo?>(null); private set
    var progress by mutableFloatStateOf(0f); private set
    var downloadedBytes by mutableLongStateOf(0L); private set
    var error by mutableStateOf<String?>(null); private set
    var lastChecked by mutableLongStateOf(0L); private set
    /** True while the "Update available" sheet should be on screen. */
    var sheetVisible by mutableStateOf(false)
    /** A confirmation Android needs the user to see (first self-update only). */
    var pendingConfirm by mutableStateOf<Intent?>(null)
    /** Settings → App Update → Automatic Updates. On by default: Alline updates itself. */
    var autoUpdate by mutableStateOf(true); private set
    /** Set on the first launch after an update — drives the "What's new" sheet. */
    var justUpdatedFrom by mutableStateOf<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var verifiedApk: File? = null

    /** An update this phone can install exists — the Settings badge reads this. */
    val hasUpdate: Boolean get() = info != null && phase !in setOf(Phase.Idle, Phase.Checking, Phase.UpToDate)

    // Only release builds carry the release key; debug AND fast builds are
    // debug-signed and can only take updates from the dev channel.
    val channel: String get() = if (BuildConfig.BUILD_TYPE == "release") "stable" else "dev"

    /** "Alline 4.1 Tide" ("Alline 4 Tide" for 4.0), or "Alline 4.1" without a name. */
    fun displayName(v: VersionInfo): String = displayName(v.versionName, v.codename)
    fun displayName(versionName: String, codename: String?): String {
        val n = versionName.removeSuffix(".0")
        return if (!codename.isNullOrBlank()) "Alline $n $codename" else "Alline $n"
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Call once per launch: notices an update that just landed, then checks if due. */
    fun onLaunch(context: Context) {
        val p = prefs(context)
        lastChecked = p.getLong("lastChecked", 0L)
        autoUpdate = p.getBoolean("auto", true)
        val lastRun = p.getInt("lastRunCode", 0)
        if (lastRun != 0 && lastRun < BuildConfig.VERSION_CODE) {
            justUpdatedFrom = p.getString("lastRunName", null)
            // The installed APK did its job.
            File(context.filesDir, "updates").deleteRecursively()
        }
        p.edit().putInt("lastRunCode", BuildConfig.VERSION_CODE).putString("lastRunName", BuildConfig.VERSION_NAME).apply()
        if (System.currentTimeMillis() - lastChecked > AUTO_CHECK_MS) check(context, manual = false)
    }

    /** Ask the server. `manual` is the "Check for updates" button: it always runs and always reports. */
    fun check(context: Context, manual: Boolean) {
        if (phase in setOf(Phase.Checking, Phase.Downloading, Phase.Verifying, Phase.Installing)) return
        val app = context.applicationContext
        phase = Phase.Checking
        error = null
        scope.launch {
            val latest = fetch()
            val now = System.currentTimeMillis()
            prefs(app).edit().putLong("lastChecked", now).apply()
            withContext(Dispatchers.Main) {
                lastChecked = now
                if (latest == null) {
                    if (manual) { error = "Couldn't reach Alline. Check your connection and try again."; phase = Phase.Failed }
                    else phase = Phase.Idle
                    return@withContext
                }
                if (!offerable(latest)) { info = null; phase = if (manual) Phase.UpToDate else Phase.Idle; return@withContext }
                info = latest
                phase = Phase.Available
                // Automatic Updates: get on with it, quietly. The sheet only
                // appears if Android needs a permission or something fails.
                if (autoUpdate && !manual) {
                    sheetVisible = false
                    downloadAndInstall(app, quiet = true)
                    return@withContext
                }
                // The sheet shows once per version, then again a day after "Later".
                val p = prefs(app)
                val laterCode = p.getInt("laterCode", 0)
                val laterAt = p.getLong("laterAt", 0L)
                sheetVisible = manual || laterCode != latest.versionCode || now - laterAt > REMIND_MS
                // Already downloaded and verified on an earlier run? Skip straight to it.
                val ready = apkFile(app, latest)
                if (ready.exists() && sha256(ready).equals(latest.sha256 ?: "", ignoreCase = true)) verifiedApk = ready
                DebugState.log(TAG, "available ${latest.versionName} (${latest.versionCode}) on $channel")
            }
        }
    }

    fun setAuto(context: Context, on: Boolean) {
        autoUpdate = on
        prefs(context).edit().putBoolean("auto", on).apply()
    }

    /** "Later": hide the sheet for a day. The badge stays. */
    fun later(context: Context) {
        val v = info ?: return
        prefs(context).edit().putInt("laterCode", v.versionCode).putLong("laterAt", System.currentTimeMillis()).apply()
        sheetVisible = false
    }

    private fun offerable(v: VersionInfo): Boolean =
        v.versionCode > BuildConfig.VERSION_CODE && (v.minSdk == 0 || Build.VERSION.SDK_INT >= v.minSdk)

    private suspend fun fetch(): VersionInfo? = try {
        val base = NetworkModule.getServerUrl()
        // The session tells the server this person joined a beta on btw, which
        // is what unlocks the beta feed. Without it, betas never arrived.
        val r: HttpResponse = NetworkModule.ktorClient.get("$base/version?channel=$channel&code=${BuildConfig.VERSION_CODE}") {
            NetworkModule.getAuthToken()?.let { header(io.ktor.http.HttpHeaders.Authorization, "Bearer $it") }
        }
        if (r.status.isSuccess()) Json { ignoreUnknownKeys = true }.decodeFromString(VersionInfo.serializer(), r.bodyAsText())
        else { DebugState.log(TAG, "check http=${r.status.value}"); null }
    } catch (e: Exception) {
        DebugState.log(TAG, "check error: ${e.message}"); null
    }

    private fun apkFile(c: Context, v: VersionInfo) =
        File(File(c.filesDir, "updates").apply { mkdirs() }, "alline-${v.versionCode}.apk")

    /** "Download now" — download, verify, install, without stopping in between. */
    fun downloadAndInstall(context: Context, quiet: Boolean = false) {
        val v = info ?: return
        val app = context.applicationContext
        if (!quiet) sheetVisible = true
        verifiedApk?.let { if (it.exists()) { install(app, it); return } }
        if (job?.isActive == true) return
        phase = Phase.Downloading
        progress = 0f
        downloadedBytes = 0L
        error = null
        job = scope.launch {
            val file = apkFile(app, v)
            val ok = download(v, file)
            if (!ok) { fail(app, "The download didn't finish. Check your connection and try again."); return@launch }
            withContext(Dispatchers.Main) { phase = Phase.Verifying }
            val problem = runCatching { verify(app, v, file) }.getOrElse { "The downloaded update could not be checked. Try again." }
            if (problem != null) { file.delete(); fail(app, problem); return@launch }
            verifiedApk = file
            withContext(Dispatchers.Main) { install(app, file) }
        }
    }

    /**
     * Stream the APK straight to disk, hashing as it goes. It never holds the
     * file in memory: Ktor's `get()` buffers the whole body, which is a 190 MB
     * allocation for a full build — that OutOfMemoryError crashed 4.0. It also
     * goes around the shared Ktor client's 15 s request timeout, which a large
     * download on a slow connection would always hit. Only a stalled connection
     * (no bytes for 30 s) gives up.
     */
    private suspend fun download(v: VersionInfo, out: File): Boolean {
        val part = File(out.parentFile, out.name + ".part")
        return try {
            val client = NetworkModule.sharedOkHttp.newBuilder()
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
            client.newCall(Request.Builder().url(v.downloadUrl).build()).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body == null) {
                    DebugState.log(TAG, "download http=${r.code}"); return false
                }
                val total = body.contentLength().takeIf { it > 0 } ?: v.size
                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(64 * 1024)
                var read = 0L
                var shown = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { os ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            os.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            read += n
                            // Repaint every ~512 KB, not every chunk.
                            if (read - shown >= 512 * 1024 || read == total) {
                                shown = read
                                val p = if (total > 0) (read.toFloat() / total).coerceIn(0f, 1f) else 0f
                                withContext(Dispatchers.Main) { downloadedBytes = read; progress = p }
                            }
                        }
                    }
                }
                val got = digest.digest().joinToString("") { "%02x".format(it) }
                val want = v.sha256.orEmpty()
                if (want.isNotEmpty() && !got.equals(want, ignoreCase = true)) {
                    DebugState.log(TAG, "sha256 mismatch got=$got want=$want"); part.delete(); false
                } else {
                    out.delete()
                    part.renameTo(out)
                }
            }
        } catch (t: Throwable) {
            // Never let an update take the app down — not even an Error.
            if (t is kotlinx.coroutines.CancellationException) throw t
            DebugState.log(TAG, "download error: ${t.javaClass.simpleName}: ${t.message}")
            part.delete(); false
        }
    }

    /**
     * Open the APK before the installer does. Returns why it must not be
     * installed, or null if it is exactly the update we expect.
     */
    private fun verify(c: Context, v: VersionInfo, apk: File): String? {
        val pm = c.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                    else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: return "The downloaded update is damaged. Try again."
        if (archive.packageName != c.packageName) return "That download isn't Alline. It wasn't installed."
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else @Suppress("DEPRECATION") archive.versionCode.toLong()
        if (code <= BuildConfig.VERSION_CODE) return "That download isn't newer than the Alline you have."
        val mine = signers(pm.getPackageInfo(c.packageName, flags))
        val theirs = signers(archive)
        // Some Android versions don't read certificates from an uninstalled
        // archive; the session installer still refuses a mismatch, and its
        // refusal is reported below. When both are known, they must match.
        if (mine.isNotEmpty() && theirs.isNotEmpty() && mine.intersect(theirs).isEmpty()) {
            return "This update is signed for a different build of Alline, so Android would refuse it. " +
                "Install Alline from allinechat.com once to switch."
        }
        return null
    }

    private fun signers(p: PackageInfo): Set<String> {
        val certs = if (Build.VERSION.SDK_INT >= 28) {
            val s = p.signingInfo ?: return emptySet()
            if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory
        } else @Suppress("DEPRECATION") p.signatures
        return (certs ?: return emptySet()).map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun install(c: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !c.packageManager.canRequestPackageInstalls()) {
            phase = Phase.NeedsPermission
            sheetVisible = true
            return
        }
        phase = Phase.Installing
        scope.launch {
            try {
                val installer = c.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(c.packageName)
                    setSize(apk.length())
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { s ->
                    s.openWrite("alline.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        s.fsync(out)
                    }
                    val intent = Intent(c, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(PendingIntent.getBroadcast(c, id, intent, flags).intentSender)
                }
                DebugState.log(TAG, "session $id committed")
            } catch (e: Exception) {
                DebugState.log(TAG, "install error: ${e.message}")
                fail(c, "Android couldn't start the installation (${e.message}). Try again.")
            }
        }
    }

    /** Back from "Allow from this source" in system settings. */
    fun onResume(context: Context) {
        if (phase == Phase.NeedsPermission && Build.VERSION.SDK_INT >= 26 &&
            context.packageManager.canRequestPackageInstalls()) {
            verifiedApk?.let { install(context.applicationContext, it) }
        }
    }

    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { DebugState.log(TAG, "settings: ${e.message}") }
    }

    /** From [UpdateInstallReceiver]. Success never arrives here: Android replaces the process. */
    fun onInstallStatus(c: Context, status: Int, message: String?, confirm: Intent?) {
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> { pendingConfirm = confirm; phase = Phase.Installing }
            PackageInstaller.STATUS_SUCCESS -> phase = Phase.Installing
            PackageInstaller.STATUS_FAILURE_ABORTED -> { phase = Phase.Available; error = "The installation was cancelled. Your download is kept." }
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                fail(c, "Android refused the update because it's signed differently from the Alline you have. " +
                    "Install Alline from allinechat.com once to switch.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> fail(c, "There isn't enough free storage to install the update.")
            PackageInstaller.STATUS_FAILURE_INVALID -> { verifiedApk?.delete(); verifiedApk = null; fail(c, "The update file was damaged. Download it again.") }
            else -> fail(c, "Android couldn't install the update" + (message?.let { " ($it)" } ?: "") + ".")
        }
        DebugState.log(TAG, "install status=$status ${message ?: ""}")
    }

    private fun fail(c: Context, why: String) {
        scope.launch(Dispatchers.Main) { error = why; phase = Phase.Failed; sheetVisible = true }
    }

    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input -> val b = ByteArray(64 * 1024); while (true) { val n = input.read(b); if (n <= 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Where PackageInstaller reports how an update install went. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AppUpdates.ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        @Suppress("DEPRECATION")
        val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                      else intent.getParcelableExtra(Intent.EXTRA_INTENT)
        AppUpdates.onInstallStatus(context.applicationContext, status, message, confirm)
    }
}
