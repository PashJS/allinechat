package com.alline.chat

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** One kept span of the source video, in milliseconds. */
data class VidSegment(val startMs: Long, val endMs: Long)

/**
 * CapCut-style video story editor. Full-screen over everything: an ExoPlayer
 * preview (gaps skipped live), a frame-thumbnail timeline with a playhead,
 * draggable trim handles on the selected segment, Split (drops a cube-on-line
 * marker at the playhead and cuts the segment in two), Delete for a selected
 * segment, and a real export — the kept segments are stream-copied out with
 * MediaExtractor/MediaMuxer (cuts snap to the nearest sync frame), uploaded,
 * and posted as a video story.
 */
@Composable
fun VideoStoryEditor(
    videoUri: Uri,
    onClose: () -> Unit,
    onAdded: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // ── Edit state (declared first — the metadata loader below seeds it) ──
    val segments = remember { mutableStateListOf<VidSegment>() }
    var selected by remember { mutableStateOf(0) }
    var positionMs by remember { mutableStateOf(0L) }
    var isPlaying by remember { mutableStateOf(true) }
    var exporting by remember { mutableStateOf(false) }
    // Added sound: from the in-app library or the OS picker. Replaces the
    // clip's original audio (preview mutes the video; export drops its track).
    var selectedSound by remember { mutableStateOf<SavedSound?>(null) }
    var showSoundPicker by remember { mutableStateOf(false) }

    // ── Source metadata ──
    var durationMs by remember { mutableStateOf(0L) }
    var aspect by remember { mutableStateOf(9f / 16f) }
    var thumbs by remember { mutableStateOf<List<androidx.compose.ui.graphics.ImageBitmap?>>(emptyList()) }
    LaunchedEffect(videoUri) {
        withContext(Dispatchers.IO) {
            runCatching {
                val r = MediaMetadataRetriever()
                r.setDataSource(context, videoUri)
                val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: 9f
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: 16f
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                durationMs = dur
                aspect = if (rot == 90 || rot == 270) h / w else w / h
                // 10 evenly spaced timeline thumbnails.
                val n = 10
                val list = ArrayList<androidx.compose.ui.graphics.ImageBitmap?>(n)
                for (i in 0 until n) {
                    val tUs = (dur * 1000L) * i / n + (dur * 1000L) / (2 * n)
                    val bmp = runCatching {
                        r.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?.let { android.graphics.Bitmap.createScaledBitmap(it, 96, 128, true) }
                    }.getOrNull()
                    list.add(bmp?.asImageBitmap())
                    thumbs = list.toList()
                }
                r.release()
            }
        }
        // Seed the single full-length segment once we know the duration.
        if (durationMs > 0 && segments.isEmpty()) segments.add(VidSegment(0L, durationMs))
    }

    // ── Player ──
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(videoUri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(isPlaying) { player.playWhenReady = isPlaying }

    // Music preview player — recreated when the chosen sound changes; the
    // video's own audio is muted while a sound is selected.
    var musicPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    DisposableEffect(selectedSound) {
        val mp = selectedSound?.let { s ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(s.file)))
                repeatMode = Player.REPEAT_MODE_ONE
                prepare()
                playWhenReady = isPlaying
            }
        }
        musicPlayer = mp
        player.volume = if (mp == null) 1f else 0f
        onDispose { mp?.release(); if (musicPlayer === mp) musicPlayer = null }
    }
    LaunchedEffect(isPlaying, selectedSound) { musicPlayer?.playWhenReady = isPlaying }

    // Poll position; live-skip the removed gaps so the preview plays the CUT
    // result, and loop back to the first kept segment at the end.
    LaunchedEffect(Unit) {
        while (true) {
            val pos = player.currentPosition
            positionMs = pos
            if (segments.isNotEmpty() && player.isPlaying) {
                val inSegment = segments.any { pos >= it.startMs && pos < it.endMs }
                if (!inSegment) {
                    val next = segments.firstOrNull { it.startMs > pos }
                    player.seekTo(next?.startMs ?: segments.first().startMs)
                }
            }
            // Keep the added sound locked to the OUTPUT timeline (kept time
            // before the playhead, gaps excluded) — matches what export muxes.
            musicPlayer?.let { mp ->
                val dur = mp.duration
                if (player.isPlaying && dur > 0) {
                    var kept = 0L
                    segments.sortedBy { it.startMs }.forEach { s ->
                        kept += when {
                            pos >= s.endMs -> s.endMs - s.startMs
                            pos > s.startMs -> pos - s.startMs
                            else -> 0L
                        }
                    }
                    val expected = kept % dur
                    if (kotlin.math.abs(mp.currentPosition - expected) > 250) mp.seekTo(expected)
                }
            }
            delay(50)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    Column(modifier = Modifier.fillMaxSize()) {
        // ── Top bar ──
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(0.12f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) { Icon(AppIcons.Close, "Close", tint = Color.White, modifier = Modifier.size(20.dp)) }
            Text(
                "Edit video",
                color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                fontFamily = SFFontFamily,
                modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.size(40.dp))
        }

        // ── Preview ──
        Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { isPlaying = !isPlaying }
            )
            if (!isPlaying) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background(Color.Black.copy(0.45f)),
                    contentAlignment = Alignment.Center
                ) { Icon(AppIcons.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(30.dp)) }
            }
        }

        // ── Tools row ──
        val keptMs = segments.sumOf { it.endMs - it.startMs }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Split at the playhead — CapCut-style.
            EditorTool(icon = AppIcons.DriveFileRenameOutline, label = "Split") {
                val idx = segments.indexOfFirst { positionMs > it.startMs + 250 && positionMs < it.endMs - 250 }
                if (idx >= 0) {
                    val seg = segments[idx]
                    segments[idx] = VidSegment(seg.startMs, positionMs)
                    segments.add(idx + 1, VidSegment(positionMs, seg.endMs))
                    selected = idx
                }
            }
            // Delete the selected segment (keep at least one).
            EditorTool(
                icon = AppIcons.DeleteOutline, label = "Delete",
                enabled = segments.size > 1 && selected in segments.indices,
                destructive = true
            ) {
                if (segments.size > 1 && selected in segments.indices) {
                    segments.removeAt(selected)
                    selected = selected.coerceIn(segments.indices)
                }
            }
            // Add a sound (in-app library or OS picker).
            EditorTool(icon = AppIcons.FileAudio, label = "Sound") { showSoundPicker = true }
            Spacer(Modifier.weight(1f))
            Text(
                "${(keptMs / 1000f).roundToInt()}s",
                color = Color.White.copy(0.7f), fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily
            )
        }

        // ── Selected sound chip ──
        selectedSound?.let { s ->
            Row(
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent.copy(0.25f))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(AppIcons.FileAudio, null, tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    s.name, color = Color.White, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily, maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(6.dp))
                Text("replaces original audio", color = Color.White.copy(0.55f), fontSize = 11.sp, fontFamily = SFFontFamily)
                Spacer(Modifier.width(8.dp))
                Icon(
                    AppIcons.Close, "Remove sound", tint = Color.White,
                    modifier = Modifier.size(14.dp).clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { selectedSound = null }
                )
            }
        }

        // ── Timeline ──
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(64.dp)
        ) {
            val widthPx = with(density) { maxWidth.toPx() }
            fun msToX(ms: Long): Float = if (durationMs <= 0) 0f else widthPx * ms / durationMs
            fun xToMs(x: Float): Long = if (durationMs <= 0) 0L else (durationMs * (x / widthPx).coerceIn(0f, 1f)).toLong()

            // Thumbnail strip.
            Row(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(Color(0xFF1C1C20))) {
                val n = 10
                for (i in 0 until n) {
                    val bmp = thumbs.getOrNull(i)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (bmp != null) {
                            Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }

            // Overlays: removed-range dimming, selection border, split cubes, playhead.
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(durationMs, segments.size) {
                        detectTapGestures { offset ->
                            val ms = xToMs(offset.x)
                            val idx = segments.indexOfFirst { ms >= it.startMs && ms <= it.endMs }
                            if (idx >= 0) selected = idx
                            player.seekTo(ms)
                            positionMs = ms
                        }
                    }
                    .pointerInput(durationMs) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val ms = xToMs(change.position.x)
                            player.seekTo(ms)
                            positionMs = ms
                        }
                    }
            ) {
                // Dim everything outside kept segments.
                var cursor = 0L
                val gaps = ArrayList<Pair<Long, Long>>()
                segments.sortedBy { it.startMs }.forEach { s ->
                    if (s.startMs > cursor) gaps.add(cursor to s.startMs)
                    cursor = maxOf(cursor, s.endMs)
                }
                if (cursor < durationMs) gaps.add(cursor to durationMs)
                gaps.forEach { (a, b) ->
                    drawRect(
                        color = Color.Black.copy(alpha = 0.72f),
                        topLeft = Offset(msToX(a), 0f),
                        size = Size(msToX(b) - msToX(a), size.height)
                    )
                }
                // Selected segment border.
                segments.getOrNull(selected)?.let { s ->
                    val x0 = msToX(s.startMs); val x1 = msToX(s.endMs)
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(x0, 0f),
                        size = Size(x1 - x0, size.height),
                        cornerRadius = CornerRadius(8f, 8f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 6f)
                    )
                }
                // Split markers between adjacent segments: a vertical line with
                // a small white "cube" knob at its centre — the CapCut look.
                val sorted = segments.sortedBy { it.startMs }
                for (i in 0 until sorted.size - 1) {
                    val x = msToX(sorted[i].endMs)
                    drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 4f)
                    val cube = 26f
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(x - cube / 2, size.height / 2 - cube / 2),
                        size = Size(cube, cube),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
                // Playhead.
                val px = msToX(positionMs)
                drawLine(Color.White.copy(alpha = 0.95f), Offset(px, -10f), Offset(px, size.height + 10f), strokeWidth = 5f)
            }

            // Trim handles for the selected segment (drag the edges, CapCut-style).
            segments.getOrNull(selected)?.let { s ->
                val handleW = 18.dp
                // Left handle.
                Box(
                    Modifier
                        .offset { IntOffsetOf(msToX(s.startMs) - with(density) { handleW.toPx() } / 2f) }
                        .width(handleW).fillMaxHeight()
                        .pointerInput(selected, durationMs) {
                            detectHorizontalDragGestures { change, drag ->
                                change.consume()
                                val cur = segments.getOrNull(selected) ?: return@detectHorizontalDragGestures
                                // Unclamped delta px → ms (negative drags shrink too).
                                val deltaMs = (durationMs * drag / widthPx).toLong()
                                val sortedSegs = segments.sortedBy { it.startMs }
                                val minStart = sortedSegs.getOrNull(sortedSegs.indexOf(cur) - 1)?.endMs ?: 0L
                                val newStart = (cur.startMs + deltaMs).coerceIn(minStart, cur.endMs - 300)
                                segments[selected] = cur.copy(startMs = newStart)
                                player.seekTo(newStart); positionMs = newStart
                            }
                        }
                ) {
                    Box(
                        Modifier.align(Alignment.Center).width(6.dp).fillMaxHeight(0.7f)
                            .clip(RoundedCornerShape(3.dp)).background(Color.White)
                    )
                }
                // Right handle.
                Box(
                    Modifier
                        .offset { IntOffsetOf(msToX(s.endMs) - with(density) { handleW.toPx() } / 2f) }
                        .width(handleW).fillMaxHeight()
                        .pointerInput(selected, durationMs) {
                            detectHorizontalDragGestures { change, drag ->
                                change.consume()
                                val cur = segments.getOrNull(selected) ?: return@detectHorizontalDragGestures
                                val deltaMs = (durationMs * drag / widthPx).toLong()
                                val sortedSegs = segments.sortedBy { it.startMs }
                                val maxEnd = sortedSegs.getOrNull(sortedSegs.indexOf(cur) + 1)?.startMs ?: durationMs
                                val newEnd = (cur.endMs + deltaMs).coerceIn(cur.startMs + 300, maxEnd)
                                segments[selected] = cur.copy(endMs = newEnd)
                            }
                        }
                ) {
                    Box(
                        Modifier.align(Alignment.Center).width(6.dp).fillMaxHeight(0.7f)
                            .clip(RoundedCornerShape(3.dp)).background(Color.White)
                    )
                }
            }
        }

        // ── Add to Story ──
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .navigationBarsPadding()
                .padding(top = 14.dp, bottom = 14.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(AppTheme.accent)
                .clickable(enabled = !exporting && segments.isNotEmpty()) {
                    exporting = true
                    isPlaying = false
                    scope.launch {
                        val ordered = segments.sortedBy { it.startMs }
                        // Added sound → transcode it to an AAC track exactly as
                        // long as the kept footage (looped if shorter).
                        val keptUs = ordered.sumOf { it.endMs - it.startMs } * 1000L
                        val musicAac = selectedSound?.let { transcodeToAac(context, it.file, keptUs) }
                        if (selectedSound != null && musicAac == null) {
                            exporting = false
                            android.widget.Toast.makeText(context, "Couldn't process the sound", android.widget.Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        val out = exportVideoSegments(context, videoUri, ordered, durationMs, musicAac)
                        runCatching { musicAac?.delete() }
                        StoryFeedState.publishing.value = true
                        val ok = if (out != null) {
                            val bytes = withContext(Dispatchers.IO) { out.readBytes() }
                            val url = NetworkModule.uploadVideo(bytes, "video/mp4")
                            runCatching { out.delete() }
                            url != null && NetworkModule.addStory(url, "video")
                        } else false
                        exporting = false
                        // Keep the "Your Story" ring whirling for a beat after we
                        // land back on the inbox, then let it settle.
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                            { StoryFeedState.publishing.value = false }, 1600
                        )
                        if (ok) { onAdded(); onClose() }
                        else android.widget.Toast.makeText(context, "Couldn't export the video", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                .padding(horizontal = 30.dp, vertical = 14.dp)
        ) {
            if (exporting) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Exporting…", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
                }
            } else {
                Text("Add to Story", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
            }
        }
    }

    // ── Sound picker overlay (library + OS browse) ──
    if (showSoundPicker) {
        SoundPickerOverlay(
            onPick = { s ->
                selectedSound = s
                showSoundPicker = false
            },
            onDismiss = { showSoundPicker = false }
        )
    }
    }
}

