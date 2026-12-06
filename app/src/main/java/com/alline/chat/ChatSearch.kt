package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.rememberGlassBackdrop
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.components.GlassBackButton

/**
 * Full-screen in-chat message search. Reached from the group info page's
 * "Search" quick action. Slides in over the chat (the caller wraps it in an
 * AnimatedVisibility), filters the already-decrypted message list as the user
 * types, and on tapping a result jumps the chat to that message.
 *
 * Self-contained on purpose — it only needs the message list + two callbacks,
 * so the same composable works for any thread (1:1 or group) if wired later.
 */
@Composable
fun ChatSearchScreen(
    messages: List<ChatMessage>,
    onJumpTo: (String) -> Unit,
    onClose: () -> Unit
) {
    val brush = Brush.linearGradient(
        colorStops = arrayOf(
            0.0f to Color(0xFFDDE8FB),
            0.6f to Color(0xFFF3F1FD),
            1.0f to AppTheme.card
        ),
        start = Offset.Zero,
        end = Offset.Infinite
    )
    val backdrop = rememberGlassBackdrop()
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Tiny delay lets the slide-in settle before the keyboard pops, so the
        // field isn't fighting the enter transition.
        kotlinx.coroutines.delay(180)
        runCatching { focusRequester.requestFocus() }
    }

    // Newest-first matches. Skip deleted rows; match against the human preview
    // so captions ("📷 sunset") and voice/call labels are searchable too.
    val results = remember(query, messages) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList()
        else messages.asReversed().filter {
            !it.isDeleted && MessageDisplay.preview(it.text).lowercase().contains(q)
        }
    }
    val now = remember(results) { System.currentTimeMillis() }

    Box(modifier = Modifier.fillMaxSize().background(brush)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // ─── Top bar: back + search field ────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlassBackButton(
                    onClick = onClose,
                    backdrop = backdrop
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(percent = 50))
                        // Solid, themed field background (was a translucent white that
                        // read wrong in dark / flat).
                        .background(AppTheme.cardAlt)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        AppIcons.Search,
                        contentDescription = null,
                        tint = AppTheme.textPrimary.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester),
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 16.sp,
                            color = AppTheme.textPrimary,
                            fontFamily = SFFontFamily
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text(
                                        stringResource(R.string.chat_search_messages),
                                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                                        fontSize = 16.sp,
                                        fontFamily = SFFontFamily
                                    )
                                }
                                inner()
                            }
                        }
                    )
                    if (query.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.12f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { query = "" }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                AppIcons.Close,
                                contentDescription = stringResource(R.string.chat_clear),
                                tint = AppTheme.textPrimary.copy(alpha = 0.55f),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }

            // ─── Results / empty states ──────────────────────────────
            when {
                query.isBlank() -> {
                    CenteredHint(stringResource(R.string.chat_search_hint))
                }
                results.isEmpty() -> {
                    CenteredHint(stringResource(R.string.chat_search_empty, query.trim()))
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 40.dp)
                    ) {
                        items(results, key = { it.id }) { msg ->
                            SearchResultRow(
                                msg = msg,
                                query = query.trim(),
                                now = now,
                                onClick = {
                                    onJumpTo(msg.id)
                                    onClose()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredHint(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            color = AppTheme.textPrimary.copy(alpha = 0.4f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = SFFontFamily,
            modifier = Modifier.padding(horizontal = 40.dp)
        )
    }
}

@Composable
private fun SearchResultRow(
    msg: ChatMessage,
    query: String,
    now: Long,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.Top
    ) {
        LiquidAvatar(
            name = msg.sender,
            modifier = Modifier.size(42.dp),
            fontSize = 16.sp
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (msg.isFromMe) stringResource(R.string.common_you) else msg.sender.replaceFirstChar { it.uppercase() },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.textPrimary.copy(alpha = 0.88f),
                    maxLines = 1
                )
                searchTimeLabel(msg.timestamp, now)?.let {
                    Text(
                        text = it,
                        fontSize = 12.sp,
                        color = AppTheme.textPrimary.copy(alpha = 0.4f),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = highlightMatch(MessageDisplay.preview(msg.text), query),
                fontSize = 14.sp,
                color = AppTheme.textPrimary.copy(alpha = 0.6f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Bold + tint the matched substring(s) inside the preview snippet. */
private fun highlightMatch(text: String, query: String): AnnotatedString = buildAnnotatedString {
    if (query.isBlank()) { append(text); return@buildAnnotatedString }
    val lower = text.lowercase()
    val q = query.lowercase()
    var start = 0
    while (true) {
        val idx = lower.indexOf(q, start)
        if (idx < 0) {
            append(text.substring(start))
            break
        }
        append(text.substring(start, idx))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = AppTheme.accent)) {
            append(text.substring(idx, idx + q.length))
        }
        start = idx + q.length
    }
}

/** Short "Just now / HH:mm / EEEE / MMM d" label for a result's timestamp. */
private fun searchTimeLabel(iso: String, nowMs: Long): String? {
    val timeMs = try {
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .parse(iso)?.time
    } catch (e: Exception) {
        null
    } ?: return null
    if (nowMs - timeMs < 60_000L) return "Just now"
    val cal = java.util.Calendar.getInstance()
    cal.timeInMillis = nowMs
    val nowYear = cal.get(java.util.Calendar.YEAR)
    val nowDoy = cal.get(java.util.Calendar.DAY_OF_YEAR)
    cal.timeInMillis = timeMs
    val sameDay = nowYear == cal.get(java.util.Calendar.YEAR) &&
        nowDoy == cal.get(java.util.Calendar.DAY_OF_YEAR)
    val pattern = when {
        sameDay -> "HH:mm"
        nowMs - timeMs < 7L * 24 * 60 * 60 * 1000 -> "EEEE"
        else -> "MMM d"
    }
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault())
        .format(java.util.Date(timeMs))
}
