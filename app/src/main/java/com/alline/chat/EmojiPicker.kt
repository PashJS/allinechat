package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Bottom-anchored emoji picker.
 *
 * Performance model
 * ------------------
 * Every emoji glyph is rendered to a `Bitmap` exactly once via
 * [EmojiBitmapCache] and cached process-wide. Each cell in the
 * `LazyVerticalGrid` draws its glyph with a single `drawImage(...)`
 * blit inside a `drawBehind` block — no `Text` composable, no
 * Compose text-layout pass, no per-frame EmojiCompat fallback.
 * Scrolling becomes "draw 50 bitmaps per frame", which is the same
 * cost as system view-based pickers.
 *
 * A `LaunchedEffect` kicks off [EmojiBitmapCache.warm] when the
 * sheet first composes, rendering every remaining emoji into the
 * cache off the main thread. By the time the user finishes
 * scrolling past the first viewport, every subsequent cell is
 * already a pure blit. The first viewport itself is rendered
 * synchronously on the composition thread — each render takes ~1 ms
 * on a low-end device, easily inside the 16 ms frame budget for ~50
 * cells.
 *
 * Chrome
 * -------
 *  * Outer Box clips to a 28 dp rounded top so the sheet looks the
 *    same as the rest of the app's bottom sheets.
 *  * A soft grey pill at the top doubles as the search bar.
 *  * Below it, a vertical white-to-transparent gradient blends the
 *    grid into the bar's bottom edge.
 *  * 8-column grid. 40 dp cells. The bitmap inside is centred at
 *    ~28 dp (the `EMOJI_RENDER_DP` constant).
 */
@Composable
fun EmojiPickerSheet(
    onPick: (String) -> Unit,
    // Notifies the parent when the search BasicTextField gains or
    // loses focus. ChatScreen uses this to push the picker up over
    // the IME and hide the chat composer while the user is typing
    // an emoji query.
    onSearchFocusChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    /** No card of its own: it sits on glass that already is one (the reaction menu). */
    bare: Boolean = false,
) {
    var query by remember { mutableStateOf("") }
    val results by remember {
        derivedStateOf { EmojiData.search(query) }
    }

    val density = LocalDensity.current
    val emojiPx = remember(density) {
        with(density) { EMOJI_RENDER_DP.dp.toPx().toInt() }
    }

    // Warm the cache on first compose. EmojiData.all is process-wide
    // (lazy val) so this is cheap to reference repeatedly.
    LaunchedEffect(emojiPx) {
        EmojiBitmapCache.warm(EmojiData.all.map { it.char }, emojiPx)
    }

    val searchBarArea = 60.dp
    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(if (bare) Color.Transparent else AppTheme.card)
    ) {
        // 1) Grid.
        if (results.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = searchBarArea + 12.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Text(
                    "No emoji for \"$query\"",
                    color = AppTheme.textPrimary.copy(alpha = 0.5f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(GRID_COLUMNS),
                contentPadding = PaddingValues(
                    start = 8.dp,
                    end = 8.dp,
                    top = searchBarArea,
                    bottom = 12.dp
                ),
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    items = results,
                    key = { it.char }
                ) { entry ->
                    EmojiCell(
                        char = entry.char,
                        sizePx = emojiPx,
                        onClick = onPick
                    )
                }
            }
        }

        // 2) White-to-transparent fade across the top of the sheet
        //    so emojis that scroll into the search-bar band visibly
        //    melt under it. Pointer-input is NOT intercepted (no
        //    clickable / pointerInput on this Box) so scrolls
        //    underneath still register.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(searchBarArea + 20.dp)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color.White,
                            0.6f to Color.White.copy(alpha = 0.85f),
                            1f to Color.White.copy(alpha = 0f)
                        )
                    )
                )
        )

        // 3) Search bar. Soft grey rounded pill — no drawBackdrop,
        //    no lens, no captured layer. Compose just blits a
        //    rectangle; the grid behind it can scroll at any speed
        //    because no shader sampling is happening per frame.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(percent = 50))
                // With the theme, not a fixed light grey that showed as a white bar in the dark.
                .background(AppTheme.textPrimary.copy(alpha = if (AppTheme.dark) 0.10f else 0.06f))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                AppIcons.Search,
                contentDescription = null,
                tint = AppTheme.textPrimary.copy(alpha = 0.45f),
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        "Search emoji",
                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                        fontSize = 15.sp
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    textStyle = TextStyle(fontSize = 15.sp, color = AppTheme.textPrimary),
                    cursorBrush = SolidColor(AppTheme.accent),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onSearchFocusChange(it.isFocused) }
                )
            }
            if (query.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.18f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { query = "" }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        AppIcons.Close,
                        contentDescription = "Clear search",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

/**
 * Single emoji cell.
 *
 * Renders the glyph from [EmojiBitmapCache] as a pre-rasterised
 * Bitmap via `drawBehind { drawImage(...) }`. Compose's `Text`
 * composable is intentionally NOT used here — the whole point of
 * the cache is to bypass it.
 *
 * `remember(char, sizePx)` keeps the `ImageBitmap` wrapper stable
 * across recompositions for the same emoji slot, so scroll-induced
 * re-binds don't re-wrap the bitmap.
 */
@Composable
private fun EmojiCell(
    char: String,
    sizePx: Int,
    onClick: (String) -> Unit
) {
    val image: ImageBitmap = remember(char, sizePx) {
        EmojiBitmapCache.getOrRender(char, sizePx).asImageBitmap()
    }
    Box(
        modifier = Modifier
            .padding(2.dp)
            .size(40.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onClick(char) }
            )
            .drawBehind {
                val left = (size.width - image.width) / 2f
                val top = (size.height - image.height) / 2f
                drawImage(image, topLeft = Offset(left, top))
            }
    )
}

// Layout / render constants.
private const val GRID_COLUMNS = 8
// Logical-DP size the glyph is rendered to. The cell itself is 40 dp;
// the bitmap is centred inside it. Matches the previous Text-based
// `fontSize = 26.sp` look, with a hair more headroom so emojis with
// tall ascenders (😅) don't get clipped at the top.
private const val EMOJI_RENDER_DP = 28
