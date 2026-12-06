package com.alline.chat

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Full-screen "New Post" composer (replaces the bottom sheet). The footer is
 * hidden while this is up (it's rendered at the app root above everything).
 */
@Composable
fun NewPostScreen(
    masterBackdrop: GlassBackdrop,
    onClose: () -> Unit,
    onPosted: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var mediaUrl by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var posting by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            uploading = true
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes != null) {
                preview = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                mediaUrl = NetworkModule.uploadImage(bytes, "image/jpeg")
            }
            uploading = false
        }
    }
    val canPost = text.isNotBlank() || mediaUrl != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(100f)
            .background(AppTheme.screenBg)
            .statusBarsPadding()
            .imePadding()
    ) {
        // Header.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                AppIcons.Close, "Close", tint = AppTheme.textPrimary,
                modifier = Modifier.size(26.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() }
            )
            Text("New Post", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.textPrimary, fontFamily = SFFontFamily, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (canPost && !posting) AppTheme.accent else AppTheme.accent.copy(0.4f))
                    .clickable(enabled = canPost && !posting) {
                        posting = true
                        scope.launch {
                            val ok = NetworkModule.addPost(text.trim(), mediaUrl, if (mediaUrl != null) "image" else null)
                            posting = false
                            if (ok) { onPosted(); onClose() }
                            else android.widget.Toast.makeText(context, "Couldn't post", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                if (posting) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                else Text("Post", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
            }
        }

        // Full-screen writing area.
        Box(modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 8.dp)) {
            if (text.isEmpty()) Text("What's on your mind?", color = AppTheme.textPrimary.copy(0.35f), fontSize = 19.sp, fontFamily = SFFontFamily)
            BasicTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxSize(),
                textStyle = TextStyle(fontSize = 19.sp, color = AppTheme.textPrimary, fontFamily = SFFontFamily, lineHeight = 26.sp)
            )
        }

        // Optional media preview.
        preview?.let {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(180.dp).clip(RoundedCornerShape(18.dp))) {
                Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).clip(CircleShape).background(Color.Black.copy(0.5f))
                        .clickable { preview = null; mediaUrl = null },
                    contentAlignment = Alignment.Center
                ) { Icon(AppIcons.Close, "Remove", tint = Color.White, modifier = Modifier.size(16.dp)) }
            }
        }

        // Bottom bar: add photo.
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.clip(RoundedCornerShape(percent = 50)).background(AppTheme.card).clickable { picker.launch("image/*") }.padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (uploading) CircularProgressIndicator(color = AppTheme.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    else Icon(AppIcons.PhotoCamera, null, tint = AppTheme.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add photo", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary, fontFamily = SFFontFamily)
                }
            }
        }
    }
}

// ── Story photo editor ───────────────────────────────────────────────────────

private data class StoryTextOverlay(val id: Int, val text: String, var x: Float, var y: Float, val color: Color)

/** A named colour-matrix filter preset. */
private data class StoryFilter(val name: String, val matrix: ColorMatrix?)

private val STORY_FILTERS: List<StoryFilter> = listOf(
    StoryFilter("Original", null),
    StoryFilter("Mono", ColorMatrix(floatArrayOf(
        0.33f, 0.33f, 0.33f, 0f, 0f,
        0.33f, 0.33f, 0.33f, 0f, 0f,
        0.33f, 0.33f, 0.33f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    ))),
    StoryFilter("Warm", ColorMatrix(floatArrayOf(
        1.15f, 0f, 0f, 0f, 12f,
        0f, 1.02f, 0f, 0f, 6f,
        0f, 0f, 0.9f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    ))),
    StoryFilter("Cool", ColorMatrix(floatArrayOf(
        0.9f, 0f, 0f, 0f, 0f,
        0f, 1.0f, 0f, 0f, 4f,
        0f, 0f, 1.2f, 0f, 12f,
        0f, 0f, 0f, 1f, 0f
    ))),
    StoryFilter("Vivid", ColorMatrix(floatArrayOf(
        1.35f, -0.15f, -0.15f, 0f, 0f,
        -0.15f, 1.35f, -0.15f, 0f, 0f,
        -0.15f, -0.15f, 1.35f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    ))),
    StoryFilter("Noir", ColorMatrix(floatArrayOf(
        0.45f, 0.45f, 0.45f, 0f, -20f,
        0.45f, 0.45f, 0.45f, 0f, -20f,
        0.45f, 0.45f, 0.45f, 0f, -20f,
        0f, 0f, 0f, 1f, 0f
    )))
)

private val PEN_COLORS = listOf(Color.White, Color.Black, Color(0xFFFF3B30), Color(0xFFFF9500), Color(0xFFFFCC00), Color(0xFF34C759), Color(0xFF007AFF), Color(0xFFAF52DE))

/**
 * Full-screen story editor for a captured photo: filters, freehand draw, and
 * draggable text. "Add to Story" flattens exactly what's on screen (via a
 * graphics-layer capture) and uploads it. Video editing is not handled here.
 */
