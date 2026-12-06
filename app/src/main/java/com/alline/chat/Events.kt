package com.alline.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Events — the shared, persistent objects that live inside a group.
 *
 * This file holds everything an event IS: its appearance, its lifecycle, its
 * countdown, the card the conversation shows, and the hand-offs to the
 * calendar, maps and share sheet. The screens that create, edit and show one
 * live in EventScreens.kt; personal alarms in EventAlarms.kt.
 *
 * The event data itself is [GroupEvent], fetched with the group and kept in
 * step by the `group_updated` / `event_updated` socket traffic.
 */

/** A pending "open this event" hop: (groupId, eventId). HomeScreen opens the group, ChatScreen the event. */
object EventNav {
    var pending by mutableStateOf<Pair<String, String>?>(null)
}

// ─── Lifecycle ─────────────────────────────────────────────────────────────

/**
 * Where an event is in its life, from the clock rather than the server's
 * `status` (stamped when serialised, so stale in a chat left open). The
 * server still wins for CANCELLED, which only it knows.
 */
enum class EventState { UPCOMING, SOON, LIVE, ENDED, CANCELLED }

fun GroupEvent.stateAt(nowMs: Long): EventState {
    if (cancelled || status == "cancelled") return EventState.CANCELLED
    val start = startMs
    if (start <= 0L) return EventState.UPCOMING
    val end = endMs ?: (start + 60 * 60 * 1000L)
    return when {
        nowMs >= end -> EventState.ENDED
        nowMs >= start -> EventState.LIVE
        start - nowMs <= 60 * 60 * 1000L -> EventState.SOON
        else -> EventState.UPCOMING
    }
}

val EventState.isOver: Boolean get() = this == EventState.ENDED || this == EventState.CANCELLED

fun EventState.label(): String = when (this) {
    EventState.UPCOMING -> "UPCOMING"
    EventState.SOON -> "STARTING SOON"
    EventState.LIVE -> "HAPPENING NOW"
    EventState.ENDED -> "EVENT ENDED"
    EventState.CANCELLED -> "EVENT CANCELLED"
}

fun EventState.accent(): Color = when (this) {
    EventState.UPCOMING -> Color(0xFF0A84FF)
    EventState.SOON -> Color(0xFFFF9F0A)
    EventState.LIVE -> Color(0xFF30D158)
    EventState.ENDED -> Color(0xFF8E8E93)
    EventState.CANCELLED -> Color(0xFFFF453A)
}

// ─── Appearance ────────────────────────────────────────────────────────────

/**
 * The four looks a creator can pick — the same four the web draws. Each is a
 * gradient plus the ink that stays legible on it, kept together so a theme can
 * never be half-applied.
 */
data class EventAppearance(
    val id: String,
    val label: String,
    val colors: List<Color>,
    val ink: Color,
    val inkSoft: Color,
    val shadow: Color
) {
    val brush: Brush get() = Brush.linearGradient(colors)
}

object EventAppearances {
    val NIGHT = EventAppearance(
        "night", "Night sky",
        listOf(Color(0xFF0B1026), Color(0xFF1B2A5B), Color(0xFF2E1F4F)),
        Color.White, Color.White.copy(alpha = 0.72f), Color(0xFF281E5A)
    )
    val CELEBRATION = EventAppearance(
        "celebration", "Celebration",
        listOf(Color(0xFFFF2D55), Color(0xFFFF9F0A), Color(0xFFFFD60A)),
        Color.White, Color.White.copy(alpha = 0.9f), Color(0xFFF05A28)
    )
    val MINIMAL = EventAppearance(
        "minimal", "Minimal",
        listOf(Color(0xFFF7F7FA), Color(0xFFE5E5EA)),
        Color(0xFF1C1C1E), Color(0xFF1C1C1E).copy(alpha = 0.62f), Color(0xFF3C3C43)
    )
    val GRADIENT = EventAppearance(
        "gradient", "Gradient",
        listOf(Color(0xFF5E5CE6), Color(0xFFBF5AF2), Color(0xFFFF6482)),
        Color.White, Color.White.copy(alpha = 0.84f), Color(0xFF8246DC)
    )

    val ALL = listOf(NIGHT, CELEBRATION, MINIMAL, GRADIENT)

    /** Unknown ids fall back rather than crash — a newer client may know more looks. */
    fun of(id: String?): EventAppearance = ALL.firstOrNull { it.id == id } ?: GRADIENT
}

