package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.components.GlassBackButton

/**
 * Accent-colour picker (Personalization → Accent Color). A grid of swatches;
 * tapping one updates [AppTheme.accent], which recolours the app's blue.
 */
@Composable
fun AccentColorScreen(masterBackdrop: GlassBackdrop, onBack: () -> Unit) {
    val contentBackdrop = rememberGlassBackdrop()
    val selected = AppTheme.accent

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(rememberScrollState())
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            // Live preview: a sample sent bubble + a button in the accent.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(AppTheme.card)
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(selected).padding(horizontal = 16.dp, vertical = 10.dp)
                    ) { Text("Accent preview", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                    Spacer(Modifier.height(12.dp))
                    Text(AppTheme.accentName(), color = AppTheme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "ACCENT COLOR",
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.4f), letterSpacing = 0.6.sp,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
            )
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(AppTheme.card).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                AppTheme.ACCENT_PRESETS.chunked(5).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
                        row.forEach { (_, color) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(CircleShape)
                                    .background(color)
                                    .then(
                                        if (color.value == selected.value)
                                            Modifier.border(3.dp, AppTheme.textPrimary.copy(0.85f), CircleShape)
                                        else Modifier
                                    )
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                        AppTheme.applyAccent(color)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (color.value == selected.value) {
                                    Icon(AppIcons.Check, null, tint = Color.White, modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // Pinned glass header (matches the other settings sub-pages).
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Accent Color",
                    fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}
