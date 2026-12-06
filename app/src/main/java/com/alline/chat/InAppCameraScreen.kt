package com.alline.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.shapes.Capsule
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.glassPressable
import com.alline.liquidglass.rememberGlassPress
import com.alline.liquidglass.components.onGlass
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.glassSource

/**
 * Custom in-app camera screen.
 *
 * The chrome (close, flash, flip, stickers, zoom selector) is all the library's glass,
 * over the live camera preview behind it (`glassSource`). The X is pushed well below the status bar so the
 * system clock / camera notch never overlaps it.
 *
 * Extras:
 *  - Zoom presets 0.5× / 1× / 2× / 10× via `Camera.cameraControl.setZoomRatio` (clamped
 *    to the lens's actual reported range, so on a single-camera device the wide and
 *    tele buttons gracefully snap to the closest available ratio).
 *  - Flash toggle (off / on / auto).
 *  - Stickers: tap the wand to open a small emoji palette, the chosen emoji drops onto
 *    the preview at the screen centre, and is freely draggable. On capture, the saved
 *    JPEG is decoded, EXIF-rotated, the emoji glyphs are painted onto it using the same
 *    screen-relative position, and the result is re-saved over the file.
 */
@Composable
fun InAppCameraScreen(
    onCapture: (Uri) -> Unit,
    onCancel: () -> Unit
) {
    // a camera is a dark screen whatever the app's theme: its glass is dark glass
    androidx.compose.runtime.CompositionLocalProvider(com.alline.liquidglass.LocalGlassDark provides true) {
        CameraScreen(onCapture, onCancel)
    }
}