@Composable
fun StoryEditorScreen(
    photoUri: Uri,
    onClose: () -> Unit,
    onAdded: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var bitmap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(photoUri) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openInputStream(photoUri)?.use { BitmapFactory.decodeStream(it) }?.asImageBitmap() }.getOrNull()
        }
    }

    var filterIndex by remember { mutableStateOf(0) }
    var mode by remember { mutableStateOf("none") } // none | draw
    var penColor by remember { mutableStateOf(Color.White) }
    val strokes = remember { mutableStateListOf<Pair<Color, MutableList<Offset>>>() }
    val texts = remember { mutableStateListOf<StoryTextOverlay>() }
    var nextTextId by remember { mutableStateOf(0) }
    var showTextDialog by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val graphicsLayer = rememberGraphicsLayer()

    Box(modifier = Modifier.fillMaxSize().zIndex(100f).background(Color.Black)) {
        // Capture region — everything drawn here is baked into the saved image.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    graphicsLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(graphicsLayer)
                }
        ) {
            bitmap?.let { bmp ->
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                    colorFilter = STORY_FILTERS[filterIndex].matrix?.let { ColorFilter.colorMatrix(it) }
                )
            }
            // Draw layer.
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (mode == "draw") Modifier.pointerInput(penColor) {
                            detectDragGestures(
                                onDragStart = { offset -> strokes.add(penColor to mutableListOf(offset)) },
                                onDrag = { change, _ -> strokes.lastOrNull()?.second?.add(change.position) }
                            )
                        } else Modifier
                    )
            ) {
                strokes.forEach { (color, points) ->
                    for (i in 1 until points.size) {
                        drawLine(color = color, start = points[i - 1], end = points[i], strokeWidth = 12f, cap = StrokeCap.Round)
                    }
                }
            }
            // Text overlays.
            texts.forEach { overlay ->
                Text(
                    overlay.text,
                    color = overlay.color,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = SFFontFamily,
                    modifier = Modifier
                        .offset { IntOffset(overlay.x.roundToInt(), overlay.y.roundToInt()) }
                        .pointerInput(overlay.id) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                val idx = texts.indexOfFirst { it.id == overlay.id }
                                if (idx >= 0) texts[idx] = texts[idx].copy(x = texts[idx].x + drag.x, y = texts[idx].y + drag.y)
                            }
                        }
                        .padding(6.dp)
                )
            }
        }

        // Top bar.
        Row(
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StudioIconBtn(AppIcons.Close, "Close") { onClose() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioIconBtn(AppIcons.Edit, "Text") { showTextDialog = true }
                StudioIconBtn(AppIcons.DriveFileRenameOutline, "Draw", active = mode == "draw") { mode = if (mode == "draw") "none" else "draw" }
                if (strokes.isNotEmpty()) StudioIconBtn(AppIcons.Replay, "Undo") { strokes.removeAt(strokes.lastIndex) }
            }
        }

        // Pen colours (draw mode).
        if (mode == "draw") {
            Row(
                modifier = Modifier.align(Alignment.CenterEnd).statusBarsPadding().padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PEN_COLORS.forEach { c ->
                        Box(
                            Modifier.size(if (penColor == c) 30.dp else 24.dp).clip(CircleShape).background(c)
                                .clickable { penColor = c }
                        )
                    }
                }
            }
        }

        // Bottom: filters + Add to Story.
        Column(modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().fillMaxWidth().padding(bottom = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                STORY_FILTERS.forEachIndexed { i, f ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(percent = 50))
                            .background(if (i == filterIndex) AppTheme.accent else Color.White.copy(0.15f))
                            .clickable { filterIndex = i }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(f.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White, fontFamily = SFFontFamily)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent)
                    .clickable(enabled = !saving && bitmap != null) {
                        saving = true
                        scope.launch {
                            StoryFeedState.publishing.value = true
                            val img = runCatching { graphicsLayer.toImageBitmap() }.getOrNull()
                            val ok = if (img != null) {
                                val bytes = withContext(Dispatchers.IO) {
                                    val bmp = img.asAndroidBitmap()
                                    java.io.ByteArrayOutputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it); it.toByteArray() }
                                }
                                val url = NetworkModule.uploadImage(bytes, "image/jpeg")
                                url != null && NetworkModule.addStory(url, "image")
                            } else false
                            saving = false
                            // Let the "Your Story" ring whirl for a beat back on
                            // the inbox before settling.
                            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                                { StoryFeedState.publishing.value = false }, 1600
                            )
                            if (ok) { onAdded(); onClose() }
                            else android.widget.Toast.makeText(context, "Couldn't add to story", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 28.dp, vertical = 14.dp)
            ) {
                if (saving) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                else Text("Add to Story", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = SFFontFamily)
            }
        }
    }

    if (showTextDialog) {
        GroupTextEditDialog(
            title = "Add text", initialText = "", placeholder = "Type something", singleLine = false,
            onConfirm = { v ->
                showTextDialog = false
                if (v.isNotBlank()) { texts.add(StoryTextOverlay(nextTextId++, v, 120f, 320f, penColor)); }
            },
            onDismiss = { showTextDialog = false }
        )
    }
}

@Composable
private fun StudioIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(40.dp).clip(CircleShape)
            .background(if (active) AppTheme.accent else Color.Black.copy(0.4f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

