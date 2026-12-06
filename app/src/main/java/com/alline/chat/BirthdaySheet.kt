package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

private val MONTHS = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December"
)

/** Days in a month, leap years included, so 29 February isn't unreachable. */
private fun daysIn(month: Int, year: Int): Int = when (month) {
    1 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
    3, 5, 8, 10 -> 30
    else -> 31
}

/**
 * "Add your birthday!" — shown once, right after the account is created, over
 * the chat list. Nearly full height with very round corners, and the app's own
 * wheels for year | month | day.
 */
@Composable
fun BirthdaySheet(
    onSave: (year: Int, month: Int, day: Int) -> Unit,
    onSkip: () -> Unit
) {
    val thisYear = remember { java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) }
    // Wheels run oldest → newest; default lands on a plausible adult birth year
    // rather than the current one, which nobody's birthday is.
    val firstYear = thisYear - 100
    var yearIdx by remember { mutableIntStateOf(80) }
    var monthIdx by remember { mutableIntStateOf(0) }
    var dayIdx by remember { mutableIntStateOf(0) }

    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    fun close(then: () -> Unit) { visibleState.targetState = false; then() }

    Box(modifier = Modifier.fillMaxSize().zIndex(80f)) {
        AnimatedVisibility(visibleState = visibleState, enter = fadeIn(tween(240)), exit = fadeOut(tween(180))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
        }
        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(420)) { it },
            exit = slideOutVertically(tween(280)) { it }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // Almost the whole screen — it stops just under the status
                    // bar rather than becoming a full page.
                    .fillMaxHeight(0.94f)
                    .clip(RoundedCornerShape(topStart = 46.dp, topEnd = 46.dp))
                    .background(AppTheme.screenBg)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) {}
                    .navigationBarsPadding()
                    .padding(bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .size(width = 40.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(AppTheme.textPrimary.copy(alpha = 0.18f))
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "Add your birthday!",
                    fontSize = 30.sp,
                    fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.6).sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Let others know when's your birthday.",
                    fontSize = 15.sp,
                    fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.textPrimary.copy(0.45f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 40.dp)
                )
                Spacer(Modifier.height(26.dp))

                val year = firstYear + yearIdx
                val dayCount = daysIn(monthIdx, year)
                Box(
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(AppTheme.card)
                        .height(44.dp * 5)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AppTheme.textPrimary.copy(0.07f))
                    )
                    Row(modifier = Modifier.fillMaxSize()) {
                        WheelColumn(
                            count = 101, initialIndex = yearIdx, loop = false,
                            label = { "${firstYear + it}" }, onIndexChange = { yearIdx = it },
                            align = TextAlign.Center, modifier = Modifier.weight(1f)
                        )
                        WheelColumn(
                            count = 12, initialIndex = monthIdx, loop = true,
                            label = { MONTHS[it] }, onIndexChange = { monthIdx = it },
                            align = TextAlign.Center, modifier = Modifier.weight(1.4f)
                        )
                        // Keyed on the month/year so switching to February
                        // rebuilds the column at the right length instead of
                        // leaving 31 selectable.
                        key(dayCount) {
                            WheelColumn(
                                count = dayCount,
                                initialIndex = dayIdx.coerceAtMost(dayCount - 1),
                                loop = true,
                                label = { "${it + 1}" }, onIndexChange = { dayIdx = it },
                                align = TextAlign.Center, modifier = Modifier.weight(0.8f)
                            )
                        }
                    }
                    val fade = 44.dp * 1.4f
                    Box(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(fade)
                            .background(Brush.verticalGradient(listOf(AppTheme.card, AppTheme.card.copy(alpha = 0f))))
                    )
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fade)
                            .background(Brush.verticalGradient(listOf(AppTheme.card.copy(alpha = 0f), AppTheme.card)))
                    )
                }

                Spacer(Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(CircleShape)
                        .background(AppTheme.accent)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() }, indication = null
                        ) { close { onSave(year, monthIdx + 1, dayIdx + 1) } },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Save", fontSize = 17.sp, fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold, color = Color.White
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() }, indication = null
                        ) { close(onSkip) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Not now", fontSize = 16.sp, fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.Bold, color = AppTheme.textPrimary.copy(0.5f)
                    )
                }
            }
        }
    }
}
