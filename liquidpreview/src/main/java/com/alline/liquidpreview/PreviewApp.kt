package com.alline.liquidpreview

import com.adamglin.phosphoricons.regular.MagnifyingGlass
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.alline.liquidglass.components.GlassIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.ChatCircle
import com.adamglin.phosphoricons.regular.Drop
import com.adamglin.phosphoricons.regular.Image
import com.adamglin.phosphoricons.regular.SlidersHorizontal
import com.adamglin.phosphoricons.regular.Sparkle
import com.adamglin.phosphoricons.regular.Sun
import com.alline.liquidglass.GlassAccessibility
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassDebug
import com.alline.liquidglass.GlassPath
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.LightDirection
import com.alline.liquidglass.LocalGlassAccessibility
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.LocalGlassLight
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.components.GlassLabel
import com.alline.liquidglass.components.GlassSheet
import com.alline.liquidglass.components.GlassSlider
import com.alline.liquidglass.components.GlassTabBarDefaults
import com.alline.liquidglass.components.GlassToggle
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.rememberTiltLight
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.math.roundToInt

enum class Engine(val label: String) { Ours("Ours"), Kyant("Kyant (app today)") }

enum class Screen(val label: String, val icon: ImageVector) {
    Gallery("Gallery", PhosphorIcons.Regular.Sparkle),
    Merge("Merge", PhosphorIcons.Regular.Drop),
    Light("Light", PhosphorIcons.Regular.Sun),
    Chat("Chat", PhosphorIcons.Regular.ChatCircle),
    // iOS 27 puts search back in the tab bar, as its last tab
    Search("Search", PhosphorIcons.Regular.MagnifyingGlass),
}

/** Everything the preview can switch, plus the live-tuned glass style. */
@Stable
/** iOS 27's Liquid Glass setting. */
enum class GlassLook(val label: String, val tinting: Float) {
    Clear("More clear", -1f),
    Default("Default", 0f),
    Tinted("More tinted", 1f),
}

class PreviewModel {
    var wall by mutableStateOf(Wall.Photo)

    /** The photo picked from the gallery for the "Your photo" background. */
    var picked by mutableStateOf<ImageBitmap?>(null)
    var engine by mutableStateOf(Engine.Ours)
    var screen by mutableStateOf(Screen.Gallery)
    var settings by mutableStateOf(false)
    var menuOpen by mutableStateOf(false)
    var sheetOpen by mutableStateOf(false)
    var tilt by mutableStateOf(true)
    var lightAngle by mutableFloatStateOf(-90f)
    var showFrames by mutableStateOf(true)
    var minimized by mutableStateOf(false)
    var reduceTransparency by mutableStateOf(false)
    var reduceMotion by mutableStateOf(false)
    var increaseContrast by mutableStateOf(false)
    var look by mutableStateOf(GlassLook.Default)
    var path by mutableStateOf(GlassPath.Auto)

    var blur by mutableFloatStateOf(0f)
    var bevel by mutableFloatStateOf(0f)
    var refraction by mutableFloatStateOf(0f)
    var dispersion by mutableFloatStateOf(0f)
    var highlight by mutableFloatStateOf(0f)
    var tint by mutableFloatStateOf(0f)
    var shadow by mutableFloatStateOf(0f)
    var spacing by mutableFloatStateOf(0f)
    var saturation by mutableFloatStateOf(0f)

    /** How much container colour lies over the tab bar. */
    var footerTint by mutableFloatStateOf(GlassTabBarDefaults.CONTAINER_ALPHA)

    init {
        reset()
    }

    fun reset() {
        val r = GlassStyles.Regular
        blur = r.blur.value
        bevel = r.bevel.value
        refraction = r.refraction.value
        dispersion = r.dispersion
        highlight = r.highlight
        tint = r.lightTint.alpha
        shadow = r.shadowAlpha
        spacing = r.spacing.value
        saturation = r.saturation
        footerTint = GlassTabBarDefaults.CONTAINER_ALPHA
    }

    /** The dark tint for a light tint of [tint], in the style's own proportion. */
    private fun darkShare(s: GlassStyle, tint: Float) =
        (s.darkTint.alpha * tint / s.lightTint.alpha.coerceAtLeast(0.01f)).coerceAtMost(1f)

