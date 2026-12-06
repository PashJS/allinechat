package com.alline.chat

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Singleton holding debug-mode state and a bounded log buffer. Backed by SharedPreferences
 * so the toggle persists across app restarts. The log buffer is a SnapshotStateList so the
 * overlay recomposes as new lines arrive.
 */
object DebugState {
    private const val PREF = "alline_debug"
    private const val KEY_ENABLED = "debug_enabled"
    // Bigger ring so "SEND TO FILE" exports a usable amount of history. 500 lines is
    // ~50 KB of text — fine in memory, and enough context to debug a session.
    private const val MAX_LOGS = 500

    var isDebug by mutableStateOf(false)
        private set

    val logs = mutableStateListOf<String>()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun load(context: Context) {
        isDebug = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun set(context: Context, enabled: Boolean) {
        isDebug = enabled
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) log("Debug", "Debug mode enabled")
    }

    /** Logs to logcat AND appends a line to the on-screen overlay buffer. Safe from any thread. */
    fun log(tag: String, msg: String) {
        android.util.Log.d(tag, msg)
        val line = "${timeFormat.format(Date())}  $tag  $msg"
        // SnapshotStateList mutations need to happen on the main thread (or at least
        // serialized against composition reads). Posting is the simplest correct option.
        mainHandler.post {
            if (logs.size >= MAX_LOGS) logs.removeAt(0)
            logs.add(line)
        }
    }

    /**
     * Try a list of common host addresses for MAMP's PHP receiver at
     * `/allinechat/debug/upload-log.php`. `10.0.2.2` is the Android emulator's
     * loopback to the host machine; the other addresses cover the case where
     * the dev is testing on a physical device on the same Wi-Fi as MAMP.
     */
    private val projectReceiverHosts = listOf(
        "http://10.0.2.2",          // Android emulator → host
        "http://localhost",         // Adoptable by USB reverse-proxy (`adb reverse`)
        "http://127.0.0.1"
    )

    /**
     * Dump the entire log buffer to a `.txt` file. The work runs on a worker
     * thread (so the button tap never blocks the UI) and the result is posted
     * back via `onResult` on the main thread.
     *
     * Two destinations, tried in order:
     *   1. POST to the PHP receiver at `<host>/allinechat/debug/upload-log.php`.
     *      The file lands at `c:\MAMP\htdocs\allinechat\debug\logs\<file>.txt`,
     *      directly in the project tree — readable with the `Read` tool.
     *   2. Local fallback to `Downloads/AllineChat/<file>.txt` when no MAMP host
     *      answers (real device off Wi-Fi, MAMP not running, etc.).
     */
    fun saveLogs(context: Context, onResult: (String?) -> Unit) {
        val snapshot = logs.toList()
        if (snapshot.isEmpty()) {
            onResult(null)
            return
        }
        val filename = "alline-debug-${
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        }.txt"
        val content = buildString {
            appendLine("Alline Chat — debug log dump")
            appendLine("when: ${Date()}")
            appendLine("lines: ${snapshot.size}")
            appendLine("----")
            snapshot.forEach { appendLine(it) }
        }
        Thread({
            val result = runCatching {
                postToProject(content) ?: saveToDownloads(context, filename, content)
            }.getOrElse { e ->
                log("Debug", "saveLogs failed: ${e.message}")
                null
            }
            mainHandler.post { onResult(result) }
        }, "debug-log-save").start()
    }

    /**
     * Synchronous HttpURLConnection POST to MAMP. Runs on the caller's thread
     * (which `saveLogs` ensures is a background worker). Returns the server-
     * reported relative path on the first host that accepts the upload, or null
     * if every candidate host times out or rejects.
     */
    private fun postToProject(content: String): String? {
        val bytes = content.toByteArray(Charsets.UTF_8)
        for (host in projectReceiverHosts) {
            val urlStr = "$host/allinechat/debug/upload-log.php"
            try {
                val url = java.net.URL(urlStr)
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 1500
                    readTimeout = 4000
                    setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                }
                try {
                    conn.outputStream.use { it.write(bytes) }
                    if (conn.responseCode in 200..299) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val match = "\"path\"\\s*:\\s*\"([^\"]+)\"".toRegex().find(body)
                        val path = match?.groupValues?.get(1)
                            ?: "(saved to project, no path returned)"
                        return "project: $path"
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                // Try next host.
            }
        }
        return null
    }

    /** Fallback writer for when no MAMP host is reachable. */
    private fun saveToDownloads(context: Context, filename: String, content: String): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, filename)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/AllineChat")
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: return null
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                "Downloads/AllineChat/$filename"
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "AllineChat"
                ).apply { mkdirs() }
                val file = File(dir, filename)
                file.writeText(content, Charsets.UTF_8)
                android.media.MediaScannerConnection.scanFile(
                    context, arrayOf(file.absolutePath), arrayOf("text/plain"), null
                )
                file.absolutePath
            }
        } catch (e: Exception) {
            log("Debug", "saveToDownloads failed: ${e.message}")
            null
        }
    }
}

/** Counts frames over rolling 500ms windows. Returns the latest measurement. */
@Composable
fun rememberFps(): Float {
    var fps by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var frameCount = 0
        var windowStartNs = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { ns ->
                if (windowStartNs == 0L) {
                    windowStartNs = ns
                    return@withFrameNanos
                }
                frameCount++
                val elapsed = ns - windowStartNs
                if (elapsed >= 500_000_000L) {
                    fps = frameCount * 1_000_000_000f / elapsed
                    frameCount = 0
                    windowStartNs = ns
                }
            }
        }
    }
    return fps
}

@Composable
fun DebugOverlay() {
    val fps = rememberFps()
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 8.dp, end = 8.dp),
        contentAlignment = Alignment.TopEnd
    ) {
        Column(horizontalAlignment = Alignment.End) {
            // FPS pill — coloured by health: red < 30, yellow < 50, green ≥ 50.
            val fpsColor = when {
                fps < 30f -> Color(0xFFFF453A)
                fps < 50f -> Color(0xFFFFD60A)
                else -> Color(0xFF30D158)
            }
            Box(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${fps.toInt()} fps",
                    color = fpsColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(6.dp))

            // Log panel — last 20 lines, monospace, scrolls if more.
            Box(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .heightIn(max = 200.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                    .padding(8.dp)
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    val recent = DebugState.logs.takeLast(20)
                    if (recent.isEmpty()) {
                        Text(
                            "(no events yet)",
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    } else {
                        recent.forEach { line ->
                            Text(
                                line,
                                color = Color.White,
                                fontSize = 9.sp,
                                lineHeight = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // SEND TO FILE — dumps the in-memory log ring to
            // Downloads/AllineChat/alline-debug-<timestamp>.txt and Toasts the path
            // back to the user. Open the system Files app → Downloads/AllineChat
            // to grab it.
            Box(
                modifier = Modifier
                    .background(Color(0xFF007AFF), RoundedCornerShape(8.dp))
                    .clickable {
                        Toast.makeText(context, "Saving log…", Toast.LENGTH_SHORT).show()
                        DebugState.saveLogs(context) { path ->
                            val msg = if (path != null) "Saved $path" else "Save failed"
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    "SEND TO FILE",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
