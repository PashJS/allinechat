package com.alline.liquidglass.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.GlassContainer
import com.alline.liquidglass.GlassMotion
import com.alline.liquidglass.GlassShape
import com.alline.liquidglass.GlassState
import com.alline.liquidglass.GlassStyle
import com.alline.liquidglass.GlassStyles
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.LocalGlassAccessibility
import com.alline.liquidglass.LocalGlassContentColor
import com.alline.liquidglass.glassPressable
import com.alline.liquidglass.glassTouchable
import com.alline.liquidglass.rememberGlassPress
import com.alline.liquidglass.rememberGlassState

/**
 * Capsule search field; lifts a little and brightens its rim while focused. Pressed, it
 * grows a little and lights up; dragged, it leans after the finger keeping its shape, like
 * any glass.
 */
@Composable
fun GlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    placeholder: String = "Search",
    accent: Color = Color(0xFF0A84FF),
    style: GlassStyle = GlassStyles.Regular,
    height: Dp = 48.dp,
    textSize: TextUnit = 17.sp,
    iconSize: Dp = 20.dp,
) {
    val state = rememberGlassState(backdrop, style).also { it.flatSurface = true }
    val press = rememberGlassPress(state)
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (focused) press.rest(1.025f, 0.35f) else press.rest(1f, 0f)
    }
    GlassSurface(
        backdrop,
        modifier
            .fillMaxWidth()
            .height(height)
            // watches the finger without taking it, so the text field still gets its taps
            .glassTouchable(press),
        GlassShape.Capsule, style, state,
        contentAlignment = Alignment.CenterStart,
    ) {
        val ink = LocalGlassContentColor.current
        Row(
            Modifier
                .onGlass(state)
                .padding(start = 14.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIcon(GlassSymbols.Search, null, size = iconSize, tint = ink.copy(alpha = 0.6f))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) GlassLabel(placeholder, size = textSize, weight = FontWeight.Normal, color = ink.copy(alpha = 0.45f))
                BasicTextField(
                    value, onValueChange,
                    Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                    textStyle = TextStyle(color = ink, fontSize = textSize),
                    singleLine = true,
                    cursorBrush = SolidColor(accent),
                )
            }
            if (value.isNotEmpty()) {
                val clear = rememberGlassState(backdrop, style)
                val press = rememberGlassPress(clear)
                Box(
                    Modifier
                        .size(32.dp)
                        .glassPressable(press) { onValueChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    GlassIcon(GlassSymbols.Close, "Clear", Modifier.onGlass(clear), size = 16.dp, tint = ink.copy(alpha = 0.55f))
                }
            }
        }
    }
}

/**
 * Capsule text field made as [GlassSearchField] is, without the magnifier: for names, email
 * addresses, passwords. [prefix] is fixed text before what's typed (an address the name
 * goes on the end of); it can't be edited or deleted.
 */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    prefix: String? = null,
    password: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    accent: Color = Color(0xFF0A84FF),
    style: GlassStyle = GlassStyles.Regular,
) {
    val state = rememberGlassState(backdrop, style).also { it.flatSurface = true }
    val press = rememberGlassPress(state)
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (focused) press.rest(1.025f, 0.35f) else press.rest(1f, 0f)
    }
    GlassSurface(
        backdrop,
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .glassTouchable(press),
        GlassShape.Capsule, style, state,
        contentAlignment = Alignment.CenterStart,
    ) {
        val ink = LocalGlassContentColor.current
        Row(
            Modifier
                .onGlass(state)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (prefix != null) GlassLabel(prefix, size = 17.sp, weight = FontWeight.Normal, color = ink.copy(alpha = 0.45f))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) GlassLabel(placeholder, size = 17.sp, weight = FontWeight.Normal, color = ink.copy(alpha = 0.45f))
                BasicTextField(
                    value, onValueChange,
                    Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                    textStyle = TextStyle(color = ink, fontSize = 17.sp),
                    singleLine = true,
                    cursorBrush = SolidColor(accent),
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = if (password) keyboardOptions.copy(keyboardType = KeyboardType.Password) else keyboardOptions,
                    keyboardActions = keyboardActions,
                )
            }
        }
    }
}

/**
 * Message composer, as in iOS 26 Messages: a rounded field and a send button made of the
 * same glass. The button grows out of the field like a drop when there is text to send. The
 * field answers a finger as any glass does.
 */
@Composable
fun GlassComposer(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    backdrop: GlassBackdrop,
    modifier: Modifier = Modifier,
    placeholder: String = "Message",
    accent: Color = Color(0xFF0A84FF),
    style: GlassStyle = GlassStyles.Regular,
) {
    val reduce = LocalGlassAccessibility.current.reduceMotion
    val container = rememberGlassState(backdrop, style)
    val field = remember { GlassState() }
    val fieldPress = rememberGlassPress(field)
    val send = remember { GlassState() }
    val sendPress = rememberGlassPress(send)
    val appear by animateFloatAsState(
        if (value.isNotBlank()) 1f else 0f, GlassMotion.reduced(GlassMotion.bouncy, reduce), label = "send",
    )
    SideEffect {
        send.tint = accent.copy(alpha = 0.92f)
        send.materialize = appear.coerceIn(0f, 1f)
    }
    GlassContainer(backdrop, modifier.fillMaxWidth(), style, container) {
        val ink = LocalGlassContentColor.current
        Row(verticalAlignment = Alignment.Bottom) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .glassMember(field, GlassShape.rounded(22.dp))
                    .glassTouchable(fieldPress),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    GlassLabel(placeholder, Modifier.padding(horizontal = 16.dp), size = 17.sp, weight = FontWeight.Normal, color = ink.copy(alpha = 0.45f))
                }
                BasicTextField(
                    value, onValueChange,
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    textStyle = TextStyle(color = ink, fontSize = 17.sp),
                    maxLines = 6,
                    cursorBrush = SolidColor(accent),
                )
            }
            // Gap a little under the style's spacing, so the button stays joined to the
            // field by a thin neck of glass as it grows out.
            Spacer(Modifier.width((6f * appear.coerceIn(0f, 1f)).dp))
            Box(
                Modifier
                    .size((44f * appear.coerceAtLeast(0f)).dp, 44.dp)
                    .glassMember(send, GlassShape.Capsule)
                    .glassPressable(sendPress, enabled = appear > 0.5f, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                GlassIcon(
                    GlassSymbols.ArrowUp, "Send",
                    Modifier
                        .onGlass(send)
                        .graphicsLayer { alpha = appear.coerceIn(0f, 1f) },
                    size = 20.dp, tint = Color.White,
                )
            }
        }
    }
}
