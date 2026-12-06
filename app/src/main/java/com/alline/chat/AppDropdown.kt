package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alline.liquidglass.components.GlassMenuButton
import com.alline.liquidglass.components.GlassMenuHost
import com.alline.liquidglass.components.GlassMenuItem
import com.alline.liquidglass.components.GlassMenuSection
import com.alline.liquidglass.components.GlassMenuState
import com.alline.liquidglass.components.rememberGlassMenuState
import com.alline.liquidglass.GlassBackdrop

/**
 * One row of an [AppDropdown]. The lambda fires when the user either
 *   * taps this option after the dropdown is fully open, or
 *   * releases their finger over this option after a hold-pull-down
 *     gesture (indicator mode).
 *
 * Set [isDestructive] to render the row in red — useful for "Delete",
 * "Remove", etc.
 */
data class AppDropdownOption(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val isDestructive: Boolean = false,
    /** The icon's own colour (e.g. a status dot); null = the menu's usual ink. */
    val iconColor: androidx.compose.ui.graphics.Color? = null,
    /** The label's own colour; null = the menu's usual ink. */
    val labelColor: androidx.compose.ui.graphics.Color? = null,
    val onSelect: () -> Unit
)

/**
 * The app's ⋯ menu: the preview's glass menu button (iOS 26's), opening its menu out of
 * itself; slide onto a row and let go to pick it, or let go at once and tap. Uses the
 * supplied [backdrop] so the button refracts whatever's underneath.
 */
@Composable
fun AppDropdown(
    backdrop: GlassBackdrop,
    options: List<AppDropdownOption>,
    modifier: Modifier = Modifier,
    // Reports open ⇄ closed transitions upward so the parent can do
    // things like suppress an auto-hide timer while the menu is up.
    onOpenStateChange: (Boolean) -> Unit = {},
    // Monotonically-increasing "please close" counter. The parent
    // bumps this when the user taps outside the menu. The first value
    // (0) is ignored.
    closeRequest: Int = 0,
    // Glyph shown on the button. Defaults to the 3-dot "more" icon; pass
    // e.g. AppIcons.Add to use the menu as a "+" create button.
    icon: androidx.compose.ui.graphics.vector.ImageVector = AppIcons.MoreVert,
    /** Small heading over the options in the Flat action sheet, e.g. "Sort by:". */
    title: String? = null,
    /** The button's size and glass, e.g. a call dock's bigger, sometimes white, button. */
    size: androidx.compose.ui.unit.Dp = 44.dp,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
    style: com.alline.liquidglass.GlassStyle = com.alline.liquidglass.GlassStyles.Regular,
    contentDescription: String? = null,
) {
    // Flat components: the familiar bottom action sheet instead of a glass menu.
    if (com.alline.liquidglass.GlassMaterial.flat) {
        FlatSheetMenu(backdrop, options, modifier, onOpenStateChange, closeRequest, icon, title, size, iconSize, style, contentDescription)
    } else {
        OurMenu(backdrop, options, modifier, onOpenStateChange, closeRequest, icon, size, iconSize, style, contentDescription)
    }
}

/**
 * Flat: a bare icon button that opens a full-width action sheet from the bottom:
 * the options in one card, and Cancel in its own card underneath.
 */
@Composable
private fun FlatSheetMenu(
    backdrop: GlassBackdrop,
    options: List<AppDropdownOption>,
    modifier: Modifier,
    onOpenStateChange: (Boolean) -> Unit,
    closeRequest: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String?,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    style: com.alline.liquidglass.GlassStyle,
    contentDescription: String?,
) {
    val sheet = androidx.compose.runtime.remember { AppActionSheets.Sheet(title, options) }
    sheet.title = title
    sheet.options = options
    LaunchedEffect(sheet) {
        androidx.compose.runtime.snapshotFlow { sheet.open }.collect { onOpenStateChange(it) }
    }
    LaunchedEffect(closeRequest) { if (closeRequest > 0) sheet.open = false }
    androidx.compose.runtime.DisposableEffect(sheet) {
        AppActionSheets.all += sheet
        onDispose { AppActionSheets.all -= sheet }
    }
    com.alline.liquidglass.components.GlassIconButton(
        onClick = { sheet.open = true },
        backdrop = backdrop,
        icon = icon,
        contentDescription = contentDescription ?: title ?: "More",
        modifier = modifier,
        style = style,
        size = size,
        iconSize = iconSize
    )
}

/** The Flat action sheets on screen, drawn over everything by [AppMenuHosts]. */
object AppActionSheets {
    class Sheet(title: String?, options: List<AppDropdownOption>) {
        var title by androidx.compose.runtime.mutableStateOf(title)
        var options by androidx.compose.runtime.mutableStateOf(options)
        var open by androidx.compose.runtime.mutableStateOf(false)
    }
    val all = androidx.compose.runtime.mutableStateListOf<Sheet>()
}

