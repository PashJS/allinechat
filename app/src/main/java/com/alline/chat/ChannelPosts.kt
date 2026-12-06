package com.alline.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

// ─── JSON parse helpers (socket payloads → kotlinx models) ──────────────────

fun jsonToReactions(obj: JSONObject?): Map<String, List<String>> {
    if (obj == null) return emptyMap()
    val out = LinkedHashMap<String, List<String>>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val emoji = keys.next()
        val arr = obj.optJSONArray(emoji) ?: continue
        val users = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) users.add(arr.optString(i, ""))
        out[emoji] = users.filter { it.isNotEmpty() }
    }
    return out
}

fun jsonToPoll(obj: JSONObject?): PollData? {
    if (obj == null) return null
    val optsArr = obj.optJSONArray("options") ?: JSONArray()
    val options = ArrayList<PollOption>(optsArr.length())
    for (i in 0 until optsArr.length()) {
        val o = optsArr.optJSONObject(i) ?: continue
        val votesArr = o.optJSONArray("votes") ?: JSONArray()
        val votes = ArrayList<String>(votesArr.length())
        for (j in 0 until votesArr.length()) votes.add(votesArr.optString(j, ""))
        options.add(PollOption(text = o.optString("text", ""), votes = votes.filter { it.isNotEmpty() }))
    }
    return PollData(
        question = obj.optString("question", ""),
        multiple = obj.optBoolean("multiple", false),
        quiz = obj.optBoolean("quiz", false),
        correct = obj.optInt("correct", -1),
        image = obj.optString("image", "").ifBlank { null },
        options = options
    )
}

fun jsonToStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) out.add(arr.optString(i, ""))
    return out.filter { it.isNotEmpty() }
}

// ─── Channel-post interaction context (passed down from ChatScreen) ─────────

/** Everything a channel post needs to render its interactions + act on them. */
class ChannelPostUi(
    val currentUser: String,
    val channelName: String,
    val reactionsOn: Boolean,
    val commentsOn: Boolean,
    val onReact: (ChatMessage, String) -> Unit,
    val onVote: (ChatMessage, Int) -> Unit,
    val onOpenComments: (ChatMessage) -> Unit
)

/** Quick-react emoji set shown in the tap-on-message reaction bar. */
val QUICK_REACTIONS = listOf("❤️", "😂", "🔥", "👍", "😮", "😢", "🎉")

/**
 * Display text for a channel service message ("[SVC]<type>|<data>"), or null if
 * this isn't a service marker. Rendered as a centered ServicePill.
 */
fun channelServiceText(text: String): String? {
    if (!text.startsWith("[SVC]")) return null
    val p = text.removePrefix("[SVC]")
    val type = p.substringBefore('|')
    val data = p.substringAfter('|', "")
    return when (type) {
        "rename" -> "Channel name was changed to “$data”"
        "created" -> "Channel was created"
        else -> data.ifBlank { null }
    }
}

/** Media-marker posts render their channel meta OUTSIDE the bubble (attached card). */
fun isChannelMediaPost(text: String): Boolean =
    text.startsWith("[IMAGE]") || text.startsWith("[VIDEO]") ||
    text.startsWith("[VOICE]") || text.startsWith("[FILE]")

/** The current user's chosen emoji on a reactions map, or null. */
fun myReactionOf(reactions: Map<String, List<String>>, currentUser: String): String? {
    val u = currentUser.lowercase()
    return reactions.entries.firstOrNull { e -> e.value.any { it.lowercase() == u } }?.key
}

// ─── In-message meta (Telegram style): reactions · views · comments ─────────

/**
 * Rendered INSIDE a channel post's text bubble (below the text): existing
 * reaction chips, then a hairline divider and a "N Comments ›" row, with a
 * small eye+views counter. Tinted from the bubble's content color so it reads
 * as part of the message, not chrome.
 */
