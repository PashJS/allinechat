package com.alline.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.kyant.shapes.Capsule
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState

// Small pieces of group-chat chrome that sit on the chat itself: the pinned
// message bar under the header, and the notice that replaces the composer
// when only the owner may send.

/**
 * The pinned message, as a glass capsule under the header. Tapping it jumps
 * to the message; the X unpins (hidden when this person isn't allowed to).
 * [sender]/[preview] are null while the message isn't loaded yet — older
 * history — and the bar then says just "Pinned message".
 */
@Composable
fun PinnedMessageBar(
    visible: Boolean,
    sender: String?,
    preview: String?,
    canUnpin: Boolean,
    backdrop: GlassBackdrop,
    onOpen: () -> Unit,
    onUnpin: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Keep the last text on screen while the bar animates away.
    var shownSender by remember { mutableStateOf(sender) }
    var shownPreview by remember { mutableStateOf(preview) }
    if (visible) {
        shownSender = sender
        shownPreview = preview
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)) + expandVertically(tween(260, easing = FastOutSlowInEasing)) +
            scaleIn(tween(240), initialScale = 0.94f),
        exit = fadeOut(tween(160)) + shrinkVertically(tween(220, easing = FastOutSlowInEasing)) +
            scaleOut(tween(180), targetScale = 0.94f),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .glass(backdrop, rememberGlassState(backdrop))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpen
                )
                .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Accent rail, like a quote mark, so the capsule reads as "pinned".
            Box(
                modifier = Modifier
                    .padding(start = 6.dp)
                    .width(3.dp)
                    .height(30.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.accent)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (shownSender != null) "Pinned · $shownSender" else "Pinned message",
                    color = AppTheme.accent,
                    fontSize = 12.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // Crossfade when a different message gets pinned.
                AnimatedContent(
                    targetState = shownPreview ?: "Tap to find it in the chat",
                    transitionSpec = {
                        (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(220))) togetherWith
                            (slideOutVertically(tween(200)) { -it / 2 } + fadeOut(tween(160))) using
                            SizeTransform(clip = false)
                    },
                    label = "pinnedPreview"
                ) { text ->
                    Text(
                        text,
                        color = AppTheme.textPrimary.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        fontFamily = SFFontFamily,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (canUnpin) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onUnpin
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        AppIcons.Close,
                        contentDescription = "Unpin",
                        tint = AppTheme.textPrimary.copy(alpha = 0.5f),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

/**
 * Stands in for the composer when the owner has set "Who can send messages"
 * to Only Owner. Fades in, so flipping the setting live doesn't jolt the
 * bottom of the screen.
 */
@Composable
fun OwnerOnlyComposerNotice(backdrop: GlassBackdrop, modifier: Modifier = Modifier) {
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(260)) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .graphicsLayer {
                alpha = appear.value
                translationY = (1f - appear.value) * 24f
            }
            .glass(backdrop, rememberGlassState(backdrop)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(AppIcons.Lock, null, tint = AppTheme.textPrimary.copy(alpha = 0.55f), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            "Only the owner can send messages",
            color = AppTheme.textPrimary.copy(alpha = 0.7f),
            fontSize = 14.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.SemiBold
        )
    }
}
