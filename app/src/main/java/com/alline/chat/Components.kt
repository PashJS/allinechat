package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * The deterministic avatar palette color for a name — the same color
 * [LiquidAvatar] paints behind the initial. Exposed so other chrome (e.g. a
 * channel-name label) can color-match the identity.
 */
@Composable
fun avatarColorFor(name: String): Color {
    val colors = listOf(
        Color(0xFFFF2D55), Color(0xFF5856D6), Color(0xFF4CD964),
        Color(0xFFFF9500), Color(0xFF8E8E93), Color(0xFFFFCC00),
        AppTheme.accent, Color(0xFF5AC8FA), Color(0xFFAF52DE)
    )
    return colors[Math.abs(name.hashCode()) % colors.size]
}

@Composable
fun LiquidAvatar(
    name: String,
    modifier: Modifier = Modifier,
    avatarUrl: String? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = 20.sp
) {
    val bgColor = avatarColorFor(name)

    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(0.35f), Color.Transparent)
                    )
                )
        )
        
        if (avatarUrl != null && avatarUrl.isNotEmpty()) {
            AsyncImage(
                model = NetworkModule.absoluteUrl(avatarUrl),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = name.take(1).uppercase(),
                color = Color.White,
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
                fontFamily = SFRoundedFontFamily
            )
        }
    }
}

/**
 * An avatar wrapped in an Instagram/WhatsApp-style story ring. When [hasStory]
 * is true a sweep-gradient ring is drawn around the avatar (bright when the
 * story is unseen, grey once [seen]); otherwise it renders a plain [LiquidAvatar]
 * at full size. The ring is inset within [size] so the row footprint is stable.
 */
@Composable
fun StoryRingAvatar(
    name: String,
    avatarUrl: String?,
    hasStory: Boolean,
    modifier: Modifier = Modifier,
    seen: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 54.dp,
    fontSize: androidx.compose.ui.unit.TextUnit = 20.sp,
    /** Publish-in-progress: the ring whirls around the avatar (Google-loader
     *  style) and settles back to 0° the moment publishing finishes. */
    spinning: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val ringWidth = (size.value * 0.05f).coerceIn(2f, 3f).dp
    val gap = (size.value * 0.04f).coerceIn(2f, 3f).dp
    val clickMod = if (onClick != null)
        Modifier.clickable(interactionSource = null, indication = null) { onClick() }
    else Modifier
    Box(
        modifier = modifier.size(size).then(clickMod),
        contentAlignment = Alignment.Center
    ) {
        if (hasStory || spinning) {
            val brush = if (seen && !spinning)
                Brush.sweepGradient(listOf(Color(0xFF8E8E93), Color(0xFFC7C7CC), Color(0xFF8E8E93)))
            else
                Brush.sweepGradient(
                    listOf(AppTheme.accent, Color(0xFF34C759), Color(0xFFFF9500), AppTheme.accent)
                )
            // The ring is its OWN layer so it can rotate while the avatar
            // stays still. While spinning it whips around at ~1.5 turns/s;
            // when spinning stops it eases back to rest.
            val spin = remember { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(spinning) {
                if (spinning) {
                    while (true) {
                        spin.animateTo(
                            spin.value + 360f,
                            androidx.compose.animation.core.tween(650, easing = androidx.compose.animation.core.LinearEasing)
                        )
                    }
                } else if (spin.value != 0f) {
                    // Finish the lap and settle with a soft overshoot.
                    val target = (kotlin.math.ceil(spin.value / 360f)) * 360f
                    spin.animateTo(
                        target,
                        androidx.compose.animation.core.spring(
                            dampingRatio = 0.65f,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessLow
                        )
                    )
                    spin.snapTo(0f)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { rotationZ = spin.value }
                    .border(ringWidth, brush, CircleShape)
            )
            Box(modifier = Modifier.fillMaxSize().padding(ringWidth + gap)) {
                LiquidAvatar(
                    name = name,
                    avatarUrl = avatarUrl,
                    modifier = Modifier.fillMaxSize(),
                    fontSize = fontSize
                )
            }
        } else {
            LiquidAvatar(
                name = name,
                avatarUrl = avatarUrl,
                modifier = Modifier.fillMaxSize(),
                fontSize = fontSize
            )
        }
    }
}

@Composable
fun FolderTab(
    label: String,
    isSelected: Boolean,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier.clickable(interactionSource = null, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                fontSize = 16.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) AppTheme.textPrimary else AppTheme.textPrimary.copy(0.3f),
                fontFamily = SFRoundedFontFamily
            )
            if (badgeCount > 0) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(AppTheme.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        badgeCount.toString(),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        if (isSelected) {
            Box(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(AppTheme.accent)
            )
        }
    }
}

@Composable
fun RequestItem(request: ChatRequest, onAccept: () -> Unit, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(
            name = request.sender,
            avatarUrl = request.avatar,
            modifier = Modifier.size(54.dp),
            fontSize = 20.sp
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    request.sender,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.textPrimary
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(AppTheme.accent)
                        .clickable { onAccept() }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("Accept", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                request.text,
                fontSize = 15.sp,
                color = Color(0xFF8E8E93),
                maxLines = 1
            )
        }
    }
}
