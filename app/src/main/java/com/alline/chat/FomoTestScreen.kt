package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassToggle

/**
 * Settings → Tests. A playground for experimental / demo toggles. Right now it
 * hosts "FOMO preview" (see [FomoState]).
 */
@Composable
fun TestsScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop) {
    val context = LocalContext.current
    androidx.activity.compose.BackHandler { onBack() }

    Column(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassBackButton(
                onClick = onBack,
                backdrop = masterBackdrop
            )
            Spacer(Modifier.width(14.dp))
            Text(
                "Tests", color = AppTheme.textPrimary, fontSize = 30.sp,
                fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp,
                style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None))
            )
        }

        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                "EXPERIMENTAL",
                color = AppTheme.textPrimary.copy(0.4f), fontSize = 12.sp,
                fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
            )
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(AppTheme.card)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("FOMO preview", color = AppTheme.textPrimary, fontSize = 16.sp, fontFamily = SFFontFamily)
                        Text(
                            "Flood the app with fake stories, an event reminder, tab badges and unread chats to see what a buzzing account feels like. Cosmetic only.",
                            color = AppTheme.textPrimary.copy(0.45f), fontSize = 12.sp,
                            fontFamily = SFFontFamily, modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    GlassToggle(
                        checked = FomoState.enabled,
                        onCheckedChange = { FomoState.setEnabled(context, it) },
                        backdrop = masterBackdrop,
                        accent = AppTheme.accent
                    )
                }
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp)
                        .background(AppTheme.textPrimary.copy(0.08f))
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Channel FOMO preview", color = AppTheme.textPrimary, fontSize = 16.sp, fontFamily = SFFontFamily)
                        Text(
                            "Every channel gets 5 fake posts (photo, long text, file, music), 124.5K members, huge reaction counts and a canned comment thread. Cosmetic only.",
                            color = AppTheme.textPrimary.copy(0.45f), fontSize = 12.sp,
                            fontFamily = SFFontFamily, modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    GlassToggle(
                        checked = FomoState.channelEnabled,
                        onCheckedChange = { FomoState.setChannelEnabled(context, it) },
                        backdrop = masterBackdrop,
                        accent = AppTheme.accent
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "When on, none of this is real — it's a local demo overlay. Turn it off any time and your real inbox comes right back.",
                color = AppTheme.textPrimary.copy(0.5f), fontSize = 12.sp, fontFamily = SFFontFamily,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}
