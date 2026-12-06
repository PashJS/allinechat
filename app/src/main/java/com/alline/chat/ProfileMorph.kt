package com.alline.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassMotion
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.components.GlassButton
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.rememberGlassState
import com.alline.liquidglass.glassSource

/**
 * Chat header → profile, as one morph (1:1 chats).
 *
 * [progress] runs 0 (the chat) → 1 (the profile) on one spring, and everything
 * follows it at once, never in steps:
 *  - the profile page is revealed by a circle that starts on the header's
 *    avatar, travels to the middle of the screen and grows past its corners;
 *  - a copy of the avatar, the name and the presence line flies from the
 *    header to their places on the profile, resizing as it goes (the real ones
 *    are hidden while it flies);
 *  - the back chevron stays where it is (it only settles 8 dp, onto the
 *    profile's own chevron), and the call pill morphs into the ⋯ button, as
 *    the You tab's Edit button morphs into its back chevron.
 *
 * Positions are measured, not assumed: both sides report where their pieces
 * are (boundsInRoot), and the copy interpolates between the two.
 */
class ProfileMorph {
    val progress = Animatable(0f)
    /** Where we're headed: true = the profile. */
    var open by mutableStateOf(false)

    // The chat header's pieces, and the profile's, in root coordinates.
    var headAvatar by mutableStateOf(Rect.Zero)
    var headName by mutableStateOf(Rect.Zero)
    var headStatus by mutableStateOf(Rect.Zero)
    var profAvatar by mutableStateOf(Rect.Zero)
    var profName by mutableStateOf(Rect.Zero)
    var profStatus by mutableStateOf(Rect.Zero)
    // The chevrons and the pill / ⋯, so the hand-off lands on whole pixels
    // exactly (an assumed 8 dp is 22.5 px on this screen: a 1 px jump).
    var headBack by mutableStateOf(Rect.Zero)
    var profBack by mutableStateOf(Rect.Zero)
    var headPill by mutableStateOf(Rect.Zero)
    var profMore by mutableStateOf(Rect.Zero)
    /**
     * The chat's backdrop with the revealing profile on top (glassSource
     * behind=…). While the profile is on screen, the header's glass refracts
     * THIS, so the chat's colours leave its chevron and ⋯ as the circle covers
     * them, and at the end it refracts exactly what the profile's own buttons do.
     */
    var glass: GlassBackdrop? = null

    /** The chat's own backdrop, which [glass] is recorded over. */
    var chatBackdrop: GlassBackdrop? = null
    /** True while a profile page records [glass] (UserInfoScreen does; groups don't). */
    var profileRecords by mutableStateOf(false)

    /** The backdrop header glass should refract right now. */
    fun glassFor(chat: GlassBackdrop): GlassBackdrop = if (shown && profileRecords) glass ?: chat else chat

    /** The reveal's own box, so the circle is placed in its coordinates. */
    var hostBounds by mutableStateOf(Rect.Zero)
    /** The call pill's width when it is a pill, in px. */
    var pillWidthPx by mutableIntStateOf(0)

    val p: Float get() = progress.value

    /** Mid-morph: the copy is flying and the header sits above the profile. */
    val moving by derivedStateOf { progress.value > 0.001f && progress.value < 0.999f }

    /** The profile is on screen at all (opening, open or closing). */
    val shown by derivedStateOf { open || progress.value > 0.001f }

    /** The profile's own avatar/name/status hide until the copy lands on them. */
    fun profileHeroAlpha(): Float = if (progress.value < 0.999f && headAvatar != Rect.Zero) 0f else 1f

    /** The header's hide while the copy is away from them. */
    fun headerHeroAlpha(): Float = if (progress.value > 0.001f) 0f else 1f
}

@Composable
fun rememberProfileMorph(open: Boolean): ProfileMorph {
    val m = remember { ProfileMorph() }
    m.glass = com.alline.liquidglass.rememberGlassBackdrop()
    LaunchedEffect(open) {
        m.open = open
        // Opening: let the profile compose and lay out once, so its pieces have
        // reported where they are before anything starts to move.
        if (open) { withFrameNanos { }; withFrameNanos { } }
        m.progress.animateTo(
            if (open) 1f else 0f,
            // Unhurried and without overshoot: the size and place changes are
            // the motion, so the spring itself shouldn't wobble.
            spring(dampingRatio = 0.92f, stiffness = Spring.StiffnessLow * 1.15f)
        )
    }
    return m
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun ease(t: Float): Float { val c = t.coerceIn(0f, 1f); return c * c * (3f - 2f * c) }

/** A circle as a uniform rounded rect: Android clips that natively, no path. */
private class CircleAt(private val cx: Float, private val cy: Float, private val r: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(cx - r, cy - r, cx + r, cy + r, CornerRadius(r)))
}

