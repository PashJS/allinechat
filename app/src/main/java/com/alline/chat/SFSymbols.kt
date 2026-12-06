package com.alline.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text

/**
 * SF Symbols, drawn from the SF font already bundled in this app.
 *
 * The symbols are glyphs in the font's private-use area (U+100000 and up), so
 * nothing new needs shipping — `res/font/san_francisco.ttf` carries about 2,900
 * of them. There is no name lookup: the font's glyph names are just the
 * codepoint restated ("uni100202.medium"), because the real name→codepoint index
 * lives in Apple's macOS app and not in the font. Find the one you want with
 *
 *     node tools/sfsymbols-catalog.js app/src/main/res/font/san_francisco.ttf sf.html
 *
 * and paste the codepoint it gives you.
 *
 * A symbol is TEXT, not an ImageVector, which has two consequences worth knowing:
 * it is sized in sp and sits on a text baseline, so it does not line up with an
 * `Icon(...)` of the "same" size without help — which is what [SFSymbolIcon]
 * below is for.
 */
/**
 * The symbol font.
 *
 * SF Pro rather than the app's text face: the bundled san_francisco.ttf is a
 * generation-3 subset carrying 2,924 symbols, while this one carries 8,466 —
 * every symbol in SF Symbols 8. The codepoints are identical between them, so
 * nothing that already referenced a symbol had to change.
 *
 * It is a SEPARATE font from the one text is drawn with. Swapping the text face
 * would change the look of every string in the app, which is not what adding
 * icons should do.
 */
private val SFSymbolFamily = FontFamily(Font(R.font.sf_pro, FontWeight.Normal))

/** SF Rounded's symbol set, for surfaces already using the rounded face. */
private val SFSymbolRoundedFamily = FontFamily(Font(R.font.sf_rounded_bold, FontWeight.Bold))

/**
 * A symbol as text, sized in sp like the text around it.
 *
 * Use this inline with a label, where matching the text's optical size matters
 * more than matching an icon grid.
 */
@Composable
fun SFSymbol(
    codepoint: Int,
    modifier: Modifier = Modifier,
    size: TextUnit = 17.sp,
    tint: Color = AppTheme.textPrimary,
    rounded: Boolean = false,
    contentDescription: String? = null
) {
    Text(
        // Supplementary-plane codepoints are surrogate pairs; toChars builds
        // them correctly where a Char literal cannot represent them at all.
        text = String(Character.toChars(codepoint)),
        fontFamily = if (rounded) SFSymbolRoundedFamily else SFSymbolFamily,
        fontSize = size,
        color = tint,
        textAlign = TextAlign.Center,
        modifier = if (contentDescription != null) {
            modifier.semantics { this.contentDescription = contentDescription }
        } else modifier
    )
}

/**
 * A symbol boxed to an icon-sized square, for use beside `Icon(...)`.
 *
 * Glyphs carry their own side bearings and sit on a baseline, so dropping one
 * into a row of 24dp icons leaves it visibly off-centre. Centring it inside a
 * fixed box is what makes a symbol interchangeable with an ImageVector at a
 * call site — the glyph is drawn slightly smaller than the box for the same
 * reason, since a symbol's design size includes padding an icon does not have.
 */
@Composable
fun SFSymbolIcon(
    codepoint: Int,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = AppTheme.textPrimary,
    rounded: Boolean = false,
    contentDescription: String? = null
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        SFSymbol(
            codepoint = codepoint,
            size = (size.value * 0.82f).sp,
            tint = tint,
            rounded = rounded,
            contentDescription = contentDescription,
            modifier = Modifier
        )
    }
}
