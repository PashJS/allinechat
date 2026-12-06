package com.alline.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.alline.liquidglass.GlassBackdrop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Your status — the web's "your status" (home.js openStatusMenu): Default
 * (online), Offline (you appear offline to everyone), Do Not Disturb, Sleep,
 * or one of up to 12 custom statuses with their own icon and colours. Stored
 * on the server (POST /me/status), so every device and the web agree; other
 * devices hear changes through the `status_changed` socket event.
 *
 * Custom icons are named exactly as the web names them (starFill, moonZzz…)
 * so a status made on one platform draws the same glyph on the other.
 */
data class UserStatus(
    val kind: String,
    val text: String = "",
    val icon: String = "",
    val iconColor: String? = null,
    val textColor: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("kind", kind).apply {
        if (kind == "custom") {
            put("text", text); put("icon", icon)
            iconColor?.let { put("iconColor", it) }
            textColor?.let { put("textColor", it) }
        }
    }

    companion object {
        val Online = UserStatus("online")

        fun fromJson(o: JSONObject?): UserStatus {
            val kind = o?.optString("kind").orEmpty()
            return when (kind) {
                "online", "offline", "dnd", "sleep" -> UserStatus(kind)
                "custom" -> UserStatus(
                    "custom",
                    text = o!!.optString("text"),
                    icon = o.optString("icon"),
                    iconColor = o.optString("iconColor").takeIf { HEX.matches(it) },
                    textColor = o.optString("textColor").takeIf { HEX.matches(it) },
                )
                else -> Online
            }
        }

        private val HEX = Regex("^#[0-9a-fA-F]{6}$")
    }
}

object MyStatus {
    var current by mutableStateOf(UserStatus.Online)
        private set
    /** Your saved custom statuses, in the order you made them. */
    val saved = mutableStateListOf<UserStatus>()

    const val MAX_SAVED = 12

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The server's {status, statuses}, from /me, the socket or a save. */
    fun applyRemote(o: JSONObject) {
        if (o.has("status")) current = UserStatus.fromJson(o.optJSONObject("status"))
        val list = o.optJSONArray("statuses") ?: return
        saved.clear()
        for (i in 0 until list.length()) {
            val s = UserStatus.fromJson(list.optJSONObject(i))
            if (s.kind == "custom") saved += s
        }
    }

    suspend fun load() {
        NetworkModule.getMyStatus()?.let { applyRemote(it) }
    }

    /** Switch to [status]; optimistic, put back (with a toast) if the server says no. */
    fun choose(context: android.content.Context, status: UserStatus) = save(context, status, null)

    fun addAndChoose(context: android.content.Context, status: UserStatus) {
        if (saved.size >= MAX_SAVED) return
        save(context, status, saved.toList() + status)
    }

    fun remove(context: android.content.Context, status: UserStatus) {
        val list = saved.filterNot { it.text == status.text && it.icon == status.icon }
        // Deleting the one you're wearing puts you back on Default.
        val wearing = current.kind == "custom" && current.text == status.text
        save(context, if (wearing) UserStatus.Online else current, list)
    }

