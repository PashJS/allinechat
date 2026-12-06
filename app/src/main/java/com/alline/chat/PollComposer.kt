package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Channel-owner poll composer. Collects a question, 2–10 options, and mode
 * (multiple-choice / quiz), then hands them back so ChatScreen can emit
 * create_poll. Rendered as a full-screen overlay with a scrim.
 */
@Composable
fun PollComposerSheet(
    onDismiss: () -> Unit,
    onCreate: (question: String, options: List<String>, multiple: Boolean, quiz: Boolean, correct: Int) -> Unit
) {
    var question by remember { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    var multiple by remember { mutableStateOf(false) }
    var quiz by remember { mutableStateOf(false) }
    var correct by remember { mutableStateOf(0) }

    val cleanOptions = options.map { it.trim() }.filter { it.isNotEmpty() }
    val valid = question.trim().isNotEmpty() && cleanOptions.size >= 2

    androidx.activity.compose.BackHandler { onDismiss() }

    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(0.5f)).clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(AppTheme.screenBg)
                .clickable(enabled = false) {}
                .padding(20.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Poll, null, tint = AppTheme.accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("New poll", color = AppTheme.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(AppTheme.textPrimary.copy(0.06f)).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) { Icon(AppIcons.Close, "Close", tint = AppTheme.textPrimary, modifier = Modifier.size(16.dp)) }
            }
            Spacer(Modifier.height(16.dp))

            PollField(value = question, onValue = { question = it }, placeholder = "Ask a question…")
            Spacer(Modifier.height(16.dp))

            Text("OPTIONS", color = AppTheme.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily, letterSpacing = 0.6.sp)
            Spacer(Modifier.height(8.dp))
            options.forEachIndexed { i, opt ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    if (quiz) {
                        // Mark the correct answer in quiz mode.
                        Box(
                            modifier = Modifier.size(24.dp).clip(CircleShape)
                                .background(if (correct == i) Color(0xFF34C759) else AppTheme.textPrimary.copy(0.1f))
                                .clickable { correct = i },
                            contentAlignment = Alignment.Center
                        ) { if (correct == i) Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        PollField(value = opt, onValue = { options[i] = it }, placeholder = "Option ${i + 1}")
                    }
                    if (options.size > 2) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier.size(30.dp).clip(CircleShape).clickable {
                                options.removeAt(i)
                                if (correct >= options.size) correct = 0
                            },
                            contentAlignment = Alignment.Center
                        ) { Icon(AppIcons.Close, "Remove", tint = AppTheme.textSecondary.copy(0.6f), modifier = Modifier.size(15.dp)) }
                    }
                }
            }
            if (options.size < 10) {
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { options.add("") }.padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(AppIcons.Add, null, tint = AppTheme.accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add option", color = AppTheme.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = SFFontFamily)
                }
            }

            Spacer(Modifier.height(12.dp))
            PollToggleRow("Multiple choice", multiple && !quiz) { on ->
                multiple = on; if (on) quiz = false
            }
            PollToggleRow("Quiz mode (one correct answer)", quiz) { on ->
                quiz = on; if (on) multiple = false
            }

            Spacer(Modifier.height(18.dp))
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(percent = 50))
                    .background(if (valid) AppTheme.accent else AppTheme.accent.copy(0.4f))
                    .clickable(enabled = valid) {
                        onCreate(question.trim(), cleanOptions, multiple, quiz, if (quiz) correct else -1)
                        onDismiss()
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Post poll", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PollField(value: String, onValue: (String) -> Unit, placeholder: String) {
    Box(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.card).padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        BasicTextField(
            value = value, onValueChange = onValue, singleLine = true,
            textStyle = TextStyle(color = AppTheme.textPrimary, fontSize = 15.sp, fontFamily = SFFontFamily),
            cursorBrush = SolidColor(AppTheme.accent),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = AppTheme.textSecondary.copy(0.45f), fontSize = 15.sp, fontFamily = SFFontFamily)
                inner()
            }
        )
    }
}

@Composable
private fun PollToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = AppTheme.textPrimary, fontSize = 15.sp, fontFamily = SFFontFamily, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier.width(46.dp).height(28.dp).clip(RoundedCornerShape(percent = 50))
                .background(if (on) AppTheme.accent else AppTheme.textPrimary.copy(0.15f)),
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(modifier = Modifier.padding(3.dp).size(22.dp).clip(CircleShape).background(Color.White))
        }
    }
}
