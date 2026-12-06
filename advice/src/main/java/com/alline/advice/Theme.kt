package com.alline.advice

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Same accent blue the consumer app defaults to, so the two feel related.
val AllineAccent = Color(0xFF0062FF)

private val LightColors = lightColorScheme(
    primary = AllineAccent,
    secondary = AllineAccent,
    background = Color(0xFFF7F7FA),
    surface = Color.White
)
private val DarkColors = darkColorScheme(
    primary = AllineAccent,
    secondary = AllineAccent,
    background = Color(0xFF0B0B0F),
    surface = Color(0xFF17171C)
)

@Composable
fun AdviceTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) DarkColors else LightColors
    MaterialTheme(colorScheme = colors, content = content)
}
