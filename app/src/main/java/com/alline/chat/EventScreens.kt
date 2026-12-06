@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.alline.chat

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.RowScope
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.components.GlassIconButton
import com.alline.liquidglass.components.GlassToggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The event pages: creating/editing an event and viewing one, plus the small
 * pages each drills into (questions, reminders, my alarm, guests).
 *
 * They are built from the app's own parts so they feel like the rest of it:
 * grouped cards on the page background, a frosted header with a liquid-glass
 * back button, glass buttons, the app's AppDropdown for the ⋯ menu, its
 * LiquidToggle and drum-wheel time picker, and the same push/pop slide the
 * settings pages use. Anything that floats over the page (header buttons, the
 * menu, the RSVP bar) samples the page itself, so it refracts what scrolls
 * under it; glass inside the page samples the app backdrop, as settings does.
 *
 * Validation here only keeps people from submitting something obviously
 * broken; the server re-checks every field and is the authority.
 */

private val DANGER = Color(0xFFFF3B30)
private val GREEN = Color(0xFF34C759)
private val ORANGE = Color(0xFFFF9500)
private val PURPLE = Color(0xFFAF52DE)
private val BLUE = Color(0xFF007AFF)
private val GRAY = Color(0xFF8E8E93)
private val PINK = Color(0xFFFF2D55)

/** Wash for surfaces inside the page that are not glass themselves. */
private val contentGlass: Color
    get() = if (AppTheme.dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.72f)

private fun toast(context: android.content.Context, text: String) =
    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

// ─── Navigation ────────────────────────────────────────────────────────────

/**
 * Push / pop between a page and its sub-pages: the new page slides in over the
 * old one, which drifts a quarter-width left underneath — and back again.
 */
private fun pageSlide(forward: Boolean): ContentTransform {
    if (AppTheme.motionReduced) return fadeIn(tween(160)) togetherWith fadeOut(tween(160))
    val move = tween<androidx.compose.ui.unit.IntOffset>(340, easing = FastOutSlowInEasing)
    val t = if (forward) slideInHorizontally(move) { it } togetherWith slideOutHorizontally(move) { -it / 4 }
    else slideInHorizontally(move) { -it / 4 } togetherWith slideOutHorizontally(move) { it }
    // The page on the move is always the one on top.
    t.targetContentZIndex = if (forward) 1f else -1f
    return t
}

// ─── Page chrome ───────────────────────────────────────────────────────────

/**
 * Frosted page header: glass back button on the left, title in the middle.
 * [fade] 0 leaves it fully transparent (over the details hero); the title
 * fades with it.
 */
@Composable
private fun EvHeader(
    title: String,
    backdrop: GlassBackdrop,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backIcon: ImageVector = AppIcons.ArrowBackIosNew,
    fade: Float = 1f
) {
    Box(modifier.fillMaxWidth()) {
        if (fade > 0.01f) Box(Modifier.matchParentSize().graphicsLayer { alpha = fade }.pageHeaderBackground())
        Box(Modifier.statusBarsPadding().padding(top = 6.dp, bottom = 14.dp).fillMaxWidth().height(44.dp)) {
            GlassIconButton(
                onClick = onBack,
                backdrop = backdrop,
                icon = backIcon,
                contentDescription = if (backIcon == AppIcons.Close) "Close" else "Back",
                size = 44.dp,
                iconSize = if (backIcon == AppIcons.Close) 15.dp else 17.dp,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
            )
            Text(
                title,
                color = AppTheme.textPrimary,
                fontSize = 17.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp).graphicsLayer { alpha = fade }
            )
        }
    }
}

/**
 * A scrolling page under a pinned [EvHeader]. The content is captured into a
 * layer so the header's glass (and anything in [overlay]) refracts it.
 */
@Composable
private fun EvPage(
    title: String,
    onBack: () -> Unit,
    backIcon: ImageVector = AppIcons.ArrowBackIosNew,
    scroll: ScrollState = rememberScrollState(),
    overlay: @Composable BoxScope.(GlassBackdrop) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val layer = rememberGlassBackdrop()
    Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Box(Modifier.fillMaxSize().glassSource(layer).background(AppTheme.screenBg)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .verticalScroll(scroll)
                    .statusBarsPadding()
                    .padding(top = 64.dp, start = 16.dp, end = 16.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 36.dp),
                content = content
            )
        }
        EvHeader(title, layer, onBack, Modifier.align(Alignment.TopCenter), backIcon)
        overlay(layer)
    }
}

// ─── Building blocks ───────────────────────────────────────────────────────

/** A liquid-glass capsule. Primary = accent glass with white ink; otherwise frosted. */
@Composable
private fun GlassPill(
    label: String,
    onClick: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    danger: Boolean = false,
    // Only the look: a dimmed Create still answers a tap by saying what's missing.
    enabled: Boolean = true,
    busy: Boolean = false,
    height: Dp = 40.dp
) {
    val small = height < 38.dp
    val ink = when { primary -> Color.White; danger -> DANGER; else -> AppTheme.textPrimary }
    val dim by animateFloatAsState(if (enabled) 1f else 0.45f, tween(200), label = "pillDim")
    // Primary is a solid accent capsule — how iOS draws a prominent button;
    // the rest are glass.
    val pillContent: @Composable RowScope.() -> Unit = {
        if (busy) {
            CircularProgressIndicator(color = ink, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        } else {
            if (icon != null) {
                Icon(icon, null, tint = if (primary || danger) ink else AppTheme.accent, modifier = Modifier.size(if (small) 12.dp else 14.dp))
            }
            Text(label, color = ink, fontSize = if (small) 13.5.sp else 15.sp, fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
        }
    }
    if (primary) {
        Row(
            modifier.height(height).graphicsLayer { alpha = dim }
                .clip(RoundedCornerShape(50)).background(AppTheme.accent)
                .clickable(role = Role.Button) { if (!busy) onClick() }
                .padding(horizontal = if (small) 14.dp else 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            content = pillContent,
        )
    } else {
        GlassButton(
            onClick = { if (!busy) onClick() },
            backdrop = backdrop,
            modifier = modifier.height(height).graphicsLayer { alpha = dim },
            contentPadding = PaddingValues(horizontal = if (small) 14.dp else 18.dp),
            content = pillContent,
        )
    }
}

/** A rounded tile of glass with an icon over a label — the row of actions under the hero. */
@Composable
private fun QuickAction(icon: ImageVector, label: String, backdrop: GlassBackdrop, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, spring(dampingRatio = 0.55f, stiffness = 600f), label = "qaPress")
    GlassSurface(
        backdrop,
        modifier
            .height(60.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = src, indication = null, role = Role.Button, onClick = onClick),
        GlassShape.rounded(20.dp),
    ) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = AppTheme.accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(5.dp))
        Text(label, color = AppTheme.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Normal, maxLines = 1)
    }
}
}

@Composable
private fun EvCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(AppTheme.card), content = content)
}

@Composable
private fun EvDivider(inset: Dp = 58.dp) {
    Box(Modifier.fillMaxWidth().padding(start = inset).height(0.5.dp).background(AppTheme.divider))
}

@Composable
private fun EvSection(text: String) {
    Text(
        text.uppercase(), color = AppTheme.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 16.dp, top = 22.dp, bottom = 7.dp)
    )
}

@Composable
private fun EvFootnote(text: String, color: Color = AppTheme.textSecondary) {
    Text(text, color = color, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 7.dp))
}

@Composable
private fun IconTile(icon: ImageVector, color: Color) {
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(16.dp))
    }
}

/** One grouped-list row: tile, title (+ subtitle), value, and a chevron when it opens something. */
@Composable
private fun EvRow(
    title: String,
    icon: ImageVector? = null,
    tile: Color = GRAY,
    subtitle: String? = null,
    value: String? = null,
    titleColor: Color = AppTheme.textPrimary,
    onClick: (() -> Unit)? = null,
    chevron: Boolean = onClick != null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 14.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            IconTile(icon, tile)
            Spacer(Modifier.width(14.dp))
        } else Spacer(Modifier.width(2.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = titleColor, fontSize = 16.sp, fontWeight = FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = AppTheme.textSecondary, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (value != null) {
            Spacer(Modifier.width(8.dp))
            Text(value, color = AppTheme.textSecondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        if (chevron) {
            Spacer(Modifier.width(6.dp))
            Icon(AppIcons.ChevronRight, null, tint = AppTheme.textPrimary.copy(alpha = 0.25f), modifier = Modifier.size(14.dp))
        }
    }
}

/** A text field that is a card row, with an optional icon tile. */
@Composable
private fun EvTextRow(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    icon: ImageVector? = null,
    tile: Color = GRAY,
    singleLine: Boolean = true,
    big: Boolean = false
) {
    val style = TextStyle(
        color = AppTheme.textPrimary,
        fontSize = if (big) 19.sp else 16.sp,
        fontWeight = if (big) FontWeight.Bold else FontWeight.Normal,
        lineHeight = if (big) 24.sp else 21.sp
    )
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top
    ) {
        if (icon != null) {
            IconTile(icon, tile)
            Spacer(Modifier.width(14.dp))
        } else Spacer(Modifier.width(2.dp))
        Box(Modifier.weight(1f).padding(top = if (!singleLine && icon != null) 4.dp else 0.dp)) {
            if (value.isEmpty()) Text(placeholder, style = style.copy(color = AppTheme.textSecondary.copy(alpha = 0.7f)))
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = singleLine,
                minLines = if (singleLine) 1 else 2,
                textStyle = style,
                cursorBrush = SolidColor(AppTheme.accent),
                keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Next else ImeAction.Default),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** A choice row with the app's check mark (the Quiet Hours / settings look). */
@Composable
private fun CheckRow(label: String, checked: Boolean, enabled: Boolean = true, sub: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).graphicsLayer { alpha = if (enabled) 1f else 0.35f }) {
            Text(label, color = AppTheme.textPrimary, fontSize = 16.sp)
            if (sub != null) Text(sub, color = AppTheme.textSecondary, fontSize = 12.5.sp)
        }
        val s by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "check")
        Image(
            imageVector = AppIcons.AllineCheck,
            contentDescription = if (checked) "Selected" else null,
            modifier = Modifier.width(17.dp).graphicsLayer { scaleX = s; scaleY = s; alpha = s }
        )
    }
}