/** A full-width bottom action sheet: options in one card, Cancel in its own below. */
@Composable
private fun ActionSheetHost(sheet: AppActionSheets.Sheet) {
    val visible = androidx.compose.runtime.remember { androidx.compose.animation.core.MutableTransitionState(false) }
    visible.targetState = sheet.open
    if (!visible.currentState && !visible.targetState) return
    if (sheet.open) androidx.activity.compose.BackHandler { sheet.open = false }
    val dark = AppTheme.dark
    val card = if (dark) androidx.compose.ui.graphics.Color(0xFF2C2C2E) else androidx.compose.ui.graphics.Color(0xFFF2F2F4)
    val cancelCard = if (dark) androidx.compose.ui.graphics.Color(0xFF2C2C2E) else androidx.compose.ui.graphics.Color.White
    val divider = if (dark) androidx.compose.ui.graphics.Color.White.copy(0.10f) else androidx.compose.ui.graphics.Color.Black.copy(0.10f)
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
    fun pick(o: AppDropdownOption) { sheet.open = false; o.onSelect() }

    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
        androidx.compose.animation.AnimatedVisibility(
            visibleState = visible,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220))
        ) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.32f))
                    .clickable(
                        interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) { sheet.open = false }
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visibleState = visible,
            modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
            // Unhurried: the sheet eases up, the way an action sheet arrives.
            enter = androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.tween(360, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            ) { it } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240)),
            exit = androidx.compose.animation.slideOutVertically(
                androidx.compose.animation.core.tween(260, easing = androidx.compose.animation.core.FastOutLinearInEasing)
            ) { it } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200))
        ) {
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
            ) {
                androidx.compose.foundation.layout.Column(
                    androidx.compose.ui.Modifier.fillMaxWidth().clip(shape).background(card)
                ) {
                    sheet.title?.takeIf { it.isNotBlank() }?.let { t ->
                        androidx.compose.material3.Text(
                            t, fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.5f),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = androidx.compose.ui.Modifier.fillMaxWidth().padding(vertical = 14.dp)
                        )
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxWidth().height(1.dp).background(divider))
                    }
                    sheet.options.forEachIndexed { i, o ->
                        if (i > 0) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxWidth().height(1.dp).background(divider))
                        androidx.compose.foundation.layout.Box(
                            androidx.compose.ui.Modifier.fillMaxWidth().height(56.dp).clickable { pick(o) },
                            contentAlignment = androidx.compose.ui.Alignment.Center
                        ) {
                            androidx.compose.material3.Text(
                                o.label, fontSize = 19.sp,
                                color = if (o.isDestructive) androidx.compose.ui.graphics.Color(0xFFFF3B30) else (o.labelColor ?: AppTheme.accent)
                            )
                        }
                    }
                }
                androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(8.dp))
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.fillMaxWidth().height(56.dp).clip(shape).background(cancelCard)
                        .clickable { sheet.open = false },
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    androidx.compose.material3.Text(
                        "Cancel", fontSize = 19.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = AppTheme.accent
                    )
                }
            }
        }
    }
}

/**
 * Our iOS 26 menu (:liquidglass) in the dropdown's place: its glass button opens the menu the
 * moment it is touched; slide onto a row and let go to pick it, or let go at once and tap.
 * The menu itself is drawn over every screen by [AppMenuHosts].
 */
@Composable
private fun OurMenu(
    backdrop: GlassBackdrop,
    options: List<AppDropdownOption>,
    modifier: Modifier,
    onOpenStateChange: (Boolean) -> Unit,
    closeRequest: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp,
    style: com.alline.liquidglass.GlassStyle,
    contentDescription: String?,
) {
    val menu = rememberGlassMenuState()
    androidx.compose.runtime.DisposableEffect(menu, backdrop) {
        val entry = AppMenus.Entry(menu, backdrop)
        AppMenus.open += entry
        onDispose { AppMenus.open -= entry }
    }
    LaunchedEffect(menu) {
        androidx.compose.runtime.snapshotFlow { menu.isOpen }.collect { onOpenStateChange(it) }
    }
    LaunchedEffect(closeRequest) { if (closeRequest > 0 && menu.isOpen) menu.dismiss() }
    val sections = listOf(
        GlassMenuSection(
            options.map { o ->
                GlassMenuItem(o.label, o.icon, destructive = o.isDestructive, onClick = o.onSelect,
                    iconColor = o.iconColor, labelColor = o.labelColor)
            }
        )
    )
    GlassMenuButton(
        menu, sections, backdrop, modifier, icon = icon, contentDescription = contentDescription ?: "More",
        style = style, size = size, iconSize = iconSize,
    )
}

/** The menus on screen, each drawn by [AppMenuHosts] over everything. */
object AppMenus {
    class Entry(val menu: GlassMenuState, val backdrop: GlassBackdrop)

    val open = androidx.compose.runtime.mutableStateListOf<Entry>()
}

/** Draws every menu on screen over the whole app: call last in the root, over everything. */
@Composable
fun AppMenuHosts() {
    AppMenus.open.forEach { e ->
        androidx.compose.runtime.key(e) { GlassMenuHost(e.menu, e.backdrop) }
    }
    AppActionSheets.all.forEach { s ->
        androidx.compose.runtime.key(s) { ActionSheetHost(s) }
    }
}