    /** Regular glass with the tuning sliders applied; every "regular" control uses it. */
    val style: GlassStyle
        get() = GlassStyles.Regular.copy(
            blur = blur.dp,
            bevel = bevel.dp,
            refraction = refraction.dp,
            dispersion = dispersion,
            highlight = highlight,
            lightTint = GlassStyles.Regular.lightTint.copy(alpha = tint),
            darkTint = GlassStyles.Regular.darkTint.copy(alpha = darkShare(GlassStyles.Regular, tint)),
            shadowAlpha = shadow,
            spacing = spacing.dp,
            saturation = saturation,
        )

    /** The tab bar's glass (deeper rim, more frost) with the same sliders' look applied. */
    val barStyle: GlassStyle
        get() = GlassStyles.Bar.copy(
            dispersion = dispersion,
            highlight = highlight,
            lightTint = GlassStyles.Bar.lightTint.copy(alpha = tint),
            darkTint = GlassStyles.Bar.darkTint.copy(alpha = darkShare(GlassStyles.Bar, tint)),
            shadowAlpha = shadow,
            saturation = saturation,
        )
}

@Composable
fun PreviewApp(model: PreviewModel? = null) {
    val m = model ?: remember { PreviewModel() }
    val glass = rememberGlassBackdrop()
    val kyant = rememberLayerBackdrop()
    val tilted = rememberTiltLight(enabled = m.tilt && !m.reduceMotion)
    val manual = remember { mutableStateOf(LightDirection.Default) }
    SideEffect {
        manual.value = LightDirection.fromAngles(m.lightAngle, 40f)
        GlassDebug.path = m.path
    }
    val access = GlassAccessibility(m.reduceTransparency, m.reduceMotion, m.increaseContrast, m.look.tinting)
    // the photo picked last time, kept in the app's files
    val context = LocalContext.current
    val inspecting = LocalInspectionMode.current
    LaunchedEffect(Unit) {
        if (!inspecting && m.picked == null) m.picked = withContext(Dispatchers.IO) { PickedWall.load(context) }
    }

    CompositionLocalProvider(
        LocalGlassLight provides if (m.tilt) tilted else manual,
        LocalGlassAccessibility provides access,
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .glassSource(glass)
                    .then(if (m.engine == Engine.Kyant) Modifier.layerBackdrop(kyant) else Modifier)
            ) {
                BackgroundContent(m.wall, top = 132, bottom = 140, picked = m.picked)
            }

            when (m.engine) {
                Engine.Ours -> OurScreens(m, glass)
                Engine.Kyant -> KyantScreens(m, kyant)
            }

            if (m.screen != Screen.Chat) {
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 8.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassButton(
                        onClick = { m.engine = if (m.engine == Engine.Ours) Engine.Kyant else Engine.Ours },
                        backdrop = glass,
                        style = if (m.engine == Engine.Ours) m.style else GlassStyles.tinted(Color(0xFFFF9500)),
                    ) {
                        GlassLabel(if (m.engine == Engine.Ours) "Ours" else "Kyant", size = 15.sp)
                    }
                    GlassIconButton(
                        onClick = { m.settings = true },
                        backdrop = glass,
                        icon = PhosphorIcons.Regular.SlidersHorizontal,
                        contentDescription = "Settings",
                        style = m.style,
                    )
                }
            }
            if (m.showFrames) {
                FrameMeter(
                    Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(start = 16.dp, top = if (m.screen == Screen.Chat) 64.dp else 18.dp)
                )
            }
            SettingsSheet(m, glass)
        }
    }
}