@Composable
private fun SmallCircle(icon: ImageVector, description: String, tint: Color = AppTheme.textSecondary, onClick: () -> Unit) {
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(AppTheme.cardAlt).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, description, tint = tint, modifier = Modifier.size(11.dp)) }
}

@Composable
private fun DangerRow(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = DANGER.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 16.sp, fontWeight = FontWeight.Normal)
    }
}

// ─── Dates and times ───────────────────────────────────────────────────────

private fun withDay(base: Long, y: Int, m: Int, d: Int): Long =
    Calendar.getInstance().apply { timeInMillis = base; set(y, m, d) }.timeInMillis

private fun withClock(base: Long, hour: Int, minute: Int): Long = Calendar.getInstance().apply {
    timeInMillis = base; set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayKey(ms: Long): Int = Calendar.getInstance().apply { timeInMillis = ms }
    .let { it.get(Calendar.YEAR) * 10000 + it.get(Calendar.MONTH) * 100 + it.get(Calendar.DAY_OF_MONTH) }

private fun at(daysAhead: Int, hour: Int, minute: Int = 0): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, daysAhead); set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** Tomorrow on the next round hour — inside waking hours. */
private fun defaultStart(): Long {
    val c = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.HOUR_OF_DAY, 1)
    }
    val h = c.get(Calendar.HOUR_OF_DAY)
    if (h < 8 || h > 21) c.set(Calendar.HOUR_OF_DAY, 19)
    return c.timeInMillis
}

private fun quickTimes(): List<Pair<String, Long>> = buildList {
    val tonight = at(0, 20)
    if (tonight - System.currentTimeMillis() > 30 * 60_000L) add("Tonight" to tonight)
    add("Tomorrow evening" to at(1, 19))
    val cal = Calendar.getInstance()
    val toSat = ((Calendar.SATURDAY - cal.get(Calendar.DAY_OF_WEEK)) + 7) % 7
    add("Saturday" to at(if (toSat == 0) 7 else toSat, 12))
    add("Next week" to at(7, 19))
}

private fun sameCalendarDay(a: Long, b: Long): Boolean = dayKey(a) == dayKey(b)

private fun remindersSummary(offs: Collection<Int>): String = when (offs.size) {
    0 -> "None"
    1, 2 -> offs.sortedDescending().joinToString(", ") { EventReminders.label(it).removeSuffix(" before") }
    else -> "${offs.size} reminders"
}

private fun alarmLabel(off: Int?): String = if (off == null) "Off" else EventAlarms.label(off)

/** The day + time pills of a Starts / Ends row. The open one turns accent, iOS-style. */
@Composable
private fun WhenRow(
    label: String,
    date: String,
    time: String,
    dateOpen: Boolean,
    timeOpen: Boolean,
    onDate: () -> Unit,
    onTime: () -> Unit,
    onClear: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = AppTheme.textPrimary, fontSize = 16.sp, modifier = Modifier.weight(1f))
        PickerPill(date, dateOpen, onDate)
        Spacer(Modifier.width(6.dp))
        PickerPill(time, timeOpen, onTime)
        if (onClear != null) {
            Spacer(Modifier.width(6.dp))
            SmallCircle(AppIcons.Close, "Remove end time", onClick = onClear)
        }
    }
}

@Composable
private fun PickerPill(text: String, open: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (open) AppTheme.accent.copy(alpha = 0.14f) else AppTheme.cardAlt, tween(180), label = "pillBg")
    val fg by animateColorAsState(if (open) AppTheme.accent else AppTheme.textPrimary, tween(180), label = "pillFg")
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        AnimatedContent(targetState = text, transitionSpec = {
            (slideInVertically { it / 2 } + fadeIn(tween(160))) togetherWith (slideOutVertically { -it / 2 } + fadeOut(tween(120)))
        }, label = "pill") { t ->
            Text(t, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Normal, maxLines = 1)
        }
    }
}

/** A picker that unfolds inside the When card under the pill that opened it. */
@Composable
private fun InlinePicker(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220, delayMillis = 60)),
        exit = shrinkVertically(tween(260, easing = FastOutSlowInEasing)) + fadeOut(tween(140))
    ) {
        Column {
            EvDivider(16.dp)
            content()
        }
    }
}

