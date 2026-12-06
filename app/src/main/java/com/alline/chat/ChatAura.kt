package com.alline.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/**
 * A chat painted in the other person's colours: the profile page's aura
 * (ProfileAura, drifting just as it does on the profile) behind the
 * conversation, with bubbles a little see-through over it, like iOS 26's
 * Messages.
 *
 * Kept out of ChatScreen.kt, which is at the JVM's method-size limit.
 */

/**
 * See-through bubbles only over a background worth seeing: the aura (the
 * default) or a photo wallpaper. Over a flat colour or the doodle they stay
 * solid, exactly as before.
 */
fun chatBubblesSeeThrough(): Boolean {
    if (PerfFlags.noSeeThrough) return false
    val wp = ChatSettings.wallpaper
    return wp.isEmpty() || ChatPhotoWallpaper.isPhoto(wp)
}

/**
 * A bubble's fill — the rounded body and, when it has one, the tail lobe —
 * drawn as ONE outline (tailedBubblePath). One shape means a see-through
 * fill has no darker seam where tail and body used to overlap, and the text
 * drawn above it stays fully opaque. Place it as the first child of the
 * bubble's container (it takes the container's size, so layout is unchanged).
 */
@Composable
fun BoxScope.BubbleFillLayer(isFromMe: Boolean, tail: Boolean) {
    val seeThrough = chatBubblesSeeThrough()
    val fill = when {
        isFromMe -> AppTheme.accent.copy(alpha = if (seeThrough) 0.88f else 1f)
        !seeThrough -> AppTheme.incomingBubble
        // Light mode: frosted white over the colours (a faded grey goes muddy).
        AppTheme.dark -> AppTheme.incomingBubble.copy(alpha = 0.74f)
        else -> Color.White.copy(alpha = 0.70f)
    }
    val corner = AppTheme.bubbleCorner
    Box(
        Modifier
            .matchParentSize()
            .drawWithCache {
                val path = if (tail) tailedBubblePath(size, isFromMe, corner, this)
                else Path().apply {
                    val r = corner.toPx()
                    addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
                }
                onDrawBehind { drawPath(path, fill) }
            }
    )
}
