package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.launch
import com.alline.liquidglass.components.GlassBackButton

/**
 * Settings → Data & Storage → Manage Storage.
 *
 * Every account gets 10 GB of free storage covering EVERYTHING it uploads
 * (chat media, stories, posts, profile pictures, voice notes). This screen
 * shows the live usage bar + per-type breakdown, offers Auto Clean — a
 * server-side purge of the oldest and largest media that the user must
 * explicitly accept — and lets individual files be deleted. Freed space
 * immediately allows sending media again (a full account can still RECEIVE).
 */
@Composable
fun ManageStorageScreen(
    onBack: () -> Unit,
    masterBackdrop: GlassBackdrop,
    onUpgrade: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<NetworkModule.StorageInfo?>(null) }
    var loading by remember { mutableStateOf(true) }
    /** Pending deletion the user must accept. The list survives the popup's
     *  exit animation; the transition state drives the scrim + card pop. */
    var pendingItems by remember { mutableStateOf<List<NetworkModule.StorageItem>>(emptyList()) }
    val confirmVisible = remember { MutableTransitionState(false) }
    var cleaning by remember { mutableStateOf(false) }
    fun openConfirm(items: List<NetworkModule.StorageItem>) {
        pendingItems = items
        confirmVisible.targetState = true
    }
    fun closeConfirm() { if (!cleaning) confirmVisible.targetState = false }

    suspend fun refresh() {
        info = NetworkModule.getStorage()
        loading = false
    }
    LaunchedEffect(Unit) {
        android.util.Log.d("AllineNav", "ManageStorageScreen composed")
        refresh()
    }

    androidx.activity.compose.BackHandler(enabled = confirmVisible.targetState) { closeConfirm() }
    androidx.activity.compose.BackHandler(enabled = !confirmVisible.targetState) { onBack() }

    // Auto-clean candidates: everything older than 30 days PLUS the 10 largest
    // files, deduped — the classic "oldest and largest" sweep.
    val suggestion = remember(info) {
        val items = info?.items ?: emptyList()
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        val old = items.filter { it.at in 1 until cutoff }
        val largest = items.sortedByDescending { it.bytes }.take(10)
        (old + largest).distinctBy { it.url }
            .sortedByDescending { it.bytes }
            .takeIf { list -> list.sumOf { it.bytes } >= 1024L * 1024 }  // worth it (≥1 MB)
            ?: emptyList()
    }

    val contentBackdrop = rememberGlassBackdrop()
    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().glassSource(contentBackdrop),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 112.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "usage") { StorageUsageCard(info, loading) }

            // Small Plus teaser under the quota bar.
            item(key = "plus") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onUpgrade() },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "✦ Upgrade to Plus to get up to 1TB of storage",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.accent,
                        fontFamily = SFFontFamily,
                        textAlign = TextAlign.Center
                    )
                }
            }

            if (suggestion.isNotEmpty()) {
                item(key = "autoclean") {
                    AutoCleanCard(
                        count = suggestion.size,
                        bytes = suggestion.sumOf { it.bytes },
                        enabled = !cleaning,
                        onClean = { openConfirm(suggestion) }
                    )
                }
            }

            val items = info?.items ?: emptyList()
            if (items.isNotEmpty()) {
                item(key = "label") {
                    Text(
                        "ALL MEDIA (${items.size})",
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
                        color = AppTheme.textPrimary.copy(alpha = 0.4f), fontFamily = SFFontFamily,
                        modifier = Modifier.padding(top = 8.dp, start = 4.dp)
                    )
                }
                items(items, key = { it.url }) { item ->
                    StorageItemRow(item = item, onDelete = { openConfirm(listOf(item)) })
                }
            } else if (!loading) {
                item(key = "empty") {
                    Text(
                        "Nothing to manage yet — media you upload from now on shows up here.",
                        fontSize = 13.sp, color = AppTheme.textPrimary.copy(alpha = 0.45f),
                        fontFamily = SFFontFamily, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp)
                    )
                }
            }
        }

        // Pinned liquid-glass header (matches every other settings page).
        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = contentBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    "Manage Storage", fontSize = 24.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary, letterSpacing = (-0.5).sp,
                    style = androidx.compose.ui.text.TextStyle(
                        platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                            emojiSupportMatch = androidx.compose.ui.text.EmojiSupportMatch.None
                        )
                    ),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
                )
            }
        }

        // ── Accept-to-delete confirmation (animated: scrim fades, card pops) ──
        if (confirmVisible.currentState || confirmVisible.targetState) {
            val pending = pendingItems
            val total = pending.sumOf { it.bytes }
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AnimatedVisibility(
                    visibleState = confirmVisible,
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(160))
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { closeConfirm() }
                    )
                }
                AnimatedVisibility(
                    visibleState = confirmVisible,
                    enter = fadeIn(tween(200)) + scaleIn(
                        initialScale = 0.86f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium)
                    ),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.9f, animationSpec = tween(150))
                ) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 32.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppTheme.screenBg)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        if (pending.size == 1) "Delete this file?" else "Clean up ${pending.size} files?",
                        fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        color = AppTheme.textPrimary, fontFamily = SFFontFamily
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Frees ${formatBytes(total)}. Deleted media disappears from chats and stories for everyone — this can't be undone.",
                        fontSize = 13.sp, color = AppTheme.textPrimary.copy(alpha = 0.55f),
                        fontFamily = SFFontFamily, textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier.weight(1f)
                                .clip(RoundedCornerShape(percent = 50))
                                .background(AppTheme.textPrimary.copy(alpha = 0.08f))
                                .clickable(enabled = !cleaning) { closeConfirm() }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Cancel", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                color = AppTheme.textPrimary, fontFamily = SFRoundedFontFamily)
                        }
                        Box(
                            modifier = Modifier.weight(1f)
                                .clip(RoundedCornerShape(percent = 50))
                                .background(Color(0xFFFF3B30))
                                .clickable(enabled = !cleaning) {
                                    cleaning = true
                                    scope.launch {
                                        val result = NetworkModule.cleanStorage(pending.map { it.url })
                                        cleaning = false
                                        closeConfirm()
                                        if (result != null) {
                                            android.widget.Toast.makeText(
                                                context, "Freed ${formatBytes(result.freed)}",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                            refresh()
                                        } else {
                                            android.widget.Toast.makeText(
                                                context, "Couldn't clean storage",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (cleaning) "Deleting…" else "Delete",
                                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                color = Color.White, fontFamily = SFRoundedFontFamily
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

/** Usage bar + per-type breakdown. */
@Composable
private fun StorageUsageCard(info: NetworkModule.StorageInfo?, loading: Boolean) {
    val used = info?.used ?: 0L
    val quota = (info?.quota ?: 0L).takeIf { it > 0 } ?: (10L * 1024 * 1024 * 1024)
    val fraction = (used.toFloat() / quota.toFloat()).coerceIn(0f, 1f)
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp)).background(AppTheme.card)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (loading && info == null) "…" else formatBytes(used),
                fontSize = 26.sp, fontWeight = FontWeight.ExtraBold,
                color = AppTheme.textPrimary, fontFamily = SFFontFamily
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "of ${formatBytes(quota)} used",
                fontSize = 13.sp, color = AppTheme.textPrimary.copy(alpha = 0.5f),
                fontFamily = SFFontFamily, modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(AppTheme.textPrimary.copy(alpha = 0.08f))
        ) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceAtLeast(0.005f))
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (fraction > 0.9f) Color(0xFFFF3B30) else AppTheme.accent)
            )
        }
        val items = info?.items ?: emptyList()
        if (items.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            for ((kind, label) in listOf(
                "image" to "Photos", "video" to "Videos", "file" to "Files", "audio" to "Voice messages"
            )) {
                val ofKind = items.filter { it.kind == kind }
                if (ofKind.isEmpty()) continue
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        iconForKind(kind), null,
                        tint = AppTheme.textPrimary.copy(alpha = 0.45f),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        label, fontSize = 13.sp, color = AppTheme.textPrimary.copy(alpha = 0.75f),
                        fontFamily = SFFontFamily, modifier = Modifier.weight(1f)
                    )
                    Text(
                        "${ofKind.size} · ${formatBytes(ofKind.sumOf { it.bytes })}",
                        fontSize = 12.sp, color = AppTheme.textPrimary.copy(alpha = 0.45f),
                        fontFamily = SFFontFamily
                    )
                }
            }
        }
        if (fraction >= 1f) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Storage full — you can't send media until you free up space (receiving still works).",
                fontSize = 12.sp, color = Color(0xFFFF3B30), fontFamily = SFFontFamily
            )
        }
    }
}