@Composable
private fun CameraScreen(
    onCapture: (Uri) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (!granted) onCancel()
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(android.Manifest.permission.CAMERA)
    }

    var lensFacing by remember { mutableStateOf(CameraSelector.LENS_FACING_BACK) }
    // COMPATIBLE = TextureView, which renders into the regular hardware layer so the
    // liquid-glass `layerBackdrop` can sample it. PERFORMANCE uses SurfaceView and
    // would draw into a separate window the compose layer can't see.
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }
    // VideoCapture for the record-video footer. SD (480p) keeps clips small enough to
    // survive backend upload size limits — HD frequently produces 10MB+ files for a few
    // seconds of footage, and most chat backends cap uploads well below that. We fall
    // back through HD → SD if SD isn't supported on the device.
    val videoRecorder = remember {
        Recorder.Builder()
            .setQualitySelector(
                QualitySelector.fromOrderedList(listOf(Quality.SD, Quality.HD, Quality.LOWEST))
            )
            .build()
    }
    val videoCapture = remember(videoRecorder) { VideoCapture.withOutput(videoRecorder) }
    val mainExecutor: Executor = remember { ContextCompat.getMainExecutor(context) }
    // Capture I/O (bitmap decode + sticker compositing + JPEG re-encode) is heavy enough
    // to ANR if we ran it on the main executor like the bare-bones original did.
    val ioExecutor = remember { java.util.concurrent.Executors.newSingleThreadExecutor() }
    var camera by remember { mutableStateOf<Camera?>(null) }

    val zoomLevels = remember { listOf(0.5f, 1f, 2f, 10f) }
    var requestedZoom by remember { mutableFloatStateOf(1f) }
    var flash by remember { mutableStateOf(FlashMode.OFF) }
    val stickers = remember { mutableStateListOf<CamSticker>() }
    var stickerPickerOpen by remember { mutableStateOf(false) }
    var cameraMode by remember { mutableStateOf(CameraMode.PHOTO) }
    var isRecording by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var currentRecording by remember { mutableStateOf<Recording?>(null) }

    LaunchedEffect(hasPermission, lensFacing) {
        if (!hasPermission) return@LaunchedEffect
        try {
            val provider = ProcessCameraProvider.getInstance(context).get()
            provider.unbindAll()
            // PreviewView auto-mirrors the front lens (mirror-selfie view). We save
            // photos in TRUE, non-mirrored orientation, so counter that mirror here
            // too — the preview then matches the saved image (WYSIWYG) and keeps text
            // readable / stickers aligned. Back lens is never mirrored.
            previewView.scaleX = if (lensFacing == CameraSelector.LENS_FACING_FRONT) -1f else 1f
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
            // Try Preview + ImageCapture + VideoCapture first. Some devices' CameraX
            // use-case combinations refuse the three-way bind; fall back to the
            // photo-only bind so capture still works.
            camera = try {
                provider.bindToLifecycle(
                    lifecycleOwner, selector, preview, imageCapture, videoCapture
                )
            } catch (e: Throwable) {
                DebugState.log("Camera", "bind w/ video failed: ${e.message}, retrying photo-only")
                provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
            }
            camera?.let { c -> c.cameraControl.setZoomRatio(c.clampZoom(requestedZoom)) }
        } catch (e: Throwable) {
            DebugState.log("Camera", "bind failed: ${e.message}")
        }
    }
    // Zoom is applied through an Animatable so changes (pinch step, preset tap, or
    // selector drag) interpolate over 250ms instead of snapping. animateTo cancels
    // the in-flight animation and starts a new one, so rapid pinch updates smoothly
    // track the gesture without jitter.
    val zoomAnim = remember { Animatable(1f) }
    LaunchedEffect(requestedZoom, camera) {
        val target = camera?.clampZoom(requestedZoom) ?: requestedZoom
        zoomAnim.animateTo(target, animationSpec = tween(durationMillis = 250))
    }
    LaunchedEffect(camera) {
        androidx.compose.runtime.snapshotFlow { zoomAnim.value }
            .collect { v -> camera?.cameraControl?.setZoomRatio(v) }
    }
    LaunchedEffect(flash) {
        imageCapture.flashMode = when (flash) {
            FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
            FlashMode.ON -> ImageCapture.FLASH_MODE_ON
            FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            try { currentRecording?.stop() } catch (_: Throwable) {}
            try { ProcessCameraProvider.getInstance(context).get().unbindAll() } catch (_: Throwable) {}
            ioExecutor.shutdown()
        }
    }

    // Tick the elapsed-seconds counter while recording. Resets to 0 every time the
    // recording flag flips on, so a stop/start sequence shows 00:00 again immediately.
    // Pause freezes the counter without stopping the loop, so resume continues from
    // the same number.
    LaunchedEffect(isRecording) {
        if (isRecording) {
            elapsedSec = 0
            while (isRecording) {
                kotlinx.coroutines.delay(1000L)
                if (!isPaused) elapsedSec++
            }
        }
    }

    // Videos save directly into the public gallery (Movies/AllineChat) via
    // MediaStoreOutputOptions. Going through MediaStore is what makes the recording
    // show up in the device's gallery app after recording stops — the previous cache-
    // dir approach left the .mp4 invisible. We deliberately do NOT route the video
    // URI through `onCapture`, since the photo-preview overlay can't render .mp4 (it
    // would just show an empty image). The Toast on save gives the user feedback.
    val startRecording: () -> Unit = startRecording@{
        if (isRecording) return@startRecording
        val name = "video-${System.currentTimeMillis()}.mp4"
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/AllineChat")
            }
        }
        val outOpts = androidx.camera.video.MediaStoreOutputOptions.Builder(
            context.contentResolver,
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
            .setContentValues(values)
            .build()
        val hasAudio = ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        var pending = videoCapture.output.prepareRecording(context, outOpts)
        if (hasAudio) pending = pending.withAudioEnabled()
        currentRecording = pending.start(mainExecutor) { event ->
            if (event is VideoRecordEvent.Finalize) {
                isRecording = false
                isPaused = false
                currentRecording = null
                if (!event.hasError()) {
                    // Hand the saved MediaStore URI to the host (ChatScreen). It pops
                    // the existing preview overlay just like a photo would — the
                    // overlay detects the video MIME and uses a VideoView instead of
                    // AsyncImage.
                    onCapture(event.outputResults.outputUri)
                } else {
                    DebugState.log("Camera", "video finalize error: ${event.error}")
                    android.widget.Toast.makeText(
                        context,
                        "Recording failed",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        isRecording = true
        isPaused = false
    }
    val stopRecording: () -> Unit = {
        currentRecording?.stop()
    }
    val togglePause: () -> Unit = togglePause@{
        val rec = currentRecording ?: return@togglePause
        if (isPaused) {
            rec.resume()
            isPaused = false
        } else {
            rec.pause()
            isPaused = true
        }
    }

    var isCapturing by remember { mutableStateOf(false) }
    val cameraBackdrop = rememberGlassBackdrop()
    var screenSizePx by remember { mutableStateOf(IntSize.Zero) }
    val stickerSizePx = with(density) { 72.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { screenSizePx = it }
    ) {
        if (hasPermission) {
            // Capture layer for the liquid-glass UI to refract. Stickers live inside it
            // so they show up under the refraction too (and visually preview what will be
            // baked into the saved JPEG).
            //
            // The parent-level `detectTransformGestures` picks up pinch (multi-pointer)
            // events that the sticker children's `detectDragGestures` doesn't consume —
            // single-finger drags stay on the sticker, two-finger pinches drive the zoom.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .glassSource(cameraBackdrop)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoomDelta, _ ->
                            if (zoomDelta == 1f) return@detectTransformGestures
                            val state = camera?.cameraInfo?.zoomState?.value
                            val minZ = state?.minZoomRatio ?: 0.5f
                            val maxZ = state?.maxZoomRatio ?: 10f
                            requestedZoom = (requestedZoom * zoomDelta).coerceIn(minZ, maxZ)
                        }
                    }
            ) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

                stickers.forEach { st ->
                    Text(
                        text = st.emoji,
                        fontSize = 64.sp,
                        modifier = Modifier
                            .offset { IntOffset(st.x.toInt(), st.y.toInt()) }
                            .pointerInput(st) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    st.x += drag.x
                                    st.y += drag.y
                                }
                            }
                    )
                }
            }
        }

        // ── Close (top-left, past the safe-drawing area) ──────────────────
        // `safeDrawing` insets (top + start) cover status bar + display cutout +
        // caption bar together, so the X never ducks behind a notch on a device
        // whose cutout extends below the nominal status bar height.
        LiquidGlassCircle(
            backdrop = cameraBackdrop,
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start)
                )
                .padding(start = 16.dp, top = 12.dp),
            onClick = onCancel
        ) {
            Icon(AppIcons.Close, "Cancel", tint = Color.White, modifier = Modifier.size(20.dp))
        }

        // ── Flash (top-right) — hidden while recording ────────────────────
        AnimatedVisibility(
            visible = !isRecording,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)
                )
                .padding(end = 16.dp, top = 12.dp)
        ) {
            LiquidGlassCircle(
                backdrop = cameraBackdrop,
                onClick = {
                    flash = when (flash) {
                        FlashMode.OFF -> FlashMode.ON
                        FlashMode.ON -> FlashMode.AUTO
                        FlashMode.AUTO -> FlashMode.OFF
                    }
                }
            ) {
                Icon(
                    imageVector = when (flash) {
                        FlashMode.OFF -> AppIcons.FlashOff
                        FlashMode.ON -> AppIcons.FlashOn
                        FlashMode.AUTO -> AppIcons.FlashAuto
                    },
                    contentDescription = "Flash",
                    tint = if (flash == FlashMode.OFF) Color.White else Color(0xFFFFD60A),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // ── Sticker picker palette (drops down from top-center when open) ─
        // Top-only `safeDrawing` inset so the palette clears the status bar +
        // any cutout the device has; the extra 64dp puts it just below the X /
        // flash row.
        AnimatedVisibility(
            visible = stickerPickerOpen && !isRecording,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(top = 64.dp)
        ) {
            val emojis = listOf("😀", "😎", "❤️", "🔥", "✨", "🎉", "🌈", "🌟")
            Row(
                modifier = Modifier
                    .glass(cameraBackdrop, rememberGlassState(cameraBackdrop))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                emojis.forEach { e ->
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable {
                                val cx = screenSizePx.width / 2f - stickerSizePx / 2f
                                val cy = screenSizePx.height / 2f - stickerSizePx / 2f
                                stickers += CamSticker(e, cx, cy)
                                stickerPickerOpen = false
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = e, fontSize = 24.sp)
                    }
                }
                // Trash button — clear all placed stickers.
                if (stickers.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f))
                            .clickable { stickers.clear() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "✕", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // ── Zoom selector: the home-screen `LiquidBottomTabs` themed dark + yellow +
        // SF Pro ExtraBold. Built-in drag-the-indicator-between-presets swipe is back.
        //
        // Two sources of selection change exist and we have to treat them differently:
        //   1. User TAPS / DRAGS the bar → snap zoom to the chosen preset.
        //   2. PINCH on the preview moves `requestedZoom`, which moves `selectedZoomIdx`
        //      (closest preset), which the bar reflects by sliding the indicator. We
        //      must NOT then snap zoom back to the preset, or pinch would be clobbered.
        // We distinguish in `onTabSelected` by checking whether the current zoom is
        // already near the preset — if it is, the change was pinch-driven and we leave
        // zoom alone. Tap also calls `LiquidBottomTab.onClick` directly, which forces
        // the exact preset zoom regardless.
        val selectedZoomIdx by remember {
            derivedStateOf {
                var bestIdx = 0
                var bestDist = Float.POSITIVE_INFINITY
                zoomLevels.forEachIndexed { i, z ->
                    val d = kotlin.math.abs(z - requestedZoom)
                    if (d < bestDist) { bestDist = d; bestIdx = i }
                }
                bestIdx
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 226.dp, start = 80.dp, end = 80.dp)
                .widthIn(max = 220.dp)
        ) {
            LiquidBottomTabs(
                selectedTabIndex = { selectedZoomIdx },
                onTabSelected = { idx ->
                    val target = zoomLevels[idx]
                    // Only snap to the preset when this index change wasn't already
                    // driven by a pinch sitting between presets.
                    if (kotlin.math.abs(requestedZoom - target) > 0.05f) {
                        requestedZoom = target
                    }
                },
                backdrop = cameraBackdrop,
                tabsCount = zoomLevels.size,
                accentColor = Color(0xFFFFD60A)
            ) {
                zoomLevels.forEachIndexed { idx, z ->
                    val isSelected = idx == selectedZoomIdx
                    LiquidBottomTab(onClick = { requestedZoom = z }) {
                        Text(
                            text = if (isSelected) formatZoom(requestedZoom) else formatZoom(z),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        // ── Bottom row: stickers · shutter · flip ─────────────────────────
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 96.dp, start = 24.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left slot: stickers wand normally, pause/resume button while recording.
            // Fixed size so the centre big button doesn't shift when slots swap content.
            Box(
                modifier = Modifier.size(52.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isRecording) {
                    LiquidGlassCircle(
                        backdrop = cameraBackdrop,
                        size = 44.dp,
                        onClick = togglePause
                    ) {
                        Icon(
                            imageVector = if (isPaused) AppIcons.PlayArrow else AppIcons.Pause,
                            contentDescription = if (isPaused) "Resume" else "Pause",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    LiquidGlassCircle(
                        backdrop = cameraBackdrop,
                        size = 52.dp,
                        onClick = { stickerPickerOpen = !stickerPickerOpen }
                    ) {
                        Icon(
                            AppIcons.AutoAwesome,
                            "Stickers",
                            tint = if (stickerPickerOpen) Color(0xFFFFD60A) else Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Center button. In Photo mode it's the classic white-ring shutter; in Video
            // mode it's the red record button that morphs into a red rounded square
            // while recording. The outer white ring stays the same size in both modes
            // so the button stays anchored visually as the user flips between modes.
            BigCenterButton(
                cameraMode = cameraMode,
                isCapturing = isCapturing,
                isRecording = isRecording,
                onPhotoTap = {
                    isCapturing = true
                    capture(
                        context = context,
                        imageCapture = imageCapture,
                        ioExecutor = ioExecutor,
                        mainExecutor = mainExecutor,
                        stickers = stickers.toSnapshots(),
                        screenSize = screenSizePx,
                        stickerSizePx = stickerSizePx,
                        onResult = { uri ->
                            isCapturing = false
                            if (uri != null) onCapture(uri)
                        }
                    )
                },
                onVideoTap = { if (isRecording) stopRecording() else startRecording() },
                // Hold-to-record in photo mode: press-and-hold starts a video,
                // releasing stops it and delivers the clip through onCapture.
                onHoldStart = { if (!isRecording) startRecording() },
                onHoldEnd = { if (isRecording) stopRecording() }
            )

            // Right slot: flip camera, hidden while recording. Empty Box keeps the
            // slot's width so the center big button stays centred.
            Box(
                modifier = Modifier.size(52.dp),
                contentAlignment = Alignment.Center
            ) {
                if (!isRecording) {
                    LiquidGlassCircle(
                        backdrop = cameraBackdrop,
                        size = 52.dp,
                        onClick = {
                            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK)
                                CameraSelector.LENS_FACING_FRONT
                            else
                                CameraSelector.LENS_FACING_BACK
                        }
                    ) {
                        Icon(
                            AppIcons.FlipCameraIos,
                            "Switch camera",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        // ── Time pill — floats just above the centre button while recording ────
        AnimatedVisibility(
            visible = isRecording,
            enter = fadeIn() + scaleIn(initialScale = 0.85f),
            exit = fadeOut() + scaleOut(targetScale = 0.85f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 184.dp)
        ) {
            RecordTimePill(elapsedSec = elapsedSec)
        }

        // ── Photo / Video mode-switch footer ──────────────────────────────────
        // The home-screen `LiquidBottomTabs` themed dark + yellow accent, so swiping
        // the indicator between Photo and Video works (the previous custom pill only
        // supported taps). Hidden while recording — modes can't change mid-take.
        AnimatedVisibility(
            visible = !isRecording,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp, start = 90.dp, end = 90.dp)
                .widthIn(max = 200.dp)
        ) {
            val modes = listOf(CameraMode.PHOTO, CameraMode.VIDEO)
            val selectedModeIdx = if (cameraMode == CameraMode.PHOTO) 0 else 1
            LiquidBottomTabs(
                selectedTabIndex = { selectedModeIdx },
                onTabSelected = { idx -> cameraMode = modes[idx] },
                backdrop = cameraBackdrop,
                tabsCount = modes.size,
                accentColor = Color(0xFFFFD60A)
            ) {
                modes.forEachIndexed { idx, mode ->
                    LiquidBottomTab(onClick = { cameraMode = mode }) {
                        Text(
                            text = if (mode == CameraMode.PHOTO) "Photo" else "Video",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                            fontFamily = SFFontFamily,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = isCapturing, enter = fadeIn(), exit = fadeOut()) {
            Box(modifier = Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.65f)))
        }
    }
}

/**
 * The big centre button. Same 76dp outer ring in both modes so it doesn't shift when
 * the user flips between Photo and Video — only the fill changes:
 *   - Photo: 58dp solid-white inner circle, the iOS-style shutter.
 *   - Video idle: 58dp solid-red inner circle.
 *   - Video recording: 24dp red rounded square (6dp corner).
 * The size + corner radius of the inner shape animate via `animateDpAsState(tween(280))`,
 * which makes the start-recording tap morph the red circle into the square smoothly.
 */
@Composable
private fun BigCenterButton(
    cameraMode: CameraMode,
    isCapturing: Boolean,
    isRecording: Boolean,
    onPhotoTap: () -> Unit,
    onVideoTap: () -> Unit,
    // Hold-to-record (photo mode): long-press starts a video recording,
    // releasing the finger stops it. Both no-op by default so existing call
    // sites keep their behaviour.
    onHoldStart: () -> Unit = {},
    onHoldEnd: () -> Unit = {}
) {
    val isVideo = cameraMode == CameraMode.VIDEO
    // The red morphing square shows whenever we're actually recording —
    // including a hold-to-record in photo mode.
    val innerSize by animateDpAsState(
        targetValue = if (isRecording) 24.dp else 58.dp,
        animationSpec = tween(280),
        label = "center-inner-size"
    )
    val innerCorner by animateDpAsState(
        targetValue = if (isRecording) 6.dp else 29.dp,
        animationSpec = tween(280),
        label = "center-inner-corner"
    )
    val innerColor = if (isVideo || isRecording) Color(0xFFFF3B30) else Color.White
    Box(
        modifier = Modifier
            .size(76.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.25f))
            .border(4.dp, Color.White, CircleShape)
            .pointerInput(isVideo, isCapturing) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (isCapturing) return@awaitEachGesture
                    if (isVideo) {
                        // Video mode: a plain tap toggles recording.
                        var upSeen = false
                        while (!upSeen) {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { upSeen = true; onVideoTap() }
                        }
                    } else {
                        // Photo mode: tap = photo, hold = record until release.
                        // Elapsed time is tracked via uptimeMillis per event (same
                        // pattern as AppDropdown) because AwaitPointerEventScope is
                        // @RestrictsSuspension and can't run withTimeout.
                        val longPressMs = viewConfiguration.longPressTimeoutMillis
                        val t0 = down.uptimeMillis
                        var recording = false
                        var finished = false
                        while (!finished) {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.id == down.id }
                            if (ch == null) {
                                if (recording) onHoldEnd()
                                finished = true
                            } else {
                                if (!recording && ch.pressed && ch.uptimeMillis - t0 >= longPressMs) {
                                    recording = true
                                    onHoldStart()
                                }
                                if (!ch.pressed) {
                                    if (recording) onHoldEnd() else onPhotoTap()
                                    finished = true
                                }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(innerCorner))
                .background(innerColor)
        )
    }
}

/**
 * The "00:01" pill that floats above the record button while recording. Each digit is
 * animated independently via `AnimatedContent` — the previous glyph slides up off the
 * top of the pill while the new one slides in from the bottom. 120ms is just under the
 * threshold where the eye perceives it as a discrete swap rather than an instant pop,
 * which matches the user's "very fast and unnoticeable" brief.
 */
@Composable
private fun RecordTimePill(elapsedSec: Int) {
    val mins = (elapsedSec / 60).coerceAtMost(99)
    val secs = elapsedSec % 60
    val mTens = (mins / 10).toString()[0]
    val mOnes = (mins % 10).toString()[0]
    val sTens = (secs / 10).toString()[0]
    val sOnes = (secs % 10).toString()[0]
    Row(
        modifier = Modifier
            .clip(Capsule())
            .background(Color(0xFFFF3B30))
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RollingDigit(mTens)
        RollingDigit(mOnes)
        Text(
            text = ":",
            color = Color.White,
            fontSize = 15.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold
        )
        RollingDigit(sTens)
        RollingDigit(sOnes)
    }
}

@Composable
private fun RollingDigit(digit: Char) {
    AnimatedContent(
        targetState = digit,
        transitionSpec = {
            (slideInVertically(animationSpec = tween(120)) { fullHeight -> fullHeight } togetherWith
                slideOutVertically(animationSpec = tween(120)) { fullHeight -> -fullHeight })
        },
        label = "rolling-digit"
    ) { d ->
        Text(
            text = d.toString(),
            color = Color.White,
            fontSize = 15.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold
        )
    }
}

private enum class FlashMode { OFF, ON, AUTO }
private enum class CameraMode { PHOTO, VIDEO }

/**
 * One placed sticker. Position is in screen pixels (top-left of the glyph box). The
 * fields are state-backed so dragging triggers recomposition of just the affected sticker.
 */
private class CamSticker(val emoji: String, initialX: Float, initialY: Float) {
    var x by mutableFloatStateOf(initialX)
    var y by mutableFloatStateOf(initialY)
}

private fun List<CamSticker>.toSnapshots(): List<StickerSnapshot> =
    map { StickerSnapshot(it.emoji, it.x, it.y) }

private data class StickerSnapshot(val emoji: String, val x: Float, val y: Float)

/** "0.5×" / "1×" / "1.3×" / "10×" — strips the decimal when the value is whole. */
private fun formatZoom(z: Float): String {
    val rounded = kotlin.math.round(z * 10f) / 10f
    return if (kotlin.math.abs(rounded - rounded.toInt().toFloat()) < 0.001f) {
        "${rounded.toInt()}×"
    } else {
        "${rounded}×"
    }
}

private fun Camera.clampZoom(requested: Float): Float {
    val state = cameraInfo.zoomState.value ?: return requested
    return requested.coerceIn(state.minZoomRatio, state.maxZoomRatio)
}

/**
 * Round glass button over the live camera preview: the library's glass, and its press
 * (grows, leans after the finger, lights up where it is touched).
 */
@Composable
private fun LiquidGlassCircle(
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val state = rememberGlassState(backdrop)
    val press = rememberGlassPress(state)
    GlassSurface(
        backdrop,
        modifier
            .size(size)
            .glassPressable(press, true, onClick),
        state = state,
        merge = true
    ) {
        Box(Modifier.onGlass(state), contentAlignment = Alignment.Center) { content() }
    }
}

private fun capture(
    context: Context,
    imageCapture: ImageCapture,
    ioExecutor: Executor,
    mainExecutor: Executor,
    stickers: List<StickerSnapshot>,
    screenSize: IntSize,
    stickerSizePx: Float,
    onResult: (Uri?) -> Unit
) {
    val dir = File(context.cacheDir, "captures").apply { mkdirs() }
    val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
    val output = ImageCapture.OutputFileOptions.Builder(file)
        // Save in TRUE orientation — never horizontally mirrored, even for the
        // front camera. The preview is un-mirrored to match (see scaleX above),
        // so what you frame is what you get, in correct (readable) orientation.
        .setMetadata(ImageCapture.Metadata().apply { isReversedHorizontal = false })
        .build()
    imageCapture.takePicture(
        output,
        ioExecutor,
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                // ALWAYS normalise EXIF rotation into the pixels (and bake any
                // stickers). Phone cameras save the sensor frame plus an EXIF
                // orientation tag; consumers that decode without honouring EXIF
                // (e.g. the story editor's BitmapFactory.decodeStream) would show
                // the photo rotated 90°. Baking upright here makes the JPEG
                // correct for every downstream viewer.
                runCatching {
                    bakeStickersIntoJpeg(file, stickers, screenSize, stickerSizePx)
                }.onFailure { DebugState.log("Camera", "orientation bake failed: ${it.message}") }
                val authority = "${context.packageName}.fileprovider"
                val uri = try {
                    androidx.core.content.FileProvider.getUriForFile(context, authority, file)
                } catch (_: Throwable) {
                    Uri.fromFile(file)
                }
                mainExecutor.execute { onResult(uri) }
            }
            override fun onError(exception: ImageCaptureException) {
                DebugState.log("Camera", "capture failed: ${exception.message}")
                mainExecutor.execute { onResult(null) }
            }
        }
    )
}

/**
 * Normalise the saved JPEG's orientation and (optionally) bake stickers.
 *
 * Reads the EXIF orientation and rotates/flips the pixels so the bitmap is upright,
 * then — only when there are stickers — paints each emoji at the same screen-relative
 * position the user placed it, and re-saves with the EXIF tag cleared. This runs on
 * EVERY capture so consumers that decode without honouring EXIF (e.g. the story
 * editor's BitmapFactory.decodeStream) don't show the photo rotated 90°. When the
 * image is already upright and there are no stickers, it leaves the file untouched to
 * avoid a needless re-encode.
 */
private fun bakeStickersIntoJpeg(
    file: File,
    stickers: List<StickerSnapshot>,
    screenSize: IntSize,
    stickerSizePx: Float
) {
    val orientation = try {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    } catch (_: Throwable) {
        ExifInterface.ORIENTATION_NORMAL
    }
    val hasStickers = stickers.isNotEmpty() && screenSize.width > 0 && screenSize.height > 0
    // Already upright and nothing to paint → leave the JPEG untouched (no re-encode).
    if (orientation == ExifInterface.ORIENTATION_NORMAL && !hasStickers) return
    val raw = BitmapFactory.decodeFile(file.absolutePath) ?: return
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
    }
    val display = if (matrix.isIdentity) raw
    else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        .also { if (it !== raw) raw.recycle() }

    // Make the bitmap mutable so we can paint onto it.
    val mutable = if (display.isMutable) display
    else display.copy(Bitmap.Config.ARGB_8888, true).also { display.recycle() }

    if (hasStickers) {
        val canvas = Canvas(mutable)
        val paint = Paint().apply {
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }
        // FILL_CENTER scales the image so it covers the view; the visible portion is the
        // centred (screenW × screenH) crop of the scaled image. We compute the same scale +
        // crop offset so a sticker at screen (sx, sy) lands at the right pixel in the bitmap.
        val scale = maxOf(
            mutable.width.toFloat() / screenSize.width,
            mutable.height.toFloat() / screenSize.height
        )
        val scaledW = screenSize.width * scale
        val scaledH = screenSize.height * scale
        val offsetX = (mutable.width - scaledW) / 2f
        val offsetY = (mutable.height - scaledH) / 2f
        paint.textSize = stickerSizePx * scale
        val fm = paint.fontMetrics
        for (st in stickers) {
            val cxScreen = st.x + stickerSizePx / 2f
            val cyScreen = st.y + stickerSizePx / 2f
            val cx = offsetX + cxScreen * scale
            val cy = offsetY + cyScreen * scale
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(st.emoji, cx, baseline, paint)
        }
    }

    FileOutputStream(file).use { fos ->
        mutable.compress(Bitmap.CompressFormat.JPEG, 92, fos)
    }
    mutable.recycle()

    // The bitmap is now upright; clear the EXIF orientation tag so viewers don't rotate again.
    runCatching {
        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL.toString()
        )
        exif.saveAttributes()
    }
}
