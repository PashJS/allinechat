package com.alline.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.GlassStyles

// ─────────────────────────────────────────────────────────────────────────
//  File attachment: payload format, the "+" attachment menu, the
//  send-preview dialog (rename + custom picture + caption), and the bubble.
//
//  Wire format:  [FILE]<url>|<name>|<size>|<skinUrl?>|<caption?>
// ─────────────────────────────────────────────────────────────────────────

data class ParsedFile(
    val url: String,
    val name: String,
    val size: Long,
    val skin: String,
    val caption: String
)

fun parseFileMessage(text: String): ParsedFile {
    val p = text.removePrefix("[FILE]").split('|', limit = 5)
    return ParsedFile(
        url = p.getOrNull(0)?.trim().orEmpty(),
        name = p.getOrNull(1)?.trim().orEmpty().ifEmpty { "File" },
        size = p.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L,
        skin = p.getOrNull(3)?.trim().orEmpty(),
        caption = p.getOrNull(4)?.trim().orEmpty()
    )
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = 1024.0; val mb = kb * 1024; val gb = mb * 1024
    return when {
        bytes >= gb -> "%.1f GB".format(bytes / gb)
        bytes >= mb -> "%.1f MB".format(bytes / mb)
        bytes >= kb -> "%.0f KB".format(bytes / kb)
        else -> "$bytes B"
    }
}

fun fileExtLabel(name: String): String = name.substringAfterLast('.', "").uppercase().take(5)