// ─── Countdown + formatting ────────────────────────────────────────────────

private fun plural(n: Long, word: String) = "$n " + if (n == 1L) word else word + "s"

/** "3 days · 4 hours", "2 hours · 15 min", "Starts in 10 minutes". Coarse on purpose. */
fun countdownText(event: GroupEvent, nowMs: Long): String {
    when (event.stateAt(nowMs)) {
        EventState.CANCELLED -> return "Cancelled"
        EventState.ENDED -> return "Ended"
        EventState.LIVE -> return "Happening now"
        else -> Unit
    }
    val diff = event.startMs - nowMs
    if (diff <= 0L) return "Starting"
    val mins = diff / 60_000L
    val hours = mins / 60
    val days = hours / 24
    return when {
        days >= 1 -> plural(days, "day") + if (hours % 24 > 0) " · " + plural(hours % 24, "hour") else ""
        hours >= 1 -> plural(hours, "hour") + " · ${mins % 60} min"
        mins >= 1 -> "Starts in " + plural(mins, "minute")
        else -> "Starts in under a minute"
    }
}

data class CountdownUnits(val d: Long, val h: Long, val m: Long, val s: Long)

fun countdownUnits(ms: Long): CountdownUnits {
    val t = (ms / 1000).coerceAtLeast(0)
    return CountdownUnits(t / 86400, (t % 86400) / 3600, (t % 3600) / 60, t % 60)
}

/**
 * A clock that ticks only as often as the countdown can change: seconds only
 * inside the last hour, so a card three weeks out isn't recomposed every second.
 */
@Composable
fun rememberEventClock(event: GroupEvent, everySecond: Boolean = false): Long {
    var now by remember(event.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(event.id, event.at, event.endAt, event.cancelled, everySecond) {
        while (true) {
            now = System.currentTimeMillis()
            val diff = event.startMs - now
            val step = when {
                everySecond -> 1_000L
                diff <= 0L -> 30_000L
                diff < 60 * 60 * 1000L -> 1_000L
                diff < 24 * 60 * 60 * 1000L -> 30_000L
                else -> 5 * 60_000L
            }
            delay(step)
        }
    }
    return now
}

/** Follows the phone's 12/24-hour setting; set by the event screens as they compose. */
object EventFormat {
    @Volatile var use24: Boolean = true
    fun refresh(context: Context) { use24 = android.text.format.DateFormat.is24HourFormat(context) }
}

private fun sameDay(a: Long, b: Long): Boolean {
    val x = Calendar.getInstance().apply { timeInMillis = a }
    val y = Calendar.getInstance().apply { timeInMillis = b }
    return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
}

private fun sameYear(ms: Long): Boolean =
    Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)