/**
 * The profile page, revealed by the circle. Stays composed while it is on
 * screen at all, so the reveal can run backwards when it closes.
 */
@Composable
fun ProfileMorphHost(m: ProfileMorph, chatBackdrop: GlassBackdrop, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    if (!m.shown) return
    m.chatBackdrop = chatBackdrop
    Box(
        modifier
            .zIndex(5f)
            .onGloballyPositioned { m.hostBounds = it.boundsInRoot() }
            .profileRevealClip(m, fadeWithoutAvatar = true),
        content = content
    )
}

/**
 * The reveal circle as a clip (a uniform rounded rect: clipped natively). The
 * host clips what you see with it; the profile clips what its glass records
 * with the same one, so glass and eye always agree.
 */
fun Modifier.profileRevealClip(m: ProfileMorph, fadeWithoutAvatar: Boolean = false): Modifier = this.graphicsLayer {
    val p = m.p
    if (p >= 0.999f || m.headAvatar == Rect.Zero) {
        clip = false; shape = RectangleShape
        // No avatar to grow from (groups, comments): a plain fade.
        if (fadeWithoutAvatar) alpha = if (m.headAvatar == Rect.Zero) p.coerceIn(0f, 1f) else 1f
        return@graphicsLayer
    }
    val host = m.hostBounds
    val w = size.width; val h = size.height
    val from = m.headAvatar.center - host.topLeft
    // The circle comes down to the middle over the first part of the morph,
    // growing all the while, then fills the page.
    val travel = ease(p / 0.6f)
    val cx = lerp(from.x, w / 2f, travel)
    val cy = lerp(from.y, h / 2f, travel)
    val rMax = kotlin.math.hypot(maxOf(cx, w - cx), maxOf(cy, h - cy)) + 2f
    val r0 = m.headAvatar.width / 2f
    val grow = p.coerceIn(0f, 1f).let { it * it * (1.6f - 0.6f * it) }
    clip = true
    shape = CircleAt(cx, cy, lerp(r0, rMax, grow))
}

/**
 * The flying avatar, name and presence line. Drawn above the header and the
 * profile, only while the morph runs and both ends have been measured.
 */
@Composable
fun ProfileMorphOverlay(
    m: ProfileMorph,
    name: String,
    avatarUrl: String?,
    online: Boolean,
    statusText: String,
) {
    if (!m.moving) return
    val ha = m.headAvatar; val pa = m.profAvatar
    if (ha == Rect.Zero || pa == Rect.Zero) return
    val density = LocalDensity.current
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(7f)
            .graphicsLayer { translationX = -m.hostBounds.left; translationY = -m.hostBounds.top }
    ) {
        // Avatar: laid out at the profile's size, scaled down to the header's.
        val avatarDp = with(density) { pa.width.toDp() }
        Box(
            Modifier
                .size(avatarDp)
                .graphicsLayer {
                    val t = ease(m.p)
                    val s = lerp(ha.width / pa.width, 1f, t)
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = s; scaleY = s
                    val cx = lerp(ha.center.x, pa.center.x, t)
                    val cy = lerp(ha.center.y, pa.center.y, t)
                    translationX = cx - pa.width * s / 2f
                    translationY = cy - pa.height * s / 2f
                }
                .clip(CircleShape)
        ) {
            LiquidAvatar(name = name, avatarUrl = avatarUrl, modifier = Modifier.fillMaxSize(), fontSize = 44.sp)
        }
        // Name: the profile's type, scaled down to the header's 16 sp.
        FlyingText(m, name, 26.sp, FontWeight.ExtraBold, AppTheme.textPrimary, m.headName, m.profName, 16f / 26f, (-0.5).sp)
        // Presence: "Online" / "Last seen recently".
        if (m.headStatus != Rect.Zero && m.profStatus != Rect.Zero) {
            FlyingText(
                m, statusText, 13.sp, if (online) FontWeight.SemiBold else FontWeight.Medium,
                if (online) Color(0xFF23C965) else AppTheme.textPrimary.copy(alpha = 0.5f),
                m.headStatus, m.profStatus, 11f / 13f, (-0.1).sp
            )
        }
    }
}

