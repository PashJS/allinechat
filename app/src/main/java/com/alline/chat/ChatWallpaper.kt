package com.alline.chat

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.components.GlassBackButton

// ═════════════════════════════════════════════════════════════════════
//  Chat wallpaper picker (Chat Settings → Chat wallpaper).
//
//  Three kinds of wallpaper, persisted in ChatSettings.wallpaper:
//    ""          → the plain page
//    "#RRGGBB"   → a solid colour
//    "file://…"  → a custom photo copied into the app's files dir
//
//  Matches the other settings sub-pages' chrome: PAGE_BG surface + a
//  pinned glass chevron header. A live preview with sample bubbles sits
//  on top so the choice reads at a glance.
// ═════════════════════════════════════════════════════════════════════

private const val WP_PAGE_BG = 0xFFF0F0F3

/**
 * The photo wallpaper, decoded once for the app at the screen's size and kept in memory.
 * Chats draw it straight from here: no async load, no decode, nothing to wait for while a
 * chat slides open. Loaded from HomeScreen whenever the wallpaper setting changes.
 */
object ChatPhotoWallpaper {
    var image by mutableStateOf<ImageBitmap?>(null); private set
    private var loadedFor: String? = null

    fun isPhoto(wallpaper: String) = wallpaper.startsWith("file://") || wallpaper.startsWith("/")

    suspend fun load(context: Context, wallpaper: String) {
        if (!isPhoto(wallpaper)) { image = null; loadedFor = null; return }
        if (loadedFor == wallpaper && image != null) return
        loadedFor = wallpaper
        val file = File(wallpaper.removePrefix("file://"))
        val dm = context.resources.displayMetrics
        val decoded = withContext(Dispatchers.IO) {
            runCatching { decode(file, dm.widthPixels, dm.heightPixels) }.getOrNull()
        }
        if (loadedFor == wallpaper) image = decoded
    }

    /** Big enough to cover the screen when cropped, never bigger than the photo. */
    private fun decode(file: File, screenW: Int, screenH: Int): ImageBitmap? {
        if (!file.exists()) return null
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val src = android.graphics.ImageDecoder.createSource(file)
            return android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                val w = info.size.width; val h = info.size.height
                val s = maxOf(screenW.toFloat() / w, screenH.toFloat() / h).coerceAtMost(1f)
                decoder.setTargetSize(maxOf(1, (w * s).toInt()), maxOf(1, (h * s).toInt()))
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_HARDWARE
            }.asImageBitmap()
        }
        // Older phones: sample down, then turn it the way the camera held it.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val rotation = runCatching {
            when (android.media.ExifInterface(file.path).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        val sideways = rotation == 90f || rotation == 270f
        val w = if (sideways) bounds.outHeight else bounds.outWidth
        val h = if (sideways) bounds.outWidth else bounds.outHeight
        var sample = 1
        while (w / (sample * 2) >= screenW && h / (sample * 2) >= screenH) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        if (rotation == 0f) return bmp.asImageBitmap()
        val m = android.graphics.Matrix().apply { postRotate(rotation) }
        return android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).asImageBitmap()
    }
}

private val WALLPAPER_COLORS = listOf(
    "#DCE8FB", "#D7F0E1", "#FCE4D6", "#E8DEFB", "#FBDCEA",
    "#E9E9EC", "#CFE9EC", "#EFE7D6", "#FADADD", "#1C1C2E"
)