/** "Friday, October 16" (year added when it isn't this year). */
fun eventDateLine(ms: Long): String =
    SimpleDateFormat(if (sameYear(ms)) "EEEE, MMMM d" else "EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date(ms))

/** "Fri, Oct 16". */
fun eventShortDate(ms: Long): String =
    SimpleDateFormat(if (sameYear(ms)) "EEE, MMM d" else "EEE, MMM d, yyyy", Locale.getDefault()).format(Date(ms))

fun eventTimeLine(ms: Long): String =
    SimpleDateFormat(if (EventFormat.use24) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(ms))

/** "Today", "Tomorrow", "Yesterday", or "Sat, Oct 17". */
fun eventRelDay(ms: Long): String {
    val now = System.currentTimeMillis()
    return when {
        sameDay(ms, now) -> "Today"
        sameDay(ms, now + 86_400_000L) -> "Tomorrow"
        sameDay(ms, now - 86_400_000L) -> "Yesterday"
        else -> eventShortDate(ms)
    }
}

/** Mid-sentence: "today", "tomorrow", or "on Sat, Oct 17". */
fun eventDayPhrase(ms: Long): String = eventRelDay(ms).let {
    if (it == "Today" || it == "Tomorrow" || it == "Yesterday") it.lowercase() else "on $it"
}

fun eventTimeRange(event: GroupEvent): String {
    val start = eventTimeLine(event.startMs)
    val end = event.endMs ?: return start
    return if (sameDay(event.startMs, end)) "$start – ${eventTimeLine(end)}"
    else "$start – ${eventShortDate(end)}, ${eventTimeLine(end)}"
}

fun eventDuration(ms: Long): String {
    val mins = (ms / 60_000L).coerceAtLeast(0)
    if (mins < 60) return plural(mins, "minute")
    val h = mins / 60
    val m = mins % 60
    if (h < 24) return if (m > 0) "$h h $m min" else plural(h, "hour")
    val d = h / 24
    return if (h % 24 > 0) plural(d, "day") + " ${h % 24} h" else plural(d, "day")
}

/** "Starts in 3 days" — the hint line under a start time. */
fun eventStartsIn(ms: Long): String {
    val diff = ms - System.currentTimeMillis()
    if (diff <= 0L) return ""
    return when {
        diff < 3_600_000L -> "Starts in " + plural(maxOf(1L, diff / 60_000L), "minute")
        diff < 86_400_000L -> "Starts in " + plural(Math.round(diff / 3_600_000.0), "hour")
        else -> "Starts in " + plural(Math.round(diff / 86_400_000.0), "day")
    }
}

/** "12 going · 3 maybe · 2 can't go", omitting whatever is zero. */
fun rsvpSummary(event: GroupEvent): String {
    val parts = buildList {
        event.countOf(Rsvp.GOING).let { if (it > 0) add("$it going") }
        event.countOf(Rsvp.MAYBE).let { if (it > 0) add("$it maybe") }
        event.countOf(Rsvp.CANT).let { if (it > 0) add("$it can't go") }
    }
    return if (parts.isEmpty()) "No responses yet" else parts.joinToString(" · ")
}

fun rsvpLabel(status: String?): String = when (status) {
    Rsvp.GOING -> "Participating"
    Rsvp.MAYBE -> "Maybe"
    Rsvp.CANT -> "Not participating"
    else -> "No response"
}

// ─── Hand-offs: maps, calendar, share ──────────────────────────────────────

/** Open the event's location in whatever maps app the device has. */
fun openEventLocation(context: Context, event: GroupEvent): Boolean {
    val label = Uri.encode(event.locationName.ifBlank { "Event" })
    val uri = if (event.lat != null && event.lon != null) {
        Uri.parse("geo:${event.lat},${event.lon}?q=${event.lat},${event.lon}($label)")
    } else {
        val q = Uri.encode(listOf(event.locationName, event.locationAddress).filter { it.isNotBlank() }.joinToString(", "))
        if (q.isBlank()) return false else Uri.parse("geo:0,0?q=$q")
    }
    return runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)
}

/** Hand the event to the phone's calendar, filled in; the person confirms there. */
fun addEventToCalendar(context: Context, event: GroupEvent, groupName: String): Boolean {
    val end = event.endMs ?: (event.startMs + 60 * 60 * 1000L)
    val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
        putExtra(CalendarContract.Events.TITLE, event.title)
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.startMs)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
        putExtra(CalendarContract.Events.EVENT_LOCATION,
            listOf(event.locationName, event.locationAddress).filter { it.isNotBlank() }.joinToString(", "))
        putExtra(CalendarContract.Events.DESCRIPTION,
            listOf(event.description, "$groupName — Alline").filter { it.isNotBlank() }.joinToString("\n\n"))
        putExtra(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching { context.startActivity(intent); true }.getOrDefault(false)
}

fun eventDetailsText(event: GroupEvent, groupName: String): String = buildString {
    append(event.title).append('\n')
    append(eventDateLine(event.startMs)).append(" · ").append(eventTimeRange(event))
    val place = listOf(event.locationName, event.locationAddress).filter { it.isNotBlank() }.joinToString(", ")
    if (place.isNotBlank()) append("\n📍 ").append(place)
    if (event.description.isNotBlank()) append("\n\n").append(event.description)
    append("\n\n— ").append(groupName).append(" on Alline")
}

fun shareEvent(context: Context, event: GroupEvent, groupName: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, event.title)
        putExtra(Intent.EXTRA_TEXT, eventDetailsText(event, groupName))
    }
    runCatching { context.startActivity(Intent.createChooser(send, "Share event").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

// ─── Small shared pieces ───────────────────────────────────────────────────

@Composable
fun EventStateBadge(state: EventState, ink: Color, modifier: Modifier = Modifier) {
    val pulse = rememberInfiniteTransition(label = "badge")
    val ring by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1_600, easing = LinearEasing)), label = "ring")
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(ink.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (state == EventState.LIVE || state == EventState.SOON) {
            Box(modifier = Modifier.size(7.dp), contentAlignment = Alignment.Center) {
                if (state == EventState.LIVE) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .graphicsLayer { scaleX = 1f + ring * 1.6f; scaleY = 1f + ring * 1.6f; alpha = 1f - ring }
                            .clip(CircleShape)
                            .background(state.accent())
                    )
                }
                Box(Modifier.size(7.dp).clip(CircleShape).background(state.accent()))
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(state.label(), color = ink, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
    }
}

