package com.alline.chat

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Vertical space the "On call · tap to return" banner takes when minimized. Screens
 * read this and add it to their scrollable content's top padding so the banner sits
 * above content instead of overlaying it.
 *
 * Default is 0.dp (no banner showing). MainApp swaps it to the banner height when the
 * banner is visible, and Compose recomposes every reader.
 */
val LocalCallBannerSpace = staticCompositionLocalOf<Dp> { 0.dp }
