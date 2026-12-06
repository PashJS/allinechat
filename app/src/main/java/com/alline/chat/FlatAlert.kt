package com.alline.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** One button of a [FlatAlert]. [preferred] is drawn semibold; [destructive] in red. */
data class FlatAlertAction(
    val label: String,
    val destructive: Boolean = false,
    val preferred: Boolean = false,
    val onClick: () -> Unit
)

/**
 * The Flat components' alert: a compact card with a bold title, a smaller
 * message, optional extra content, and its buttons along the bottom divided by
 * hairlines: side by side when there are two, stacked otherwise. Put Cancel
 * first; with two buttons it sits on the left.
 */
@Composable
fun FlatAlert(
    title: String,
    message: String?,
    actions: List<FlatAlertAction>,
    onDismiss: () -> Unit,
    extra: (@Composable ColumnScope.() -> Unit)? = null
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Appears slightly large and settles, quickly, as alerts do.
        val appear = remember { Animatable(0f) }
        LaunchedEffect(Unit) { appear.animateTo(1f, tween(200)) }
        val dark = AppTheme.dark
        val card = if (dark) Color(0xFF2C2C2E) else Color(0xFFF2F2F4)
        val line = if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.12f)
        Column(
            Modifier
                .graphicsLayer {
                    val v = appear.value
                    val s = 1.08f - 0.08f * v
                    scaleX = s; scaleY = s
                    alpha = v
                }
                .widthIn(max = 300.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(card)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary,
                    textAlign = TextAlign.Center, lineHeight = 22.sp, modifier = Modifier.fillMaxWidth())
                if (!message.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(message, fontSize = 13.sp, color = AppTheme.textPrimary.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center, lineHeight = 17.sp, modifier = Modifier.fillMaxWidth())
                }
                if (extra != null) {
                    Spacer(Modifier.height(12.dp))
                    extra()
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(line))
            if (actions.size == 2) {
                Row(Modifier.fillMaxWidth().height(46.dp)) {
                    FlatAlertButton(actions[0], Modifier.weight(1f).fillMaxHeight())
                    Box(Modifier.width(1.dp).fillMaxHeight().background(line))
                    FlatAlertButton(actions[1], Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                // Stacked: the preferred action first, Cancel last.
                val ordered = actions.sortedBy { if (it.label == "Cancel") 1 else 0 }
                ordered.forEachIndexed { i, a ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(line))
                    FlatAlertButton(a, Modifier.fillMaxWidth().height(46.dp))
                }
            }
        }
    }
}

@Composable
private fun FlatAlertButton(a: FlatAlertAction, modifier: Modifier) {
    Box(modifier.clickable(onClick = a.onClick), contentAlignment = Alignment.Center) {
        Text(
            a.label, fontSize = 17.sp,
            fontWeight = if (a.preferred) FontWeight.SemiBold else FontWeight.Normal,
            color = if (a.destructive) Color(0xFFFF3B30) else AppTheme.accent
        )
    }
}
