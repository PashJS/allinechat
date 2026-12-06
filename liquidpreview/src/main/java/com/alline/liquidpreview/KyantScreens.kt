package com.alline.liquidpreview

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.BookmarkSimple
import com.adamglin.phosphoricons.regular.CaretLeft
import com.adamglin.phosphoricons.regular.DotsThree
import com.adamglin.phosphoricons.regular.Drop
import com.adamglin.phosphoricons.regular.Gear
import com.adamglin.phosphoricons.regular.Heart
import com.adamglin.phosphoricons.regular.MagnifyingGlass
import com.adamglin.phosphoricons.regular.Phone
import com.adamglin.phosphoricons.regular.Plus
import com.adamglin.phosphoricons.regular.ShareNetwork
import com.adamglin.phosphoricons.regular.Trash
import com.adamglin.phosphoricons.regular.VideoCamera
import com.alline.liquidpreview.kyant.LiquidBottomTab
import com.alline.liquidpreview.kyant.LiquidBottomTabs
import com.alline.liquidpreview.kyant.LiquidButton
import com.alline.liquidpreview.kyant.LiquidSlider
import com.alline.liquidpreview.kyant.LiquidToggle
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.shapes.Capsule

/**
 * The same screens drawn with Kyant's backdrop library and the parameters :app uses today
 * (buttons blur 2 dp, lens 12/24 dp; search blur 2 dp; vibrancy; Highlight.Default).
 * Kyant has no merging and no tilt light, so those screens just show plain shapes.
 */
@Composable
fun KyantScreens(m: PreviewModel, backdrop: Backdrop) {
    Box(Modifier.fillMaxSize()) {
        when (m.screen) {
            Screen.Gallery, Screen.Search -> KyantGallery(backdrop)
            Screen.Merge, Screen.Light -> KyantShapes(m, backdrop)
            Screen.Chat -> KyantChat(m, backdrop)
        }
        if (m.screen != Screen.Chat) {
            LiquidBottomTabs(
                selectedTabIndex = { m.screen.ordinal },
                onTabSelected = { m.screen = Screen.entries[it] },
                backdrop = backdrop,
                tabsCount = Screen.entries.size,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Screen.entries.forEach { s ->
                    LiquidBottomTab({ m.screen = s }) {
                        KyantIcon(s.icon, 24.dp)
                        BasicText(s.label, style = TextStyle(color = ink(), fontSize = 10.sp, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }
    }
}

@Composable
private fun ink() = if (isSystemInDarkTheme()) Color.White else Color(0xFF1D1D1F)

@Composable
private fun KyantIcon(icon: ImageVector, size: Dp = 22.dp, tint: Color = Color.Unspecified) {
    Image(icon, null, Modifier.size(size), colorFilter = ColorFilter.tint(if (tint == Color.Unspecified) ink() else tint))
}

/** A glass surface set up the way :app's search bar and header pills are. */
@Composable
private fun KyantSurface(
    backdrop: Backdrop,
    modifier: Modifier,
    shape: Shape = Capsule(),
    blurDp: Float = 2f,
    content: @Composable RowScope.() -> Unit,
) {
    val density = LocalDensity.current
    val dark = isSystemInDarkTheme()
    Row(
        modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(with(density) { blurDp.dp.toPx() })
                lens(
                    refractionHeight = with(density) { 12.dp.toPx() },
                    refractionAmount = with(density) { 24.dp.toPx() },
                )
            },
            highlight = { Highlight.Default },
            onDrawSurface = { drawRect(if (dark) Color.Black.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.4f)) },
        ),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun KyantGallery(backdrop: Backdrop) {
    var query by remember { mutableStateOf("") }
    var wifi by remember { mutableStateOf(true) }
    var bluetooth by remember { mutableStateOf(false) }
    var volume by remember { mutableFloatStateOf(0.6f) }
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 72.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiquidButton({}, backdrop, Modifier.size(48.dp)) { KyantIcon(PhosphorIcons.Regular.CaretLeft) }
            Spacer(Modifier.weight(1f))
            LiquidButton({}, backdrop) { BasicText("Edit", style = TextStyle(color = ink(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)) }
            LiquidButton({}, backdrop, Modifier.size(48.dp)) { KyantIcon(PhosphorIcons.Regular.DotsThree) }
        }
        KyantSurface(backdrop, Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 0.dp)) {
            Spacer(Modifier.width(16.dp))
            KyantIcon(PhosphorIcons.Regular.MagnifyingGlass, 20.dp, ink().copy(alpha = 0.5f))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) BasicText("Search", style = TextStyle(color = ink().copy(alpha = 0.45f), fontSize = 17.sp))
                BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = ink(), fontSize = 17.sp), cursorBrush = SolidColor(Color(0xFF0A84FF)))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LiquidButton({}, backdrop, tint = Color(0xFF0088FF)) {
                BasicText("Done", style = TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold))
            }
            LiquidButton({}, backdrop) { BasicText("Clear", style = TextStyle(color = ink(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)) }
            LiquidButton({}, backdrop) { BasicText("Sheet", style = TextStyle(color = ink(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)) }
        }
        KyantSurface(backdrop, Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), blurDp = 2f) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText("Wi-Fi", Modifier.weight(1f), style = TextStyle(color = ink(), fontSize = 17.sp))
                    LiquidToggle({ wifi }, { wifi = it }, backdrop)
                }
                Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText("Bluetooth", Modifier.weight(1f), style = TextStyle(color = ink(), fontSize = 17.sp))
                    LiquidToggle({ bluetooth }, { bluetooth = it }, backdrop)
                }
                BasicText("Volume", Modifier.padding(top = 6.dp), style = TextStyle(color = ink(), fontSize = 17.sp))
                LiquidSlider({ volume }, { volume = it }, 0f..1f, 0.001f, backdrop, Modifier.fillMaxWidth().height(36.dp))
            }
        }
        KyantSurface(backdrop, Modifier.height(48.dp)) {
            listOf(PhosphorIcons.Regular.Heart, PhosphorIcons.Regular.ShareNetwork, PhosphorIcons.Regular.BookmarkSimple, PhosphorIcons.Regular.Trash).forEach {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { KyantIcon(it) }
            }
        }
    }
}

