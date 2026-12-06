package com.alline.chat

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/** A sound saved in the app's story-sound library. */
data class SavedSound(val name: String, val file: File)

/**
 * On-device story sound library — audio files the user has saved for reuse,
 * kept in filesDir/story_sounds. Picking a sound from the OS automatically
 * saves it here, so the library grows organically.
 */
object SoundStore {
    private fun dir(context: Context): File =
        File(context.filesDir, "story_sounds").apply { mkdirs() }

    fun list(context: Context): List<SavedSound> =
        dir(context).listFiles()?.sortedBy { it.name.lowercase() }
            ?.map { SavedSound(it.nameWithoutExtension, it) } ?: emptyList()

    /** Copy [uri] into the library under [displayName]; returns the saved sound. */
    fun save(context: Context, uri: Uri, displayName: String): SavedSound? {
        return runCatching {
            val safe = displayName.replace(Regex("[^A-Za-z0-9 ._-]"), "").ifBlank { "Sound" }
            var f = File(dir(context), "$safe.audio")
            var n = 1
            while (f.exists()) f = File(dir(context), "$safe ${n++}.audio")
            context.contentResolver.openInputStream(uri)?.use { input ->
                f.outputStream().use { input.copyTo(it) }
            } ?: return null
            SavedSound(f.nameWithoutExtension, f)
        }.getOrNull()
    }

    fun delete(sound: SavedSound) { runCatching { sound.file.delete() } }

    /** The display name the OS holds for an audio Uri (fallback "Sound"). */
    fun displayNameOf(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.substringBeforeLast('.') ?: "Sound"
    }
}

/**
 * Dark overlay for choosing a story sound: the in-app library (tap to use,
 * trash to delete) plus "Browse device" (OS audio picker — the pick is saved
 * into the library automatically, then selected).
 */
