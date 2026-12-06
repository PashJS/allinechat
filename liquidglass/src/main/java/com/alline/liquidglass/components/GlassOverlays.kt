package com.alline.liquidglass.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.GlassMath
import com.alline.liquidglass.GlassMotion
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.LocalGlassAccessibility
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.contentColor
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.rememberGlassPress
import com.alline.liquidglass.rememberGlassState
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * iOS 26 sheet: floats inset from the screen edges with deep continuous corners, slides
 * up as it forms, follows a downward drag 1:1 and resists an upward one, and dismisses
 * past a distance or on a fling. [content] gets the sheet's own backdrop, for glass
 * controls placed on it.
 *
 * The sheet moves as one piece (its glass and everything on it are placed lower), so glass
 * controls on it never move over it while it slides or is dragged: only the sheet's own
 * glass sees something new each frame. Nothing recomposes while it moves.
 */
@Composable
fun GlassSheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Thick,
    content: @Composable ColumnScope.(sheet: GlassBackdrop) -> Unit,
) {
    val reduce = LocalGlassAccessibility.current.reduceMotion
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val t = remember { Animatable(if (visible) 1f else 0f) }
    // let go, the sheet springs back from where the finger left it
    val settle = remember { Animatable(0f) }
    // while a finger drags it, it follows the finger exactly
    val held = remember { mutableStateOf(false) }
    val dragged = remember { mutableFloatStateOf(0f) }
    val state = rememberGlassState(backdrop, style)
    val height = remember { floatArrayOf(0f) }
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val gap = with(density) { 48.dp.toPx() }

    LaunchedEffect(visible) {
        if (visible) {
            settle.snapTo(0f)
            dragged.floatValue = 0f
        }
        t.animateTo(if (visible) 1f else 0f, GlassMotion.reduced(GlassMotion.morph, reduce)) {
            state.materialize = value.coerceIn(0f, 1f)
        }
    }
    val showing by remember { derivedStateOf { t.value > 0.001f } }
    if (!showing && !visible) return
    val sheet = rememberGlassBackdrop()
    val dismiss by rememberUpdatedState(onDismiss)

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = t.value.coerceIn(0f, 1f)
                    // one fill: faded as it is drawn, no full-screen layer each frame
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .background(Color.Black.copy(alpha = 0.18f))
                .then(if (visible) Modifier.pointerInput(Unit) { detectTapGestures { dismiss() } } else Modifier)
        )
        Box(
            Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(8.dp)
                .fillMaxWidth()
                .onSizeChanged { height[0] = it.height.toFloat() }
                // below the screen while it forms, then where the finger or the spring has it;
                // read while placing, so it moves without recomposing
                .offset {
                    val drag = if (held.value) dragged.floatValue else settle.value
                    IntOffset(0, ((1f - t.value) * (height[0] + gap) + drag).roundToInt())
                }
                .onGloballyPositioned { placed[0] = it }
                .glass(backdrop, state, GlassShape.rounded(36.dp), style, export = sheet)
                .pointerInput(Unit) {
                    // the sheet moves under the finger: follow the finger on the screen, not on the sheet
                    fun screenY(local: Offset): Float =
                        placed[0]?.takeIf { it.isAttached }?.localToRoot(local)?.y ?: local.y
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val tracker = VelocityTracker()
                        var lastY = screenY(down.position)
                        tracker.addPosition(down.uptimeMillis, Offset(0f, lastY))
                        var raw = if (settle.isRunning) settle.value else dragged.floatValue
                        scope.launch { settle.stop() }
                        dragged.floatValue = raw
                        held.value = true
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                            val y = screenY(change.position)
                            val dy = y - lastY
                            lastY = y
                            tracker.addPosition(change.uptimeMillis, Offset(0f, y))
                            // a list scrolling inside the sheet gets the drag first
                            if (!change.isConsumed) raw += dy
                            dragged.floatValue = if (raw >= 0f) raw else GlassMath.rubberBand(raw, size.height.toFloat())
                            if (!change.pressed) break
                        }
                        val v = tracker.calculateVelocity().y
                        val from = dragged.floatValue
                        if (raw > size.height * 0.3f || v > 1800f) {
                            dismiss()
                        }
                        scope.launch {
                            settle.snapTo(from)
                            held.value = false
                            if (raw <= size.height * 0.3f && v <= 1800f) {
                                settle.animateTo(0f, GlassMotion.reduced(GlassMotion.bouncy, reduce), initialVelocity = v)
                            }
                        }
                    }
                },
        ) {
            CompositionLocalProvider(LocalGlassContentColor provides style.contentColor(state)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(36.dp, 5.dp)
                            .background(LocalGlassContentColor.current.copy(alpha = 0.25f), RoundedCornerShape(50))
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.fillMaxWidth()) { content(sheet) }
                }
            }
        }
    }
}

@Immutable
data class GlassToolbarItem(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/**
 * A row of symbols on one capsule of glass. Pressing any of them grows the whole capsule
 * (12 dp wider) and lights it all up; dragged, it leans after the finger keeping its shape
 * (it hardly gets wider; dragged down it turns oval), as iOS 26 tool bars do. The symbol
 * under the finger acts when it is let go.
 */
@Composable
fun GlassToolbar(
    items: List<GlassToolbarItem>,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Regular,
    itemSize: Dp = 48.dp,
) {
    val density = LocalDensity.current
    val shown = items.take(7)
    val tappable by rememberUpdatedState(shown)
    val bar = rememberGlassState(backdrop, style)
    val press = rememberGlassPress(bar)
    val grow = with(density) { 12.dp.toPx() }
    GlassSurface(
        backdrop,
        modifier.pointerInput(Unit) {
            val slop = 28.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                press.pressedScale = 1f + grow / size.width.coerceAtLeast(1)
                press.down(down.position, size)
                var at = down.position
                var lifted = false
                while (!lifted) {
                    val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                    if (change.positionChange() != Offset.Zero) {
                        at = change.position
                        press.move(at)
                    }
                    if (!change.pressed) {
                        lifted = true
                        change.consume()
                    }
                }
                press.up()
                val inside = at.x > -slop && at.y > -slop && at.x < size.width + slop && at.y < size.height + slop
                val now = tappable
                if (lifted && inside && now.isNotEmpty()) {
                    val index = (at.x / (size.width.toFloat() / now.size)).toInt().coerceIn(0, now.size - 1)
                    now[index].onClick()
                }
            }
        },
        style = style,
        state = bar,
    ) {
        Row(Modifier.onGlass(bar)) {
            shown.forEach { item ->
                Box(
                    Modifier
                        .size(itemSize)
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            onClick(item.label) {
                                item.onClick()
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    GlassIcon(item.icon, item.label)
                }
            }
        }
    }
}