@Composable
fun ChannelBubbleMeta(msg: ChatMessage, ui: ChannelPostUi, onColor: Color) {
    Column(modifier = Modifier.padding(top = 6.dp)) {
        if (msg.reactions.isNotEmpty()) {
            ReactionChips(
                reactions = msg.reactions,
                currentUser = ui.currentUser,
                onToggle = { emoji -> ui.onReact(msg, emoji) },
                onColor = onColor
            )
            Spacer(Modifier.height(6.dp))
        }
        // Views row (always) — right-aligned like Telegram's in-bubble meta.
        Row(modifier = Modifier.width(240.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Icon(AppIcons.Eye, "Views", tint = onColor.copy(0.55f), modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(3.dp))
            Text(formatCount(msg.views), color = onColor.copy(0.55f), fontSize = 11.sp, fontFamily = SFFontFamily)
        }
        if (ui.commentsOn) {
            Spacer(Modifier.height(6.dp))
            Box(Modifier.width(240.dp).height(0.5.dp).background(onColor.copy(0.15f)))
            Row(
                modifier = Modifier
                    .width(240.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { ui.onOpenComments(msg) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(AppIcons.ChatBubble, null, tint = onColor.copy(0.8f), modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    if (msg.commentCount > 0) "${formatCount(msg.commentCount)} Comment${if (msg.commentCount == 1) "" else "s"}" else "Leave a comment",
                    color = onColor.copy(0.85f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily
                )
                Spacer(Modifier.weight(1f))
                Icon(AppIcons.ChevronRight, null, tint = onColor.copy(0.4f), modifier = Modifier.size(13.dp))
            }
        }
    }
}

/**
 * Meta for MEDIA posts (image/video/voice/file), where we can't paint inside
 * the media card: a bubble-colored card attached directly below, same width
 * feel as the bubble, so it still reads as part of the message.
 */
@Composable
fun ChannelPostFooter(msg: ChatMessage, ui: ChannelPostUi, modifier: Modifier = Modifier) {
    if (!isChannelMediaPost(msg.text)) return
    val onColor = AppTheme.textOnLightBubble
    Column(
        modifier = modifier
            .padding(start = 40.dp, top = 3.dp, bottom = 4.dp)
            .widthIn(max = 270.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(AppTheme.incomingBubble)
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        ChannelBubbleMeta(msg = msg, ui = ui, onColor = onColor)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ReactionChips(
    reactions: Map<String, List<String>>,
    currentUser: String,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    onColor: Color = AppTheme.textPrimary
) {
    val u = currentUser.lowercase()
    // Wrap onto multiple rows when the chips don't fit one line.
    androidx.compose.foundation.layout.FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        reactions.entries.filter { it.value.isNotEmpty() }.forEach { (emoji, users) ->
            // FOMO preview encodes big counts as a single "fomo:<n>" entry so
            // demo posts don't allocate tens of thousands of usernames.
            val fomoCount = users.singleOrNull()
                ?.takeIf { it.startsWith("fomo:") }
                ?.removePrefix("fomo:")?.toIntOrNull()
            val count = fomoCount ?: users.size
            val mine = fomoCount == null && users.any { it.lowercase() == u }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (mine) AppTheme.accent.copy(0.30f) else onColor.copy(0.10f))
                    .then(if (mine) Modifier.border(1.dp, AppTheme.accent.copy(0.6f), RoundedCornerShape(percent = 50)) else Modifier)
                    .clickable { onToggle(emoji) }
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(emoji, fontSize = 14.sp)
                if (count > 1) {
                    Spacer(Modifier.width(4.dp))
                    Text(formatCount(count), color = onColor.copy(0.8f), fontSize = 12.sp, fontFamily = SFFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 1200 → "1.2K" — keeps the in-bubble views counter compact. */
fun formatCount(n: Int): String = when {
    n >= 1_000_000 -> String.format("%.1fM", n / 1_000_000f)
    n >= 1_000 -> String.format("%.1fK", n / 1_000f)
    else -> "$n"
}

// ─── Pinned channel post (top of the comments thread) ───────────────────────

/** "9:12 PM" from an ISO timestamp; "" when unparseable. */
private fun postTimeLabel(iso: String): String = runCatching {
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    val ms = fmt.parse(iso)?.time ?: return ""
    java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date(ms))
}.getOrDefault("")

/**
 * The post being discussed, at the head of its comments thread — a regular
 * Telegram-style channel bubble: channel name (avatar-palette color) + a
 * subtle "channel" tag INSIDE the bubble, then the content, reaction chips,
 * and an always-visible views + time line. A centered "Discussion started"
 * pill divides it from the comments below.
 */
@Composable
fun PinnedChannelPostCard(
    msg: ChatMessage,
    channelName: String,
    currentUser: String,
    onVote: (ChatMessage, Int) -> Unit,
    onReact: (ChatMessage, String) -> Unit = { _, _ -> },
    onImageOpen: (String, String?) -> Unit = { _, _ -> },
    onVideoOpen: (String, String?, String?) -> Unit = { _, _, _ -> }
) {
    val name = channelName.ifBlank { "Channel" }
    val onColor = AppTheme.textOnLightBubble
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(AppTheme.bubbleCorner))
                .background(AppTheme.incomingBubble)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // Channel identity INSIDE the bubble, like Telegram.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    color = avatarColorFor(name), fontSize = 15.sp,
                    fontWeight = FontWeight.Bold, fontFamily = SFFontFamily,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "channel",
                    color = onColor.copy(0.4f), fontSize = 12.sp, fontFamily = SFFontFamily
                )
            }
            Spacer(Modifier.height(4.dp))
            val t = msg.text
            when {
                msg.poll != null -> PollView(
                    poll = msg.poll,
                    currentUser = currentUser,
                    onVote = { idx -> onVote(msg, idx) },
                    modifier = Modifier.fillMaxWidth()
                )
                t.startsWith("[IMAGE]") -> ImageMessageBubble(msg, onOpen = onImageOpen)
                t.startsWith("[VIDEO]") -> VideoMessageBubble(msg, onOpen = onVideoOpen)
                t.startsWith("[VOICE]") -> VoiceMessageBubble(msg)
                t.startsWith("[FILE]") -> FileMessageBubble(msg.text, msg.isFromMe)
                else -> Text(
                    t,
                    color = onColor, fontSize = 16.sp, fontFamily = SFFontFamily
                )
            }
            if (msg.reactions.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                ReactionChips(
                    reactions = msg.reactions,
                    currentUser = currentUser,
                    onToggle = { e -> onReact(msg, e) },
                    onColor = onColor
                )
            }
            Spacer(Modifier.height(6.dp))
            // Views + time — always visible, bottom-right inside the bubble.
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Icon(AppIcons.Eye, "Views", tint = onColor.copy(0.5f), modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(formatCount(msg.views), color = onColor.copy(0.5f), fontSize = 12.sp, fontFamily = SFFontFamily)
                val time = postTimeLabel(msg.timestamp)
                if (time.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(time, color = onColor.copy(0.5f), fontSize = 12.sp, fontFamily = SFFontFamily)
                }
            }
        }
        // "Discussion started" divider pill, centered like Telegram's.
        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                "Discussion started",
                color = AppTheme.textPrimary.copy(0.55f),
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily,
                modifier = Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .background(AppTheme.textPrimary.copy(0.07f))
                    .padding(horizontal = 14.dp, vertical = 5.dp)
            )
        }
    }
}

// ─── Poll rendering + voting ────────────────────────────────────────────────

@Composable
fun PollView(poll: PollData, currentUser: String, onVote: (Int) -> Unit, modifier: Modifier = Modifier) {
    val u = currentUser.lowercase()
    val iVoted = poll.options.any { opt -> opt.votes.any { it.lowercase() == u } }
    val totalVotes = poll.options.sumOf { it.votes.size }
    val showResults = iVoted
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(AppTheme.textPrimary.copy(0.04f))
            .padding(10.dp)
    ) {
        if (poll.quiz) {
            Text("QUIZ", color = AppTheme.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = SFFontFamily, letterSpacing = 0.8.sp)
            Spacer(Modifier.height(4.dp))
        }
        Text(poll.question, color = AppTheme.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = SFFontFamily)
        Spacer(Modifier.height(10.dp))
        poll.options.forEachIndexed { i, opt ->
            val votes = opt.votes.size
            val pct = if (totalVotes > 0) votes.toFloat() / totalVotes else 0f
            val mine = opt.votes.any { it.lowercase() == u }
            val isCorrect = poll.quiz && poll.correct == i
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppTheme.card)
                    .then(if (mine) Modifier.border(1.5.dp, AppTheme.accent, RoundedCornerShape(12.dp)) else Modifier)
                    .clickable(enabled = !(poll.quiz && iVoted)) { onVote(i) }
            ) {
                // Result fill bar — a full-size overlay holding a fraction-width bar.
                if (showResults) {
                    Box(modifier = Modifier.matchParentSize().clip(RoundedCornerShape(12.dp))) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(pct.coerceIn(0f, 1f))
                                .background(
                                    if (isCorrect) Color(0xFF34C759).copy(0.22f)
                                    else if (mine) AppTheme.accent.copy(0.20f)
                                    else AppTheme.textPrimary.copy(0.08f)
                                )
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        opt.text,
                        color = AppTheme.textPrimary,
                        fontSize = 14.sp,
                        fontFamily = SFFontFamily,
                        modifier = Modifier.weight(1f)
                    )
                    if (showResults && poll.quiz && isCorrect) {
                        Text("✓", color = Color(0xFF34C759), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp))
                    }
                    if (showResults) {
                        Text(
                            "${(pct * 100).toInt()}%",
                            color = AppTheme.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = SFFontFamily
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                totalVotes == 0 -> "No votes yet"
                !iVoted && poll.quiz -> "Tap your answer"
                !iVoted -> "Tap to vote"
                else -> "$totalVotes vote${if (totalVotes == 1) "" else "s"}"
            },
            color = AppTheme.textSecondary.copy(0.7f),
            fontSize = 12.sp,
            fontFamily = SFFontFamily
        )
    }
}

