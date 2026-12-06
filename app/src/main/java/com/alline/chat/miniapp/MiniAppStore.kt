package com.alline.chat.miniapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.ui.res.stringResource
import com.alline.chat.AppIcons
import com.alline.chat.R
import com.alline.chat.AppTheme
import com.alline.chat.LiquidAvatar
import com.alline.chat.SFFontFamily
import com.alline.chat.SFRoundedFontFamily
import com.alline.chat.pageHeaderBackground
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.alline.liquidglass.components.GlassBackButton

/**
 * The Mini App store surfaces: the Discover rails and the product page.
 *
 * Modelled on the App Store's shape — a big square artwork card with the action
 * button beneath it, horizontally scrolling rails under a section header, and a
 * product page led by preview screenshots.
 */

// ─── Section header ──────────────────────────────────────────────────────────

/** "Communities ›" — a tappable section title above a rail. */
@Composable
fun StoreSectionHeader(
    title: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick
                ) else Modifier
            )
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 22.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.Bold,
            color = AppTheme.textPrimary,
            letterSpacing = (-0.5).sp
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            AppIcons.ChevronRight,
            contentDescription = null,
            tint = AppTheme.textSecondary,
            modifier = Modifier.size(15.dp)
        )
    }
}

// ─── Cards ───────────────────────────────────────────────────────────────────

private val CARD = 168.dp

/**
 * A big square artwork card with a title and an action pill beneath it.
 *
 * One composable for both rails so a community and a Mini App read as the same kind
 * of thing on the shelf, exactly as apps and games do in the App Store.
 */
@Composable
fun StoreCard(
    title: String,
    subtitle: String,
    imageUrl: String?,
    fallbackSeed: String,
    actionLabel: String,
    onAction: () -> Unit,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(CARD)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        Box(
            modifier = Modifier
                .size(CARD)
                .clip(RoundedCornerShape(28.dp))
                .background(AppTheme.cardAlt),
            contentAlignment = Alignment.Center
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                // No artwork: fall back to the same initial-avatar treatment the
                // inbox uses, so an app without an icon still looks deliberate.
                LiquidAvatar(
                    name = fallbackSeed,
                    avatarUrl = null,
                    modifier = Modifier.size(84.dp),
                    fontSize = 34.sp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.textPrimary,
                    maxLines = 1
                )
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    fontFamily = SFFontFamily,
                    color = AppTheme.textSecondary,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(8.dp))
            StorePill(label = actionLabel, onClick = onAction)
        }
    }
}

/** The small grey capsule the App Store uses for GET / OPEN. */
@Composable
fun StorePill(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(AppTheme.cardAlt)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 18.dp, vertical = 7.dp)
    ) {
        Text(
            text = label.uppercase(),
            fontSize = 13.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.ExtraBold,
            color = AppTheme.accent,
            letterSpacing = 0.3.sp
        )
    }
}

// ─── Product page ────────────────────────────────────────────────────────────

/**
 * A Mini App's product page: identity, action, ratings, previews, description.
 *
 * Ratings and reviews render from real data only. Where the server has none yet
 * (Phase 4), the page says so rather than inventing stars — a store that shows
 * fabricated ratings is worse than one that admits it has none.
 */
