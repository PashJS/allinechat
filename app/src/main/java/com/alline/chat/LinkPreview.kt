package com.alline.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

// ─────────────────────────────────────────────────────────────────────────
//  Link detection + preview cards.
// ─────────────────────────────────────────────────────────────────────────

val URL_REGEX = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)

/** First URL in a string, with trailing punctuation trimmed, or null. */
fun firstUrlIn(text: String): String? {
    val m = URL_REGEX.find(text) ?: return null
    return m.value.trimEnd('.', ',', ')', ']', '}', '!', '?', ';', ':', '"', '\'')
}

/** Builds an AnnotatedString with every URL coloured + underlined. */
fun linkAnnotatedText(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    URL_REGEX.findAll(text).forEach { mr ->
        addStyle(
            SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
            mr.range.first, mr.range.last + 1
        )
    }
}

/** Colours + underlines URLs live as the user types (identity offset mapping). */
class LinkUrlTransformation(private val linkColor: Color = AppTheme.accent) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val styled = buildAnnotatedString {
            append(text.text)
            URL_REGEX.findAll(text.text).forEach { mr ->
                addStyle(
                    SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    mr.range.first, mr.range.last + 1
                )
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

/** Fetches (or returns cached) preview for a URL; recomposes when it lands. */
@Composable
fun rememberLinkPreview(url: String?): LinkPreview? {
    var preview by remember(url) { mutableStateOf(url?.let { NetworkModule.cachedLinkPreview(it) }) }
    LaunchedEffect(url) {
        if (url != null && preview == null) preview = NetworkModule.getLinkPreview(url)
    }
    return preview
}

private fun hostOf(url: String, preview: LinkPreview?): String =
    preview?.siteName?.takeIf { it.isNotBlank() }
        ?: runCatching { java.net.URI(url).host?.removePrefix("www.") }.getOrNull()
        ?: url

/**
 * Link preview card. `compact` → a small thumbnail + title row (input banner,
 * Links tab); otherwise a full card with a top image (message bubble).
 */
@Composable
fun LinkPreviewCard(
    url: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClickOverride: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val preview = rememberLinkPreview(url)
    val host = hostOf(url, preview)
    val title = preview?.title?.takeIf { it.isNotBlank() } ?: host
    val image = preview?.image
    val open: () -> Unit = onClickOverride ?: {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    if (compact) {
        Row(
            modifier = modifier
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black.copy(alpha = 0.05f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = open
                )
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF34C759).copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                if (!image.isNullOrEmpty()) {
                    AsyncImage(model = image, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                } else {
                    Icon(AppIcons.AttachFile, null, tint = Color(0xFF34C759), modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary.copy(0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(host, fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.4f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    } else {
        Column(
            modifier = modifier
                .clip(RoundedCornerShape(14.dp))
                .background(AppTheme.card)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = open
                )
        ) {
            if (!image.isNullOrEmpty()) {
                AsyncImage(
                    model = image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    contentScale = ContentScale.Crop
                )
            }
            Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                Text(
                    host.uppercase(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.textPrimary.copy(0.88f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val desc = preview?.description
                if (!desc.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(desc, fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