/**
 * Parse a `GroupEvent` off the wire, mirroring [jsonToPoll].
 *
 * Hand-parsed rather than run through kotlinx.serialization because it arrives
 * as a socket.io `JSONObject`, which is what every other live payload in this
 * file does. Missing fields fall back to the model's defaults so an event
 * written by an older client still loads instead of throwing.
 */
private fun parseEventQuestions(arr: JSONArray?): List<EventQuestion> {
    if (arr == null) return emptyList()
    val out = ArrayList<EventQuestion>(arr.length())
    for (i in 0 until arr.length()) {
        val q = arr.optJSONObject(i) ?: continue
        val opts = q.optJSONArray("options") ?: JSONArray()
        val options = ArrayList<EventQuestionOption>(opts.length())
        for (j in 0 until opts.length()) {
            val o = opts.optJSONObject(j) ?: continue
            options.add(EventQuestionOption(
                o.optString("id", ""), o.optString("label", ""),
                o.optString("status", "").takeIf { it == Rsvp.GOING || it == Rsvp.MAYBE || it == Rsvp.CANT }
            ))
        }
        out.add(EventQuestion(q.optString("id", ""), q.optString("text", ""), options, q.optBoolean("multi", false)))
    }
    return out
}

private fun parseEventAnswers(obj: JSONObject?): Map<String, Map<String, List<String>>> {
    if (obj == null) return emptyMap()
    val out = HashMap<String, Map<String, List<String>>>()
    val users = obj.keys()
    while (users.hasNext()) {
        val u = users.next()
        val perQ = obj.optJSONObject(u) ?: continue
        val m = HashMap<String, List<String>>()
        val qs = perQ.keys()
        while (qs.hasNext()) {
            val qid = qs.next()
            val picks = perQ.optJSONArray(qid) ?: continue
            m[qid] = (0 until picks.length()).map { picks.optString(it, "") }.filter { it.isNotBlank() }
        }
        out[u.lowercase()] = m
    }
    return out
}