    private fun save(context: android.content.Context, status: UserStatus, list: List<UserStatus>?) {
        val before = current
        val beforeList = saved.toList()
        current = status
        if (list != null) { saved.clear(); saved += list }
        scope.launch {
            val r = NetworkModule.setMyStatus(
                status.toJson(),
                list?.let { l -> JSONArray().apply { l.forEach { put(it.toJson()) } } }
            )
            if (r != null) applyRemote(r) else {
                current = before
                saved.clear(); saved += beforeList
                android.widget.Toast.makeText(context, "Couldn't change your status", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** The custom icons on offer — the web's STATUS_ICONS, in the same order. */
val STATUS_ICONS: List<Pair<String, ImageVector>> by lazy {
    listOf(
        "starFill" to SFIcons.StarFill, "heartFill" to SFIcons.HeartFill, "boltFill" to SFIcons.BoltFill,
        "sparkles" to SFIcons.Sparkles, "faceSmiling" to SFIcons.FaceSmiling, "houseFill" to SFIcons.HouseFill,
        "phoneFill" to SFIcons.PhoneFill, "videoFill" to SFIcons.VideoFill, "micFill" to SFIcons.MicFill,
        "headphones" to SFIcons.Headphones, "musicNote" to SFIcons.MusicNote, "film" to SFIcons.Film,
        "cameraFill" to SFIcons.CameraFill, "paintpaletteFill" to SFIcons.PaintpaletteFill, "pencil" to SFIcons.Pencil,
        "wrench" to SFIcons.Wrench, "folderFill" to SFIcons.FolderFill, "envelopeFill" to SFIcons.EnvelopeFill,
        "bubbleLeftFill" to SFIcons.BubbleLeftFill, "megaphoneFill" to SFIcons.MegaphoneFill,
        "paperplaneFill" to SFIcons.PaperplaneFill, "location" to SFIcons.Location, "globe" to SFIcons.Globe,
        "clock" to SFIcons.Clock, "timer" to SFIcons.Timer, "giftFill" to SFIcons.GiftFill, "flag" to SFIcons.Flag,
        "pinFill" to SFIcons.PinFill, "bookmarkFill" to SFIcons.BookmarkFill, "handRaisedFill" to SFIcons.HandRaisedFill,
        "lockFill" to SFIcons.LockFill, "shieldFill" to SFIcons.ShieldFill, "eyeFill" to SFIcons.EyeFill,
        "moonZzz" to SFIcons.MoonZzz, "nosign" to SFIcons.Nosign,
    )
}

private fun statusIcon(name: String): ImageVector? = STATUS_ICONS.firstOrNull { it.first == name }?.second

private fun hexColor(hex: String?): Color? =
    hex?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }

private val StatusGreen = Color(0xFF34C759)
private val StatusRed = Color(0xFFFF3B30)
private val StatusIndigo = Color(0xFF7D7AFF)

/** The colours the editor offers — the system palette. Null (first) = automatic. */
private val STATUS_COLORS = listOf(
    null, "#FF3B30", "#FF9500", "#FFCC00", "#34C759", "#00C7BE", "#32ADE6",
    "#007AFF", "#5856D6", "#AF52DE", "#FF2D55", "#A2845E", "#8E8E93",
)

// ── The button ───────────────────────────────────────────────────────────────

/**
 * The person-with-a-dot glyph: a circle with a notch cut from its lower right,
 * where the status mark sits. Only the circle is in the vector; the mark is
 * drawn over the notch in its own colour (see [PresenceButton]).
 */
val StatusGlyph: ImageVector by lazy {
    ImageVector.Builder("StatusGlyph", 24.dp, 24.dp, 110f, 110f).apply {
        addPath(
            pathData = addPathNodes(
                "M59.076 93.796C48.9791 96.3042 38.3384 95.4354 28.7822 91.3224C19.2259 87.2095 11.2803 80.0789 6.1611 71.0217" +
                    "C1.0419 61.9645 -0.968945 51.4795 0.436224 41.1711C1.84139 30.8626 6.58519 21.2984 13.9418 13.9418" +
                    "C21.2984 6.58519 30.8626 1.84139 41.1711 0.436224C51.4795 -0.968945 61.9645 1.0419 71.0217 6.1611" +
                    "C80.0789 11.2803 87.2095 19.2259 91.3224 28.7822C95.4354 38.3384 96.3042 48.9791 93.796 59.076" +
                    "C89.0841 58.426 84.2857 58.8761 79.7769 60.3911C75.2681 61.9061 71.1715 64.4448 67.8082 67.8082" +
                    "C64.4448 71.1715 61.9061 75.2681 60.3911 79.7769C58.8761 84.2857 58.426 89.0841 59.076 93.796Z"
            ),
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
        )
    }.build()
}

// Where the notch's dot sits in the 110-unit glyph: centre 89.6, radius 19.6.
private const val MARK_CENTRE = 89.596f / 110f - 0.5f   // offset from the glyph's centre, × glyph size
private const val MARK_DIAMETER = 2f * 19.6f / 110f      // × glyph size

/** A small dot for the menu rows (tinted per row). */
private val StatusDotIcon: ImageVector by lazy {
    ImageVector.Builder("StatusDot", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = addPathNodes("M12 6.5A5.5 5.5 0 1 1 12 17.5A5.5 5.5 0 1 1 12 6.5Z"),
            fill = SolidColor(Color.Black),
        )
    }.build()
}

/** What sits in the notch: green, white, the DND / sleep symbol, or your icon. */
@Composable
fun StatusMark(status: UserStatus, dot: Dp, modifier: Modifier = Modifier) {
    when (status.kind) {
        "online" -> Box(modifier.size(dot).background(StatusGreen, CircleShape))
        "offline" -> Box(
            modifier
                .size(dot)
                // White, as asked; in light mode a hairline keeps it from vanishing into the glass.
                .then(if (AppTheme.dark) Modifier else Modifier.border(1.dp, AppTheme.textPrimary.copy(alpha = 0.35f), CircleShape))
                .background(Color.White, CircleShape)
        )
        else -> {
            val (icon, tint) = when (status.kind) {
                "dnd" -> SFIcons.MinusCircleFill to StatusRed
                "sleep" -> SFIcons.MoonFill to StatusIndigo
                else -> (statusIcon(status.icon) ?: StatusDotIcon) to (hexColor(status.iconColor) ?: AppTheme.textPrimary)
            }
            // The glyphs carry padding (ink ≈ 70% of the box), so draw a touch larger.
            Icon(icon, null, modifier.size(dot * 1.5f), tint = tint)
        }
    }
}

/**
 * The home screen's status button, beside search: the glyph with your status
 * in its notch. Tap it for the glass menu (as every ⋯ menu opens); pick a
 * status, add one, or edit your saved ones.
 */
@Composable
fun PresenceButton(backdrop: GlassBackdrop, size: Dp = 46.dp, iconSize: Dp = 20.dp) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { MyStatus.load() }

    val options = buildList {
        add(AppDropdownOption("Default", StatusDotIcon, iconColor = StatusGreen) { MyStatus.choose(context, UserStatus("online")) })
        add(AppDropdownOption("Offline", SFIcons.EyeSlash) { MyStatus.choose(context, UserStatus("offline")) })
        add(AppDropdownOption("Do Not Disturb", SFIcons.MinusCircleFill, iconColor = StatusRed) { MyStatus.choose(context, UserStatus("dnd")) })
        add(AppDropdownOption("Sleep", SFIcons.MoonFill, iconColor = StatusIndigo) { MyStatus.choose(context, UserStatus("sleep")) })
        MyStatus.saved.forEach { s ->
            add(
                AppDropdownOption(
                    s.text, statusIcon(s.icon) ?: StatusDotIcon,
                    iconColor = hexColor(s.iconColor), labelColor = hexColor(s.textColor),
                ) { MyStatus.choose(context, s) }
            )
        }
        if (MyStatus.saved.size < MyStatus.MAX_SAVED) add(AppDropdownOption("Add", AppIcons.Add) { adding = true })
        if (MyStatus.saved.isNotEmpty()) add(AppDropdownOption("Edit statuses", SFIcons.Pencil) { editing = true })
    }

    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        AppDropdown(
            backdrop = backdrop,
            options = options,
            icon = StatusGlyph,
            size = size,
            iconSize = iconSize,
            onOpenStateChange = { open = it },
            contentDescription = "Your status",
        )
        // The mark over the glyph's notch. Not clickable, so taps reach the button;
        // it fades with the button's own symbol as the menu grows out of it.
        val shown = if (com.alline.liquidglass.GlassMaterial.flat) iconSize * 1.18f else iconSize
        val markAlpha by animateFloatAsState(if (open) 0f else 1f, label = "statusMark")
        Box(
            Modifier
                .offset(shown * MARK_CENTRE, shown * MARK_CENTRE)
                .graphicsLayer { alpha = markAlpha },
            contentAlignment = Alignment.Center,
        ) {
            StatusMark(MyStatus.current, shown * MARK_DIAMETER)
        }
    }

    if (adding) StatusEditorDialog(
        onDismiss = { adding = false },
        onAdd = { s -> adding = false; MyStatus.addAndChoose(context, s) },
    )
    if (editing) EditStatusesDialog(onDismiss = { editing = false })
}

// ── New status ───────────────────────────────────────────────────────────────

/**
 * The web's "New status" editor: the pill people will see (your photo, your
 * name and the status line, where you type it), the icon to wear, and the
 * icon's and the text's colours.
 */
@Composable
private fun StatusEditorDialog(onDismiss: () -> Unit, onAdd: (UserStatus) -> Unit) {
    var text by remember { mutableStateOf("") }
    var icon by remember { mutableStateOf(STATUS_ICONS.first().first) }
    var iconColor by remember { mutableStateOf<String?>(null) }
    var textColor by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    val ink = AppTheme.textPrimary
    val shownIcon = hexColor(iconColor) ?: ink
    val shownText = hexColor(textColor) ?: ink

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(AppTheme.card)
                .padding(20.dp)
        ) {
            Text("New status", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = ink)
            Spacer(Modifier.height(16.dp))

            // The pill, as it will look at the top of a chat.
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(30.dp))
                    .background(AppTheme.cardAlt)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val me = MyProfileState.name ?: ""
                LiquidAvatar(name = me, avatarUrl = MyProfileState.avatar, modifier = Modifier.size(44.dp), fontSize = 17.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(me, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(if (picking) ink.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable { picking = !picking },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(statusIcon(icon) ?: StatusDotIcon, "Choose icon", Modifier.size(20.dp), tint = shownIcon)
                        }
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.weight(1f)) {
                            if (text.isEmpty()) Text("Your status", fontSize = 14.sp, color = ink.copy(alpha = 0.4f))
                            BasicTextField(
                                value = text,
                                onValueChange = { text = it.replace("\n", "").take(32) },
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 14.sp, color = shownText),
                                cursorBrush = SolidColor(AppTheme.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // The icons, opened from the one in the pill.
            if (picking) {
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    STATUS_ICONS.chunked(7).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { (name, vec) ->
                                Box(
                                    Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(if (name == icon) AppTheme.accent.copy(alpha = 0.16f) else Color.Transparent)
                                        .clickable { icon = name; picking = false },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(vec, name, Modifier.size(22.dp), tint = if (name == icon) AppTheme.accent else ink.copy(alpha = 0.8f))
                                }
                            }
                            repeat(7 - row.size) { Spacer(Modifier.size(38.dp)) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            ColorRow("Icon colour", iconColor) { iconColor = it }
            Spacer(Modifier.height(12.dp))
            ColorRow("Text colour", textColor) { textColor = it }

            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Cancel", fontSize = 16.sp, color = ink.copy(alpha = 0.7f),
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onDismiss).padding(horizontal = 16.dp, vertical = 10.dp)
                )
                Spacer(Modifier.width(6.dp))
                val ready = text.isNotBlank()
                Text(
                    "Add", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = if (ready) Color.White else Color.White.copy(alpha = 0.6f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (ready) AppTheme.accent else AppTheme.accent.copy(alpha = 0.4f))
                        .clickable(enabled = ready) {
                            onAdd(UserStatus("custom", text.trim(), icon, iconColor, textColor))
                        }
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                )
            }
        }
    }
}

