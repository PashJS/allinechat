package com.alline.liquidglass.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.glassPressable
import com.alline.liquidglass.rememberGlassPress
import com.alline.liquidglass.rememberGlassState

/**
 * Carries symbols and labels with their glass: they grow with a press and lean along, but
 * keep their proportions and place however far the glass is stretched
 * ([GlassState.contentScale], [GlassState.contentOffset]).
 */
fun Modifier.onGlass(state: GlassState, enabled: Boolean = true) = graphicsLayer {
    scaleX = state.contentScale
    scaleY = state.contentScale
    translationX = state.contentOffset.x
    translationY = state.contentOffset.y
    alpha = (if (enabled) 1f else 0.4f) * state.materialize.coerceIn(0f, 1f)
}

/** A capsule of glass with a label and/or symbol, like iOS 26's glass buttons. */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Regular,
    shape: GlassShape = GlassShape.Capsule,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    state: GlassState = rememberGlassState(backdrop, style),
    content: @Composable RowScope.() -> Unit,
) {
    val press = rememberGlassPress(state)
    GlassSurface(
        backdrop,
        modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { role = Role.Button }
            .glassPressable(press, enabled, onClick),
        shape, style, state, merge = true,
    ) {
        Row(
            Modifier.onGlass(state, enabled).padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** A round glass button with one symbol, as in iOS 26 navigation and tool bars. */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    backdrop: GlassBackdrop,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Regular,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
    state: GlassState = rememberGlassState(backdrop, style),
) {
    val press = rememberGlassPress(state)
    GlassSurface(
        backdrop,
        modifier
            .size(size)
            .semantics {
                role = Role.Button
                if (contentDescription != null) this.contentDescription = contentDescription
            }
            .glassPressable(press, enabled, onClick),
        GlassShape.Capsule, style, state, merge = true,
    ) {
        GlassIcon(icon, null, Modifier.onGlass(state, enabled), iconSize)
    }
}

@Composable
fun GlassBackButton(
    onClick: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyles.Regular,
) = GlassIconButton(onClick, backdrop, GlassSymbols.ChevronLeft, "Back", modifier, style, iconSize = 24.dp)
