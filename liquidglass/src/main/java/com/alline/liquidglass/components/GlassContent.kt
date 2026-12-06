package com.alline.liquidglass.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.LocalGlassContentColor

/** Text in the glass's own ink, which flips with what's behind it. */
@Composable
fun GlassLabel(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 17.sp,
    weight: FontWeight = FontWeight.SemiBold,
    color: Color = Color.Unspecified,
) {
    BasicText(
        text,
        modifier,
        style = TextStyle(
            color = if (color.isSpecified) color else LocalGlassContentColor.current,
            fontSize = size,
            fontWeight = weight,
            letterSpacing = (-0.2).sp,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A symbol in the glass's own ink. */
@Composable
fun GlassIcon(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = Color.Unspecified,
) {
    // Flat: icons a touch larger, as bare icons need; the back chevron stays as it is.
    val shown = if (com.alline.liquidglass.GlassMaterial.flat && icon !== GlassSymbols.ChevronLeft) size * 1.18f else size
    Image(
        icon,
        contentDescription,
        modifier.size(shown),
        colorFilter = ColorFilter.tint(if (tint.isSpecified) tint else LocalGlassContentColor.current),
    )
}

/** A few symbols drawn here so the engine needs no icon library. */
object GlassSymbols {
    private fun stroke(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 3.0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        ).build()

    val ChevronLeft = stroke("ChevronLeft") { moveTo(15f, 4.5f); lineTo(7.5f, 12f); lineTo(15f, 19.5f) }
    val ChevronRight = stroke("ChevronRight") { moveTo(9f, 4.5f); lineTo(16.5f, 12f); lineTo(9f, 19.5f) }
    val Check = stroke("Check") { moveTo(4.5f, 12.5f); lineTo(9.5f, 17.5f); lineTo(19.5f, 6.5f) }
    val Search = stroke("Search") {
        moveTo(10.5f, 4f)
        arcTo(6.5f, 6.5f, 0f, true, true, 10.49f, 4f)
        moveTo(15.2f, 15.2f); lineTo(20f, 20f)
    }
    val Close = stroke("Close") { moveTo(7f, 7f); lineTo(17f, 17f); moveTo(17f, 7f); lineTo(7f, 17f) }
    val ArrowUp = stroke("ArrowUp") { moveTo(12f, 19f); lineTo(12f, 5.5f); moveTo(6.5f, 11f); lineTo(12f, 5.5f); lineTo(17.5f, 11f) }
    val More = ImageVector.Builder("More", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
        for (x in listOf(5f, 12f, 19f)) {
            moveTo(x + 2.6f, 12f)
            arcTo(2.6f, 2.6f, 0f, true, true, x + 2.59f, 12f)
        }
    }.build()
}
