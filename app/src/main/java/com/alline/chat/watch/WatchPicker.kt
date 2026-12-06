package com.alline.chat.watch

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.alline.chat.AppIcons
import com.alline.chat.AppTheme
import com.alline.chat.NetworkModule
import com.alline.chat.SFIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Clip(val id: String, val title: String, val url: String, val author: String)

/**
 * "What do you want to watch?" — opened from someone's profile. A pasted link
 * is resolved by the server BEFORE anything rings, so "that link can't be
 * played" reaches the person choosing, not the friend they called.
 */
@Composable
fun WatchPicker(peer: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = AppTheme.dark
    val sheet = if (dark) Color(0xFF1C1C1E) else Color.White
    val ink = if (dark) Color.White else Color(0xFF111114)
    val sub = ink.copy(alpha = 0.55f)
    val field = if (dark) Color(0xFF2C2C2E) else Color(0xFFF1F1F4)
    val accent = AppTheme.accent

    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var clips by remember { mutableStateOf<List<Clip>?>(null) }
    var clipboard by remember { mutableStateOf<String?>(null) }
    var pendingMedia by remember { mutableStateOf<WatchMedia?>(null) }
    var visible by remember { mutableStateOf(false) }

    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pendingMedia?.let { WatchManager.closePicker(); WatchManager.start(peer, it, granted) }
    }
    fun go(media: WatchMedia) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            WatchManager.closePicker(); WatchManager.start(peer, media, true)
        } else {
            pendingMedia = media
            micAsk.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    fun resolve(url: String) {
        if (url.isBlank() || busy) return
        busy = true; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { NetworkModule.watchResolve(url.trim()) }
            busy = false
            when {
                r == null -> error = "Couldn’t reach Alline — check your connection"
                !r.optBoolean("ok") -> error = r.optString("reason").ifBlank { "That link can’t be played" }
                else -> WatchMedia.from(r.optJSONObject("media"))?.let { go(it) } ?: run { error = "That link can’t be played" }
            }
        }
    }

    LaunchedEffect(Unit) {
        visible = true
        clipboard = readClipboardLink(context)
        val items = withContext(Dispatchers.IO) { NetworkModule.clipsFeed() }
        clips = buildList {
            if (items != null) for (i in 0 until items.length()) {
                val it = items.optJSONObject(i) ?: continue
                val v = it.optJSONObject("value") ?: continue
                val url = v.optString("url").takeIf { u -> u.startsWith("http") } ?: continue
                add(Clip(it.optString("id"), v.optString("title").ifBlank { "Clip" }, url, it.optString("authorName")))
            }
        }
    }
    BackHandler { WatchManager.closePicker() }

    Box(
        Modifier.fillMaxSize().background(Color(0x66000000))
            .pointerInput(Unit) { detectTapGestures { WatchManager.closePicker() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(visible, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(sheet)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(sub.copy(0.35f)))
                Spacer(Modifier.height(14.dp))
                Text("Watch together", color = ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Pick a video — @$peer’s phone will ring.", color = sub, fontSize = 14.sp)
                Spacer(Modifier.height(18.dp))

                // ── A link ──────────────────────────────────────────────────
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(field)
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(SFIcons.Link, null, tint = sub, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        if (link.isEmpty()) Text("Paste a link — YouTube, a video, a page…", color = sub, fontSize = 15.sp, maxLines = 1)
                        BasicTextField(
                            value = link, onValueChange = { link = it; error = null },
                            singleLine = true,
                            textStyle = TextStyle(color = ink, fontSize = 15.sp),
                            cursorBrush = SolidColor(accent),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { resolve(link) }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(if (link.isBlank()) accent.copy(0.35f) else accent)
                            .clickable(enabled = link.isNotBlank() && !busy) { resolve(link) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        else Text("Watch", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                clipboard?.takeIf { link.isBlank() }?.let { clip ->
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.clip(RoundedCornerShape(10.dp)).clickable { link = clip; resolve(clip) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(SFIcons.Link, null, tint = accent, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Use copied link · ${clip.removePrefix("https://").removePrefix("http://").take(42)}",
                            color = accent, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Color(0xFFFF453A), fontSize = 13.sp)
                }

                // ── Clips ───────────────────────────────────────────────────
                Spacer(Modifier.height(20.dp))
                Text("From Clips", color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                when (val list = clips) {
                    null -> Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                    }
                    else -> if (list.isEmpty()) {
                        Text("No clips yet. Videos posted in the Clips mini app show up here.", color = sub, fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 14.dp))
                    } else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(list, key = { it.id.ifBlank { it.url } }) { c ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                                    go(WatchMedia(type = "native", src = c.url, title = c.title))
                                }.padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(width = 64.dp, height = 40.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF111114)),
                                    contentAlignment = Alignment.Center) {
                                    Icon(AppIcons.PlayArrow, null, tint = Color.White.copy(0.85f), modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.title, color = ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (c.author.isNotBlank()) Text("by ${c.author}", color = sub, fontSize = 12.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** A link on the clipboard, offered as one tap — the commonest way people arrive. */
private fun readClipboardLink(context: Context): String? = runCatching {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
    val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim() ?: return null
    Regex("""https?://\S+""").find(text)?.value?.takeIf { it.length < 2048 }
}.getOrNull()