@Composable
fun MiniAppDetailScreen(
    entry: MiniAppEntry,
    installed: Boolean,
    onGet: () -> Unit,
    onOpen: () -> Unit,
    onBack: () -> Unit
) {
    androidx.activity.compose.BackHandler { onBack() }
    // The chevron's glass refracts the page behind it, so the layer is the page
    // background — a sibling below, never the content the button lives in.
    val backdrop = rememberGlassBackdrop()

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(backdrop)
                .background(AppTheme.screenBg)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = 110.dp, bottom = 40.dp)
        ) {
            // ── Identity row ──
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(110.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(AppTheme.cardAlt),
                    contentAlignment = Alignment.Center
                ) {
                    if (entry.icon != null) {
                        AsyncImage(
                            model = MiniAppCatalog.assetUri(entry.icon),
                            contentDescription = entry.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        LiquidAvatar(
                            name = entry.name,
                            avatarUrl = null,
                            modifier = Modifier.size(64.dp),
                            fontSize = 26.sp
                        )
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        fontSize = 22.sp,
                        fontFamily = SFRoundedFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        color = AppTheme.textPrimary,
                        letterSpacing = (-0.4).sp
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = entry.tagline.ifBlank { entry.category },
                        fontSize = 14.sp,
                        fontFamily = SFFontFamily,
                        color = AppTheme.textSecondary,
                        maxLines = 2
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StorePill(
                            label = if (installed) stringResource(R.string.common_open) else stringResource(R.string.common_get),
                            onClick = { if (installed) onOpen() else onGet() }
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (installed) stringResource(R.string.store_added_to_chats) else stringResource(R.string.common_free),
                            fontSize = 12.sp,
                            fontFamily = SFFontFamily,
                            color = AppTheme.textSecondary
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // ── Stats strip ──
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatColumn(
                    label = stringResource(R.string.store_ratings),
                    value = entry.rating?.let { String.format("%.1f", it) } ?: "—",
                    caption = if (entry.rating != null) stringResource(R.string.store_out_of_five)
                    else stringResource(R.string.store_not_yet_rated)
                )
                StatColumn(
                    label = stringResource(R.string.store_version),
                    value = entry.version,
                    caption = stringResource(R.string.store_alline_sdk)
                )
                StatColumn(
                    label = stringResource(R.string.store_permissions),
                    value = entry.permissions.size.toString(),
                    caption = if (entry.permissions.isEmpty()) stringResource(R.string.store_no_permissions)
                    else entry.permissions.joinToString(", ")
                )
            }

            Spacer(Modifier.height(24.dp))

            // ── Preview screenshots ──
            if (entry.screenshots.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp)
                ) {
                    items(entry.screenshots) { shot ->
                        AsyncImage(
                            model = MiniAppCatalog.assetUri(shot),
                            contentDescription = "Preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 240.dp, height = 500.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(AppTheme.cardAlt)
                        )
                    }
                }
            } else {
                // Honest empty state. The rail is real; this developer shipped no
                // previews, which is a fact about the app, not a missing feature.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(160.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(AppTheme.cardAlt, AppTheme.card)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.store_no_screenshots),
                        fontSize = 14.sp,
                        fontFamily = SFFontFamily,
                        color = AppTheme.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(Modifier.height(26.dp))

            // ── Description ──
            SectionTitle(stringResource(R.string.store_about))
            Text(
                text = entry.description.ifBlank { "The developer hasn't written a description yet." },
                fontSize = 15.sp,
                lineHeight = 22.sp,
                fontFamily = SFFontFamily,
                color = AppTheme.textPrimary,
                modifier = Modifier.padding(horizontal = 20.dp)
            )

            Spacer(Modifier.height(26.dp))

            // ── Reviews ──
            SectionTitle(stringResource(R.string.store_ratings_reviews))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(AppTheme.card)
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (entry.ratingCount > 0)
                        "${entry.ratingCount} people rated ${entry.name}."
                    else
                        "Be the first to rate ${entry.name}.",
                    fontSize = 14.sp,
                    fontFamily = SFFontFamily,
                    color = AppTheme.textSecondary,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Pinned header chevron — same control and placement as every settings
        // sub-page, overlaying the content with pageHeaderBackground()'s soft fade.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .pageHeaderBackground()
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 50.dp, bottom = 14.dp)
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = backdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 20.sp,
        fontFamily = SFRoundedFontFamily,
        fontWeight = FontWeight.Bold,
        color = AppTheme.textPrimary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
    )
}

@Composable
private fun StatColumn(label: String, value: String, caption: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(104.dp)) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontFamily = SFFontFamily,
            fontWeight = FontWeight.Bold,
            color = AppTheme.textSecondary,
            letterSpacing = 0.6.sp,
            maxLines = 1
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            fontSize = 20.sp,
            fontFamily = SFRoundedFontFamily,
            fontWeight = FontWeight.ExtraBold,
            color = AppTheme.textPrimary,
            maxLines = 1
        )
        Text(
            text = caption,
            fontSize = 10.sp,
            fontFamily = SFFontFamily,
            color = AppTheme.textSecondary,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
    }
}