/** Audio attachments get a player in the bubble instead of a download button. */
fun isAudioFile(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in
        setOf("mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "wma", "aiff")

/**
 * Playback for audio attachments, shared across every bubble on screen so
 * starting one stops whatever else was going — two songs at once out of the
 * same thread is never wanted. Streams from the URL rather than downloading
 * first, so tapping play starts immediately.
 */
object ChatAudio {
    var currentUrl by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set

    private var player: android.media.MediaPlayer? = null

    val positionMs: Int get() = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
    val durationMs: Int get() = runCatching { player?.duration ?: 0 }.getOrDefault(0)

    fun isCurrent(url: String) = currentUrl == url

    fun toggle(url: String) {
        if (currentUrl == url && player != null) {
            runCatching {
                if (player!!.isPlaying) { player!!.pause(); playing = false }
                else { player!!.start(); playing = true }
            }
            return
        }
        stop()
        currentUrl = url
        runCatching {
            player = android.media.MediaPlayer().apply {
                setDataSource(NetworkModule.absoluteUrl(url))
                setOnCompletionListener { this@ChatAudio.playing = false }
                setOnPreparedListener { start(); this@ChatAudio.playing = true }
                prepareAsync()
            }
        }.onFailure { playing = false; currentUrl = null }
    }

    fun seekTo(ms: Int) {
        val p = player ?: return
        runCatching { p.seekTo(ms.coerceIn(0, p.duration)) }
    }

    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playing = false
        currentUrl = null
    }
}

/** mm:ss for attachment player labels. */
fun formatAudioTime(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

/**
 * Map a filename's extension to a coded icon + tint. mp3 → audio note,
 * webp/html → browser globe, etc. Mirrors iOS `fileTypeSymbol`.
 */
fun fileTypeIcon(name: String): Pair<ImageVector, Color> {
    return when (name.substringAfterLast('.', "").lowercase()) {
        "mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "wma", "aiff" -> AppIcons.FileAudio to Color(0xFFFF2D55)
        "webp", "html", "htm", "xht", "xhtml", "url" -> AppIcons.Globe to AppTheme.accent
        "jpg", "jpeg", "png", "gif", "heic", "heif", "bmp", "svg", "tif", "tiff" -> AppIcons.FileImage to Color(0xFF34C759)
        "mp4", "mov", "avi", "mkv", "webm", "m4v", "wmv", "flv", "3gp" -> AppIcons.FileVideo to Color(0xFFAF52DE)
        "pdf" -> AppIcons.FilePdf to Color(0xFFFF3B30)
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz" -> AppIcons.FileArchive to Color(0xFFA2845E)
        "doc", "docx", "odt", "pages", "rtf" -> AppIcons.FileDoc to AppTheme.accent
        "xls", "xlsx", "csv", "ods", "numbers" -> AppIcons.FileSheet to Color(0xFF34C759)
        "ppt", "pptx", "odp", "key" -> AppIcons.FileSlides to Color(0xFFFF9500)
        "js", "ts", "jsx", "tsx", "py", "java", "kt", "kts", "c", "cpp", "cs", "go",
        "rs", "rb", "php", "swift", "json", "xml", "css", "sh", "yml", "yaml" -> AppIcons.FileCode to Color(0xFF30B0C7)
        else -> AppIcons.Description to Color(0xFF8E8E93)
    }
}

// ─── Download with progress ───────────────────────────────────────────────────

/**
 * Stream a remote file to `cacheDir/downloads/`, reporting progress (0..1) so
 * the bubble can show a progress bar. Returns the saved file, or null on error.
 */
suspend fun downloadFileToCache(
    context: Context,
    url: String,
    fileName: String,
    onProgress: (Float) -> Unit
): File? = withContext(Dispatchers.IO) {
    // An offline attachment is already on this phone: no download, just the file.
    if (url.startsWith("file:")) {
        val local = android.net.Uri.parse(url).path?.let { File(it) }
        onProgress(1f)
        return@withContext local?.takeIf { it.exists() }
    }
    runCatching {
        val conn = (java.net.URL(NetworkModule.absoluteUrl(url)).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 60_000; instanceFollowRedirects = true
        }
        conn.connect()
        if (conn.responseCode !in 200..299) { conn.disconnect(); return@withContext null }
        val total = conn.contentLengthLong
        val dir = File(context.cacheDir, "downloads").apply { mkdirs() }
        val safe = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }
        val out = File(dir, safe)
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(16 * 1024)
                var readTotal = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    readTotal += n
                    if (total > 0) onProgress((readTotal.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        conn.disconnect()
        out
    }.getOrNull()
}

/** Hand a downloaded file to the system via a FileProvider content:// URI. */
fun openDownloadedFile(context: Context, file: File) {
    runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        val mime = context.contentResolver.getType(uri)
            ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "*/*"
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}

// ─── Attachment menu ────────────────────────────────────────────────────────

/** Liquid-glass attachment menu shown above the input when "+" is tapped. */
@Composable
fun AttachmentMenu(
    backdrop: GlassBackdrop,
    onGallery: () -> Unit,
    onFiles: () -> Unit,
    onMusic: () -> Unit,
    onLocation: () -> Unit,
    onContacts: () -> Unit,
    modifier: Modifier = Modifier,
    // Channel owners get an extra "Poll" row; null hides it for everyone else.
    onPoll: (() -> Unit)? = null,
    // Groups get "Event"; null in DMs, where there is nobody to invite.
    onEvent: (() -> Unit)? = null,
    // Direct chats get "Offline messages": phone-to-phone, no internet.
    onOffline: (() -> Unit)? = null,
    // True while the chat is in offline mode: the same row then leaves it.
    offlineActive: Boolean = false
) {
    val density = LocalDensity.current
    val shape = RoundedCornerShape(30.dp)
    Column(
        modifier = modifier
            .width(232.dp)
            .glass(backdrop, rememberGlassState(backdrop, GlassStyles.Thick), GlassShape.rounded(30.dp), GlassStyles.Thick)
            .clip(shape)
            .padding(vertical = 8.dp)
    ) {
        if (onEvent != null) {
            // First: creating an event is a deliberate act someone came here to
            // do, unlike reaching for the gallery.
            AttachRow(AppIcons.Schedule, "Event", Color(0xFFFF9F0A), onEvent)
        }
        if (onPoll != null) {
            AttachRow(AppIcons.Poll, "Poll", Color(0xFFAF52DE), onPoll)
        }
        AttachRow(SFIcons.PhotoFill, "Gallery", Color(0xFF34C759), onGallery)
        AttachRow(SFIcons.DocFill, "Files", AppTheme.accent, onFiles)
        AttachRow(SFIcons.MusicNote, "Music", Color(0xFFFF2D55), onMusic)
        AttachRow(SFIcons.MappinAndEllipse, "Location", Color(0xFF30B0C7), onLocation)
        AttachRow(AppIcons.Person, "Contacts", Color(0xFFFF9500), onContacts)
        if (onOffline != null) {
            AttachRow(
                SFIcons.AntennaRadiowavesLeftAndRight,
                if (offlineActive) "Leave offline mode" else "Offline messages",
                Color(0xFF5856D6), onOffline
            )
        }
    }
}

@Composable
private fun AttachRow(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.alline.liquidglass.components.GlassIconTile(icon, color, size = 36.dp)
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary.copy(0.85f), fontFamily = SFFontFamily)
    }
}

// ─── Send-preview dialog ─────────────────────────────────────────────────────

@Composable
private fun FilePill(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 17.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
    }
}