/** Overlapping initials for the people who said they're going. */
@Composable
fun EventFaces(users: List<String>, ink: Color, fill: Color, ring: Color, size: Dp = 24.dp, max: Int = 4) {
    if (users.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
        users.take(max).forEach { u ->
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(ring)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(fill),
                contentAlignment = Alignment.Center
            ) {
                Text(u.take(1).uppercase(), color = ink, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold)
            }
        }
        if (users.size > max) {
            Text("+${users.size - max}", color = ink.copy(alpha = 0.8f), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 10.dp))
        }
    }
}

/**
 * Going / Maybe / Can't go, with a thumb that slides to the answer. Tapping
 * the current answer clears it, so "no response" stays reachable.
 */
@Composable
fun RsvpSegmented(
    mine: String?,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    trackColor: Color,
    thumbColor: Color,
    ink: Color,
    selectedInk: Color,
    big: Boolean = false,
    counts: Map<String, Int> = emptyMap(),
    enabled: Boolean = true
) {
    val options = listOf(Rsvp.GOING, Rsvp.MAYBE, Rsvp.CANT)
    val idx = options.indexOf(mine)
    val gap = 4.dp
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (big) 18.dp else 16.dp))
            .background(trackColor)
            .padding(4.dp)
    ) {
        val segW = (maxWidth - gap * 2) / 3
        val x by animateDpAsState(
            targetValue = if (idx >= 0) (segW + gap) * idx else 0.dp,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
            label = "thumb"
        )
        val thumbAlpha by animateFloatAsState(if (idx >= 0) 1f else 0f, tween(180), label = "thumbA")
        Box(
            Modifier
                .offset(x = x)
                .width(segW)
                .height(if (big) 58.dp else 36.dp)
                .graphicsLayer { alpha = thumbAlpha }
                .clip(RoundedCornerShape(if (big) 14.dp else 12.dp))
                .background(thumbColor)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            options.forEachIndexed { i, st ->
                val on = i == idx
                val color by animateColorAsState(if (on) selectedInk else ink, tween(200), label = "segInk")
                val src = remember { MutableInteractionSource() }
                val pressed by src.collectIsPressedAsState()
                val scale by animateFloatAsState(if (pressed) 0.92f else 1f, spring(stiffness = 700f), label = "segPress")
                Column(
                    modifier = Modifier
                        .width(segW)
                        .height(if (big) 58.dp else 36.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(interactionSource = src, indication = null, enabled = enabled) { onPick(st) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (big) {
                        Icon(
                            when (st) { Rsvp.GOING -> AppIcons.Check; Rsvp.MAYBE -> AppIcons.Help; else -> AppIcons.Close },
                            null, tint = color, modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(rsvpLabel(st), color = color, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        val c = counts[st] ?: 0
                        Text(if (c > 0) c.toString() else " ", color = color.copy(alpha = 0.75f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when (st) { Rsvp.GOING -> AppIcons.Check; Rsvp.MAYBE -> AppIcons.Help; else -> AppIcons.Close },
                                null, tint = color, modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(rsvpLabel(st), color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

// ─── The card in the conversation ──────────────────────────────────────────

/**
 * The event as it appears in the message list — full-bleed and unmistakably
 * not a message bubble, because it is a shared object the group returns to.
 * People answer the host's own questions right on it, with the host's own
 * buttons (which can mean participating / maybe / not participating).
 */
@Composable
fun EventCard(
    event: GroupEvent,
    currentUser: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    onAnswer: ((EventQuestion, List<String>) -> Unit)? = null,
    preview: Boolean = false
) {
    val now = rememberEventClock(event)
    val state = event.stateAt(now)
    val look = EventAppearances.of(event.appearance)
    val dimmed = state.isOver
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !preview) 0.985f else 1f, spring(stiffness = 500f), label = "cardPress")
    val saturation by animateFloatAsState(if (dimmed) 0.35f else 1f, tween(300), label = "dim")

    Box(
        modifier = modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (dimmed) 0.86f else 1f }
            .clip(RoundedCornerShape(26.dp))
            .background(look.brush)
            .then(if (!preview) Modifier.clickable(interactionSource = src, indication = null, onClick = onOpen) else Modifier)
    ) {
        if (dimmed) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = (1f - saturation) * 0.35f)))

        Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EventStateBadge(state, look.ink)
                Spacer(Modifier.weight(1f))
                if (!preview) {
                    Icon(AppIcons.Schedule, null, tint = look.inkSoft, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Event", color = look.inkSoft, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                event.title.ifBlank { "Untitled event" },
                color = look.ink, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 27.sp,
                letterSpacing = (-0.4).sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textDecoration = if (state == EventState.CANCELLED) TextDecoration.LineThrough else null
            )
            Spacer(Modifier.height(6.dp))
            Text(
                eventDateLine(event.startMs) + " · " + eventTimeRange(event),
                color = look.inkSoft, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold
            )
            if (event.locationName.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AppIcons.LocationOn, null, tint = look.inkSoft, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(event.locationName, color = look.inkSoft, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!dimmed) {
                Spacer(Modifier.height(14.dp))
                AnimatedContent(
                    targetState = countdownText(event, now),
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.8f)) { it / 2 } + fadeIn(tween(220))) togetherWith
                            (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(160)))
                    },
                    label = "countdown"
                ) { text ->
                    Text(text, color = look.ink, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val going = event.usersWith(Rsvp.GOING)
                EventFaces(going, look.ink, look.ink.copy(alpha = 0.22f), look.ink.copy(alpha = 0.3f))
                if (going.isNotEmpty()) Spacer(Modifier.width(8.dp))
                Text(
                    rsvpSummary(event), color = look.inkSoft, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
            }
            // The host's questions, answered with the host's buttons. Two fit on
            // the card; the rest are on the event page.
            if (!dimmed && !preview && event.questions.isNotEmpty()) {
                for (q in event.questions.take(2)) {
                    Spacer(Modifier.height(14.dp))
                    CardQuestion(event, q, currentUser, look, enabled = onAnswer != null) { picks -> onAnswer?.invoke(q, picks) }
                }
                val more = event.questions.size - 2
                if (more > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (more == 1) "1 more question" else "$more more questions",
                        color = look.inkSoft, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpen).padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

/** One question on the card: its text, then the host's buttons as pills with how many picked each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardQuestion(event: GroupEvent, q: EventQuestion, currentUser: String, look: EventAppearance, enabled: Boolean, onPick: (List<String>) -> Unit) {
    val mine = event.answerOf(currentUser, q.id)
    val (who, _) = event.tally(q)
    val selectedBg = if (look.id == "minimal") AppTheme.accent else Color.White
    val selectedInk = if (look.id == "minimal") Color.White else Color(0xFF1C1C1E)
    Text(q.text, color = look.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (o in q.options) {
            val on = o.id in mine
            val count = who[o.id]?.size ?: 0
            val bg by animateColorAsState(if (on) selectedBg else look.ink.copy(alpha = 0.16f), tween(180), label = "optBg")
            val fg by animateColorAsState(if (on) selectedInk else look.ink, tween(180), label = "optFg")
            val src = remember { MutableInteractionSource() }
            val pressed by src.collectIsPressedAsState()
            val scale by animateFloatAsState(if (pressed) 0.93f else 1f, spring(dampingRatio = 0.5f, stiffness = 700f), label = "optPress")
            Row(
                modifier = Modifier
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(RoundedCornerShape(50))
                    .background(bg)
                    .clickable(interactionSource = src, indication = null, enabled = enabled) {
                        onPick(if (q.multi) { if (on) mine - o.id else mine + o.id } else { if (on) emptyList() else listOf(o.id) })
                    }
                    .padding(horizontal = 13.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (on) {
                    Icon(AppIcons.Check, null, tint = fg, modifier = Modifier.size(11.dp))
                    Spacer(Modifier.width(5.dp))
                }
                Text(o.label, color = fg, fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                if (count > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(count.toString(), color = fg.copy(alpha = 0.7f), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** A placeholder while the group's events are still loading. */
@Composable
private fun EventSkeletonCard(title: String) {
    val t = rememberInfiniteTransition(label = "skel")
    val a by t.animateFloat(0.45f, 0.9f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "skelA")
    Column(
        modifier = Modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(AppTheme.cardAlt)
            .padding(18.dp)
    ) {
        Text("EVENT", color = AppTheme.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        Spacer(Modifier.height(10.dp))
        Text(title, color = AppTheme.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth(0.8f).height(12.dp).graphicsLayer { alpha = a }.clip(RoundedCornerShape(6.dp)).background(AppTheme.divider))
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(0.5f).height(12.dp).graphicsLayer { alpha = a }.clip(RoundedCornerShape(6.dp)).background(AppTheme.divider))
    }
}

/** The event was deleted after its card was posted. */
@Composable
private fun EventGoneCard(title: String) {
    Row(
        modifier = Modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, AppTheme.divider, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(AppIcons.Schedule, null, tint = AppTheme.textSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, color = AppTheme.textSecondary, fontSize = 14.5.sp, fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.LineThrough, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("This event was removed", color = AppTheme.textSecondary, fontSize = 12.5.sp)
        }
    }
}

// ─── Wiring the card into the thread ───────────────────────────────────────

/**
 * How a message row reaches the event it refers to. An event message carries
 * only `[EVENT]<id>|<title>`; the row resolves it against the group's live
 * list, so an RSVP or an edit updates the card where it sits.
 */
class EventLookup(
    val find: (String) -> GroupEvent?,
    val open: (String) -> Unit,
    /** Answer one of the event's questions right on the card. */
    val answer: (String, EventQuestion, List<String>) -> Unit = { _, _, _ -> },
    /** True once the group's full event list has loaded (so "missing" means removed). */
    val loaded: Boolean = true
)

val LocalEventLookup = androidx.compose.runtime.compositionLocalOf<EventLookup?> { null }

/** Does picking this question's buttons say whether someone is coming? */
val EventQuestion.carriesMeaning: Boolean get() = options.any { it.status != null }

/**
 * The RSVP an answer implies — the server's rule: the strongest meaning among
 * the picked buttons (going, then maybe, then can't go), or none.
 */
fun EventQuestion.impliedRsvp(picks: List<String>): String? {
    val said = options.filter { it.id in picks }.mapNotNull { it.status }
    return listOf(Rsvp.GOING, Rsvp.MAYBE, Rsvp.CANT).firstOrNull { it in said }
}

/**
 * The event after [user] answers [q] with [picks] — the answer, and the RSVP
 * when the buttons carry meanings — so the screen can show it before the
 * server confirms.
 */
fun GroupEvent.withAnswer(user: String, q: EventQuestion, picks: List<String>): GroupEvent {
    val me = user.lowercase()
    val mine = (answers[me] ?: emptyMap()).toMutableMap().also { if (picks.isEmpty()) it.remove(q.id) else it[q.id] = picks }
    val all = answers.toMutableMap().also { if (mine.isEmpty()) it.remove(me) else it[me] = mine }
    if (!q.carriesMeaning) return copy(answers = all)
    val st = q.impliedRsvp(picks)
    return copy(answers = all, rsvp = rsvp.toMutableMap().also { if (st == null) it.remove(me) else it[me] = st })
}

/** The `[EVENT]<id>|<title>` marker's id, or null if this is not one. */
fun eventIdOf(text: String): String? {
    if (!text.startsWith("[EVENT]")) return null
    return text.removePrefix("[EVENT]").substringBefore('|').ifBlank { null }
}

fun eventTitleOf(text: String): String = text.substringAfter('|', "Event").ifBlank { "Event" }

/** The card for an `[EVENT]` message. False when this row isn't an event (so the caller draws a bubble). */
@Composable
fun EventMessageCard(msg: ChatMessage, currentUser: String): Boolean {
    val id = eventIdOf(msg.text) ?: return false
    val lookup = LocalEventLookup.current ?: return false
    EventFormat.refresh(LocalContext.current)
    val event = lookup.find(id)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        when {
            event != null -> EventCard(
                event = event,
                currentUser = currentUser,
                onOpen = { lookup.open(id) },
                onAnswer = { q, picks -> lookup.answer(id, q, picks) }
            )
            lookup.loaded -> EventGoneCard(eventTitleOf(msg.text))
            else -> EventSkeletonCard(eventTitleOf(msg.text))
        }
    }
    return true
}
