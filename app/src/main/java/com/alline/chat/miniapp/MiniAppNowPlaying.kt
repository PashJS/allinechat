package com.alline.chat.miniapp

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.alline.chat.AppTheme
import com.alline.chat.SFIcons
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Alline's own mini player for Alline.Music, over a running Mini App: the
 * cover, the song and artist, previous / play-pause / next, and a thin line of
 * progress — in glass, above the Mini App's tab bar. Drawn by Alline, not the
 * Mini App, so it's the same in every app that plays music. Tapping it tells
 * the app to show the song (Alline.on('music') with action "open").
 */
@Composable
fun MiniAppNowPlaying(backdrop: GlassBackdrop, aboveTabs: Boolean, modifier: Modifier = Modifier) {
    val st = MiniAppMusic.state
    val song = st.song
    // The last song, kept while the pill slides away so it doesn't blank first.
    var shown by remember { mutableStateOf<JSONObject?>(null) }
    if (song != null) shown = song

    AnimatedVisibility(
        visible = song != null,
        enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(tween(200)),
        exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(180)),
        modifier = modifier,
    ) {
        val s = shown ?: return@AnimatedVisibility
        var progress by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(s.optString("id"), st.playing) {
            while (true) {
                progress = MiniAppMusic.progress()
                delay(250)
            }
        }
        val ink = AppTheme.textPrimary
        Box(
            Modifier
                .navigationBarsPadding()
                .padding(horizontal = 12.dp)
                .padding(bottom = if (aboveTabs) 86.dp else 14.dp)
                .fillMaxWidth()
                .height(64.dp)
                .glass(backdrop, rememberGlassState(backdrop), GlassShape.rounded(22.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    MiniAppMusic.openCurrent()
                }
        ) {
            Row(
                Modifier.fillMaxHeight().padding(start = 10.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = s.optString("artwork").replace(Regex("/\\d+x\\d+bb\\."), "/120x120bb."),
                    contentDescription = null,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(AppTheme.cardAlt),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.optString("title"), color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(s.optString("artist"), color = ink.copy(alpha = 0.6f), fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Control(SFIcons.Backward, "Previous", 20.dp) { MiniAppMusic.previous() }
                Control(if (st.playing) SFIcons.PauseFill else SFIcons.PlayFill, if (st.playing) "Pause" else "Play", 26.dp) {
                    if (st.playing) MiniAppMusic.pause() else MiniAppMusic.resume()
                }
                Control(SFIcons.Forward, "Next", 20.dp) { MiniAppMusic.next() }
            }
            // Progress, a hairline along the bottom.
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 16.dp, vertical = 5.dp)
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(ink.copy(alpha = 0.12f))
            ) {
                Box(Modifier.fillMaxWidth(progress).height(2.dp).background(AppTheme.accent))
            }
        }
    }
}

/** A round control that springs when pressed; its icon turns over when it changes. */
@Composable
private fun Control(icon: ImageVector, label: String, size: Dp, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.82f else 1f,
        spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "npPress",
    )
    Box(
        Modifier
            .size(42.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .clickable(interactionSource = press, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = icon,
            transitionSpec = {
                (scaleIn(spring(dampingRatio = 0.5f), initialScale = 0.4f) + fadeIn(tween(120))) togetherWith
                    (scaleOut(tween(120), targetScale = 0.4f) + fadeOut(tween(100)))
            },
            label = "npIcon",
        ) { vec ->
            Icon(vec, label, Modifier.size(size), tint = AppTheme.textPrimary)
        }
    }
}

/** Whether the Mini App has a tab bar, so the pill sits above it. */
fun hasFooter(node: MiniAppNode): Boolean =
    node.tag == "footer" || node.children.any { hasFooter(it) }