/**
 * File send preview: shows the file, lets the user rename it ("file skin"),
 * pick a custom picture, and add a caption before sending.
 */
@Composable
fun FilePreviewDialog(
    initialName: String,
    sizeBytes: Long,
    skinImageUri: Uri?,
    onPickSkin: () -> Unit,
    onSend: (name: String, caption: String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var caption by remember { mutableStateOf("") }
    val ext = fileExtLabel(initialName)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(34.dp))
                .background(AppTheme.card)
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Send File",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(18.dp))

            // Custom picture ("skin") — tap to change.
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppTheme.accent.copy(alpha = 0.12f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onPickSkin),
                contentAlignment = Alignment.Center
            ) {
                if (skinImageUri != null) {
                    AsyncImage(model = skinImageUri, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(AppIcons.Description, null, tint = AppTheme.accent, modifier = Modifier.size(30.dp))
                        if (ext.isNotEmpty()) {
                            Text(ext, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppTheme.accent)
                        }
                    }
                }
                // Camera badge.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(AppTheme.accent),
                    contentAlignment = Alignment.Center
                ) { Icon(AppIcons.PhotoCamera, null, tint = Color.White, modifier = Modifier.size(13.dp)) }
            }
            Text(
                "Tap to change picture",
                fontSize = 12.sp,
                color = AppTheme.accent,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp)
            )

            Spacer(Modifier.height(16.dp))
            // Editable name.
            DialogField(value = name, onValueChange = { name = it.replace('|', '/') }, placeholder = "File name")
            if (sizeBytes > 0) {
                Text(formatFileSize(sizeBytes), fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f), modifier = Modifier.padding(top = 6.dp))
            }

            Spacer(Modifier.height(10.dp))
            DialogField(value = caption, onValueChange = { caption = it }, placeholder = "Add a caption…")

            Spacer(Modifier.height(20.dp))
            FilePill("Send", AppTheme.accent, Color.White) {
                if (name.isNotBlank()) onSend(name.trim(), caption.trim())
            }
            Spacer(Modifier.height(10.dp))
            FilePill("Cancel", AppTheme.cardAlt, AppTheme.accent, onDismiss)
        }
    }
}

@Composable
private fun DialogField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(AppTheme.cardAlt)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontSize = 16.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = AppTheme.textPrimary.copy(0.35f), fontSize = 16.sp, fontFamily = SFFontFamily)
                inner()
            }
        )
    }
}

// ─── File message bubble ─────────────────────────────────────────────────────