/** A month grid: tap a day. Months slide sideways as you page through them. */
@Composable
private fun MiniCalendar(selected: Long, minDay: Long?, onPick: (Int, Int, Int) -> Unit) {
    val sel = remember(selected) { Calendar.getInstance().apply { timeInMillis = selected } }
    var ym by remember { mutableIntStateOf(sel.get(Calendar.YEAR) * 12 + sel.get(Calendar.MONTH)) }
    val minYm = minDay?.let { Calendar.getInstance().apply { timeInMillis = it }.let { c -> c.get(Calendar.YEAR) * 12 + c.get(Calendar.MONTH) } }
    val minKey = minDay?.let { dayKey(it) }
    val selKey = dayKey(selected)
    val todayKey = remember { dayKey(System.currentTimeMillis()) }
    val first = remember { Calendar.getInstance().firstDayOfWeek }
    val names = remember { DateFormatSymbols.getInstance(Locale.getDefault()).shortWeekdays }

    Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                SimpleDateFormat("LLLL yyyy", Locale.getDefault()).format(Calendar.getInstance().apply { clear(); set(ym / 12, ym % 12, 1) }.time),
                color = AppTheme.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
            )
            val canBack = minYm == null || ym > minYm
            Box(Modifier.graphicsLayer { alpha = if (canBack) 1f else 0.3f }) {
                SmallCircle(AppIcons.ArrowBackIosNew, "Previous month", tint = AppTheme.accent) { if (canBack) ym-- }
            }
            Spacer(Modifier.width(8.dp))
            SmallCircle(AppIcons.ChevronRight, "Next month", tint = AppTheme.accent) { ym++ }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            for (i in 0 until 7) {
                val dow = (first - 1 + i) % 7 + 1
                Text(
                    names.getOrElse(dow) { "" }.take(3).uppercase(), color = AppTheme.textSecondary, fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
                )
            }
        }
        AnimatedContent(
            targetState = ym,
            transitionSpec = {
                val dx = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(260)) { dx * it / 2 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(260)) { -dx * it / 2 } + fadeOut(tween(160)))
            },
            label = "month"
        ) { v ->
            val y = v / 12
            val m = v % 12
            val c = Calendar.getInstance().apply { clear(); set(y, m, 1) }
            val lead = (c.get(Calendar.DAY_OF_WEEK) - first + 7) % 7
            val days = c.getActualMaximum(Calendar.DAY_OF_MONTH)
            val rows = (lead + days + 6) / 7
            Column {
                for (r in 0 until rows) {
                    Row(Modifier.fillMaxWidth()) {
                        for (col in 0 until 7) {
                            val d = r * 7 + col - lead + 1
                            Box(Modifier.weight(1f).height(42.dp), contentAlignment = Alignment.Center) {
                                if (d in 1..days) {
                                    val k = y * 10000 + m * 100 + d
                                    val on = k == selKey
                                    val ok = minKey == null || k >= minKey
                                    val bg by animateColorAsState(if (on) AppTheme.accent else Color.Transparent, tween(180), label = "day")
                                    Box(
                                        Modifier.size(38.dp).clip(CircleShape).background(bg).clickable(enabled = ok) { onPick(y, m, d) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            d.toString(),
                                            color = when { on -> Color.White; k == todayKey -> AppTheme.accent; else -> AppTheme.textPrimary }
                                                .copy(alpha = if (ok) 1f else 0.3f),
                                            fontSize = 16.sp,
                                            fontWeight = if (on || k == todayKey) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The app's drum wheel (Quiet hours), in the phone's own 12/24-hour format. */
@Composable
private fun EventTimeWheel(ms: Long, onPick: (Int, Int) -> Unit) {
    val startMinute = remember {
        Calendar.getInstance().apply { timeInMillis = ms }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
    }
    val pad = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp)
    if (!EventFormat.use24) {
        TimeWheel(minuteOfDay = startMinute, onChange = { onPick(it / 60, it % 60) }, modifier = pad)
        return
    }
    var h by remember { mutableIntStateOf(startMinute / 60) }
    var mi by remember { mutableIntStateOf(startMinute % 60) }
    Box(
        pad.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card).height(WHEEL_ITEM_HEIGHT * WHEEL_VISIBLE)
    ) {
        Box(
            Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 12.dp).height(WHEEL_ITEM_HEIGHT)
                .clip(RoundedCornerShape(12.dp)).background(AppTheme.textPrimary.copy(0.07f))
        )
        Row(Modifier.fillMaxSize()) {
            WheelColumn(
                count = 24, initialIndex = h, loop = true, label = { "%02d".format(it) },
                onIndexChange = { h = it; onPick(h, mi) }, align = TextAlign.End, modifier = Modifier.weight(1f)
            )
            WheelColumn(
                count = 60, initialIndex = mi, loop = true, label = { "%02d".format(it) },
                onIndexChange = { mi = it; onPick(h, mi) }, align = TextAlign.Start, modifier = Modifier.weight(1f)
            )
        }
        val fadeH = WHEEL_ITEM_HEIGHT * 1.4f
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(fadeH)
                .background(Brush.verticalGradient(listOf(AppTheme.card, AppTheme.card.copy(alpha = 0f))))
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fadeH)
                .background(Brush.verticalGradient(listOf(AppTheme.card.copy(alpha = 0f), AppTheme.card)))
        )
    }
}

// ─── Create / edit ─────────────────────────────────────────────────────────

private var draftSeq = 0L

/** An answer button being written. [status]: what picking it means — Rsvp.GOING / MAYBE / CANT, or null. */
private data class OptionDraft(val id: String = "", val label: String = "", val status: String? = null)
private data class QuestionDraft(
    val id: String = "",
    val text: String = "",
    val multi: Boolean = false,
    val options: List<OptionDraft> = listOf(OptionDraft(), OptionDraft()),
    /** Local identity, so a card keeps its place (and focus) when another is removed. */
    val key: Long = ++draftSeq
)

/** A new event starts with this: Participating / Not participating, fully editable. */
private fun participationQuestion() = QuestionDraft(
    text = "Are you coming?",
    options = listOf(
        OptionDraft(label = "Participating", status = Rsvp.GOING),
        OptionDraft(label = "Not participating", status = Rsvp.CANT)
    )
)

private val QUESTION_TEMPLATES = listOf(
    participationQuestion(),
    QuestionDraft(text = "Need a ride?", options = listOf("Yes, please", "I'm driving", "I'll get there myself").map { OptionDraft(label = it) }),
    QuestionDraft(text = "What are you bringing?", options = listOf("Drinks", "Snacks", "Dessert", "Just myself").map { OptionDraft(label = it) }),
    QuestionDraft(text = "Which day works?", multi = true, options = listOf("Friday", "Saturday", "Sunday").map { OptionDraft(label = it) }),
    QuestionDraft(text = "Food preference?", options = listOf("Anything", "Vegetarian", "Vegan").map { OptionDraft(label = it) })
)
private const val MAX_QUESTIONS = 5
private const val MAX_OPTIONS = 6

private enum class EditorPage { MAIN, QUESTIONS, REMINDERS, GROUP_ALARM }

/** The live look of the event: title, time and place on its gradient, with the four looks to pick from. */
@Composable
private fun LookCard(preview: GroupEvent, blankTitle: Boolean, onPick: (String) -> Unit) {
    val look = EventAppearances.of(preview.appearance)
    val stops = look.colors.let { c -> List(3) { i -> c.getOrElse(i) { c.last() } } }
    val spec = tween<Color>(420)
    val c0 by animateColorAsState(stops[0], spec, label = "c0")
    val c1 by animateColorAsState(stops[1], spec, label = "c1")
    val c2 by animateColorAsState(stops[2], spec, label = "c2")
    val ink by animateColorAsState(look.ink, spec, label = "ink")
    val inkSoft by animateColorAsState(look.inkSoft, spec, label = "inkSoft")
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(c0, c1, c2)))) {
        Box(
            Modifier.matchParentSize().background(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(Float.POSITIVE_INFINITY, 0f), radius = 700f
                )
            )
        )
        Column(Modifier.padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)) {
            Text(
                preview.title, color = ink.copy(alpha = if (blankTitle) 0.5f else 1f), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
                lineHeight = 25.sp, letterSpacing = (-0.3).sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                eventDateLine(preview.startMs) + " · " + eventTimeRange(preview), color = inkSoft, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (preview.locationName.isNotBlank()) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.LocationOn, null, tint = inkSoft, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(preview.locationName, color = inkSoft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                for (l in EventAppearances.ALL) {
                    val on = l.id == look.id
                    val ring by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "swatch")
                    Box(
                        Modifier
                            .padding(end = 10.dp)
                            .size(32.dp)
                            .graphicsLayer { scaleX = 0.88f + 0.12f * ring; scaleY = 0.88f + 0.12f * ring }
                            .border(2.dp, ink.copy(alpha = 0.3f + 0.7f * ring), CircleShape)
                            .padding(3.dp)
                            .clip(CircleShape)
                            .background(l.brush)
                            .clickable { onPick(l.id) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (on) Icon(AppIcons.Check, null, tint = l.ink, modifier = Modifier.size(12.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                AnimatedContent(targetState = look.label, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) }, label = "lookName") {
                    Text(it, color = inkSoft, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * @param existing null to create, or the event being edited.
 * @param backdrop the app backdrop, sampled by the glass controls inside the page.
 */
@Composable
fun EventEditorScreen(
    groupId: String,
    groupName: String,
    existing: GroupEvent?,
    currentUser: String,
    backdrop: GlassBackdrop,
    onSaved: (GroupDetails) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    EventFormat.refresh(context)

    var title by remember { mutableStateOf(existing?.title ?: "") }
    var description by remember { mutableStateOf(existing?.description ?: "") }
    var locationName by remember { mutableStateOf(existing?.locationName ?: "") }
    var locationAddress by remember { mutableStateOf(existing?.locationAddress ?: "") }
    var lat by remember { mutableStateOf(existing?.lat) }
    var lon by remember { mutableStateOf(existing?.lon) }
    var appearance by remember { mutableStateOf(existing?.appearance ?: "gradient") }
    var reminders by remember { mutableStateOf(existing?.reminders?.toSet() ?: setOf(1440, 60)) }
    var startMs by remember { mutableStateOf(existing?.startMs?.takeIf { it > 0 } ?: defaultStart()) }
    var endMs by remember { mutableStateOf(existing?.endMs) }
    var questions by remember {
        mutableStateOf<List<QuestionDraft>>(existing?.questions?.map { q ->
            QuestionDraft(q.id, q.text, q.multi, q.options.map { OptionDraft(it.id, it.label, it.status) })
        } ?: listOf(participationQuestion()))
    }
    // The host's alarm for everyone going (minutes before), and my own alarms.
    var hostAlarm by remember { mutableStateOf(existing?.alarm) }
    val initialPlan = remember { existing?.let { EventAlarms.planOf(context, it.id) } ?: EventAlarmPlan() }
    var plan by remember { mutableStateOf(initialPlan) }
    // Whoever creates the event counts as taking part for their own alarm.
    val meGoing = existing == null || existing.createdBy.equals(currentUser, true) || existing.isParticipating(currentUser)
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(EditorPage.MAIN) }
    // Which inline picker is unfolded: "sd"/"st" start day/time, "ed"/"et" end.
    var picker by remember { mutableStateOf<String?>(null) }
    val mainScroll = rememberScrollState()
    val remShake = remember { Animatable(0f) }
    val errShake = remember { Animatable(0f) }

    val snapshot = remember {
        { listOf(title, description, locationName, locationAddress, lat, lon, appearance, reminders.sorted(), startMs, endMs, questions, hostAlarm, plan).toString() }
    }
    val initial = remember { snapshot() }
    val close = { if (!saving && snapshot() != initial) confirmDiscard = true else onClose() }
    BackHandler(enabled = !confirmDiscard) { if (page != EditorPage.MAIN) page = EditorPage.MAIN else close() }

    fun validate(): String? {
        if (title.isBlank()) return "Give the event a name."
        if (existing == null && startMs <= System.currentTimeMillis()) return "That time has already passed."
        val e = endMs
        if (e != null && e <= startMs) return "It ends before it starts."
        questions.forEachIndexed { i, q ->
            val filled = q.options.map { it.label.trim() }.filter { it.isNotEmpty() }
            if (q.text.isBlank() && filled.isEmpty()) return@forEachIndexed
            if (q.text.isBlank()) return "Question ${i + 1} needs some text."
            if (filled.size < 2) return "Question ${i + 1} needs at least two answers."
            if (filled.map { it.lowercase() }.toSet().size != filled.size) return "Question ${i + 1} has the same answer twice."
        }
        return null
    }
    val problem = validate()

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast(context, "Location permission is needed for that")
    }

    fun useMyLocation() {
        if (!LocationShare.hasPermission(context)) { locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION); return }
        locating = true
        scope.launch {
            val loc = runCatching { LocationShare.current(context) }.getOrNull()
            if (loc == null) {
                toast(context, "Couldn't get your location")
            } else {
                lat = loc.latitude; lon = loc.longitude
                if (locationName.isBlank()) {
                    val label = withContext(Dispatchers.IO) { runCatching { PlaceNames.describe(context, loc.latitude, loc.longitude) }.getOrDefault("") }
                    if (label.isNotBlank()) locationName = label.take(120)
                }
            }
            locating = false
        }
    }

    fun save() {
        val p = validate()
        if (p != null) {
            error = p
            scope.launch { mainScroll.animateScrollTo(mainScroll.maxValue) }
            scope.launch { shakeIt(errShake) }
            return
        }
        saving = true
        error = null
        scope.launch {
            val qs = questions.filter { it.text.isNotBlank() }.map { q ->
                EventQuestion(q.id, q.text.trim(), q.options.filter { it.label.isNotBlank() }.map { EventQuestionOption(it.id, it.label.trim(), it.status) }, q.multi)
            }
            val detail = if (existing == null) {
                NetworkModule.addGroupEvent(groupId, title.trim(), startMs.toString(), endMs?.toString(), description.trim(),
                    locationName.trim(), locationAddress.trim(), lat, lon, appearance, reminders.toList(), qs, hostAlarm)
            } else {
                NetworkModule.updateGroupEvent(groupId, existing.id, title.trim(), startMs.toString(), endMs?.toString(), description.trim(),
                    locationName.trim(), locationAddress.trim(), lat, lon, appearance, reminders.toList(), qs, hostAlarm)
            }
            if (detail == null) {
                saving = false
                error = "Couldn't save the event. Check your connection and try again."
                shakeIt(errShake)
                return@launch
            }
            val saved = if (existing != null) detail.events.firstOrNull { it.id == existing.id }
            else detail.events.maxByOrNull { it.createdAt ?: "" }
            // My own alarms. The creator of a new event with a group alarm keeps
            // it ringing for themselves unless they unticked it.
            val firstAlarm = existing == null && hostAlarm != null
            if (saved != null && (plan != initialPlan || firstAlarm)) {
                val mine = if (plan.shared == null && meGoing && hostAlarm != null) plan.copy(shared = true) else plan
                EventAlarms.setPlan(context, groupId, groupName, saved, mine, saved.isParticipating(currentUser))
            }
            saving = false
            toast(context, if (existing == null) "Event created" else "Event updated")
            onSaved(detail)
        }
    }

    // Changing the start carries the end along, so the length stays the same.
    fun moveStart(to: Long) {
        val dur = endMs?.let { it - startMs }
        startMs = to
        if (dur != null) endMs = to + dur
    }
    fun togglePicker(which: String) { picker = if (picker == which) null else which }

    Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        AnimatedContent(
            targetState = page,
            transitionSpec = { pageSlide(targetState.ordinal > initialState.ordinal) },
            label = "editorPage"
        ) { p ->
            when (p) {
                EditorPage.MAIN -> EvPage(
                    title = if (existing == null) "New event" else "Edit event",
                    onBack = close,
                    backIcon = if (existing == null) AppIcons.Close else AppIcons.ArrowBackIosNew,
                    scroll = mainScroll,
                    overlay = { layer ->
                        GlassPill(
                            label = if (existing == null) "Create" else "Save",
                            onClick = { save() },
                            backdrop = layer,
                            primary = true,
                            enabled = problem == null,
                            busy = saving,
                            height = 44.dp,
                            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 6.dp, end = 16.dp)
                        )
                    }
                ) {
                    LookCard(
                        preview = GroupEvent(
                            id = existing?.id ?: "preview",
                            title = title.trim().ifBlank { "Event name" },
                            at = startMs.toString(),
                            endAt = endMs?.toString(),
                            locationName = locationName.trim(),
                            appearance = appearance
                        ),
                        blankTitle = title.isBlank(),
                        onPick = { appearance = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    EvCard {
                        EvTextRow(title, { title = it.take(100) }, "Event name", big = true)
                        EvDivider(16.dp)
                        EvTextRow(description, { description = it.take(1000) }, "Add a note (optional)", singleLine = false)
                    }
                    if (description.length >= 850) EvFootnote("${description.length}/1000")

                    // ── When ──
                    EvSection("When")
                    EvCard {
                        WhenRow(
                            label = "Starts",
                            date = eventRelDay(startMs),
                            time = eventTimeLine(startMs),
                            dateOpen = picker == "sd",
                            timeOpen = picker == "st",
                            onDate = { togglePicker("sd") },
                            onTime = { togglePicker("st") }
                        )
                        InlinePicker(picker == "sd") {
                            MiniCalendar(startMs, if (existing != null) null else System.currentTimeMillis()) { y, m, d -> moveStart(withDay(startMs, y, m, d)) }
                        }
                        InlinePicker(picker == "st") {
                            EventTimeWheel(startMs) { h, mi -> moveStart(withClock(startMs, h, mi)) }
                        }
                        EvDivider(16.dp)
                        val e = endMs
                        if (e == null) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Ends", color = AppTheme.textPrimary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                                GlassPill("Add end time", { endMs = startMs + 2 * 60 * 60 * 1000L; picker = "et" }, backdrop, icon = AppIcons.Add, height = 34.dp)
                            }
                        } else {
                            WhenRow(
                                label = "Ends",
                                date = if (sameCalendarDay(e, startMs)) "Same day" else eventRelDay(e),
                                time = eventTimeLine(e),
                                dateOpen = picker == "ed",
                                timeOpen = picker == "et",
                                onDate = { togglePicker("ed") },
                                onTime = { togglePicker("et") },
                                onClear = { endMs = null; if (picker == "ed" || picker == "et") picker = null }
                            )
                        }
                        InlinePicker(picker == "ed" && endMs != null) {
                            MiniCalendar(endMs ?: startMs, startMs) { y, m, d -> endMs = withDay(endMs ?: startMs, y, m, d) }
                        }
                        InlinePicker(picker == "et" && endMs != null) {
                            EventTimeWheel(endMs ?: startMs) { h, mi -> endMs = withClock(endMs ?: startMs, h, mi) }
                        }
                        EvDivider(16.dp)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for ((label, ms) in quickTimes()) {
                                GlassPill(label, { picker = null; moveStart(ms) }, backdrop, height = 34.dp)
                            }
                        }
                    }
                    val timeProblem = problem?.takeIf { it.contains("time") || it.contains("ends") }
                    EvFootnote(
                        timeProblem ?: listOfNotNull(
                            endMs?.let { if (it > startMs) "Lasts " + eventDuration(it - startMs) else null },
                            eventStartsIn(startMs).ifBlank { null }
                        ).joinToString(" · "),
                        color = if (timeProblem != null) DANGER else AppTheme.textSecondary
                    )

                    // ── Where ──
                    EvSection("Where")
                    EvCard {
                        EvTextRow(locationName, { locationName = it.take(120) }, "Place", AppIcons.LocationOn, DANGER)
                        EvDivider()
                        EvTextRow(locationAddress, { locationAddress = it.take(200) }, "Address (optional)", AppIcons.Globe, BLUE)
                        EvDivider()
                        val pinned = lat != null && lon != null
                        EvRow(
                            title = when { pinned -> "Pinned to the map"; locating -> "Finding your location…"; else -> "Use my current location" },
                            icon = AppIcons.NorthEast,
                            tile = GREEN,
                            titleColor = if (pinned || locating) AppTheme.textPrimary else AppTheme.accent,
                            onClick = if (pinned || locating) null else ({ useMyLocation() }),
                            chevron = false,
                            trailing = when {
                                pinned -> { { GlassPill("Remove", { lat = null; lon = null }, backdrop, height = 32.dp) } }
                                locating -> { { CircularProgressIndicator(color = AppTheme.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp)) } }
                                else -> null
                            }
                        )
                    }

                    // ── Guests ──
                    EvSection("For guests")
                    EvCard {
                        val asked = questions.count { it.text.isNotBlank() }
                        EvRow(
                            "Questions & buttons", AppIcons.Help, PURPLE,
                            subtitle = if (questions.any { q -> q.options.any { it.status != null } }) "Answering sets who's going" else null,
                            value = if (asked == 0) "None" else asked.toString(), onClick = { page = EditorPage.QUESTIONS }
                        )
                        EvDivider()
                        EvRow("Reminders", AppIcons.Notifications, ORANGE, value = remindersSummary(reminders), onClick = { page = EditorPage.REMINDERS })
                    }

                    // ── Alarms: one for everyone going, and my own ──
                    EvSection("Alarm for everyone going")
                    EvCard {
                        EvRow(
                            "Group alarm", AppIcons.Timer, PINK,
                            subtitle = if (hostAlarm != null) "Rings on the phone of everyone who's going" else "Off",
                            chevron = false,
                            trailing = {
                                GlassToggle(
                                    checked = hostAlarm != null,
                                    onCheckedChange = { on -> hostAlarm = if (on) (hostAlarm ?: 30) else null },
                                    backdrop = backdrop
                                )
                            }
                        )
                        AnimatedVisibility(visible = hostAlarm != null) {
                            Column {
                                EvDivider()
                                val h = hostAlarm ?: 30
                                EvRow(
                                    "Rings", AppIcons.Schedule, BLUE, value = EventAlarms.label(h),
                                    subtitle = ringsAt(startMs - h * 60_000L), onClick = { page = EditorPage.GROUP_ALARM }
                                )
                            }
                        }
                    }
                    EvFootnote("People who are going can turn it off or add their own times.")

                    EvSection("My alarm")
                    AlarmPlanContent(startMs, hostAlarm, meGoing, plan, backdrop) { plan = it }

                    AnimatedVisibility(visible = error != null) {
                        Text(
                            error ?: "", color = DANGER, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).graphicsLayer { translationX = errShake.value }
                        )
                    }
                }

                EditorPage.QUESTIONS -> EvPage("Questions", onBack = { page = EditorPage.MAIN }) {
                    Text(
                        "Ask guests something. They answer with the buttons you write — right on the event card in the chat.",
                        color = AppTheme.textSecondary, fontSize = 13.5.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Give every button a value: Participating (gets the group alarm and reminders), Not participating, or No value.",
                        color = AppTheme.textSecondary, fontSize = 12.5.sp, lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    questions.forEachIndexed { qi, q ->
                        key(q.key) {
                            Spacer(Modifier.height(14.dp))
                            QuestionEditor(
                                q = q,
                                index = qi,
                                backdrop = backdrop,
                                onChange = { nq -> questions = questions.map { if (it.key == nq.key) nq else it } },
                                onRemove = { questions = questions.filter { it.key != q.key } }
                            )
                        }
                    }
                    if (questions.size < MAX_QUESTIONS) {
                        Spacer(Modifier.height(16.dp))
                        GlassPill(
                            if (questions.isEmpty()) "Write a question" else "Add another question",
                            { questions = questions + QuestionDraft() },
                            backdrop, icon = AppIcons.Add, height = 46.dp, modifier = Modifier.fillMaxWidth()
                        )
                        val ideas = QUESTION_TEMPLATES.filter { t -> questions.none { it.text.trim().equals(t.text, ignoreCase = true) } }
                        if (ideas.isNotEmpty()) {
                            EvSection("Ideas")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (t in ideas) {
                                    GlassPill(t.text, { questions = questions + t.copy(key = ++draftSeq) }, backdrop, icon = AppIcons.Add, height = 36.dp)
                                }
                            }
                        }
                    }
                }

                EditorPage.REMINDERS -> EvPage("Reminders", onBack = { page = EditorPage.MAIN }) {
                    EvCard(Modifier.graphicsLayer { translationX = remShake.value }) {
                        EventReminders.OFFSETS.forEachIndexed { i, off ->
                            if (i > 0) EvDivider(18.dp)
                            CheckRow(EventReminders.label(off), checked = off in reminders) {
                                when {
                                    off in reminders -> reminders = reminders - off
                                    reminders.size >= 5 -> { scope.launch { shakeIt(remShake) }; toast(context, "Up to 5 reminders") }
                                    else -> reminders = reminders + off
                                }
                            }
                        }
                    }
                    EvFootnote("Everyone in $groupName is notified at these times and when it starts — except people who said they can't go. Up to 5.")
                }

                EditorPage.GROUP_ALARM -> EvPage("Group alarm", onBack = { page = EditorPage.MAIN }) {
                    HostAlarmContent(startMs, hostAlarm ?: 30, backdrop) { hostAlarm = it }
                }
            }
        }
    }

    if (confirmDiscard) {
        GroupConfirmDialog(
            title = if (existing == null) "Discard this event?" else "Discard changes?",
            message = if (existing == null) "The event hasn't been created yet." else "Your edits won't be saved.",
            confirmLabel = "Discard",
            onConfirm = { confirmDiscard = false; onClose() },
            onDismiss = { confirmDiscard = false }
        )
    }
}