@Composable
private fun FlyingText(
    m: ProfileMorph, text: String, size: androidx.compose.ui.unit.TextUnit, weight: FontWeight, color: Color,
    from: Rect, to: Rect, fromScale: Float, spacing: androidx.compose.ui.unit.TextUnit,
) {
    if (from == Rect.Zero || to == Rect.Zero) return
    var measured by remember { mutableStateOf(Size.Zero) }
    Text(
        text, fontSize = size, fontWeight = weight, color = color, fontFamily = SFFontFamily, maxLines = 1, letterSpacing = spacing,
        modifier = Modifier
            .onSizeChanged { measured = Size(it.width.toFloat(), it.height.toFloat()) }
            .graphicsLayer {
                if (measured == Size.Zero) { alpha = 0f; return@graphicsLayer }
                val t = ease(m.p)
                val s = lerp(fromScale, 1f, t)
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = s; scaleY = s
                // The header's text is left-aligned in its pill, the profile's
                // centred: both are placed by their own left edge and centre line.
                val x = lerp(from.left, to.center.x - measured.width / 2f, t)
                val y = lerp(from.center.y, to.center.y, t) - measured.height * s / 2f
                translationX = x; translationY = y
            }
    )
}

/**
 * The call pill, which becomes the profile's ⋯ button as the morph runs: one
 * piece of glass narrowing from the pill to a circle, swelling midway the way
 * glass does under a press, the call glyphs giving way to the dots. Settles
 * 8 dp lower, onto the profile's own ⋯.
 */
@Composable
fun CallPillMorph(m: ProfileMorph, backdrop: GlassBackdrop, pill: @Composable () -> Unit) {
    val p = m.p.coerceIn(0f, 1f)
    if (p <= 0.001f || m.pillWidthPx == 0) {
        Box(Modifier.onSizeChanged { if (p <= 0.001f) m.pillWidthPx = it.width }.onGloballyPositioned { if (m.p <= 0.001f) m.headPill = it.boundsInRoot() }) {
            GlassSurface(backdrop) { pill() }
        }
        return
    }
    val density = LocalDensity.current
    val t = ease(p)
    val pillW = with(density) { m.pillWidthPx.toDp() }
    val width = androidx.compose.ui.unit.lerp(pillW, 44.dp, t)
    val height = androidx.compose.ui.unit.lerp(42.dp, 44.dp, t)
    val bump = Math.pow(kotlin.math.sin(Math.PI * p), 0.55).toFloat()
    val state = rememberGlassState(backdrop, GlassStyles.Regular)
    SideEffect {
        val grow = 2f * (GlassMotion.PRESS_SCALE - 1f) * bump
        state.press = bump
        state.scaleX = 1f + grow
        state.scaleY = 1f + grow
        state.glow = bump
        state.whiten = 0.22f * bump
        with(density) { state.glowCenter = Offset(width.toPx() / 2f, height.toPx() / 2f) }
    }
    // Width from the right edge; it lands on the profile's ⋯ exactly, in whole
    // pixels (measured), so nothing jumps when the real one takes over.
    Box(
        Modifier.width(pillW).graphicsLayer {
            val hp = m.headPill; val pm = m.profMore
            if (hp != Rect.Zero && pm != Rect.Zero) {
                translationX = kotlin.math.round(pm.right - hp.right) * t
                translationY = kotlin.math.round(pm.center.y - hp.center.y) * t
            } else translationY = 8.dp.toPx() * t
        },
        contentAlignment = Alignment.CenterEnd
    ) {
        GlassButton(
            onClick = { },
            backdrop = backdrop,
            modifier = Modifier.width(width).height(height),
            contentPadding = PaddingValues(0.dp),
            state = state
        ) {
            Box(contentAlignment = Alignment.Center) {
                val pillA = (1f - p * 2.2f).coerceIn(0f, 1f)
                val dotsA = ((p - 0.4f) / 0.6f).coerceIn(0f, 1f)
                if (pillA > 0.001f) {
                    Box(Modifier.graphicsLayer { alpha = pillA; val s = 1f - 0.3f * p; scaleX = s; scaleY = s }) { pill() }
                }
                if (dotsA > 0.001f) {
                    // The profile's ⋯ exactly: GlassIcon, MoreVert, 22 dp.
                    com.alline.liquidglass.components.GlassIcon(
                        AppIcons.MoreVert, null,
                        Modifier.graphicsLayer {
                            alpha = dotsA; val s = 0.6f + 0.4f * dotsA; scaleX = s; scaleY = s
                        },
                        22.dp
                    )
                }
            }
        }
    }
}

/** The chevron stays, settling onto the profile's own: measured, whole pixels. */
fun Modifier.profileMorphSettle(m: ProfileMorph): Modifier = this
    .onGloballyPositioned { m.headBack = it.boundsInRoot() }
    .graphicsLayer {
        val t = ease(m.p)
        val hb = m.headBack; val pb = m.profBack
        if (hb != Rect.Zero && pb != Rect.Zero) {
            translationX = kotlin.math.round(pb.left - hb.left) * t
            translationY = kotlin.math.round(pb.top - hb.top) * t
        } else translationY = 8.dp.toPx() * t
    }