@Composable
private fun SettingsSheet(m: PreviewModel, glass: GlassBackdrop) {
    val maxH = (LocalConfiguration.current.screenHeightDp * 0.72f).dp
    GlassSheet(visible = m.settings, onDismiss = { m.settings = false }, backdrop = glass) { sheet ->
        val ink = LocalGlassContentColor.current
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxH)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp)
        ) {
            GlassLabel("Liquid Preview", size = 22.sp, weight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            BasicText(
                "Our glass engine next to the Kyant glass the app uses today.",
                style = TextStyle(color = ink.copy(alpha = 0.6f), fontSize = 14.sp),
            )

            Section("Engine")
            Choice(Engine.entries, m.engine, { it.label }, sheet) { m.engine = it }

            Section("Background")
            Choice(Wall.entries, m.wall, { it.label }, sheet) { m.wall = it }
            Spacer(Modifier.height(8.dp))
            PickFromGallery(m, sheet)

            Section("Liquid Glass")
            Choice(GlassLook.entries, m.look, { it.label }, sheet) { m.look = it }

            Section("Behaviour")
            Switch("Tilt moves the light", m.tilt, sheet) { m.tilt = it }
            Switch("Frame time", m.showFrames, sheet) { m.showFrames = it }
            Switch("Minimised tab bar", m.minimized, sheet) { m.minimized = it }
            Switch("Reduce transparency", m.reduceTransparency, sheet) { m.reduceTransparency = it }
            Switch("Reduce motion", m.reduceMotion, sheet) { m.reduceMotion = it }
            Switch("Increase contrast", m.increaseContrast, sheet) { m.increaseContrast = it }

            Section("Drawing path")
            Choice(GlassPath.entries, m.path, {
                when (it) {
                    GlassPath.Auto -> "Auto"
                    GlassPath.BlurOnly -> "Android 12"
                    GlassPath.Plain -> "Android 11-"
                }
            }, sheet) { m.path = it }

            Section("Regular glass")
            Tune("Blur", m.blur, 0f, 20f, "dp", sheet) { m.blur = it }
            Tune("Edge width", m.bevel, 0f, 40f, "dp", sheet) { m.bevel = it }
            Tune("Refraction", m.refraction, 0f, 40f, "dp", sheet) { m.refraction = it }
            Tune("Dispersion", m.dispersion, 0f, 1f, "", sheet) { m.dispersion = it }
            Tune("Highlight", m.highlight, 0f, 1.6f, "", sheet) { m.highlight = it }
            Tune("Tint", m.tint, 0f, 0.6f, "", sheet) { m.tint = it }
            Tune("Saturation", m.saturation, 1f, 2.2f, "", sheet) { m.saturation = it }
            Tune("Shadow", m.shadow, 0f, 0.4f, "", sheet) { m.shadow = it }
            Tune("Merge spacing", m.spacing, 0f, 24f, "dp", sheet) { m.spacing = it }

            Section("Tab bar")
            Tune("Footer tint", m.footerTint, 0f, 0.8f, "", sheet) { m.footerTint = it }
            Spacer(Modifier.height(12.dp))
            GlassButton(onClick = { m.reset() }, backdrop = sheet, modifier = Modifier.fillMaxWidth()) {
                GlassLabel("Reset to defaults", size = 16.sp)
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(18.dp))
    GlassLabel(title.uppercase(), size = 12.sp, weight = FontWeight.SemiBold, color = LocalGlassContentColor.current.copy(alpha = 0.55f))
    Spacer(Modifier.height(8.dp))
}

/** Opens the system photo picker; the chosen photo becomes the "Your photo" background. */
@Composable
private fun PickFromGallery(m: PreviewModel, sheet: GlassBackdrop) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val image = withContext(Dispatchers.IO) { PickedWall.save(context, uri) }
                if (image != null) {
                    m.picked = image
                    m.wall = Wall.Gallery
                }
            }
        }
    }
    GlassButton(
        onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        backdrop = sheet,
        modifier = Modifier.height(44.dp),
    ) {
        GlassIcon(PhosphorIcons.Regular.Image, null, size = 20.dp)
        GlassLabel("Choose from gallery", size = 15.sp)
    }
}

/** The picked photo, scaled to at most 2048 px and kept as wall.jpg in the app's files. */
private object PickedWall {
    private const val MAX = 2048

    fun load(context: Context): ImageBitmap? {
        val f = File(context.filesDir, "wall.jpg")
        if (!f.exists()) return null
        return BitmapFactory.decodeFile(f.path)?.asImageBitmap()
    }

    fun save(context: Context, uri: Uri): ImageBitmap? = try {
        val bitmap = decode(context, uri) ?: return null
        File(context.filesDir, "wall.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bitmap.asImageBitmap()
    } catch (e: Exception) {
        null
    }

    private fun decode(context: Context, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder turns the photo upright by its EXIF orientation
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val longest = max(info.size.width, info.size.height)
                if (longest > MAX) {
                    val k = MAX.toFloat() / longest
                    decoder.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt())
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MAX) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }
}