private suspend fun shakeIt(a: Animatable<Float, AnimationVector1D>) {
    for (x in listOf(-14f, 12f, -9f, 6f, -3f, 0f)) a.animateTo(x, tween(55))
}

private fun ringsAt(ms: Long): String = "Rings " + eventDayPhrase(ms) + " at " + eventTimeLine(ms)

/**
 * A button's value, chosen in the open: Participating, Not participating or
 * No value. "Maybe" from older events stays selectable on the buttons that
 * already have it, so editing one never quietly changes what it meant.
 */
@Composable
private fun MeaningPicker(status: String?, modifier: Modifier = Modifier, onChange: (String?) -> Unit) {
    val choices = buildList {
        add(Triple(Rsvp.GOING as String?, "Participating", GREEN))
        add(Triple(Rsvp.CANT as String?, "Not participating", DANGER))
        if (status == Rsvp.MAYBE) add(Triple(Rsvp.MAYBE as String?, "Maybe", ORANGE))
        add(Triple(null as String?, "No value", GRAY))
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((value, label, color) in choices) {
            val on = status == value
            val bg by animateColorAsState(if (on) color.copy(alpha = 0.18f) else AppTheme.textPrimary.copy(alpha = 0.06f), tween(180), label = "valueBg")
            Text(
                label,
                color = if (on) (if (value == null) AppTheme.textPrimary else color) else AppTheme.textSecondary,
                fontSize = 12.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(bg)
                    .clickable { onChange(value) }
                    .semantics { selected = on; role = Role.RadioButton }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

/**
 * My alarms for one event: on/off, the host's time (ticked while I follow it)
 * and my own times, with "Add custom time" for anything else.
 */
@Composable
private fun AlarmPlanContent(
    startMs: Long,
    hostOffset: Int?,
    participating: Boolean,
    plan: EventAlarmPlan,
    backdrop: GlassBackdrop,
    onChange: (EventAlarmPlan) -> Unit
) {
    // The glass toggle keeps its first callback — read the latest through state.
    val current by rememberUpdatedState(plan)
    val change by rememberUpdatedState(onChange)
    EvCard {
        EvRow(
            "Alarm", AppIcons.Timer, PINK,
            subtitle = if (plan.off) "No alarm for this event" else "Rings like an alarm clock, even on silent",
            chevron = false,
            trailing = { GlassToggle(checked = !current.off, onCheckedChange = { on -> change(current.copy(off = !on)) }, backdrop = backdrop) }
        )
        AnimatedVisibility(
            visible = !plan.off,
            enter = expandVertically(tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(240, easing = FastOutSlowInEasing)) + fadeOut(tween(140))
        ) {
            Column {
                if (hostOffset != null) {
                    EvDivider(18.dp)
                    CheckRow(
                        "Remind me at the host's time",
                        checked = plan.followsHost(participating),
                        sub = EventAlarms.label(hostOffset) + " · " + eventTimeLine(startMs - hostOffset * 60_000L)
                    ) { onChange(plan.copy(shared = !plan.followsHost(participating))) }
                }
                for (c in plan.custom.sortedDescending()) {
                    EvDivider(18.dp)
                    val at = startMs - c * 60_000L
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 18.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(eventRelDay(at) + " at " + eventTimeLine(at), color = AppTheme.textPrimary, fontSize = 16.sp)
                            Text(EventAlarms.label(c), color = AppTheme.textSecondary, fontSize = 12.5.sp)
                        }
                        SmallCircle(AppIcons.Close, "Remove this alarm") { onChange(plan.copy(custom = plan.custom - c)) }
                    }
                }
                EvDivider(18.dp)
                val taken = plan.custom + listOfNotNull(hostOffset?.takeIf { plan.followsHost(participating) })
                if (plan.custom.size < 5) {
                    AddAlarmTime(startMs, taken, backdrop, openLabel = "Add custom time", addLabel = "Add alarm") { off ->
                        onChange(plan.copy(custom = (plan.custom + off).distinct().sortedDescending()))
                    }
                } else {
                    EvFootnote("Up to 5 of your own times.")
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

/**
 * "Add custom time": quick times, or any day and time before the start with
 * the calendar and the drum wheel. Hands back minutes before the start.
 */
@Composable
private fun AddAlarmTime(
    startMs: Long,
    taken: List<Int>,
    backdrop: GlassBackdrop,
    openLabel: String,
    addLabel: String,
    showQuick: Boolean = true,
    onAdd: (Int) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    var pick by remember(startMs) { mutableStateOf(maxOf(startMs - 30 * 60_000L, System.currentTimeMillis() + 5 * 60_000L)) }
    var picker by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassPill(
            if (open) "Cancel" else openLabel,
            { open = !open; picker = null },
            backdrop,
            icon = if (open) null else AppIcons.Add,
            height = 36.dp
        )
    }
    AnimatedVisibility(
        visible = open,
        enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220, delayMillis = 60)),
        exit = shrinkVertically(tween(260, easing = FastOutSlowInEasing)) + fadeOut(tween(140))
    ) {
        Column {
            val now = System.currentTimeMillis()
            if (showQuick) {
                val quick = EventAlarms.PRESETS.filter { it !in taken && startMs - it * 60_000L > now }
                if (quick.isNotEmpty()) {
                    FlowRow(
                        Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (off in quick) GlassPill(EventAlarms.label(off), { onAdd(off); open = false }, backdrop, height = 34.dp)
                    }
                }
            }
            EvDivider(16.dp)
            WhenRow(
                label = "At",
                date = eventRelDay(pick),
                time = eventTimeLine(pick),
                dateOpen = picker == "d",
                timeOpen = picker == "t",
                onDate = { picker = if (picker == "d") null else "d" },
                onTime = { picker = if (picker == "t") null else "t" }
            )
            InlinePicker(picker == "d") {
                MiniCalendar(pick, now) { y, m, d -> pick = withDay(pick, y, m, d) }
            }
            InlinePicker(picker == "t") {
                EventTimeWheel(pick) { h, mi -> pick = withClock(pick, h, mi) }
            }
            val off = ((startMs - pick) / 60_000L).toInt()
            val problem = when {
                pick >= startMs -> "Pick a time before the event starts"
                pick <= now -> "That time has already passed"
                off > 30 * 24 * 60 -> "Up to a month before the event"
                off in taken -> "You already have that one"
                else -> null
            }
            EvDivider(16.dp)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    problem ?: EventAlarms.label(off), color = if (problem != null) DANGER else AppTheme.textSecondary,
                    fontSize = 13.sp, modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                GlassPill(addLabel, { if (problem == null) { onAdd(off); open = false; picker = null } }, backdrop,
                    primary = true, enabled = problem == null, height = 38.dp)
            }
        }
    }
}

/** The host picks when the group alarm rings: a ready-made time or any custom one. */
@Composable
private fun HostAlarmContent(startMs: Long, value: Int, backdrop: GlassBackdrop, onPick: (Int) -> Unit) {
    val now = System.currentTimeMillis()
    val choices = (EventAlarms.PRESETS + value).distinct().sortedDescending()
    EvCard {
        choices.forEachIndexed { i, off ->
            if (i > 0) EvDivider(18.dp)
            val at = startMs - off * 60_000L
            val ok = at > now || off == value
            CheckRow(
                EventAlarms.label(off), checked = value == off, enabled = ok,
                sub = if (at > now) ringsAt(at) else "Already passed"
            ) { onPick(off) }
        }
    }
    EvSection("Custom time")
    EvCard {
        AddAlarmTime(startMs, listOf(value), backdrop, openLabel = "Pick a day and time", addLabel = "Use this time", showQuick = false) { onPick(it) }
    }
    EvFootnote("Everyone who's going gets this alarm on their phone. They can turn it off or add their own times.")
}

/**
 * "You'll get an alarm for this event" — shown the moment someone starts
 * taking part in an event whose host set an alarm. OK keeps it, Manage opens
 * the event's alarm page, Turn off switches alarms off for this event.
 */
@Composable
fun EventAlarmNotice(
    event: GroupEvent?,
    backdrop: GlassBackdrop,
    onOk: () -> Unit,
    onManage: () -> Unit,
    onTurnOff: () -> Unit
) {
    val shown = remember { mutableStateOf<GroupEvent?>(null) }
    if (event != null) shown.value = event
    val ev = shown.value
    val visible = event != null
    val scrim by animateFloatAsState(if (visible) 1f else 0f, tween(220), label = "noticeScrim")
    if (visible) BackHandler { onOk() }
    if (ev == null || (scrim <= 0.01f && !visible)) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = scrim }.background(Color.Black.copy(alpha = 0.35f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { if (visible) onOk() }
        )
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(200)) + androidx.compose.animation.scaleIn(spring(dampingRatio = 0.7f, stiffness = 500f), initialScale = 0.85f),
            exit = fadeOut(tween(150)) + androidx.compose.animation.scaleOut(tween(150), targetScale = 0.92f)
        ) {
            val h = ev.alarm ?: 0
            val at = ev.startMs - h * 60_000L
            Column(
                Modifier
                    .padding(horizontal = 28.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .background(AppTheme.card)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(54.dp).clip(CircleShape).background(PINK.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Timer, null, tint = PINK, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "You'll get an alarm for this event", color = AppTheme.textPrimary, fontSize = 18.sp,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    ev.title.ifBlank { "Event" } + " · " + ringsAt(at).replaceFirstChar { it.lowercase() },
                    color = AppTheme.textSecondary, fontSize = 14.sp, lineHeight = 19.sp, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill("OK", onOk, backdrop, primary = true, height = 44.dp, modifier = Modifier.weight(1f))
                    GlassPill("Manage", onManage, backdrop, height = 44.dp, modifier = Modifier.weight(1f))
                    GlassPill("Turn off", onTurnOff, backdrop, danger = true, height = 44.dp, modifier = Modifier.weight(1.1f))
                }
            }
        }
    }
}

@Composable
private fun QuestionEditor(q: QuestionDraft, index: Int, backdrop: GlassBackdrop, onChange: (QuestionDraft) -> Unit, onRemove: () -> Unit) {
    // The glass toggle keeps the first callback it was given, so read the
    // latest question through state rather than capturing this one.
    val current by rememberUpdatedState(q)
    val change by rememberUpdatedState(onChange)
    EvCard {
        Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
                val style = TextStyle(color = AppTheme.textPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                if (q.text.isEmpty()) Text("Question ${index + 1}", style = style.copy(color = AppTheme.textSecondary.copy(alpha = 0.7f)))
                BasicTextField(
                    value = q.text,
                    onValueChange = { onChange(q.copy(text = it.take(140))) },
                    singleLine = true,
                    textStyle = style,
                    cursorBrush = SolidColor(AppTheme.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.width(8.dp))
            SmallCircle(AppIcons.DeleteOutline, "Remove question", tint = DANGER, onClick = onRemove)
        }
        EvDivider(16.dp)
        q.options.forEachIndexed { oi, o ->
            if (oi > 0) EvDivider(44.dp)
            Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 16.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(16.dp).border(1.5.dp, AppTheme.textSecondary.copy(alpha = 0.5f), if (q.multi) RoundedCornerShape(4.dp) else CircleShape))
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                    val style = TextStyle(color = AppTheme.textPrimary, fontSize = 15.sp)
                    if (o.label.isEmpty()) Text("Answer ${oi + 1}", style = style.copy(color = AppTheme.textSecondary.copy(alpha = 0.7f)))
                    BasicTextField(
                        value = o.label,
                        onValueChange = { v -> onChange(q.copy(options = q.options.toMutableList().also { it[oi] = o.copy(label = v.take(40)) })) },
                        singleLine = true,
                        textStyle = style,
                        cursorBrush = SolidColor(AppTheme.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (q.options.size > 2) {
                    Spacer(Modifier.width(6.dp))
                    SmallCircle(AppIcons.Close, "Remove answer") {
                        onChange(q.copy(options = q.options.toMutableList().also { it.removeAt(oi) }))
                    }
                }
            }
            MeaningPicker(o.status, Modifier.padding(start = 44.dp, end = 10.dp, bottom = 10.dp)) { st ->
                onChange(q.copy(options = q.options.toMutableList().also { it[oi] = o.copy(status = st) }))
            }
            }
        }
        EvDivider(16.dp)
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (q.options.size < MAX_OPTIONS) {
                GlassPill("Add answer", { onChange(q.copy(options = q.options + OptionDraft())) }, backdrop, icon = AppIcons.Add, height = 34.dp)
            }
            Spacer(Modifier.weight(1f))
            Text("Several", color = AppTheme.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Normal)
            Spacer(Modifier.width(10.dp))
            GlassToggle(checked = current.multi, onCheckedChange = { change(current.copy(multi = it)) }, backdrop = backdrop)
        }
    }
}

