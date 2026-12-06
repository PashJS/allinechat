package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.components.GlassToggle

/**
 * Chat Settings → Footer: which tabs the footer shows, in what order, and
 * which one the app opens on.
 *
 * Tabs keep their fixed ids (0 Chats, 1 Contacts, 2 Discover, 3 Settings,
 * 4 You) — the rest of HomeScreen tracks the selected tab by id — and this
 * only decides where each id sits in the footer and whether it's there.
 * Settings can't be hidden: it is the only way back to this page.
 */
object FooterSettings {
    const val CHATS = 0
    const val CONTACTS = 1
    const val DISCOVER = 2
    const val SETTINGS = 3
    const val YOU = 4
    private val DEFAULT_ORDER = listOf(CHATS, CONTACTS, DISCOVER, SETTINGS, YOU)

    private var prefs: SharedPreferences? = null

    /** Every tab, in footer order (hidden ones included, so they keep their place). */
    var order by mutableStateOf(DEFAULT_ORDER); private set
    var hidden by mutableStateOf(emptySet<Int>()); private set
    private var startChoice by mutableIntStateOf(CHATS)

    /** The tabs the footer shows, left to right. */
    val visible: List<Int> get() = order.filter { it !in hidden }

    /** The tab the app opens on: the chosen one, or the first shown if it's hidden. */
    val startTab: Int get() = if (startChoice in visible) startChoice else visible.first()

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("footer_settings", Context.MODE_PRIVATE)
        prefs = p
        val saved = p.getString("order", null)?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
        // Only a complete, valid permutation is trusted; anything else is the default.
        if (saved != null && saved.sorted() == DEFAULT_ORDER) order = saved
        hidden = p.getString("hidden", "")!!.split(',').mapNotNull { it.trim().toIntOrNull() }
            .filter { it in DEFAULT_ORDER && it != SETTINGS }.toSet()
        startChoice = p.getInt("start", CHATS).takeIf { it in DEFAULT_ORDER } ?: CHATS
    }

    fun move(tab: Int, by: Int) {
        val i = order.indexOf(tab)
        val j = i + by
        if (i < 0 || j !in order.indices) return
        order = order.toMutableList().apply { add(j, removeAt(i)) }
        save()
    }

    fun setShown(tab: Int, shown: Boolean) {
        if (tab == SETTINGS) return
        hidden = if (shown) hidden - tab else hidden + tab
        save()
    }

    fun setStart(tab: Int) {
        if (tab !in visible) return
        startChoice = tab
        save()
    }

    fun reset() {
        order = DEFAULT_ORDER
        hidden = emptySet()
        startChoice = CHATS
        save()
    }

    val isDefault: Boolean get() = order == DEFAULT_ORDER && hidden.isEmpty() && startChoice == CHATS

    private fun save() {
        prefs?.edit()
            ?.putString("order", order.joinToString(","))
            ?.putString("hidden", hidden.joinToString(","))
            ?.putInt("start", startChoice)
            ?.apply()
    }
}

/** The footer's own label for a tab. */
@Composable
fun footerTabLabel(tab: Int): String = when (tab) {
    FooterSettings.CHATS -> stringResource(R.string.tab_chats)
    FooterSettings.CONTACTS -> stringResource(R.string.tab_contacts)
    FooterSettings.DISCOVER -> stringResource(R.string.tab_discover)
    FooterSettings.SETTINGS -> stringResource(R.string.tab_settings)
    else -> stringResource(R.string.tab_you)
}

private fun footerTabIcon(tab: Int): ImageVector = when (tab) {
    FooterSettings.CHATS -> AppIcons.ChatsTab
    FooterSettings.CONTACTS -> AppIcons.ContactsTab
    FooterSettings.DISCOVER -> AppIcons.Globe
    FooterSettings.SETTINGS -> AppIcons.SettingsTab
    else -> SFIcons.PersonCropCircle
}

@Composable
fun FooterSettingsScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop) {
    val order = FooterSettings.order
    val hidden = FooterSettings.hidden
    val visible = FooterSettings.visible
    val start = FooterSettings.startTab

    SparksPage("Footer", onBack, masterBackdrop) {
        SectionLabel("TABS")
        Card {
            order.forEachIndexed { i, tab ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp), thickness = 0.5.dp, color = AppTheme.textPrimary.copy(0.08f))
                val shown = tab !in hidden
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        footerTabIcon(tab), contentDescription = null,
                        tint = if (shown) AppTheme.accent else AppTheme.textPrimary.copy(0.35f),
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            footerTabLabel(tab), fontSize = 16.sp, fontWeight = FontWeight.Medium,
                            color = AppTheme.textPrimary.copy(if (shown) 1f else 0.45f)
                        )
                        if (tab == FooterSettings.SETTINGS) {
                            Text(
                                "Always shown, so you can get back here",
                                fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.45f)
                            )
                        }
                    }
                    MoveButton(SFIcons.ChevronUp, "Move ${footerTabLabel(tab)} left", enabled = i > 0) {
                        FooterSettings.move(tab, -1)
                    }
                    MoveButton(SFIcons.ChevronDown, "Move ${footerTabLabel(tab)} right", enabled = i < order.lastIndex) {
                        FooterSettings.move(tab, 1)
                    }
                    Spacer(Modifier.width(6.dp))
                    GlassToggle(
                        checked = shown,
                        onCheckedChange = { FooterSettings.setShown(tab, it) },
                        backdrop = masterBackdrop,
                        accent = AppTheme.accent,
                        enabled = tab != FooterSettings.SETTINGS
                    )
                }
            }
        }
        Text(
            "Top to bottom is left to right in the footer.",
            fontSize = 12.5.sp, color = AppTheme.textPrimary.copy(0.45f),
            modifier = Modifier.padding(start = 8.dp, top = 8.dp)
        )

        SectionLabel("OPEN ON START")
        Card {
            visible.forEachIndexed { i, tab ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp), thickness = 0.5.dp, color = AppTheme.textPrimary.copy(0.08f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { FooterSettings.setStart(tab) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(footerTabIcon(tab), contentDescription = null, tint = AppTheme.accent, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(footerTabLabel(tab), fontSize = 16.sp, fontWeight = FontWeight.Medium,
                        color = AppTheme.textPrimary, modifier = Modifier.weight(1f))
                    if (tab == start) {
                        Icon(AppIcons.Check, contentDescription = "Selected", tint = AppTheme.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        if (!FooterSettings.isDefault) {
            Spacer(Modifier.height(26.dp))
            Card {
                Text(
                    "Reset to default",
                    fontSize = 16.sp, fontWeight = FontWeight.Medium, color = AppTheme.accent,
                    modifier = Modifier.fillMaxWidth().clickable { FooterSettings.reset() }.padding(16.dp)
                )
            }
        }
    }
}

@Composable
private fun MoveButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.25f),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = label, tint = AppTheme.textPrimary.copy(0.7f), modifier = Modifier.size(16.dp))
    }
}

// The same section label and card the other settings sub-pages draw (Sparks.kt).
@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary.copy(0.4f),
        letterSpacing = 0.6.sp, modifier = Modifier.padding(start = 8.dp, top = 26.dp, bottom = 8.dp))
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).background(AppTheme.card), content = content)
}
