package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Background for a pinned page header (centered title + back/action buttons): the page
 * colour fading out downwards, so content melts under the floating glass buttons.
 *
 * Apply to the pinned header Box.
 */
fun Modifier.pageHeaderBackground(): Modifier =
    this.background(
        Brush.verticalGradient(
            listOf(
                AppTheme.screenBg,
                AppTheme.screenBg,
                AppTheme.screenBg.copy(alpha = 0.85f),
                Color.Transparent
            )
        )
    )