// ─── Details ───────────────────────────────────────────────────────────────

private enum class DetailsPage { MAIN, GUESTS, ALARM }

/**
 * @param backdrop the app backdrop, sampled by the glass controls inside the page.
 */
@Composable
fun EventDetailsScreen(
    event: GroupEvent,
    groupId: String,
    groupName: String,
    currentUser: String,
    groupCreator: String,
    groupAdminOnly: Boolean,
    members: List<String>,
    backdrop: GlassBackdrop,
    onPatch: (GroupEvent) -> Unit,
    onUpdated: (GroupDetails) -> Unit,
    onEdit: () -> Unit,
    onClose: () -> Unit,
    /** Open straight on the alarm page (the "Manage" button of the alarm notice). */
    startOnAlarm: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    EventFormat.refresh(context)
    val now = rememberEventClock(event, everySecond = true)
    val state = event.stateAt(now)
    val look = EventAppearances.of(event.appearance)
    val me = currentUser.lowercase()
    val isCreator = event.createdBy.equals(currentUser, true)
    val isOwner = groupCreator.equals(currentUser, true)
    val canManage = isCreator || isOwner || !groupAdminOnly
    val canRemove = isCreator || isOwner
    var busy by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(if (startOnAlarm) DetailsPage.ALARM else DetailsPage.MAIN) }
    val mainScroll = rememberScrollState()
    // "You'll get an alarm for this event", after becoming a participant.
    var notice by remember { mutableStateOf(false) }
    // The answer still on its way: changing alarms waits for it, or the server
    // would switch the alarm back on as it applies the answer.
    val answerJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    BackHandler { if (page != DetailsPage.MAIN) page = DetailsPage.MAIN else onClose() }

    // Permissions can change in Settings; re-read them whenever we come back.
    var permTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) permTick++ }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }

    val alarmVersion = EventAlarms.version
    val mySlots = remember(alarmVersion, event.id, event.at) { EventAlarms.forEvent(context, event.id) }
    val myPlan = remember(alarmVersion, event.id) { EventAlarms.planOf(context, event.id) }
    val participating = event.isParticipating(currentUser)
    val tick = permTick
    val needNotif = remember(tick) {
        Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    }
    val needExact = remember(tick) { !EventAlarms.canExact(context) }
    val needFull = remember(tick) { !Notifications.canUseFullScreenIntent(context) }
    val alarmIssue = mySlots.isNotEmpty() && !state.isOver && (needNotif || needExact || needFull)

    /** Just became a participant in an event with a group alarm? Say so, with a way out. */
    fun announce(before: GroupEvent, next: GroupEvent) {
        if (next.alarm != null && next.isParticipating(currentUser) && !before.isParticipating(currentUser)) notice = true
        if (next.rsvpOf(currentUser) == Rsvp.CANT && before.rsvpOf(currentUser) != Rsvp.CANT) {
            toast(context, "You won't get reminders for this event")
        }
    }

    fun setRsvp(status: String?) {
        if (busy) return
        val before = event
        val next = event.copy(rsvp = event.rsvp.toMutableMap().also { if (status == null) it.remove(me) else it[me] = status })
        onPatch(next)
        announce(before, next)
        answerJob[0] = scope.launch {
            val d = NetworkModule.rsvpGroupEvent(groupId, event.id, status)
            if (d != null) onUpdated(d) else { onPatch(before); notice = false; toast(context, "Couldn't save your answer") }
        }
    }

    fun answer(q: EventQuestion, picks: List<String>) {
        val before = event
        val next = event.withAnswer(currentUser, q, picks)
        onPatch(next)
        announce(before, next)
        answerJob[0] = scope.launch {
            val d = NetworkModule.answerEventQuestion(groupId, event.id, q.id, picks)
            if (d != null) onUpdated(d) else { onPatch(before); notice = false; toast(context, "Couldn't save your answer") }
        }
    }

    fun savePlan(p: EventAlarmPlan, done: String? = null) {
        scope.launch {
            answerJob[0]?.join()
            val ok = EventAlarms.setPlan(context, groupId, groupName, event, p, participating)
            if (!ok) toast(context, "Saved on this phone — it will sync when you're online")
            else if (done != null) toast(context, done)
        }
    }

    fun toCalendar() { if (!addEventToCalendar(context, event, groupName)) toast(context, "No calendar app found") }
    fun toMaps() { if (!openEventLocation(context, event)) toast(context, "No maps app found") }

    Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        AnimatedContent(
            targetState = page,
            transitionSpec = { pageSlide(targetState.ordinal > initialState.ordinal) },
            label = "detailsPage"
        ) { p ->
            when (p) {
                DetailsPage.MAIN -> {
                    val layer = rememberGlassBackdrop()
                    val density = LocalDensity.current
                    var heroPx by remember { mutableIntStateOf(0) }
                    // 0 while the hero is on screen, 1 once it has scrolled under the
                    // header. Derived, so scrolling recomposes only when it changes.
                    val collapse by remember {
                        derivedStateOf {
                            if (heroPx == 0) 0f else with(density) {
                                ((mainScroll.value - (heroPx - 130.dp.toPx())) / 36.dp.toPx()).coerceIn(0f, 1f)
                            }
                        }
                    }
                    var menuOpen by remember { mutableStateOf(false) }
                    var menuClose by remember { mutableIntStateOf(0) }

                    Box(Modifier.fillMaxSize().background(AppTheme.screenBg)) {
                        Box(Modifier.fillMaxSize().glassSource(layer).background(AppTheme.screenBg)) {
                            Column(Modifier.fillMaxSize().verticalScroll(mainScroll)) {
                                DetailsHero(event, state, look, now, groupName, { mainScroll.value }, Modifier.onSizeChanged { heroPx = it.height })
                                Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
                                    Spacer(Modifier.height(16.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        QuickAction(AppIcons.Schedule, "Calendar", backdrop, Modifier.weight(1f)) { toCalendar() }
                                        QuickAction(AppIcons.Share, "Share", backdrop, Modifier.weight(1f)) { shareEvent(context, event, groupName) }
                                        if (event.hasLocation) QuickAction(AppIcons.LocationOn, "Map", backdrop, Modifier.weight(1f)) { toMaps() }
                                        if (canManage && !state.isOver) QuickAction(AppIcons.Edit, "Edit", backdrop, Modifier.weight(1f), onEdit)
                                    }

                                    // The host's questions come first: answering them is how
                                    // people say whether they're coming.
                                    event.questions.forEachIndexed { i, q ->
                                        Spacer(Modifier.height(if (i == 0) 16.dp else 10.dp))
                                        QuestionCard(event, q, currentUser, closed = state.isOver) { picks -> answer(q, picks) }
                                    }

                                    Spacer(Modifier.height(16.dp))
                                    EvCard {
                                        EvRow(
                                            eventDateLine(event.startMs), AppIcons.Schedule, BLUE,
                                            subtitle = eventTimeRange(event) +
                                                if (!state.isOver && state != EventState.LIVE) " · " + eventStartsIn(event.startMs).replaceFirst("Starts in", "in") else ""
                                        )
                                        if (event.hasLocation) {
                                            EvDivider()
                                            EvRow(
                                                event.locationName.ifBlank { "Location" }, AppIcons.LocationOn, DANGER,
                                                subtitle = event.locationAddress.ifBlank { "Open in Maps" }, onClick = { toMaps() }
                                            )
                                        }
                                        EvDivider()
                                        EvRow("Hosted by @" + event.createdBy + if (isCreator) " (you)" else "", AppIcons.Person, GRAY)
                                    }

                                    if (event.description.isNotBlank()) {
                                        EvSection("About")
                                        EvCard {
                                            val long = event.description.length > 280 || event.description.count { it == '\n' } > 5
                                            Text(
                                                event.description, color = AppTheme.textPrimary, fontSize = 15.sp, lineHeight = 22.sp,
                                                maxLines = if (aboutOpen) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = if (long && !aboutOpen) 10.dp else 14.dp)
                                            )
                                            if (long && !aboutOpen) {
                                                GlassPill("Show more", { aboutOpen = true }, backdrop, height = 32.dp, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp))
                                            }
                                        }
                                    }

                                    EvSection("People")
                                    EvCard {
                                        val going = event.usersWith(Rsvp.GOING)
                                        EvRow(
                                            "Guests", AppIcons.Person, GREEN, subtitle = rsvpSummary(event), onClick = { page = DetailsPage.GUESTS },
                                            trailing = if (going.isEmpty()) null else {
                                                { EventFaces(going, AppTheme.textPrimary, AppTheme.cardAlt, AppTheme.card, size = 26.dp, max = 3) }
                                            }
                                        )
                                        EvDivider()
                                        val offs = event.reminders.sortedDescending()
                                        EvRow(
                                            "Reminders", AppIcons.Notifications, ORANGE,
                                            subtitle = if (offs.isEmpty()) "Everyone is notified when it starts"
                                            else "Everyone, " + offs.joinToString(", ") { EventReminders.label(it).removeSuffix(" before") } + " before"
                                        )
                                        val hostAlarm = event.alarm
                                        if (hostAlarm != null) {
                                            EvDivider()
                                            EvRow(
                                                "Group alarm", AppIcons.Timer, PINK,
                                                subtitle = "Everyone going · " + ringsAt(event.startMs - hostAlarm * 60_000L).replaceFirstChar { it.lowercase() },
                                                value = EventAlarms.label(hostAlarm)
                                            )
                                        }
                                        if (!state.isOver) {
                                            EvDivider()
                                            val next = mySlots.firstOrNull { it.fireAt() > now }
                                            EvRow(
                                                "My alarms", AppIcons.Notifications, BLUE,
                                                subtitle = when {
                                                    next != null -> "Next " + ringsAt(next.fireAt()).replaceFirstChar { it.lowercase() }
                                                    myPlan.off -> "Turned off for this event"
                                                    else -> "Only you hear them — like an alarm clock"
                                                },
                                                value = when {
                                                    mySlots.isEmpty() -> "Off"
                                                    mySlots.size == 1 -> "On"
                                                    else -> mySlots.size.toString()
                                                },
                                                onClick = { page = DetailsPage.ALARM },
                                                trailing = if (!alarmIssue) null else {
                                                    { Icon(AppIcons.Warning, "Needs a permission", tint = ORANGE, modifier = Modifier.size(17.dp)) }
                                                }
                                            )
                                        }
                                    }
                                    if (alarmIssue) EvFootnote("Your alarm needs a permission to ring reliably — open My alarms to allow it.", ORANGE)

                                    if (canManage && !state.isOver) {
                                        Spacer(Modifier.height(22.dp))
                                        EvCard { DangerRow("Cancel event", enabled = !busy) { confirmCancel = true } }
                                    } else if (canRemove && state.isOver) {
                                        Spacer(Modifier.height(22.dp))
                                        EvCard { DangerRow("Delete event", enabled = !busy) { confirmDelete = true } }
                                    }
                                    // Room to scroll the last card clear of the RSVP bar.
                                    Spacer(Modifier.height(if (state.isOver || event.hasMeaningButtons) 36.dp else 108.dp))
                                }
                            }
                        }

                        EvHeader(event.title.ifBlank { "Event" }, layer, onClose, Modifier.align(Alignment.TopCenter), fade = collapse)

                        // The generic Going / Maybe / Can't go — only for events whose
                        // host didn't give their buttons those meanings.
                        if (!state.isOver && !event.hasMeaningButtons) {
                            val mine = event.rsvpOf(currentUser)
                            GlassRsvpBar(
                                mine = mine,
                                counts = mapOf(Rsvp.GOING to event.countOf(Rsvp.GOING), Rsvp.MAYBE to event.countOf(Rsvp.MAYBE), Rsvp.CANT to event.countOf(Rsvp.CANT)),
                                backdrop = layer,
                                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                            ) { st -> setRsvp(if (mine == st) null else st) }
                        }

                        // Tap anywhere to close the menu (the dropdown closes itself politely).
                        if (menuOpen) {
                            Box(
                                Modifier.fillMaxSize().clickable(
                                    interactionSource = remember { MutableInteractionSource() }, indication = null
                                ) { menuClose++ }
                            )
                        }
                        val options = buildList {
                            if (canManage && !state.isOver) add(AppDropdownOption("Edit event", AppIcons.Edit) { onEdit() })
                            add(AppDropdownOption("Add to calendar", AppIcons.Schedule) { toCalendar() })
                            add(AppDropdownOption("Share", AppIcons.Share) { shareEvent(context, event, groupName) })
                            add(AppDropdownOption("Copy details", AppIcons.ContentCopy) {
                                clipboard.setText(AnnotatedString(eventDetailsText(event, groupName)))
                                toast(context, "Event details copied")
                            })
                            if (event.hasLocation) add(AppDropdownOption("Open in Maps", AppIcons.LocationOn) { toMaps() })
                            if (canManage && !state.isOver) add(AppDropdownOption("Cancel event", AppIcons.Block, isDestructive = true) { confirmCancel = true })
                            if (canRemove) add(AppDropdownOption("Delete event", AppIcons.DeleteOutline, isDestructive = true) { confirmDelete = true })
                        }
                        AppDropdown(
                            backdrop = layer,
                            options = options,
                            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 6.dp, end = 16.dp),
                            onOpenStateChange = { menuOpen = it },
                            closeRequest = menuClose,
                        )
                    }
                }

                DetailsPage.GUESTS -> EvPage("Guests", onBack = { page = DetailsPage.MAIN }) {
                    GuestsContent(event, members, currentUser)
                }

                DetailsPage.ALARM -> EvPage("My alarms", onBack = { page = DetailsPage.MAIN }) {
                    AlarmPlanContent(event.startMs, event.alarm, participating, myPlan, backdrop) { savePlan(it) }
                    EvFootnote(
                        if (event.alarm != null && !participating && myPlan.shared == null)
                            "The host's alarm rings for everyone who's going. Tick it to get it anyway."
                        else "Only for you. Rings like an alarm clock, even if the phone is locked or on silent."
                    )
                    if (mySlots.isNotEmpty()) {
                        val fixes = buildList<Triple<String, String, () -> Unit>> {
                            if (needExact) add(Triple("Exact alarms", "Without it Android may ring a few minutes late.") {
                                EventAlarms.exactAlarmSettings(context)?.let { runCatching { context.startActivity(it) } }
                            })
                            if (needNotif) add(Triple("Notifications", "So the alarm can show its Snooze and Stop buttons.") {
                                if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            })
                            if (needFull) add(Triple("Full-screen alarms", "Lets the alarm light up the lock screen.") {
                                Notifications.fullScreenIntentSettings(context)?.let { runCatching { context.startActivity(it) } }
                            })
                        }
                        if (fixes.isNotEmpty()) {
                            EvSection("To ring reliably")
                            EvCard {
                                fixes.forEachIndexed { i, (t, s, fix) ->
                                    if (i > 0) EvDivider()
                                    EvRow(t, AppIcons.Warning, ORANGE, subtitle = s, trailing = {
                                        GlassPill("Allow", fix, backdrop, primary = true, height = 32.dp)
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }

        EventAlarmNotice(
            event = if (notice) event else null,
            backdrop = backdrop,
            onOk = { notice = false },
            onManage = { notice = false; page = DetailsPage.ALARM },
            onTurnOff = { notice = false; savePlan(myPlan.copy(off = true), "Alarm off for this event") }
        )
    }

    if (confirmCancel) {
        GroupConfirmDialog(
            title = "Cancel this event?",
            message = "\"${event.title}\" will be marked cancelled for everyone. It stays in the conversation so people can see what happened.",
            confirmLabel = "Cancel event",
            onConfirm = {
                confirmCancel = false
                busy = true
                scope.launch {
                    val d = NetworkModule.cancelGroupEvent(groupId, event.id)
                    busy = false
                    if (d != null) { onUpdated(d); toast(context, "Event cancelled") } else toast(context, "Couldn't cancel the event")
                }
            },
            onDismiss = { confirmCancel = false }
        )
    }
    if (confirmDelete) {
        GroupConfirmDialog(
            title = "Delete this event?",
            message = "It will be removed for everyone. Its card in the chat will say it was removed.",
            confirmLabel = "Delete",
            onConfirm = {
                confirmDelete = false
                busy = true
                scope.launch {
                    val d = NetworkModule.removeGroupEvent(groupId, event.id)
                    busy = false
                    if (d != null) { onUpdated(d); toast(context, "Event deleted"); onClose() } else toast(context, "Couldn't delete the event")
                }
            },
            onDismiss = { confirmDelete = false }
        )
    }
}

/**
 * The event's own gradient, edge to edge, with its title and a live countdown.
 * As the page scrolls, the text drifts slower than the page and fades out, so
 * it never slides under the status bar or the glass buttons.
 */
@Composable
private fun DetailsHero(
    event: GroupEvent,
    state: EventState,
    look: EventAppearance,
    now: Long,
    groupName: String,
    scrollPx: () -> Int,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp)).background(look.brush)) {
        Box(
            Modifier.matchParentSize().background(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = if (look.id == "minimal") 0.9f else 0.26f), Color.Transparent),
                    center = Offset(Float.POSITIVE_INFINITY, 0f), radius = 1100f
                )
            )
        )
        Column(
            Modifier
                .graphicsLayer {
                    val s = scrollPx().toFloat()
                    translationY = s * 0.25f
                    alpha = (1f - s / 100.dp.toPx()).coerceIn(0f, 1f)
                }
                .statusBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 66.dp, bottom = 24.dp)
        ) {
            EventStateBadge(state, look.ink)
            Spacer(Modifier.height(10.dp))
            Text(
                event.title.ifBlank { "Untitled event" }, color = look.ink, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold,
                lineHeight = 32.sp, letterSpacing = (-0.5).sp,
                textDecoration = if (state == EventState.CANCELLED) TextDecoration.LineThrough else null
            )
            Spacer(Modifier.height(3.dp))
            Text(groupName, color = look.inkSoft, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(18.dp))
            when (state) {
                EventState.CANCELLED -> Text("This event was cancelled", color = look.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                EventState.ENDED -> Text(
                    "Ended " + eventDayPhrase(event.endMs ?: (event.startMs + 3_600_000L)),
                    color = look.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold
                )
                EventState.LIVE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiveRing()
                        Spacer(Modifier.width(12.dp))
                        Text("Happening now", color = look.ink, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    val end = event.endMs ?: (event.startMs + 3_600_000L)
                    if (end > now) {
                        Text("Ends in " + eventDuration(end - now), color = look.inkSoft, fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                else -> CountdownLine(event.startMs - now, look.ink, look.inkSoft)
            }
        }
    }
}

@Composable
private fun CountdownLine(ms: Long, ink: Color, inkSoft: Color) {
    val u = countdownUnits(ms)
    Column {
        Text("STARTS IN", color = inkSoft, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            if (u.d > 0) {
                RollingNumber(u.d.toString(), ink)
                UnitMark("d", inkSoft)
            }
            RollingNumber(u.h.toString().padStart(2, '0'), ink)
            UnitMark("h", inkSoft)
            RollingNumber(u.m.toString().padStart(2, '0'), ink)
            UnitMark("m", inkSoft)
            RollingNumber(u.s.toString().padStart(2, '0'), ink)
            UnitMark("s", inkSoft)
        }
    }
}

@Composable
private fun RollingNumber(value: String, ink: Color) {
    AnimatedContent(
        targetState = value,
        transitionSpec = {
            (slideInVertically(spring(dampingRatio = 0.75f, stiffness = 500f)) { -it / 2 } + fadeIn(tween(180))) togetherWith
                (slideOutVertically(tween(180)) { it / 2 } + fadeOut(tween(140)))
        },
        label = "roll"
    ) { v ->
        Text(v, color = ink, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun UnitMark(unit: String, inkSoft: Color) {
    Text(unit, color = inkSoft, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 2.dp, end = 10.dp, bottom = 5.dp))
}

@Composable
private fun LiveRing() {
    val t = rememberInfiniteTransition(label = "live")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1_600)), label = "liveP")
    Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(14.dp).graphicsLayer { scaleX = 1f + p * 1.6f; scaleY = 1f + p * 1.6f; alpha = 1f - p }
                .border(2.dp, GREEN, CircleShape)
        )
        Box(Modifier.size(14.dp).clip(CircleShape).background(GREEN))
    }
}