/** A label over a row of swatches; the first ("auto") follows the theme. */
@Composable
private fun ColorRow(label: String, value: String?, onPick: (String?) -> Unit) {
    val ink = AppTheme.textPrimary
    Column {
        Text(label, fontSize = 13.sp, color = ink.copy(alpha = 0.55f))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            STATUS_COLORS.forEach { hex ->
                val selected = hex == value
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .border(if (selected) 2.5.dp else 0.dp, if (selected) AppTheme.accent else Color.Transparent, CircleShape)
                        .padding(if (selected) 4.dp else 0.dp)
                        .clip(CircleShape)
                        .background(hexColor(hex) ?: ink.copy(alpha = 0.12f))
                        .clickable { onPick(hex) },
                    contentAlignment = Alignment.Center,
                ) {
                    // "Auto": no colour of its own, so it says what it is.
                    if (hex == null) Text("A", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink.copy(alpha = 0.7f))
                }
            }
        }
    }
}

// ── Edit statuses ────────────────────────────────────────────────────────────

/** Your saved statuses, each with a remove button (the web's × on each row). */
@Composable
private fun EditStatusesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val ink = AppTheme.textPrimary
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(AppTheme.card)
                .padding(20.dp)
        ) {
            Text("Your statuses", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = ink)
            Spacer(Modifier.height(12.dp))
            if (MyStatus.saved.isEmpty()) {
                Text("No custom statuses.", fontSize = 14.sp, color = ink.copy(alpha = 0.55f))
            }
            MyStatus.saved.toList().forEach { s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(statusIcon(s.icon) ?: StatusDotIcon, null, Modifier.size(22.dp), tint = hexColor(s.iconColor) ?: ink)
                    Spacer(Modifier.width(12.dp))
                    Text(s.text, fontSize = 16.sp, color = hexColor(s.textColor) ?: ink, modifier = Modifier.weight(1f), maxLines = 1)
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).clickable { MyStatus.remove(context, s) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(SFIcons.Xmark, "Remove ${s.text}", Modifier.size(16.dp), tint = ink.copy(alpha = 0.6f))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Done", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.accent,
                modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(20.dp)).clickable(onClick = onDismiss)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
    }
}