fun jsonToGroupEvent(obj: JSONObject?): GroupEvent? {
    if (obj == null) return null
    val id = obj.optString("id", "")
    if (id.isBlank()) return null

    val remArr = obj.optJSONArray("reminders") ?: JSONArray()
    val reminders = ArrayList<Int>(remArr.length())
    for (i in 0 until remArr.length()) reminders.add(remArr.optInt(i, 0))

    // rsvp is a plain map of username -> status.
    val rsvp = HashMap<String, String>()
    obj.optJSONObject("rsvp")?.let { r ->
        val keys = r.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = r.optString(k, "")
            if (v.isNotBlank()) rsvp[k.lowercase()] = v
        }
    }

    return GroupEvent(
        id = id,
        title = obj.optString("title", ""),
        at = obj.optString("at", ""),
        createdBy = obj.optString("createdBy", ""),
        endAt = obj.optString("endAt", "").ifBlank { null },
        description = obj.optString("description", ""),
        locationName = obj.optString("locationName", ""),
        locationAddress = obj.optString("locationAddress", ""),
        // optDouble returns NaN when absent, which would otherwise become a
        // coordinate of "not a number" and put the map pin nowhere.
        lat = obj.optDouble("lat", Double.NaN).takeIf { !it.isNaN() },
        lon = obj.optDouble("lon", Double.NaN).takeIf { !it.isNaN() },
        appearance = obj.optString("appearance", "gradient"),
        cancelled = obj.optBoolean("cancelled", false),
        status = obj.optString("status", "upcoming"),
        reminders = reminders.filter { it > 0 },
        alarm = if (obj.has("alarm") && !obj.isNull("alarm")) obj.optInt("alarm", -1).takeIf { it >= 0 } else null,
        rsvp = rsvp,
        questions = parseEventQuestions(obj.optJSONArray("questions")),
        answers = parseEventAnswers(obj.optJSONObject("answers")),
        createdAt = obj.optString("createdAt", "").ifBlank { null },
        updatedAt = obj.optString("updatedAt", "").ifBlank { null }
    )
}
