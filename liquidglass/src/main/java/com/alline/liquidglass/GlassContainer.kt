package com.alline.liquidglass

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.toSize

/**
 * Several pieces of glass drawn as one material, like SwiftUI's GlassEffectContainer:
 * pieces closer than the style's spacing melt together, and moving one away pulls it free
 * like a drop of liquid. Mark each piece with [GlassContainerScope.glassMember]; up to 8.
 */
@Composable
fun GlassContainer(
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Regular,
    state: GlassState = rememberGlassState(backdrop, style),
    content: @Composable GlassContainerScope.() -> Unit,
) {
    val scope = remember { GlassContainerScope() }
    Box(modifier.graphicsLayer().then(GlassContainerElement(backdrop, scope, state, style)).graphicsLayer()) {
        CompositionLocalProvider(LocalGlassContentColor provides style.contentColor(state)) {
            scope.content()
        }
    }
}

@Stable
class GlassContainerScope internal constructor() {
    internal val members = mutableStateListOf<GlassMember>()

    /** Makes this element one of the container's pieces of glass, moved by [state]. */
    fun Modifier.glassMember(state: GlassState, shape: GlassShape = GlassShape.Capsule): Modifier =
        this then GlassMemberElement(this@GlassContainerScope, state, shape)
}

internal class GlassMember(var state: GlassState, var shape: GlassShape) {
    var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
}

private data class GlassMemberElement(
    val scope: GlassContainerScope,
    val state: GlassState,
    val shape: GlassShape,
) : ModifierNodeElement<GlassMemberNode>() {
    override fun create() = GlassMemberNode(scope, GlassMember(state, shape))

    override fun update(node: GlassMemberNode) {
        node.member.state = state
        node.member.shape = shape
        if (node.scope !== scope) {
            node.scope.members.remove(node.member)
            node.scope = scope
            if (node.isAttached) scope.members.add(node.member)
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "glassMember"
        properties["shape"] = shape
    }
}

private class GlassMemberNode(var scope: GlassContainerScope, val member: GlassMember) :
    Modifier.Node(), GlobalPositionAwareModifierNode {

    override fun onAttach() {
        scope.members.add(member)
    }

    override fun onDetach() {
        scope.members.remove(member)
        member.coordinates = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (coordinates.isAttached) member.coordinates = coordinates
    }
}

private data class GlassContainerElement(
    val backdrop: GlassBackdrop,
    val scope: GlassContainerScope,
    val state: GlassState,
    val style: GlassStyle,
) : ModifierNodeElement<GlassContainerNode>() {
    override fun create() = GlassContainerNode(backdrop, scope, state, style)

    override fun update(node: GlassContainerNode) {
        node.backdrop = backdrop
        node.scope = scope
        node.state = state
        node.style = style
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "glassContainer"
        properties["style"] = style
    }
}

private class GlassContainerNode(
    backdrop: GlassBackdrop,
    var scope: GlassContainerScope,
    var state: GlassState,
    var style: GlassStyle,
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode,
    GlassWatcher {

    var backdrop = backdrop
        set(value) {
            if (value === field) return
            if (isAttached) {
                field.unwatch(this)
                value.watch(this)
            }
            field = value
            lastOrigin = Offset.Unspecified
        }

    private val renderer = GlassRenderer()
    private val pool = Array(MAX_SHAPES) { GlassPiece() }
    private val pieces = ArrayList<GlassPiece>(MAX_SHAPES)
    private val glow = GlassGlow()
    private var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    private var lastOrigin = Offset.Unspecified
    private var lastSize = androidx.compose.ui.unit.IntSize.Zero

    override fun onAttach() {
        renderer.attach(requireGraphicsContext())
        backdrop.watch(this)
    }

    override fun onDetach() {
        renderer.detach(requireGraphicsContext())
        backdrop.unwatch(this)
        coordinates = null
        lastOrigin = Offset.Unspecified
    }

    override fun backdropMoved() {
        val c = coordinates ?: return
        if (!c.isAttached) return
        val origin = backdrop.offsetOf(c)
        // the backdrop moved without this: it sees another part of it
        if (origin != lastOrigin) {
            lastOrigin = origin ?: Offset.Unspecified
            coordinates = c
            origin?.let { state.bounds = Rect(it, c.size.toSize()) }
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) return
        val origin = backdrop.offsetOf(coordinates)
        // redraw only when it really moved over its backdrop (its shapes moving redraw it anyway)
        if (this.coordinates !== coordinates || origin != lastOrigin || coordinates.size != lastSize) {
            lastOrigin = origin ?: Offset.Unspecified
            lastSize = coordinates.size
            this.coordinates = coordinates
        }
        origin?.let { state.bounds = Rect(it, coordinates.size.toSize()) }
    }

    override fun ContentDrawScope.draw() {
        val own = coordinates
        val origin = own?.let { backdrop.offsetOf(it) }
        if (own != null && origin != null) {
            pieces.clear()
            glow.strength = 0f
            glow.owner = null
            for (member in scope.members) {
                if (pieces.size == MAX_SHAPES) break
                val c = member.coordinates ?: continue
                if (!c.isAttached) continue
                val box = try {
                    own.localBoundingBoxOf(c, clipBounds = false)
                } catch (_: Exception) {
                    continue
                }
                val s = member.state
                if (s.materialize <= 0.001f) continue
                val piece = pool[pieces.size]
                placePiece(piece, box.topLeft, box.size, s, member.shape, this)
                pieces += piece
                if (s.glow > glow.strength) {
                    glow.strength = s.glow
                    glow.center = box.topLeft + s.glowCenter
                    glow.radius = GlassGlow.radiusFor(box.size)
                    glow.owner = piece
                }
            }
            if (pieces.isNotEmpty()) {
                val resolved = style.resolve(currentValueOf(LocalGlassAccessibility))
                val light = currentValueOf(LocalGlassLight).value
                renderer.dark = glassDarkNow()
                with(renderer) {
                    drawGlass(
                        backdrop, origin, pieces, resolved, resolved.tintFor(state.tone, renderer.dark), light, glow, state.materialize,
                    )
                }
            }
        }
        drawContent()
    }
}