@Composable
private fun KyantShapes(m: PreviewModel, backdrop: Backdrop) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 72.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BasicText(
            if (m.screen == Screen.Merge) "Merge & morph" else "Light",
            style = Caption.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold),
        )
        BasicText(
            "Kyant's library has no merging and its highlight is fixed at 45°, so these are plain shapes for comparison.",
            style = Caption.copy(color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp),
        )
        KyantSurface(backdrop, Modifier.fillMaxWidth().height(96.dp)) { }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            KyantSurface(backdrop, Modifier.size(150.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { KyantIcon(PhosphorIcons.Regular.Drop, 40.dp) }
            }
            KyantSurface(backdrop, Modifier.weight(1f).height(150.dp), RoundedCornerShape(36.dp)) { }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            KyantSurface(backdrop, Modifier.size(88.dp)) { }
            KyantSurface(backdrop, Modifier.size(150.dp, 64.dp)) { }
        }
    }
}

@Composable
private fun KyantChat(m: PreviewModel, backdrop: Backdrop) {
    var text by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidButton({ m.screen = Screen.Gallery }, backdrop, Modifier.size(48.dp)) { KyantIcon(PhosphorIcons.Regular.CaretLeft) }
            KyantSurface(backdrop, Modifier.weight(1f).height(48.dp)) {
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .size(36.dp)
                        .background(Brush.linearGradient(listOf(Color(0xFFFF9F0A), Color(0xFFFF375F))), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText("M", style = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold))
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    BasicText("Maya", style = TextStyle(color = ink(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
                    BasicText("online", style = TextStyle(color = ink().copy(alpha = 0.6f), fontSize = 12.sp))
                }
            }
            LiquidButton({}, backdrop, Modifier.size(48.dp)) { KyantIcon(PhosphorIcons.Regular.Phone) }
            LiquidButton({}, backdrop, Modifier.size(48.dp)) { KyantIcon(PhosphorIcons.Regular.VideoCamera) }
            LiquidButton({ m.settings = true }, backdrop, Modifier.size(48.dp)) { KyantIcon(PhosphorIcons.Regular.Gear) }
        }
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidButton({}, backdrop, Modifier.size(44.dp)) { KyantIcon(PhosphorIcons.Regular.Plus) }
            KyantSurface(backdrop, Modifier.weight(1f).heightIn(min = 44.dp), RoundedCornerShape(22.dp)) {
                Box(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 11.dp)) {
                    if (text.isEmpty()) BasicText("Message", style = TextStyle(color = ink().copy(alpha = 0.45f), fontSize = 17.sp))
                    BasicTextField(text, { text = it }, maxLines = 6, textStyle = TextStyle(color = ink(), fontSize = 17.sp), cursorBrush = SolidColor(Color(0xFF0A84FF)))
                }
            }
        }
    }
}