/**
 * Going / Maybe / Can't go as a floating liquid-glass bar. It samples the page,
 * so the hero and cards refract through it as they scroll past; the thumb
 * slides to the answer and takes its colour. Tapping the answer again clears it.
 */
@Composable
private fun GlassRsvpBar(mine: String?, counts: Map<String, Int>, backdrop: GlassBackdrop, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val options = listOf(Rsvp.GOING, Rsvp.MAYBE, Rsvp.CANT)
    val idx = options.indexOf(mine)
    GlassSurface(backdrop, modifier.fillMaxWidth().height(60.dp), GlassShape.rounded(30.dp)) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(5.dp)) {
        val segW = maxWidth / 3
        val x by animateDpAsState(segW * idx.coerceAtLeast(0), spring(dampingRatio = 0.72f, stiffness = 380f), label = "rsvpX")
        val thumbAlpha by animateFloatAsState(if (idx >= 0) 1f else 0f, tween(200), label = "rsvpA")
        val thumbColor by animateColorAsState(
            when (mine) { Rsvp.MAYBE -> ORANGE; Rsvp.CANT -> GRAY; else -> AppTheme.accent }, tween(220), label = "rsvpC"
        )
        Box(
            Modifier.offset(x = x).width(segW).fillMaxHeight().graphicsLayer { alpha = thumbAlpha }
                .clip(RoundedCornerShape(25.dp)).background(thumbColor)
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, st ->
                val on = i == idx
                val ink by animateColorAsState(if (on) Color.White else AppTheme.textPrimary, tween(200), label = "rsvpInk")
                val src = remember { MutableInteractionSource() }
                val pressed by src.collectIsPressedAsState()
                val scale by animateFloatAsState(if (pressed) 0.92f else 1f, spring(dampingRatio = 0.55f, stiffness = 700f), label = "rsvpPress")
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(RoundedCornerShape(25.dp))
                        .clickable(interactionSource = src, indication = null, role = Role.Button) { onPick(st) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        when (st) { Rsvp.GOING -> AppIcons.Check; Rsvp.MAYBE -> AppIcons.Help; else -> AppIcons.Close },
                        null, tint = ink, modifier = Modifier.size(if (st == Rsvp.CANT) 11.dp else 14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(rsvpLabel(st), color = ink, fontSize = 14.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                    val c = counts[st] ?: 0
                    if (c > 0) {
                        Spacer(Modifier.width(5.dp))
                        Text(c.toString(), color = ink.copy(alpha = 0.7f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
}

/** A question, answered with the creator's buttons; bars show how the group answered. */
@Composable
private fun QuestionCard(event: GroupEvent, q: EventQuestion, currentUser: String, closed: Boolean, onAnswer: (List<String>) -> Unit) {
    val (who, people) = event.tally(q)
    val mine = event.answerOf(currentUser, q.id)
    val max = (who.values.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    EvCard {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(q.text, color = AppTheme.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(
                if (closed) "CLOSED" else if (q.multi) "CHOOSE ANY" else "CHOOSE ONE", color = AppTheme.textSecondary,
                fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp
            )
        }
        Column(Modifier.padding(horizontal = 10.dp)) {
            for (o in q.options) {
                val on = o.id in mine
                val count = who[o.id]?.size ?: 0
                val fill by animateFloatAsState(count.toFloat() / max, spring(dampingRatio = 0.85f, stiffness = 120f), label = "fill")
                val border by animateColorAsState(if (on) AppTheme.accent else Color.Transparent, tween(200), label = "ansBorder")
                val src = remember { MutableInteractionSource() }
                val pressed by src.collectIsPressedAsState()
                val scale by animateFloatAsState(if (pressed) 0.98f else 1f, spring(stiffness = 700f), label = "ansPress")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(RoundedCornerShape(14.dp))
                        .background(AppTheme.cardAlt)
                        .border(1.5.dp, border, RoundedCornerShape(14.dp))
                        .clickable(interactionSource = src, indication = null, enabled = !closed) {
                            val next = if (q.multi) { if (on) mine - o.id else mine + o.id } else { if (on) emptyList() else listOf(o.id) }
                            onAnswer(next)
                        }
                ) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .graphicsLayer { scaleX = fill; transformOrigin = TransformOrigin(0f, 0.5f) }
                            .background(AppTheme.accent.copy(alpha = if (on) 0.18f else 0.09f))
                    )
                    Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val markBg by animateColorAsState(if (on) AppTheme.accent else Color.Transparent, tween(180), label = "markBg")
                        val shape = if (q.multi) RoundedCornerShape(6.dp) else CircleShape
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(shape)
                                .background(markBg)
                                .border(1.5.dp, if (on) AppTheme.accent else AppTheme.textSecondary.copy(alpha = 0.45f), shape),
                            contentAlignment = Alignment.Center
                        ) { if (on) Icon(AppIcons.Check, null, tint = Color.White, modifier = Modifier.size(10.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Text(o.label, color = AppTheme.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        EventFaces(who[o.id] ?: emptyList(), AppTheme.textPrimary, AppTheme.card, AppTheme.cardAlt, size = 20.dp, max = 3)
                        if (count > 0) {
                            Spacer(Modifier.width(8.dp))
                            Text(count.toString(), color = AppTheme.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        Text(
            if (people == 0) "No answers yet" else "$people ${if (people == 1) "person" else "people"} answered" + if (mine.isEmpty() && !closed) " · you haven't yet" else "",
            color = AppTheme.textSecondary, fontSize = 12.5.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp)
        )
    }
}

@Composable
private fun GuestsContent(event: GroupEvent, members: List<String>, currentUser: String) {
    val answered = event.rsvp.keys
    val groups = listOf(
        Triple("Participating", event.usersWith(Rsvp.GOING), GREEN),
        Triple("Maybe", event.usersWith(Rsvp.MAYBE), ORANGE),
        Triple("Not participating", event.usersWith(Rsvp.CANT), DANGER),
        Triple("No response", members.map { it.lowercase() }.filter { it !in answered }.distinct().sorted(), GRAY)
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, users, color) in groups.take(3)) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(AppTheme.card).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(users.size.toString(), color = color, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text(label, color = AppTheme.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Normal)
            }
        }
    }
    for ((label, users, color) in groups) {
        if (users.isEmpty()) continue
        EvSection("$label · ${users.size}")
        EvCard {
            users.forEachIndexed { i, u ->
                if (i > 0) EvDivider(64.dp)
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    LiquidAvatar(name = u, modifier = Modifier.size(36.dp), fontSize = 15.sp)
                    Spacer(Modifier.width(14.dp))
                    Text("@$u", color = AppTheme.textPrimary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (u.equals(currentUser, true)) {
                        Text("You", color = AppTheme.textSecondary, fontSize = 13.sp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                }
            }
        }
    }
}