@Composable
fun SoundPickerOverlay(
    onPick: (SavedSound) -> Unit,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var sounds by remember { mutableStateOf(SoundStore.list(context)) }
    var importing by remember { mutableStateOf(false) }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            importing = true
            val saved = withContext(Dispatchers.IO) {
                SoundStore.save(context, uri, SoundStore.displayNameOf(context, uri))
            }
            importing = false
            if (saved != null) {
                sounds = SoundStore.list(context)
                onPick(saved)
            } else {
                android.widget.Toast.makeText(context, "Couldn't load that audio", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(110f)
            .background(Color.Black.copy(0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                .background(Color(0xFF17171B))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .navigationBarsPadding()
                .padding(top = 10.dp, bottom = 16.dp)
        ) {
            Box(
                Modifier.align(Alignment.CenterHorizontally).size(width = 38.dp, height = 5.dp)
                    .clip(CircleShape).background(Color.White.copy(0.2f))
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Add sound", color = Color.White, fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold, fontFamily = SFFontFamily,
                    modifier = Modifier.weight(1f)
                )
                // Browse the device's audio via the OS picker.
                Box(
                    Modifier.clip(RoundedCornerShape(percent = 50)).background(AppTheme.accent)
                        .clickable(enabled = !importing) { audioPicker.launch("audio/*") }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    if (importing) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                    else Text("Browse device", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
                }
            }

            if (sounds.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(AppIcons.FileAudio, null, tint = Color.White.copy(0.2f), modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("No saved sounds yet", color = Color.White.copy(0.45f), fontSize = 14.sp, fontFamily = SFFontFamily)
                    Text("Sounds you pick are saved here for reuse", color = Color.White.copy(0.3f), fontSize = 12.sp, fontFamily = SFFontFamily)
                }
            } else {
                Text(
                    "MY SOUNDS", color = Color.White.copy(0.4f), fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, fontFamily = SFFontFamily,
                    modifier = Modifier.padding(start = 20.dp, bottom = 6.dp)
                )
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(items = sounds, key = { it.file.absolutePath }) { s ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(s) }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(AppTheme.accent.copy(0.2f)),
                                contentAlignment = Alignment.Center
                            ) { Icon(AppIcons.FileAudio, null, tint = AppTheme.accent, modifier = Modifier.size(18.dp)) }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                s.name, color = Color.White, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily,
                                maxLines = 1, modifier = Modifier.weight(1f)
                            )
                            Icon(
                                AppIcons.DeleteOutline, "Delete sound", tint = Color.White.copy(0.35f),
                                modifier = Modifier.size(18.dp).clickable(
                                    interactionSource = remember { MutableInteractionSource() }, indication = null
                                ) {
                                    SoundStore.delete(s)
                                    sounds = SoundStore.list(context)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Transcode any audio source to an AAC .m4a of exactly [targetDurationUs]
 * (looping the source if it's shorter) so it can be muxed into an MP4.
 * Decode (any format MediaCodec knows) → PCM → AAC-LC at the source's own
 * sample rate/channel count. Timestamps are regenerated from the PCM frame
 * counter, so loops stay gapless and monotonic.
 */
suspend fun transcodeToAac(
    context: Context,
    source: File,
    targetDurationUs: Long
): File? = withContext(Dispatchers.IO) {
    runCatching {
        val extractor = MediaExtractor()
        extractor.setDataSource(source.absolutePath)
        var srcFmt: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                extractor.selectTrack(i); srcFmt = f; break
            }
        }
        val fmt = srcFmt ?: run { extractor.release(); return@runCatching null }
        val srcMime = fmt.getString(MediaFormat.KEY_MIME)!!
        var sampleRate = runCatching { fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44100)
        var channels = runCatching { fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)

        val decoder = MediaCodec.createDecoderByType(srcMime)
        decoder.configure(fmt, null, null, 0)
        decoder.start()

        var encoder: MediaCodec? = null
        fun ensureEncoder(): MediaCodec {
            encoder?.let { return it }
            val eFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(eFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
                encoder = this
            }
        }

        val out = File(context.cacheDir, "music_${System.currentTimeMillis()}.m4a")
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxTrack = -1
        var muxStarted = false

        val pcmQueue = ArrayDeque<Byte>()
        val info = MediaCodec.BufferInfo()
        var extractorDone = false
        var decoderDone = false
        var encoderInputDone = false
        var encoderDone = false
        var pcmFramesFed = 0L   // frames handed to the encoder → drives output pts
        val bytesPerFrame = { 2 * channels }

        while (!encoderDone) {
            // 1) Feed the decoder from the extractor (looping until target reached).
            if (!extractorDone) {
                val inIdx = decoder.dequeueInputBuffer(0)
                if (inIdx >= 0) {
                    val inBuf = decoder.getInputBuffer(inIdx)!!
                    var size = extractor.readSampleData(inBuf, 0)
                    val fedUs = pcmFramesFed * 1_000_000L / sampleRate
                    if (size < 0 && fedUs < targetDurationUs) {
                        // Loop the source until the video's duration is covered.
                        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        size = extractor.readSampleData(inBuf, 0)
                    }
                    if (size < 0) {
                        decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        extractorDone = true
                    } else {
                        decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            // 2) Drain decoder → PCM byte queue.
            if (!decoderDone) {
                val outIdx = decoder.dequeueOutputBuffer(info, 0)
                if (outIdx >= 0) {
                    val outBuf = decoder.getOutputBuffer(outIdx)!!
                    val bytes = ByteArray(info.size)
                    outBuf.position(info.offset); outBuf.get(bytes)
                    bytes.forEach { pcmQueue.addLast(it) }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) decoderDone = true
                    decoder.releaseOutputBuffer(outIdx, false)
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = decoder.outputFormat
                    sampleRate = runCatching { f.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(sampleRate)
                    channels = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(channels)
                }
            }

            // 3) Feed PCM → encoder in input-buffer-sized chunks.
            val enc = ensureEncoder()
            if (!encoderInputDone) {
                val fedUs = pcmFramesFed * 1_000_000L / sampleRate
                val hitTarget = fedUs >= targetDurationUs
                if (pcmQueue.isNotEmpty() || decoderDone || hitTarget) {
                    val inIdx = enc.dequeueInputBuffer(0)
                    if (inIdx >= 0) {
                        if ((pcmQueue.isEmpty() && decoderDone) || hitTarget) {
                            enc.queueInputBuffer(inIdx, 0, 0, fedUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            encoderInputDone = true
                        } else {
                            val inBuf = enc.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            // Whole frames only, capped by buffer capacity.
                            var n = minOf(inBuf.capacity(), pcmQueue.size)
                            n -= n % bytesPerFrame()
                            repeat(n) { inBuf.put(pcmQueue.removeFirst()) }
                            enc.queueInputBuffer(inIdx, 0, n, fedUs, 0)
                            pcmFramesFed += n / bytesPerFrame()
                        }
                    }
                }
            }

            // 4) Drain encoder → muxer.
            val outIdx = enc.dequeueOutputBuffer(info, 0)
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    muxTrack = muxer.addTrack(enc.outputFormat)
                    muxer.start()
                    muxStarted = true
                }
                outIdx >= 0 -> {
                    if (info.size > 0 && muxStarted && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        val outBuf = enc.getOutputBuffer(outIdx)!!
                        muxer.writeSampleData(muxTrack, outBuf, info)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encoderDone = true
                    enc.releaseOutputBuffer(outIdx, false)
                }
            }
        }

        runCatching { decoder.stop(); decoder.release() }
        runCatching { encoder?.stop(); encoder?.release() }
        runCatching { if (muxStarted) muxer.stop(); muxer.release() }
        extractor.release()
        out
    }.getOrNull()
}