/** "Auto Clean" — the oldest + largest sweep, gated on the user accepting. */
@Composable
private fun AutoCleanCard(count: Int, bytes: Long, enabled: Boolean, onClean: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(AppTheme.accent.copy(alpha = 0.1f))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                .background(AppTheme.accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) { Icon(AppIcons.Storage, null, tint = AppTheme.accent, modifier = Modifier.size(19.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Auto Clean", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                color = AppTheme.textPrimary, fontFamily = SFFontFamily
            )
            Text(
                "Remove $count oldest & largest files · frees ${formatBytes(bytes)}",
                fontSize = 12.sp, color = AppTheme.textPrimary.copy(alpha = 0.55f),
                fontFamily = SFFontFamily
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier.clip(RoundedCornerShape(percent = 50))
                .background(AppTheme.accent)
                .clickable(enabled = enabled, onClick = onClean)
                .padding(horizontal = 16.dp, vertical = 9.dp)
        ) {
            Text("Clean", fontSize = 13.sp, fontWeight = FontWeight.Bold,
                color = Color.White, fontFamily = SFFontFamily)
        }
    }
}

/** One uploaded file: thumbnail/icon, type + size, age, delete. */
@Composable
private fun StorageItemRow(item: NetworkModule.StorageItem, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(AppTheme.card)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                .background(AppTheme.cardAlt),
            contentAlignment = Alignment.Center
        ) {
            if (item.kind == "image") {
                AsyncImage(
                    model = NetworkModule.absoluteUrl(item.url),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    iconForKind(item.kind), null,
                    tint = AppTheme.textPrimary.copy(alpha = 0.45f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                labelForKind(item.kind), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(alpha = 0.85f), fontFamily = SFFontFamily,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                "${formatBytes(item.bytes)} · ${storageAge(item.at)}",
                fontSize = 12.sp, color = AppTheme.textPrimary.copy(alpha = 0.45f),
                fontFamily = SFFontFamily
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape)
                .background(Color(0xFFFF3B30).copy(alpha = 0.1f))
                .clickable(onClick = onDelete),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                AppIcons.DeleteOutline,
                "Delete",
                tint = Color(0xFFFF3B30),
                modifier = Modifier.size(16.dp)
            )
        }
    }
} 