@Composable
fun WallpaperPickerScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val contentBackdrop = rememberGlassBackdrop()
    val current = ChatSettings.wallpaper

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@runCatching null
                    val f = File(context.filesDir, "chat_wallpaper_${System.currentTimeMillis()}.jpg")
                    f.writeBytes(bytes)
                    // Drop any previous wallpaper files so they don't pile up.
                    context.filesDir.listFiles { _, n -> n.startsWith("chat_wallpaper_") && n != f.name }
                        ?.forEach { it.delete() }
                    f.absolutePath
                }.getOrNull()
            }
            if (path != null) ChatSettings.chooseWallpaper("file://$path")
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            WallpaperPreview(current)

            Spacer(Modifier.height(28.dp))
            SectionLabel(stringResource(R.string.wallpaper_section))
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card).padding(16.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OptionTile(
                        label = stringResource(R.string.wallpaper_default),
                        selected = current.isEmpty(),
                        modifier = Modifier.weight(1f),
                        onClick = { ChatSettings.chooseWallpaper("") }
                    ) {
                        // The default: the plain chat page.
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(if (AppTheme.dark) DarkPage else Color.White)
                        )
                    }
                    OptionTile(
                        label = stringResource(R.string.wallpaper_doodle),
                        selected = current == ChatSettings.WALLPAPER_DOODLE,
                        modifier = Modifier.weight(1f),
                        onClick = { ChatSettings.chooseWallpaper(ChatSettings.WALLPAPER_DOODLE) }
                    ) {
                        // The Alline doodle, at true size.
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(if (AppTheme.dark) DarkPage else Color.White)
                        ) { ChatDoodleBackground() }
                    }
                    OptionTile(
                        label = stringResource(R.string.wallpaper_photo),
                        selected = current.startsWith("file"),
                        modifier = Modifier.weight(1f),
                        onClick = { photoPicker.launch("image/*") }
                    ) {
                        Box(
                            Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF8E8E93), Color(0xFFC7C7CC)))),
                            contentAlignment = Alignment.Center
                        ) {
                            androidx.compose.material3.Icon(AppIcons.PhotoCamera, null, tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            SectionLabel("COLORS")
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WALLPAPER_COLORS.chunked(5).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { hex ->
                            ColorSwatch(
                                hex = hex,
                                selected = current.equals(hex, ignoreCase = true),
                                modifier = Modifier.weight(1f)
                            ) { ChatSettings.chooseWallpaper(hex) }
                        }
                        // Pad a short final row so swatches keep their size.
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // Pinned glass header — chevron + centered title.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Box(
                modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)
            ) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Chat Wallpaper",
                    fontSize = 24.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppTheme.textPrimary.copy(0.4f),
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
}

/** Live preview of the chosen wallpaper, with two sample chat bubbles. */
@Composable
private fun WallpaperPreview(wallpaper: String) {
    val color = remember(wallpaper) {
        if (wallpaper.startsWith("#")) runCatching { Color(android.graphics.Color.parseColor(wallpaper)) }.getOrNull() else null
    }
    val file = remember(wallpaper) {
        if (wallpaper.startsWith("file://") || wallpaper.startsWith("/")) File(wallpaper.removePrefix("file://")).takeIf { it.exists() } else null
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(28.dp))
            .then(
                when {
                    color != null -> Modifier.background(color)
                    AppTheme.dark -> Modifier.background(Brush.linearGradient(listOf(AppTheme.pageTop, AppTheme.pageBottom)))
                    else -> Modifier.background(AppTheme.card)
                }
            )
    ) {
        if (wallpaper == ChatSettings.WALLPAPER_DOODLE) ChatDoodleBackground()
        if (file != null) {
            AsyncImage(model = file, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SampleBubble(stringResource(R.string.wallpaper_preview_out), mine = false)
            SampleBubble(stringResource(R.string.wallpaper_preview_in), mine = true, modifier = Modifier.align(Alignment.End))
        }
    }
}

@Composable
private fun SampleBubble(text: String, mine: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (mine) AppTheme.accent else Color.White)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(text, color = if (mine) Color.White else Color.Black, fontSize = 14.sp)
    }
}

@Composable
private fun OptionTile(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(AppTheme.cardAlt)
                .then(if (selected) Modifier.border(2.5.dp, AppTheme.accent, RoundedCornerShape(16.dp)) else Modifier)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
        ) {
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(16.dp))) { content() }
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppTheme.textPrimary.copy(0.7f))
    }
}

@Composable
private fun ColorSwatch(hex: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = remember(hex) { runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.White) }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(c)
            .then(if (selected) Modifier.border(2.5.dp, AppTheme.accent, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            androidx.compose.material3.Icon(
                AppIcons.Check, null,
                tint = if (swatchLuminance(c) > 0.6f) Color.Black else Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private fun swatchLuminance(c: Color): Float = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