@Composable
fun FileMessageBubble(text: String, isFromMe: Boolean, embedded: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val f = remember(text) { parseFileMessage(text) }
    val bubbleColor = if (isFromMe) AppTheme.accent else Color(0xFFE9E9EB)
    val fg = if (isFromMe) Color.White else AppTheme.textOnLightBubble
    val ext = fileExtLabel(f.name)
    val meta = listOfNotNull(ext.ifEmpty { null }, formatFileSize(f.size).ifEmpty { null }).joinToString(" • ")
    val (typeIcon, typeColor) = remember(f.name) { fileTypeIcon(f.name) }

    // Download lifecycle: 0 idle · 1 downloading · 2 ready.
    var phase by remember(text) { mutableStateOf(0) }
    var progress by remember(text) { mutableStateOf(0f) }
    var downloaded by remember(text) { mutableStateOf<File?>(null) }

    val onTap: () -> Unit = {
        when (phase) {
            2 -> downloaded?.let { openDownloadedFile(context, it) }
            1 -> {}
            else -> if (f.url.isNotEmpty()) {
                phase = 1; progress = 0f
                scope.launch {
                    val file = downloadFileToCache(context, f.url, f.name) { progress = it }
                    if (file != null) { downloaded = file; phase = 2; openDownloadedFile(context, file) }
                    else phase = 0
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .widthIn(max = 280.dp)
            // Embedded (channel bubble): no standalone card surface — the file
            // row sits directly inside the shared channel bubble.
            .then(if (embedded) Modifier else Modifier.clip(RoundedCornerShape(20.dp)).background(bubbleColor))
            .padding(if (embedded) 0.dp else 11.dp)
    ) {
        val isAudio = remember(f.name) { isAudioFile(f.name) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Audio leads with play; everything else leads with download.
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(fg.copy(alpha = 0.16f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { if (isAudio) ChatAudio.toggle(f.url) else onTap() }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isAudio) {
                    val active = ChatAudio.isCurrent(f.url) && ChatAudio.playing
                    Icon(
                        if (active) AppIcons.Pause else AppIcons.PlayArrow,
                        contentDescription = if (active) "Pause" else "Play",
                        tint = fg, modifier = Modifier.size(24.dp)
                    )
                } else when (phase) {
                    1 -> {
                        CircularProgressIndicator(
                            progress = { progress.coerceIn(0.02f, 1f) },
                            modifier = Modifier.size(50.dp),
                            color = fg,
                            trackColor = fg.copy(alpha = 0.25f),
                            strokeWidth = 3.dp
                        )
                        Icon(AppIcons.Download, null, tint = fg, modifier = Modifier.size(17.dp))
                    }
                    2 -> Icon(AppIcons.NorthEast, contentDescription = "Open", tint = fg, modifier = Modifier.size(20.dp))
                    else -> Icon(AppIcons.Download, contentDescription = "Download", tint = fg, modifier = Modifier.size(24.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (f.skin.isNotEmpty()) {
                        AsyncImage(
                            model = NetworkModule.absoluteUrl(f.skin),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(typeIcon, null, tint = if (isFromMe) fg else typeColor, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(f.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(meta, fontSize = 12.sp, color = fg.copy(alpha = 0.7f), maxLines = 1)
                }
                if (phase == 1) {
                    Spacer(Modifier.height(5.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                        color = fg,
                        trackColor = fg.copy(alpha = 0.25f)
                    )
                }
            }
            // Download moved in here for audio — the bubble's primary button is
            // play now, so saving the file lives behind the overflow instead.
            if (isAudio) {
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    Box(
                        modifier = Modifier
                            .size(30.dp).clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { menuOpen = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(AppIcons.MoreVert, "More", tint = fg.copy(0.75f), modifier = Modifier.size(18.dp))
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false }
                    ) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Text(
                                    if (phase == 2) "Open" else "Download",
                                    fontSize = 15.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (phase == 2) AppIcons.NorthEast else AppIcons.Download, null,
                                    tint = AppTheme.accent, modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = { menuOpen = false; onTap() }
                        )
                    }
                }
            }
        }
        // Scrubber for audio, so a voice note or song can be scanned in place.
        if (isAudio && ChatAudio.isCurrent(f.url)) {
            var position by remember(f.url) { mutableStateOf(0) }
            var duration by remember(f.url) { mutableStateOf(0) }
            LaunchedEffect(f.url, ChatAudio.playing) {
                while (true) {
                    position = ChatAudio.positionMs
                    duration = ChatAudio.durationMs
                    kotlinx.coroutines.delay(250)
                }
            }
            Spacer(Modifier.height(9.dp))
            AttachmentScrubber(
                positionMs = position,
                durationMs = duration,
                tint = fg,
                onSeek = { ChatAudio.seekTo(it); position = it }
            )
        }
        if (f.caption.isNotEmpty()) {
            Spacer(Modifier.height(7.dp))
            Text(f.caption, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = fg)
        }
    }
}

/** Drag/tap-to-seek track with elapsed and total time, tinted for the bubble. */
@Composable
private fun AttachmentScrubber(
    positionMs: Int,
    durationMs: Int,
    tint: Color,
    onSeek: (Int) -> Unit
) {
    var trackWidth by remember { mutableStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val target = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val fraction = if (dragging) dragFraction else target

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .onGloballyPositioned { trackWidth = it.size.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (durationMs > 0) onSeek(((offset.x / size.width) * durationMs).toInt())
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true; dragFraction = fraction },
                        onDragEnd = {
                            dragging = false
                            if (durationMs > 0) onSeek((dragFraction * durationMs).toInt())
                        },
                        onDragCancel = { dragging = false }
                    ) { change, _ ->
                        dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier.fillMaxWidth().height(3.dp)
                    .clip(RoundedCornerShape(2.dp)).background(tint.copy(alpha = 0.25f))
            )
            Box(
                Modifier.fillMaxWidth(fraction).height(3.dp)
                    .clip(RoundedCornerShape(2.dp)).background(tint)
            )
            Box(
                Modifier
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            (fraction * trackWidth - 5.dp.toPx()).toInt().coerceAtLeast(0), 0
                        )
                    }
                    .size(10.dp).clip(CircleShape).background(tint)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                formatAudioTime(if (dragging) (dragFraction * durationMs).toInt() else positionMs),
                fontSize = 11.sp, color = tint.copy(alpha = 0.7f)
            )
            Text(formatAudioTime(durationMs), fontSize = 11.sp, color = tint.copy(alpha = 0.7f))
        }
    }
}