private fun iconForKind(kind: String) = when (kind) {
    "video" -> AppIcons.PlayCircleOutline
    "audio" -> AppIcons.Mic
    "image" -> AppIcons.PhotoCamera
    else -> AppIcons.Storage
}

private fun labelForKind(kind: String) = when (kind) {
    "image" -> "Photo"
    "video" -> "Video"
    "audio" -> "Voice message"
    else -> "File"
}

/** "2h ago" / "5d ago" / "3mo ago" from an epoch-ms upload time. */
private fun storageAge(at: Long): String {
    if (at <= 0) return ""
    val mins = ((System.currentTimeMillis() - at) / 60_000L).coerceAtLeast(0)
    return when {
        mins < 60 -> "${mins}m ago"
        mins < 60 * 24 -> "${mins / 60}h ago"
        mins < 60 * 24 * 60 -> "${mins / (60 * 24)}d ago"
        else -> "${mins / (60 * 24 * 30)}mo ago"
    }
}

/** 1234 → "1.2 KB", honest binary-ish formatting used across the page.
 *  Terabytes get their own step so the Plus quota reads "1 TB" rather than
 *  "1024.00 GB" — same number, considerably better looking. Whole values drop
 *  the decimals entirely ("1 TB", not "1.00 TB"). */
fun formatBytes(bytes: Long): String {
    val kb = 1024.0; val mb = kb * 1024; val gb = mb * 1024; val tb = gb * 1024
    val b = bytes.toDouble()
    fun trim(value: Double, unit: String, decimals: Int): String {
        val whole = value == Math.floor(value)
        return if (whole) String.format(java.util.Locale.US, "%.0f %s", value, unit)
        else String.format(java.util.Locale.US, "%.${decimals}f %s", value, unit)
    }
    return when {
        b >= tb -> trim(b / tb, "TB", 2)
        b >= gb -> trim(b / gb, "GB", 2)
        b >= mb -> trim(b / mb, "MB", 1)
        b >= kb -> String.format(java.util.Locale.US, "%.0f KB", b / kb)
        else -> "$bytes B"
    }
}