@Composable
private fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, sheet: GlassBackdrop, onPick: (T) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { o ->
            GlassButton(
                onClick = { onPick(o) },
                backdrop = sheet,
                modifier = Modifier.height(40.dp),
                style = if (o == selected) GlassStyles.tinted(Color(0xFF0A84FF)) else GlassStyles.Regular,
            ) {
                GlassLabel(label(o), size = 15.sp, color = if (o == selected) Color.White else Color.Unspecified)
            }
        }
    }
}

@Composable
private fun Switch(label: String, on: Boolean, sheet: GlassBackdrop, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassLabel(label, Modifier.weight(1f), size = 16.sp, weight = FontWeight.Normal)
        GlassToggle(on, onChange, sheet)
    }
}

@Composable
private fun Tune(label: String, value: Float, min: Float, max: Float, unit: String, sheet: GlassBackdrop, onChange: (Float) -> Unit) {
    val shown = if (max - min > 5f) "${value.roundToInt()} $unit" else "%.2f".format(value)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GlassLabel(label, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Normal)
        GlassLabel(shown.trim(), size = 13.sp, weight = FontWeight.Normal, color = LocalGlassContentColor.current.copy(alpha = 0.55f))
    }
    GlassSlider((value - min) / (max - min), { onChange(min + it * (max - min)) }, sheet)
}

/**
 * What each frame actually costs, from the system's FrameMetrics, over the last frames drawn:
 * the total and how many missed the display's budget, then where the time went: the UI
 * thread (input, animation, layout, draw), syncing to the RenderThread, issuing the drawing
 * commands, and the GPU (Android 12+). It asks for no frames of its own and only redraws
 * itself a couple of times a second, so it doesn't skew what it measures.
 */
@Composable
fun FrameMeter(modifier: Modifier = Modifier) {
    val view = LocalView.current
    var text by remember { mutableStateOf("") }
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose { }
        val main = Handler(Looper.getMainLooper())
        val thread = HandlerThread("frame-meter").apply { start() }
        val budget = 1000f / (view.display?.refreshRate ?: 60f)
        val size = 90
        // per frame: total, UI thread, sync, command issue, GPU
        val frames = Array(5) { FloatArray(size) }
        var count = 0
        var fresh = 0
        var lastShown = 0L
        fun ms(metrics: FrameMetrics, id: Int) = metrics.getMetric(id) / 1e6f
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val i = count++ % size
            frames[0][i] = ms(metrics, FrameMetrics.TOTAL_DURATION)
            frames[1][i] = ms(metrics, FrameMetrics.INPUT_HANDLING_DURATION) + ms(metrics, FrameMetrics.ANIMATION_DURATION) +
                ms(metrics, FrameMetrics.LAYOUT_MEASURE_DURATION) + ms(metrics, FrameMetrics.DRAW_DURATION)
            frames[2][i] = ms(metrics, FrameMetrics.SYNC_DURATION)
            frames[3][i] = ms(metrics, FrameMetrics.COMMAND_ISSUE_DURATION)
            frames[4][i] = if (Build.VERSION.SDK_INT >= 31) ms(metrics, FrameMetrics.GPU_DURATION) else -1f
            fresh++
            val now = SystemClock.uptimeMillis()
            if (fresh >= 10 && now - lastShown > 500) {
                val n = minOf(count, size)
                val total = frames[0].copyOf(n)
                fun avg(k: Int) = frames[k].copyOf(n).average()
                val gpu = if (Build.VERSION.SDK_INT >= 31) " · gpu %.1f".format(avg(4)) else ""
                val line = "%.1f ms avg · %.1f worst · %d/%d over %.1f\nui %.1f · sync %.1f · cmd %.1f%s".format(
                    total.average(), total.max(), total.count { it > budget }, n, budget,
                    avg(1), avg(2), avg(3), gpu,
                )
                fresh = 0
                lastShown = now
                main.post { text = line }
            }
        }
        window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        onDispose {
            window.removeOnFrameMetricsAvailableListener(listener)
            thread.quitSafely()
        }
    }
    BasicText(
        text.ifEmpty { "frame time: waiting for frames" },
        modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        style = TextStyle(color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace),
    )
}