/** Small helper: an IntOffset from an x float (y = 0). */
private fun IntOffsetOf(x: Float) = androidx.compose.ui.unit.IntOffset(x.roundToInt(), 0)

@Composable
private fun EditorTool(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val tint = when {
        !enabled -> Color.White.copy(0.3f)
        destructive -> Color(0xFFFF6464)
        else -> Color.White
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Color.White.copy(0.12f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tint, fontFamily = SFFontFamily)
    }
}

/**
 * Stream-copy the kept [segments] of [source] into a new MP4 — no re-encode,
 * so it's fast and lossless; cuts snap to the nearest preceding sync frame.
 * Timestamps are rebased so the output plays as one continuous clip.
 */
private suspend fun exportVideoSegments(
    context: Context,
    source: Uri,
    segments: List<VidSegment>,
    durationMs: Long,
    // Optional AAC .m4a (from transcodeToAac) to use INSTEAD of the source's
    // own audio — the added story sound.
    musicAac: File? = null
): File? = withContext(Dispatchers.IO) {
    runCatching {
        // Fast path: a single untouched full-length segment → copy the file as-is.
        // (Not applicable when swapping in a music track.)
        if (musicAac == null && segments.size == 1 && segments[0].startMs <= 50 && segments[0].endMs >= durationMs - 50) {
            val out = File(context.cacheDir, "story_${System.currentTimeMillis()}.mp4")
            context.contentResolver.openInputStream(source)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            } ?: return@runCatching null
            return@runCatching out
        }

        val extractor = MediaExtractor()
        extractor.setDataSource(context, source, null)
        val out = File(context.cacheDir, "story_${System.currentTimeMillis()}.mp4")
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        // Preserve orientation.
        runCatching {
            val r = MediaMetadataRetriever()
            r.setDataSource(context, source)
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            r.release()
            muxer.setOrientationHint(rot)
        }

        // Select tracks and mirror them in the muxer. With an added sound the
        // source's audio tracks are DROPPED (the music replaces them).
        val trackMap = HashMap<Int, Int>()
        var maxSize = 1 shl 20
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
            val wanted = mime.startsWith("video/") || (musicAac == null && mime.startsWith("audio/"))
            if (wanted) {
                extractor.selectTrack(i)
                trackMap[i] = muxer.addTrack(fmt)
                if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxSize = maxOf(maxSize, fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }
        }
        if (trackMap.isEmpty()) { muxer.release(); extractor.release(); return@runCatching null }
        // Added-sound track: mirror the pre-transcoded AAC (must be added
        // before muxer.start()).
        var musicExtractor: MediaExtractor? = null
        var musicDst = -1
        if (musicAac != null) {
            val me = MediaExtractor()
            me.setDataSource(musicAac.absolutePath)
            for (i in 0 until me.trackCount) {
                val f = me.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                    me.selectTrack(i)
                    musicDst = muxer.addTrack(f)
                    break
                }
            }
            if (musicDst >= 0) musicExtractor = me else me.release()
        }
        muxer.start()

        val buffer = ByteBuffer.allocateDirect(maxSize)
        val info = MediaCodec.BufferInfo()
        var offsetUs = 0L
        val lastPts = HashMap<Int, Long>()

        for (seg in segments) {
            val startUs = seg.startMs * 1000
            val endUs = seg.endMs * 1000
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var firstUs = -1L
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val t = extractor.sampleTime
                if (t > endUs) break
                val dst = trackMap[extractor.sampleTrackIndex]
                if (dst != null) {
                    if (firstUs < 0) firstUs = t
                    var pts = t - firstUs + offsetUs
                    lastPts[dst]?.let { if (pts <= it) pts = it + 1 }
                    lastPts[dst] = pts
                    val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                        MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, size, pts, flags)
                    muxer.writeSampleData(dst, buffer, info)
                }
                if (!extractor.advance()) break
            }
            if (firstUs >= 0) offsetUs += (endUs - firstUs)
        }

        // Stream-copy the added sound (already trimmed/looped to the kept
        // duration by transcodeToAac; timestamps already start at 0).
        musicExtractor?.let { me ->
            while (true) {
                val size = me.readSampleData(buffer, 0)
                if (size < 0) break
                val flags = if (me.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, me.sampleTime, flags)
                muxer.writeSampleData(musicDst, buffer, info)
                if (!me.advance()) break
            }
            me.release()
        }

        muxer.stop()
        muxer.release()
        extractor.release()
        out
    }.getOrNull()
}