// ── Other people's statuses ──────────────────────────────────────────────────

/**
 * What other people have set, by username — fed by /presence (as a chat
 * opens) and the app-wide `presence_update` listener, read by the chat
 * header. Only the ones worth showing: Do Not Disturb, Sleep and custom
 * statuses; anything else is plain online / last seen.
 */
object PeerStatuses {
    private val map = androidx.compose.runtime.mutableStateMapOf<String, UserStatus>()

    fun of(username: String): UserStatus? = map[username.lowercase()]

    /** From any thread; [status] is the server's object, or null for none. */
    fun set(username: String, status: JSONObject?) {
        val key = username.lowercase()
        val s = status?.let { UserStatus.fromJson(it) }?.takeIf { it.kind == "dnd" || it.kind == "sleep" || it.kind == "custom" }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (s == null) map.remove(key) else map[key] = s
        }
    }
}

/**
 * Their status as one line, where "Online" goes: the symbol in its colour and
 * the words — "Do Not Disturb", "Sleep", or their own text in its colour.
 */
@Composable
fun PeerStatusLine(status: UserStatus, fontSize: androidx.compose.ui.unit.TextUnit = 11.sp) {
    val muted = AppTheme.textPrimary.copy(alpha = 0.6f)
    val (icon, iconTint, label, labelColor) = when (status.kind) {
        "dnd" -> StatusLook(SFIcons.MinusCircleFill, StatusRed, "Do Not Disturb", muted)
        "sleep" -> StatusLook(SFIcons.MoonFill, StatusIndigo, "Sleep", muted)
        else -> StatusLook(
            statusIcon(status.icon), hexColor(status.iconColor) ?: muted,
            status.text, hexColor(status.textColor) ?: muted,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(with(androidx.compose.ui.platform.LocalDensity.current) { (fontSize * 1.45f).toDp() }), tint = iconTint)
            Spacer(Modifier.width(2.dp))
        }
        Text(
            label, color = labelColor, fontSize = fontSize, fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.1).sp, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

private data class StatusLook(val icon: ImageVector?, val iconTint: Color, val label: String, val labelColor: Color)

/**
 * Their status on their photo, where the green online dot goes: the symbol on
 * a disc of the page colour, so it reads as cut out of the avatar like the dot.
 */
@Composable
fun PeerStatusBadge(status: UserStatus, modifier: Modifier = Modifier, size: Dp = 19.dp) {
    val (icon, tint) = when (status.kind) {
        "dnd" -> SFIcons.MinusCircleFill to StatusRed
        "sleep" -> SFIcons.MoonFill to StatusIndigo
        else -> (statusIcon(status.icon) ?: StatusDotIcon) to (hexColor(status.iconColor) ?: AppTheme.textPrimary)
    }
    Box(
        modifier.size(size).clip(CircleShape).background(AppTheme.card),
        contentAlignment = Alignment.Center,
    ) {
        // The glyphs carry their own margin, which doubles as the cut-out ring.
        Icon(icon, null, Modifier.size(size), tint = tint)
    }
}
