package com.alline.chat

import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import com.kyant.shapes.Capsule
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassSearchField
import com.alline.liquidglass.components.GlassToggle
import com.alline.liquidglass.components.GlassSlider
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState

// ═════════════════════════════════════════════════════════════════════
// Settings sub-pages
//
// A single declarative model drives every settings detail page. A page
// is a list of [SettingSection]s, each holding [SettingControl]s
// (toggles, nav rows, sliders, info, paragraphs). [SettingsDetailScreen]
// renders any route from this model with:
//   • a liquid-glass back button + large title header
//   • white rounded cards per section
//   • Kyant liquid-glass toggles ([LiquidToggle]) and sliders
//     ([LiquidSlider]) — the real glass controls, not Material switches
//   • a liquid-glass chevron chip on nav rows
//   • a liquid-glass search bar pinned to the bottom that filters the
//     page's controls live and follows the user as the list scrolls
//
// The page transition + footer hiding is handled by the caller
// (HomeScreen's Settings tab AnimatedContent).
// ═════════════════════════════════════════════════════════════════════

sealed interface SettingControl {
    val title: String

    data class Toggle(
        override val title: String,
        val subtitle: String? = null,
        val default: Boolean = false,
        val accent: Color = Color(0xFF34C759),
        // Renders the subtitle in red — for "unrecommended" / risky toggles.
        val warning: Boolean = false
    ) : SettingControl

    data class Nav(
        override val title: String,
        val subtitle: String? = null,
        val value: String? = null,
        // Renders the title in the Alline Plus gradient with a slow shimmer, so
        // Plus-only entries read as premium rather than as one more grey row.
        val glow: Boolean = false,
        // A chevron promises "this opens another page". Rows that perform an
        // action in place (Clear Cache, Reset statistics) set this false so the
        // affordance never lies about what a tap does.
        val chevron: Boolean = true,
        // Draws the label in the user's accent colour — for rows that ADD
        // something rather than navigate somewhere ("+ Add a child account").
        val accent: Boolean = false
    ) : SettingControl

    data class Slider(
        override val title: String,
        val default: Float,
        val range: ClosedFloatingPointRange<Float>,
        val suffix: String = ""
    ) : SettingControl

    data class Info(
        override val title: String,
        val value: String
    ) : SettingControl

    data class Paragraph(
        override val title: String,
        val body: String
    ) : SettingControl

    /**
     * One option of a pick-one list, drawn with a checkmark when [selected].
     * [soon] options are shown as coming — dimmed, tagged, not choosable — so
     * the list never offers something that does not exist yet.
     */
    data class Choice(
        override val title: String,
        val subtitle: String? = null,
        val selected: Boolean = false,
        val soon: Boolean = false
    ) : SettingControl

    /** A block the model can't express (a live preview); [title] is for search. */
    data class Custom(
        override val title: String,
        val content: @Composable () -> Unit
    ) : SettingControl
}

data class SettingSection(val header: String?, val controls: List<SettingControl>)

private const val PAGE_BG = 0xFFF0F0F3

@Composable
fun SettingsDetailScreen(
    route: String,
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    // Optional: override specific toggles' initial values (e.g. a group's real
    // mute / permission state) and observe changes to persist them. Keyed by
    // the control's title. Backward-compatible — the app's settings pages pass
    // nothing and stay purely local/cosmetic.
    seedToggles: Map<String, Boolean> = emptyMap(),
    onToggleChanged: (String, Boolean) -> Unit = { _, _ -> },
    // Same idea for sliders (e.g. the Chat page's "Message text size") and for
    // making nav rows actionable + showing live trailing values.
    seedSliders: Map<String, Float> = emptyMap(),
    onSliderChanged: (String, Float) -> Unit = { _, _ -> },
    onNavClick: (String) -> Unit = {},
    valueOverrides: Map<String, String> = emptyMap()
) {
    val (title, sections) = remember(route) { settingsPageContent(route) }

    // Live state, seeded once per page from each control's default, then
    // overridden by any caller-provided real values.
    val toggleState = remember(route) {
        mutableStateMapOf<String, Boolean>().apply {
            sections.flatMap { it.controls }.filterIsInstance<SettingControl.Toggle>()
                .forEach { put(it.title, it.default) }
            seedToggles.forEach { (k, v) -> put(k, v) }
        }
    }
    val sliderState = remember(route) {
        mutableStateMapOf<String, Float>().apply {
            sections.flatMap { it.controls }.filterIsInstance<SettingControl.Slider>()
                .forEach { put(it.title, it.default) }
            seedSliders.forEach { (k, v) -> put(k, v) }
        }
    }

    // A value changed from outside the slider (e.g. "Reset glass to default")
    // is pushed back into the sliders, keyed on the values themselves.
    LaunchedEffect(seedSliders.toList()) {
        seedSliders.forEach { (k, v) -> if (sliderState[k] != v) sliderState[k] = v }
    }

    var query by remember(route) { mutableStateOf("") }
    val q = query.trim()

    val scroll = rememberScrollState()

    // Capture the scrolling content into its own layer so the chrome
    // (search bar + header chevron) can actually refract it. The chrome
    // samples ONLY this layer — same pattern as ChatScreen's
    // chatContentBackdrop. Do NOT combine with masterBackdrop: this chrome
    // is itself inside the master capture layer, so sampling master from
    // within master is a render-tree cycle → native stack-overflow crash.
    val contentBackdrop = rememberGlassBackdrop()
    val glassBackdrop = contentBackdrop

    // Search keeps the section grouping: each section is filtered to its
    // matching controls (title match, or body match for paragraphs) and
    // sections with no matches drop out, so results stay organized.
    // Search has to match the TRANSLATED text, not the English key the control
    // is declared with — otherwise typing a Russian word finds nothing on a
    // Russian screen. Both are matched so an English query still works too.
    val labelCtx = LocalContext.current
    val displaySections: List<SettingSection> = remember(q, sections, labelCtx) {
        if (q.isEmpty()) sections
        else sections.mapNotNull { section ->
            val matched = section.controls.filter { c ->
                c.title.contains(q, ignoreCase = true) ||
                    SettingsLabels.tr(labelCtx, c.title).contains(q, ignoreCase = true) ||
                    (c is SettingControl.Paragraph &&
                        (c.body.contains(q, ignoreCase = true) ||
                            SettingsLabels.tr(labelCtx, c.body).contains(q, ignoreCase = true)))
            }
            if (matched.isEmpty()) null else section.copy(controls = matched)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(scroll)
                // Top padding clears the pinned header overlay below.
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 150.dp)
        ) {
            if (q.isNotEmpty() && displaySections.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.settings_no_match, query),
                        color = AppTheme.textPrimary.copy(0.45f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                displaySections.forEachIndexed { index, section ->
                    section.header?.let { header ->
                        Text(
                            SettingsLabels.tr(header),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppTheme.textPrimary.copy(0.4f),
                            letterSpacing = 0.6.sp,
                            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                        )
                    }
                    ControlCard(section.controls, masterBackdrop, toggleState, sliderState, onToggleChanged, onSliderChanged, onNavClick, valueOverrides)
                    if (index < displaySections.lastIndex) Spacer(Modifier.height(26.dp))
                }
            }
        }

        // White fade rising out of the page — "shadow from bottom to top".
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(150.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            AppTheme.screenBg.copy(alpha = 0.9f),
                            AppTheme.screenBg
                        )
                    )
                )
        )

        // Floating liquid-glass search bar — fixed above the nav bar,
        // doesn't move while the list scrolls.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // Rises above the keyboard when the field is focused, sits
                // above the nav bar otherwise.
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 22.dp, start = 24.dp, end = 24.dp)
                .fillMaxWidth()
        ) {
            GlassSearchField(
                value = query,
                onValueChange = { query = it },
                backdrop = glassBackdrop,
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Search $title",
                accent = AppTheme.accent
            )
        }

        // Pinned header — the same liquid-glass chevron + a centered,
        // smaller, extra-bold title. Stays put; the content scrolls under
        // it, melting into a top-to-bottom white fade. No second bar.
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
                    backdrop = glassBackdrop,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 20.dp)
                )
                Text(
                    SettingsLabels.tr(title),
                    fontSize = 24.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 72.dp)
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────
// Account sub-page
//
// Deliberately light — the Profile tab in the footer already shows the
// avatar/name and handles sign-out, so this is just the account-identity
// essentials (username, email, phone, user id).
// ─────────────────────────────────────────────────────────────────────
@Composable
fun AccountScreen(
    user: UserInfo,
    masterBackdrop: GlassBackdrop,
    onBack: () -> Unit,
    onOpenPlus: () -> Unit = {},
    // Which account row was tapped ("Username" | "Email" | "Phone" | "User ID").
    onOpenField: (String) -> Unit = {},
    // Account switcher: swap to another signed-in identity, or go add one.
    onSwitchAccount: (SessionManager.SavedAccount) -> Unit = {},
    onAddAccount: () -> Unit = {}
) {
    var showAccounts by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    // The login response carries no email, so `user.email` is always null here —
    // which is why this page used to say "No email linked" for everyone. Read
    // the real profile from the server instead.
    var me by remember { mutableStateOf<NetworkModule.MeProfile?>(null) }
    LaunchedEffect(Unit) { me = NetworkModule.getMe() }
    val emailValue = me?.email?.takeIf { it.isNotBlank() } ?: user.email?.takeIf { it.isNotBlank() }
    val phoneValue = me?.phoneNumber?.takeIf { it.isNotBlank() }
    // Chrome samples only this content layer — never combined with
    // masterBackdrop (that would be a render-tree cycle → crash).
    val contentBackdrop = rememberGlassBackdrop()
    val glassBackdrop = contentBackdrop

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(contentBackdrop)
                .verticalScroll(scroll)
                .padding(top = 112.dp, start = 20.dp, end = 20.dp, bottom = 48.dp)
        ) {
            // Identity card.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(AppTheme.card)
                    // Tapping the card opens the account switcher.
                    .clickable { showAccounts = true }
                    .padding(start = 16.dp, end = 18.dp, top = 16.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidAvatar(
                    name = MyProfileState.nameOr(user.username),
                    avatarUrl = MyProfileState.avatarOr(user.avatar),
                    modifier = Modifier.size(64.dp),
                    fontSize = 26.sp
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        // The name you chose, not the handle — the handle has
                        // its own row in Account Info below.
                        me?.name?.takeIf { it.isNotBlank() } ?: MyProfileState.nameOr(user.username),
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.textPrimary,
                        letterSpacing = (-0.3).sp
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        emailValue ?: SettingsLabels.tr("No email linked"),
                        fontSize = 13.sp,
                        color = AppTheme.textPrimary.copy(0.45f)
                    )
                }
                // A switch glyph rather than the usual right chevron: this
                // opens a picker, it doesn't push another page.
                Icon(
                    AppIcons.SwitchAccount,
                    contentDescription = SettingsLabels.tr("Switch account"),
                    tint = AppTheme.textPrimary.copy(0.35f),
                    modifier = Modifier.size(21.dp)
                )
            }

            // Alline Plus — gradient-trimmed upsell card into the Plus page.
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(AppTheme.card)
                    .border(
                        1.dp,
                        Brush.linearGradient(
                            listOf(Color(0xFF0062FF).copy(0.55f), Color(0xFFDD00FF).copy(0.55f))
                        ),
                        RoundedCornerShape(26.dp)
                    )
                    .clickable { onOpenPlus() }
                    .padding(start = 14.dp, end = 14.dp, top = 13.dp, bottom = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_alline_plus),
                    contentDescription = null,
                    modifier = Modifier.size(42.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Alline Plus",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = SFFontFamily,
                        letterSpacing = (-0.3).sp,
                        style = TextStyle(
                            brush = Brush.linearGradient(
                                listOf(Color(0xFF0062FF), Color(0xFFDD00FF))
                            )
                        )
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        SettingsLabels.tr("1 TB storage, HD calls & exclusive perks"),
                        fontSize = 12.5.sp,
                        color = AppTheme.textPrimary.copy(0.45f)
                    )
                }
                GlassIconChip(AppIcons.ChevronRight, masterBackdrop)
            }

            Spacer(Modifier.height(28.dp))
            Text(
                SettingsLabels.tr("ACCOUNT INFO"),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.4f),
                letterSpacing = 0.6.sp,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(AppTheme.card)
                    .padding(vertical = 4.dp)
            ) {
                // NOTE: these chips are INSIDE the contentBackdrop layer, so
                // they must sample masterBackdrop — sampling the layer they
                // live in is a render cycle (crash). Only the header chevron
                // below (a sibling, outside the layer) uses glassBackdrop.
                // Labels translated at the call site; the field key passed to
                // onOpenField stays English so the editor routing is unchanged.
                AccountRow(SettingsLabels.tr("Username"), me?.username?.takeIf { it.isNotBlank() } ?: user.username,
                    masterBackdrop, showDivider = true) { onOpenField("Username") }
                AccountRow(SettingsLabels.tr("Email"), emailValue ?: SettingsLabels.tr("Add"),
                    masterBackdrop, showDivider = true) { onOpenField("Email") }
                AccountRow(SettingsLabels.tr("Phone"), phoneValue ?: SettingsLabels.tr("Add"),
                    masterBackdrop, showDivider = true) { onOpenField("Phone") }
                // Not editable — tapping copies it, so it has no chevron.
                AccountRow(SettingsLabels.tr("User ID"), user.id.take(12), masterBackdrop,
                    showDivider = false, chevron = false) { onOpenField("User ID") }
            }
        }

        // Pinned header — glass chevron + centered title, matching the
        // other sub-pages.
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
                    backdrop = glassBackdrop,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 20.dp)
                )
                Text(
                    SettingsLabels.tr("Account"),
                    fontSize = 24.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        // ─── Account switcher ───
        if (showAccounts) {
            AccountSwitcherSheet(
                activeUsername = user.username,
                onSwitch = onSwitchAccount,
                onAddAccount = onAddAccount,
                onDismiss = { showAccounts = false }
            )
        }
    }
}

@Composable
private fun AccountRow(
    label: String,
    value: String,
    backdrop: GlassBackdrop,
    showDivider: Boolean,
    chevron: Boolean = true,
    onClick: () -> Unit = {}
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 16.sp, color = AppTheme.textPrimary, modifier = Modifier.weight(1f))
            Text(value, fontSize = 15.sp, color = AppTheme.textPrimary.copy(0.4f), modifier = Modifier.padding(end = 8.dp))
            if (chevron) GlassIconChip(AppIcons.ChevronRight, backdrop)
        }
        if (showDivider) {
            HorizontalDivider(
                color = AppTheme.divider,
                thickness = 0.5.dp,
                modifier = Modifier.padding(start = 18.dp)
            )
        }
    }
}

@Composable
private fun ControlCard(
    controls: List<SettingControl>,
    backdrop: GlassBackdrop,
    toggleState: SnapshotStateMap<String, Boolean>,
    sliderState: SnapshotStateMap<String, Float>,
    onToggleChanged: (String, Boolean) -> Unit = { _, _ -> },
    onSliderChanged: (String, Float) -> Unit = { _, _ -> },
    onNavClick: (String) -> Unit = {},
    valueOverrides: Map<String, String> = emptyMap()
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AppTheme.card)
            .padding(vertical = 4.dp)
    ) {
        controls.forEachIndexed { index, control ->
            when (control) {
                is SettingControl.Toggle -> ToggleRow(control, backdrop, toggleState, onToggleChanged)
                is SettingControl.Nav -> NavRow(control, backdrop, onNavClick, valueOverrides[control.title])
                is SettingControl.Slider -> SliderRow(control, backdrop, sliderState, onSliderChanged)
                is SettingControl.Info -> InfoRow(control, valueOverrides[control.title])
                is SettingControl.Paragraph -> ParagraphRow(control)
                is SettingControl.Choice -> ChoiceRow(control, onNavClick)
                is SettingControl.Custom -> control.content()
            }
            if (index < controls.lastIndex) {
                HorizontalDivider(
                    color = AppTheme.divider,
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(start = 18.dp)
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    control: SettingControl.Toggle,
    backdrop: GlassBackdrop,
    toggleState: SnapshotStateMap<String, Boolean>,
    onToggleChanged: (String, Boolean) -> Unit = { _, _ -> }
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(SettingsLabels.tr(control.title), fontSize = 16.sp, color = AppTheme.textPrimary)
            control.subtitle?.let {
                Text(
                    SettingsLabels.tr(it),
                    fontSize = 12.sp,
                    color = if (control.warning) Color(0xFFE5484D) else AppTheme.textPrimary.copy(0.45f),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        GlassToggle(
            checked = toggleState[control.title] == true,
            onCheckedChange = {
                toggleState[control.title] = it
                onToggleChanged(control.title, it)
            },
            backdrop = backdrop,
            accent = AppTheme.accent
        )
    }
}

@Composable
private fun NavRow(
    control: SettingControl.Nav,
    backdrop: GlassBackdrop,
    onNavClick: (String) -> Unit = {},
    valueOverride: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                android.util.Log.d("AllineNav", "NavRow tap: ${control.title}")
                onNavClick(control.title)
            }
            .padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            if (control.glow) {
                // Slow left-to-right sweep of the Plus gradient across the label.
                val shimmer = rememberInfiniteTransition(label = "plusGlow")
                val shift by shimmer.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(2600, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "plusGlowShift"
                )
                val sweep = if (AppTheme.motionReduced) 0.5f else shift
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        SettingsLabels.tr(control.title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = LocalTextStyle.current.copy(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF0062FF), Color(0xFFDD00FF),
                                    Color(0xFF00E0FF), Color(0xFF0062FF)
                                ),
                                // Slide the gradient window across the label.
                                start = Offset(-600f + sweep * 900f, 0f),
                                end = Offset(sweep * 900f, 0f)
                            )
                        )
                    )
                    Text(" ✦", fontSize = 14.sp, color = Color(0xFFDD00FF).copy(alpha = 0.9f))
                }
            } else {
                Text(
                    SettingsLabels.tr(control.title),
                    fontSize = 16.sp,
                    fontWeight = if (control.accent) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (control.accent) AppTheme.accent else AppTheme.textPrimary
                )
            }
            control.subtitle?.let {
                Text(
                    SettingsLabels.tr(it),
                    fontSize = 12.sp,
                    color = AppTheme.textPrimary.copy(0.45f),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        (valueOverride ?: control.value)?.let {
            Text(
                SettingsLabels.tr(it),
                fontSize = 15.sp,
                color = AppTheme.textPrimary.copy(0.4f),
                modifier = Modifier.padding(end = 8.dp)
            )
        }
        if (control.chevron) GlassIconChip(AppIcons.ChevronRight, backdrop)
    }
}

@Composable
private fun SliderRow(
    control: SettingControl.Slider,
    backdrop: GlassBackdrop,
    sliderState: SnapshotStateMap<String, Float>,
    onSliderChanged: (String, Float) -> Unit = { _, _ -> }
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(SettingsLabels.tr(control.title), fontSize = 16.sp, color = AppTheme.textPrimary)
            Text(
                formatSliderValue(sliderState[control.title] ?: control.default, control.suffix),
                fontSize = 14.sp,
                color = AppTheme.textPrimary.copy(0.4f)
            )
        }
        Spacer(Modifier.height(2.dp))
        // the slider runs 0..1; the setting keeps its own range
        val start = control.range.start
        val span = (control.range.endInclusive - start).takeIf { it != 0f } ?: 1f
        GlassSlider(
            value = (((sliderState[control.title] ?: control.default) - start) / span).coerceIn(0f, 1f),
            onValueChange = { v ->
                val x = start + v * span
                sliderState[control.title] = x
                onSliderChanged(control.title, x)
            },
            backdrop = backdrop,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ChoiceRow(control: SettingControl.Choice, onClick: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (control.soon) Modifier else Modifier.clickable { onClick(control.title) })
            .alpha(if (control.soon) 0.5f else 1f)
            .padding(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(SettingsLabels.tr(control.title), fontSize = 16.sp, color = AppTheme.textPrimary,
                fontWeight = if (control.selected) FontWeight.SemiBold else FontWeight.Normal)
            control.subtitle?.let {
                Text(SettingsLabels.tr(it), fontSize = 12.sp, color = AppTheme.textPrimary.copy(0.45f),
                    modifier = Modifier.padding(top = 2.dp))
            }
        }
        when {
            control.soon -> Text(
                "Soon", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.6f),
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .background(AppTheme.textPrimary.copy(0.08f))
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            )
            control.selected -> Icon(AppIcons.Check, contentDescription = "Selected", tint = AppTheme.accent, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun InfoRow(control: SettingControl.Info, valueOverride: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(SettingsLabels.tr(control.title), fontSize = 16.sp, color = AppTheme.textPrimary, modifier = Modifier.weight(1f))
        Text(SettingsLabels.tr(valueOverride ?: control.value), fontSize = 15.sp, color = AppTheme.textPrimary.copy(0.4f))
    }
}

@Composable
private fun ParagraphRow(control: SettingControl.Paragraph) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(SettingsLabels.tr(control.title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary)
        Text(
            SettingsLabels.tr(control.body),
            fontSize = 14.sp,
            color = AppTheme.textPrimary.copy(0.55f),
            lineHeight = 20.sp,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

/** A small non-interactive liquid-glass capsule holding an icon. */
@Composable
private fun GlassIconChip(
    icon: ImageVector,
    backdrop: GlassBackdrop,
    size: Dp = 28.dp,
    iconSize: Dp = 16.dp,
    tint: Color = AppTheme.textPrimary.copy(0.45f)
) {
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .size(size)
            .glass(backdrop, rememberGlassState(backdrop)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

private fun formatSliderValue(v: Float, suffix: String): String =
    when (suffix) {
        "x" -> String.format("%.1fx", v)
        "" -> v.toInt().toString()
        else -> "${v.toInt()}$suffix"
    }

// ─────────────────────────────────────────────────────────────────────
// Page content. Each route maps to a (title, sections) pair. Titles
// across controls on one page must be unique (they key the state maps).
// ─────────────────────────────────────────────────────────────────────
/**
 * The toggle titles a settings page renders.
 *
 * Callers that persist page-local switches need to know which titles exist
 * BEFORE the page is composed, so they can seed it. Derived from the same
 * catalog the page itself renders — a hand-kept second list would drift the
 * first time somebody adds a toggle.
 */
object SettingsCatalog {
    fun toggleTitles(route: String): List<String> =
        settingsPageContent(route).second
            .flatMap { it.controls }
            .filterIsInstance<SettingControl.Toggle>()
            .map { it.title }
}

private fun settingsPageContent(route: String): Pair<String, List<SettingSection>> = when (route) {
    "chat" -> "Chat Settings" to listOf(
        SettingSection("ALLINE PLUS", listOf(
            SettingControl.Nav("Paid messages", "Charge a fee for message requests", glow = true),
            SettingControl.Toggle("Incognito texting", "Read and type with no receipts or typing indicators", accent = AppTheme.accent)
        )),
        SettingSection("MESSAGING", listOf(
            SettingControl.Toggle("Enter is send", "Send messages with the Enter key"),
            // A btw beta: the switch only exists for accounts that joined it.
            *(if (Betas.richText) arrayOf(SettingControl.Toggle("Richer text field", "A larger message box with text formatting")) else emptyArray()),
            SettingControl.Toggle("Read receipts", "Let others see when you've read", default = true, accent = AppTheme.accent),
            SettingControl.Toggle("Typing indicators", "Show when you're typing", default = true, accent = AppTheme.accent),
            SettingControl.Toggle("Link previews", "Generate previews for links", default = true, accent = AppTheme.accent)
        )),
        SettingSection("MEDIA", listOf(
            SettingControl.Toggle("Auto-download media", "Download photos and videos automatically", default = true),
            SettingControl.Toggle("Save to gallery", "Keep received media in your photo gallery"),
            SettingControl.Toggle("HD photo upload", "Send photos at full resolution")
        )),
        SettingSection("APPEARANCE", listOf(
            SettingControl.Slider("Message text size", 16f, 12f..24f, "sp"),
            SettingControl.Nav("Chat wallpaper", value = "Default"),
            SettingControl.Nav("Footer", "Choose, order and start on your tabs"),
            SettingControl.Toggle("Archive read chats", "Move chats out of the inbox once read")
        ))
    )

    "battery" -> "Battery" to listOf(
        SettingSection(null, listOf(
            SettingControl.Info("Battery usage", "Normal"),
            SettingControl.Info("Background usage", "Low")
        )),
        SettingSection("POWER MODE", listOf(
            SettingControl.Toggle("Battery saver", "Lower call video quality, slower background checks, fewer upload streams"),
            SettingControl.Toggle("Match Low Power Mode", "Turn Battery saver on whenever the phone does", default = true),
            SettingControl.Toggle("Reduce animations", "Use simpler transitions while saving power")
        )),
        SettingSection("BACKGROUND", listOf(
            SettingControl.Toggle("Background sync", "Alert me to messages when the app is closed", default = true),
            SettingControl.Toggle("Background calls", "Receive calls when the app is closed", default = true),
            SettingControl.Slider("Sync frequency", 15f, 1f..60f, " min")
        )),
        SettingSection("OPTIMIZATION", listOf(
            SettingControl.Toggle("Pause media on low battery", "Don't autoplay video below 20%", default = true),
            SettingControl.Toggle("Dim video in calls", "Lower screen brightness during video calls"),
            SettingControl.Nav("App battery usage", "Measured screen, call and background time")
        )),
        SettingSection("SYSTEM", listOf(
            SettingControl.Nav("Battery optimization", "Allow Alline to run in the background"),
            SettingControl.Nav("Autostart settings", "Let the app start on boot")
        ))
    )

    // Language lives in its own page rather than inside Personalization: changing
    // the app's language is not a cosmetic preference, and burying it under
    // "Personalization" is exactly where users fail to find it.
    "language" -> "Language" to listOf(
        SettingSection("APP LANGUAGE", listOf(
            SettingControl.Nav(
                "App Language",
                "Alline's own interface",
                value = SettingsChoices.get("App Language", "English")
            )
        )),
        SettingSection(null, listOf(
            SettingControl.Paragraph(
                "About translations",
                "Alline is translated by the team, not machine-translated at runtime. Messages you send and receive are never translated — only Alline's own interface changes."
            )
        ))
    )

    "personalization" -> "Personalization" to listOf(
        SettingSection("ALLINE PLUS", listOf(
            SettingControl.Nav(
                "Plus",
                "Badge, perks and subscription",
                glow = true
            )
        )),
        SettingSection("COMPONENTS", listOf(
            SettingControl.Choice("Liquid Glass", "Real refraction, blur and light", selected = GlassSettings.component == GlassSettings.COMPONENT),
            SettingControl.Choice("Floating", "Soft, raised surfaces. Best on older phones", selected = GlassSettings.component == GlassSettings.FLOATING),
            SettingControl.Choice("Flat", "Clean and minimal, like most Android apps", selected = GlassSettings.component == GlassSettings.FLAT)
        )),
        SettingSection("LIQUID GLASS", listOf(
            SettingControl.Custom("Glass preview") { GlassTuningPreview() },
            SettingControl.Slider(GlassSettings.T_BLUR, 100f, 0f..200f, "%"),
            SettingControl.Slider(GlassSettings.T_REFRACTION, 100f, 0f..200f, "%"),
            SettingControl.Slider(GlassSettings.T_EDGE, 100f, 0f..200f, "%"),
            SettingControl.Slider(GlassSettings.T_HIGHLIGHT, 100f, 0f..200f, "%"),
            SettingControl.Slider(GlassSettings.T_TINT, 100f, 0f..200f, "%"),
            SettingControl.Slider(GlassSettings.T_SATURATION, 100f, 0f..200f, "%"),
            SettingControl.Slider(GlassSettings.T_DISPERSION, 0f, 0f..100f, "%"),
            SettingControl.Nav(GlassSettings.RESET, chevron = false, accent = true)
        )),
        SettingSection("THEME", listOf(
            SettingControl.Nav("Appearance", value = "Light"),
            SettingControl.Nav("App Icon", value = "Default"),
            SettingControl.Nav("Accent Color", value = "Blue")
        )),
        SettingSection("CHAT", listOf(
            SettingControl.Nav("Chat Wallpaper", value = "Default"),
            SettingControl.Nav("Bubble Style", value = "Rounded"),
            SettingControl.Nav("Font", value = "System")
        )),
        SettingSection("TEXT", listOf(
            SettingControl.Slider("Text size", 16f, 12f..24f, "sp"),
            SettingControl.Toggle("Bold text"),
            SettingControl.Toggle("Larger emoji", "Show standalone emoji bigger", default = true)
        )),
        SettingSection("MOTION & EFFECTS", listOf(
            SettingControl.Toggle("Reduce motion", "Minimize animations"),
            SettingControl.Toggle("Increase contrast")
        )),
        SettingSection("SHAPE", listOf(
            SettingControl.Slider("Corner radius", 24f, 0f..32f, "dp")
        ))
    )

    "notifications" -> "Notifications" to listOf(
        SettingSection(null, listOf(
            SettingControl.Toggle("Allow Notifications", "Master switch for all alerts", default = true)
        )),
        SettingSection("ALERTS", listOf(
            SettingControl.Nav("Alert Style", value = "Banners"),
            SettingControl.Toggle("Lock Screen", default = true),
            SettingControl.Toggle("Notification Center", default = true),
            SettingControl.Toggle("Banners", default = true)
        )),
        SettingSection("MESSAGES", listOf(
            SettingControl.Toggle("Message notifications", "Alert me about new messages", default = true),
            SettingControl.Nav("Show Previews", value = "When Unlocked"),
            SettingControl.Toggle("Reaction notifications", "When someone reacts to your message", default = true),
            SettingControl.Toggle("Group notifications", "Bundle alerts from the same chat", default = true)
        )),
        SettingSection("CALLS", listOf(
            SettingControl.Toggle("Call notifications", default = true),
            SettingControl.Toggle("Missed call alerts", default = true)
        )),
        SettingSection("SOUND & HAPTICS", listOf(
            SettingControl.Toggle("Play sound", default = true),
            SettingControl.Toggle("Vibrate", default = true),
            SettingControl.Nav("Notification sound", value = "Default"),
            SettingControl.Nav("Ringtone", value = "Classic")
        )),
        SettingSection("BADGES", listOf(
            SettingControl.Toggle("App icon badge", "Show a red dot on the app icon", default = true),
            SettingControl.Toggle("Show unread count", default = true)
        )),
        SettingSection("SCHEDULE", listOf(
            SettingControl.Toggle("Quiet hours", "Silence notifications on a schedule"),
            SettingControl.Nav("Quiet hours schedule", value = "10 PM – 7 AM")
        ))
    )

    // Backed for real by CallSettings: the audio toggles become WebRTC
    // MediaConstraints, the video rows pick the capture ladder, and
    // "Who Can Call Me" is enforced server-side.
    "calls" -> "Calls & Video" to listOf(
        SettingSection(null, listOf(
            SettingControl.Nav("Who Can Call Me", "Who may start a call with you", value = "Everyone")
        )),
        SettingSection("AUDIO", listOf(
            SettingControl.Toggle("Noise suppression", "Filter out background noise", default = true),
            SettingControl.Toggle("Echo cancellation", default = true),
            SettingControl.Toggle("Auto gain control", "Normalize microphone volume", default = true),
            SettingControl.Nav("Audio output", "Speaker, earpiece, or follow the call type", value = "Automatic")
        )),
        SettingSection("VIDEO", listOf(
            SettingControl.Toggle("HD video", "Send video at higher quality", default = true),
            SettingControl.Toggle("Mirror front camera", "Flip your own preview", default = true),
            SettingControl.Toggle("Start calls with video off", "Join with the camera muted"),
            SettingControl.Nav("Default camera", "Which camera opens first", value = "Front")
        )),
        SettingSection("DATA", listOf(
            SettingControl.Toggle("Low-data mode", "Use less bandwidth on calls"),
            SettingControl.Nav("Video quality", "Overrides HD when not Auto", value = "Auto")
        )),
        SettingSection("RINGTONE & HAPTICS", listOf(
            SettingControl.Nav("Ringtone", "Sound for incoming calls", value = "Classic"),
            SettingControl.Toggle("Ringtone vibration", default = true),
            SettingControl.Toggle("Vibrate on connect", "Short buzz when the call connects")
        ))
    )

    // Every control here is backed for real by DataSettings + the /storage
    // endpoint — values are seeded live by the caller, never hardcoded.
    "storage" -> "Data & Storage" to listOf(
        SettingSection("STORAGE", listOf(
            SettingControl.Info("Total used", "—"),
            SettingControl.Info("Remaining", "—"),
            SettingControl.Nav("Manage Storage", "Review and delete cloud media"),
            SettingControl.Nav("Clear Cache", "Delete downloaded copies kept on this phone", value = "—", chevron = false)
        )),
        SettingSection("BREAKDOWN", listOf(
            SettingControl.Info("Photos", "—"),
            SettingControl.Info("Videos", "—"),
            SettingControl.Info("Voice Messages", "—"),
            SettingControl.Info("Files & Documents", "—")
        )),
        SettingSection("AUTO-DOWNLOAD ON WI-FI", listOf(
            SettingControl.Toggle("Photos", "Off: photos wait for Wi-Fi", default = true),
            SettingControl.Toggle("Videos", "Off: videos wait for Wi-Fi", default = true),
            SettingControl.Toggle("Voice messages", "Off: voice notes wait for Wi-Fi", default = true),
            SettingControl.Toggle("Documents", "Off: files wait for Wi-Fi")
        )),
        SettingSection("NETWORK", listOf(
            SettingControl.Info("Data sent", "—"),
            SettingControl.Info("Data received", "—"),
            SettingControl.Nav("Reset statistics", value = "Reset", chevron = false),
            SettingControl.Toggle("Use less data for calls", "Lower video quality to save data")
        ))
    )

    "media" -> "Media Controlling" to listOf(
        SettingSection("AUTOPLAY", listOf(
            SettingControl.Toggle(
                MediaSettings.TITLE_AUTOPLAY_VIDEO,
                "Start playing as soon as a video opens", default = true
            ),
            SettingControl.Toggle(MediaSettings.TITLE_AUTOPLAY_GIF, "Animate GIFs in chat", default = true),
            SettingControl.Toggle(MediaSettings.TITLE_START_MUTED, "Sound off until you unmute", default = true)
        )),
        SettingSection("VOICE MESSAGES", listOf(
            SettingControl.Slider(MediaSettings.TITLE_SPEED, 1f, 0.5f..2f, "x"),
            SettingControl.Toggle(
                MediaSettings.TITLE_CONTINUOUS,
                "Play the next voice message automatically", default = true
            ),
            SettingControl.Toggle(
                MediaSettings.TITLE_RAISE,
                "Hold the phone to your ear to play through the earpiece", default = true
            )
        )),
        SettingSection("VIDEO", listOf(
            SettingControl.Toggle(MediaSettings.TITLE_LOOP, "Replay videos under 30 seconds")
        )),
        SettingSection("PLAYBACK", listOf(
            SettingControl.Toggle(
                MediaSettings.TITLE_BG_AUDIO,
                "Keep voice messages playing when you leave the app"
            )
        )),
        // "Streaming quality", picture-in-picture, lock-screen controls and
        // captions used to sit here as switches that changed nothing. Media is
        // served as a single file (no adaptive ladder to pick a rung from),
        // there are no caption tracks to show, and PiP/lock-screen transport
        // need a MediaSession this app doesn't have yet — so rather than leave
        // four controls that quietly lie, the page says where the limits are.
        SettingSection(null, listOf(
            SettingControl.Paragraph(
                "Not available yet",
                "Picture-in-picture and lock-screen playback controls need a media session, which isn't built yet. Videos are stored at a single quality, so there's no streaming ladder to choose from, and messages carry no caption tracks."
            )
        ))
    )

    "mobiledata" -> "Mobile Data" to listOf(
        SettingSection(null, listOf(
            SettingControl.Toggle("Use Mobile Data", "Allow the app to use cellular data", default = true)
        )),
        SettingSection("DATA SAVER", listOf(
            SettingControl.Toggle("Data Saver", "Aggressively reduce data usage on mobile", default = true),
            SettingControl.Toggle("Smart quality switching", "Automatically drop to lower quality on slow or metered connections", default = true),
            SettingControl.Nav("Mobile media quality", value = "Standard")
        )),
        SettingSection("MEDIA OPTIMIZATION", listOf(
            SettingControl.Toggle("Downscale photos", "Send smaller photos on mobile data", default = true),
            SettingControl.Toggle("Compress videos", "Re-encode videos to a lower bitrate before sending", default = true),
            SettingControl.Toggle("Disable HD uploads", default = true),
            SettingControl.Toggle("Pause GIF autoplay", "Don't animate GIFs on mobile data", default = true)
        )),
        SettingSection("AUTO-DOWNLOAD ON MOBILE", listOf(
            SettingControl.Toggle("Photos"),
            SettingControl.Toggle("Videos"),
            SettingControl.Toggle("Voice messages", default = true),
            SettingControl.Toggle("Documents")
        )),
        SettingSection("CALLS", listOf(
            SettingControl.Toggle("Low-data calls", "Reduce call bitrate to save data", default = true),
            SettingControl.Toggle("Disable video on mobile", "Audio-only calls on cellular")
        )),
        SettingSection("PRELOADING", listOf(
            SettingControl.Toggle("Preload next media", "Buffer upcoming media (uses more data)"),
            SettingControl.Toggle("Preload link previews")
        )),
        SettingSection("DATA LIMIT", listOf(
            SettingControl.Toggle("Set monthly limit", "Throttle media once the cap is reached"),
            SettingControl.Slider("Monthly limit", 2f, 1f..10f, " GB"),
            SettingControl.Toggle("Warn near limit", default = true)
        )),
        SettingSection("USAGE", listOf(
            SettingControl.Info("Used this month", "320 MB"),
            SettingControl.Info("Saved by Data Saver", "1.4 GB"),
            SettingControl.Nav("Reset statistics")
        ))
    )

    "privacy" -> "Privacy" to listOf(
        SettingSection("SECURITY ALERTS", listOf(
            SettingControl.Toggle(DeviceAlerts.TITLE_ENABLED, "Get notified every time Alline Chat is opened on any of your devices", default = true, accent = AppTheme.accent),
            SettingControl.Toggle(DeviceAlerts.TITLE_SCHEDULE, "Only alert me during a set window of hours", default = false, accent = AppTheme.accent),
            SettingControl.Nav(DeviceAlerts.TITLE_HOURS, "When to alert me", value = "10 PM – 7 AM"),
            SettingControl.Nav(DeviceAlerts.TITLE_SILENCE, "Temporarily mute these alerts", value = "Off")
        )),
        // Audiences are enforced on the SERVER (see /me/privacy), so hiding
        // something here means the data is never sent — not merely not drawn.
        SettingSection("WHO CAN SEE", listOf(
            SettingControl.Nav(PrivacySettings.TITLE_LAST_SEEN, "Whether people see you online", value = "Everyone"),
            SettingControl.Nav(PrivacySettings.TITLE_PROFILE_PHOTO, value = "Everyone"),
            SettingControl.Nav(PrivacySettings.TITLE_ABOUT, "Your bio on your profile", value = "Everyone"),
            SettingControl.Nav(PrivacySettings.TITLE_READ_RECEIPTS, "Turning this off also hides theirs from you", value = "Everyone")
        )),
        SettingSection("MESSAGING", listOf(
            SettingControl.Toggle("Typing indicators", "Let people see when you're typing", default = true),
            SettingControl.Toggle(
                PrivacySettings.TITLE_SILENCE_UNKNOWN,
                "No notification until you accept their message request"
            ),
            SettingControl.Nav(PrivacySettings.TITLE_BLOCKED, "Manage who can't reach you")
        )),
        SettingSection("ENCRYPTION", listOf(
            SettingControl.Nav(PrivacySettings.TITLE_VERIFY, "Compare device codes with a contact"),
            SettingControl.Toggle(
                PrivacySettings.TITLE_KEY_ALERTS,
                "Warn me when a contact's encryption keys change", default = true
            )
        )),
        SettingSection("CALLS", listOf(
            SettingControl.Toggle(
                PrivacySettings.TITLE_RELAY_CALLS,
                "Route calls through a relay so the other person never sees your IP. Slower, but private."
            )
        )),
        SettingSection("ON THIS DEVICE", listOf(
            SettingControl.Toggle(PrivacySettings.TITLE_APP_LOCK, "Require biometrics or PIN to open Alline"),
            SettingControl.Nav(PrivacySettings.TITLE_AUTOLOCK, "How soon App Lock re-locks", value = "After 1 minute"),
            SettingControl.Toggle(PrivacySettings.TITLE_BLOCK_SS, "Prevent screenshots & screen recording")
        // Android 13+ only: below that the sole mechanism is FLAG_SECURE,
        // which would also block screenshots — more than this row promises,
        // so it simply isn't offered there.
        ) + if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) listOf(
            SettingControl.Toggle(PrivacySettings.TITLE_HIDE_RECENTS, "Blank the thumbnail in recents", default = true)
        ) else emptyList()),
        SettingSection("ADVANCED", listOf(
            SettingControl.Toggle(PrivacySettings.TITLE_INCOGNITO_KB, "Ask the keyboard not to learn what you type"),
            SettingControl.Toggle("Disable link previews", "Don't fetch websites to build previews")
        )),
        SettingSection(null, listOf(
            SettingControl.Paragraph(
                "How media is served",
                "Photos, videos and voice notes are always fetched from Alline's servers, never peer-to-peer — so the sender never learns your IP address. That's how it already works; there's nothing to switch on."
            )
        ))
    )

    "age" -> "Age Restrictions" to listOf(
        SettingSection("YOUR AGE", listOf(
            SettingControl.Info("Age status", "Unverified"),
            // No date of birth is collected anywhere. Play already knows the
            // user's age band; we ask it for the band and store only a verdict.
            SettingControl.Nav("Verify with Google Play", "Uses your Play Store age band — no ID, no selfie"),
            SettingControl.Nav("Remove verification", value = "Reset", chevron = false)
        ) + if (BuildConfig.DEBUG) listOf(
            // Debug builds can't get a real band: Play only answers for apps
            // the account owns, and an adb install isn't one. This exercises
            // everything downstream of the band instead.
            SettingControl.Nav("Simulate 18+ signal", "Debug build only", chevron = false)
        ) else emptyList()),
        SettingSection("CONTENT", listOf(
            SettingControl.Toggle("Show 18+ content", "Requires age verification", warning = true),
            SettingControl.Toggle("Blur sensitive media", "Hide explicit photos & videos until tapped", default = true),
            SettingControl.Toggle("Safe search", "Filter mature results in search", default = true),
            SettingControl.Nav("Content rating", value = "Teen")
        )),
        SettingSection("INTERACTIONS", listOf(
            SettingControl.Toggle("Restrict unknown adults", "Limit messages from unverified adult accounts", default = true),
            SettingControl.Nav("Who can add me", value = "Contacts of contacts")
        )),
        // PARENTAL CONTROLS is the guardian's panel, so a supervised account
        // doesn't get it at all — not a disabled version, not an explanation.
        // There is nothing here a child can act on: they can't add children,
        // and they can't remove their own guardian.
    ) + if (FamilyState.isSupervised) emptyList() else listOf(
        SettingSection("PARENTAL CONTROLS", buildList {
            FamilyState.summary.children.forEach {
                add(SettingControl.Nav("@${it.child}", "Supervised", value = "Remove", chevron = false))
            }
            FamilyState.summary.pendingOutgoing.forEach {
                add(SettingControl.Nav("@${it.child}", "Waiting for them to accept", value = "Cancel", chevron = false))
            }
            add(SettingControl.Nav("+ Add a child account", accent = true, chevron = false))
            add(SettingControl.Toggle("Require PIN for changes", "Lock these settings behind a PIN"))
            add(SettingControl.Nav("Set PIN"))
            add(SettingControl.Nav("Screen time limit", value = ScreenTimeState.summaryLabel()))
        })
    )

    "security" -> "Security" to listOf(
        SettingSection("ACCOUNT", listOf(
            SettingControl.Nav(SecuritySettings.TITLE_CHANGE_PW),
            SettingControl.Nav(SecuritySettings.TITLE_RECOVERY_EMAIL, value = "Not set")
        )),
        SettingSection("ENCRYPTION", listOf(
            SettingControl.Info("Encryption", "End-to-end"),
            SettingControl.Nav(SecuritySettings.TITLE_ENCRYPTION_KEYS, "View this device's keys and verify contacts"),
            SettingControl.Toggle(
                SecuritySettings.TITLE_MAX_ENC,
                if (!SecuritySettings.maxEncryptionAvailable)
                    "Needs Android 9 or newer — this device's system provider has no second cipher to cascade with."
                else
                    "A second, independent cipher underneath the normal one, plus fixed-size padding so message length reveals nothing. Locks the account to THIS device, makes messages several times larger, and costs battery.",
                warning = true
            ),
            SettingControl.Toggle(
                SecuritySettings.TITLE_REQUIRE_VERIFY,
                "Warn before sending to a contact whose keys you haven't verified"
            )
        )),
        SettingSection("APP LOCK", listOf(
            SettingControl.Toggle(PrivacySettings.TITLE_APP_LOCK, "Require biometrics or PIN to open Alline"),
            SettingControl.Nav(PrivacySettings.TITLE_AUTOLOCK, value = "After 1 minute"),
            SettingControl.Toggle(
                SecuritySettings.TITLE_AUTOWIPE,
                "Sign out and clear this device's local data after 10 failed unlocks",
                warning = true
            )
        )),
        SettingSection("SESSIONS", listOf(
            SettingControl.Toggle(SecuritySettings.TITLE_LOGIN_ALERTS, "Notify me when Alline is opened on any device", default = true),
            SettingControl.Nav(SecuritySettings.TITLE_ACTIVE_SESSIONS, "Signed-in sessions you can revoke"),
            SettingControl.Nav(SecuritySettings.TITLE_LINKED_DEVICES, "Devices holding encryption keys")
        )),
        SettingSection("ADVANCED", listOf(
            SettingControl.Toggle(PrivacySettings.TITLE_BLOCK_SS, "Prevent screenshots & screen recording"),
            SettingControl.Nav(SecuritySettings.TITLE_CHECKUP, "Review your account's protection")
        )),
        // "Two-step verification" and "Biometric unlock" used to sit here. The
        // first needs TOTP enrolment, recovery codes and a server-side second
        // factor at login — none of which exists, so the row was a dead end.
        // The second duplicated App Lock, which already accepts biometrics or
        // the device PIN, whichever is enrolled.
        SettingSection(null, listOf(
            SettingControl.Paragraph(
                "Two-step verification",
                "Not available yet. It needs authenticator enrolment and recovery codes, which aren't built — a switch here would protect nothing."
            )
        ))
    )

    "terms" -> "Terms of Service" to listOf(
        SettingSection(null, listOf(
            SettingControl.Paragraph(
                "Acceptance of Terms",
                "By using Alline Chat you agree to these Terms of Service. If you do not agree, do not use the app. We may update these terms from time to time and will notify you of material changes."
            ),
            SettingControl.Paragraph(
                "Your Account",
                "You are responsible for safeguarding your account and for any activity that happens under it. Keep your credentials private and notify us of any unauthorized use."
            ),
            SettingControl.Paragraph(
                "Acceptable Use",
                "Don't use Alline Chat to break the law, harass others, distribute malware, or infringe anyone's rights. We may suspend accounts that violate these rules."
            ),
            SettingControl.Paragraph(
                "Content",
                "You retain ownership of the content you send. Messages are end-to-end encrypted; we cannot read them and do not sell your data."
            )
        ))
    )

    "policy" -> "Privacy Policy" to listOf(
        SettingSection(null, listOf(
            SettingControl.Paragraph(
                "What We Collect",
                "We collect the minimum needed to run the service: your account identifier, device tokens for notifications, and basic diagnostics. Message content is end-to-end encrypted and never readable by us."
            ),
            SettingControl.Paragraph(
                "How We Use It",
                "Data is used to deliver messages and calls, secure your account, and improve reliability. We do not sell personal data or use message content for advertising."
            ),
            SettingControl.Paragraph(
                "Encryption",
                "Conversations are protected with end-to-end encryption. Keys live only on your trusted devices. Approving a new device is required before it can read your chats."
            ),
            SettingControl.Paragraph(
                "Your Rights",
                "You can request export or deletion of your account data at any time from within the app. Deleting your account removes your data from our servers."
            )
        ))
    )

    "help" -> "Help" to listOf(
        SettingSection("GET HELP", listOf(
            SettingControl.Nav("FAQ", "Answers to common questions"),
            SettingControl.Nav("Contact support"),
            SettingControl.Nav("Report a problem"),
            SettingControl.Nav("User guide")
        )),
        SettingSection("ABOUT", listOf(
            SettingControl.Info("App version", "2.0.16"),
            SettingControl.Nav("What's new")
        ))
    )

    "feedback" -> "Feedback" to listOf(
        SettingSection("SHARE YOUR THOUGHTS", listOf(
            SettingControl.Nav("Rate Alline Chat"),
            SettingControl.Nav("Suggest a feature"),
            SettingControl.Nav("Report a bug")
        )),
        SettingSection("DIAGNOSTICS", listOf(
            SettingControl.Toggle("Share usage analytics", "Help improve the app", default = true),
            SettingControl.Toggle("Crash reports", default = true)
        ))
    )

    // ─── Group settings sub-pages ──────────────────────────────────────
    // "Mute this group" / "Only owner can edit" and everything on Member
    // Requests are backed by the server (seeded + persisted via
    // onToggleChanged / onNavClick from GroupInfoScreen). The rest are this
    // device's own preferences (GroupPrefs).
    "group_notifications" -> "Notifications" to listOf(
        SettingSection(null, listOf(
            SettingControl.Toggle("Mute this group", "Silence all alerts from this group")
        )),
        SettingSection("ALERTS", listOf(
            SettingControl.Toggle("Show previews", "Reveal message text in notifications", default = true),
            SettingControl.Toggle("Highlight @mentions", "Always alert me when I'm mentioned", default = true),
            SettingControl.Toggle("Reaction alerts", "When someone reacts to my message", default = true)
        )),
        SettingSection("SCHEDULE", listOf(
            SettingControl.Toggle("Quiet hours", "Silence this group on a schedule"),
            SettingControl.Nav("Quiet hours schedule", value = "10 PM – 7 AM", chevron = false)
        ))
    )

    "group_permissions" -> "Permissions" to listOf(
        SettingSection("EDITING", listOf(
            SettingControl.Toggle("Only owner can edit", "Restrict the name, photo, description and adding members to the owner")
        )),
        SettingSection("MEMBERS", listOf(
            SettingControl.Toggle("Allow member invites", "Let members add other people", default = true),
            SettingControl.Toggle("Allow members to edit info", "Members can change the name, photo & description", default = true),
            SettingControl.Nav("Who can send messages", value = "All Members")
        )),
        SettingSection("MODERATION", listOf(
            SettingControl.Toggle("Only owner can pin", "Restrict pinning messages to the owner"),
            SettingControl.Nav("Slow mode", "Limit how often members can send", value = "Off"),
            SettingControl.Nav("Banned members", value = "0")
        ))
    )

    "group_requests" -> "Member Requests" to listOf(
        SettingSection(null, listOf(
            SettingControl.Toggle("Require approval to join", "New members must be approved before they can join")
        )),
        SettingSection("INVITE LINK", listOf(
            SettingControl.Toggle("Allow joining via link", "Let people join with the invite link", default = true),
            SettingControl.Nav("Invite link", value = "Share", chevron = false),
            SettingControl.Nav("Reset link", "Invalidate the current link", chevron = false)
        )),
        SettingSection("PENDING", listOf(
            SettingControl.Nav("Pending requests", "Review people asking to join", value = "0")
        )),
        SettingSection("OPTIONS", listOf(
            SettingControl.Toggle("Notify me of requests", "Alert me when someone asks to join", default = true)
        ))
    )

    else -> route.replaceFirstChar { it.uppercase() } to listOf(
        SettingSection(null, listOf(
            SettingControl.Info("Coming soon", "")
        ))
    )
}

/**
 * Generic option picker — the page every chevron row slides to.
 *
 * A `>` chevron is a promise that a tap opens another page. Several rows used
 * to cycle their value in place instead (Bubble Style, Font, Audio output …),
 * which meant the same affordance did two different things depending on which
 * row you hit. Those rows now navigate here: a plain list of the available
 * choices with a checkmark on the current one, matching the platform pattern.
 */
@Composable
fun SettingsOptionPicker(
    title: String,
    options: List<String>,
    selected: String,
    subtitleFor: (String) -> String? = { null },
    onSelect: (String) -> Unit,
    onBack: () -> Unit
) {
    androidx.activity.compose.BackHandler { onBack() }
    val glassBackdrop = rememberGlassBackdrop()

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .glassSource(glassBackdrop)
                .padding(start = 20.dp, end = 20.dp, top = 118.dp, bottom = 40.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppTheme.card)
            ) {
                options.forEachIndexed { i, option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // Stay on the page after choosing: picking is often
                            // exploratory (try a font, look at it, try another), and
                            // bouncing back on every tap makes comparing impossible.
                            .clickable { onSelect(option) }
                            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            // The option string is the stored VALUE; only its
                            // rendering is translated, so selection still compares
                            // against the English key.
                            Text(SettingsLabels.tr(option), fontSize = 16.sp, color = AppTheme.textPrimary)
                            subtitleFor(option)?.let {
                                Text(
                                    SettingsLabels.tr(it),
                                    fontSize = 12.sp,
                                    color = AppTheme.textPrimary.copy(0.45f),
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                        // The mark springs in and the old one shrinks away, so a
                        // change reads as movement between two rows rather than
                        // two independent flickers. Spring (not tween) gives the
                        // slight overshoot that makes it feel like a physical tick.
                        AnimatedVisibility(
                            visible = option == selected,
                            enter = scaleIn(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                initialScale = 0.4f
                            ) + fadeIn(tween(140)),
                            exit = scaleOut(tween(120), targetScale = 0.6f) + fadeOut(tween(100))
                        ) {
                            Image(
                                imageVector = AppIcons.AllineCheck,
                                contentDescription = "Selected",
                                modifier = Modifier.width(17.dp)
                            )
                        }
                    }
                    if (i < options.lastIndex) {
                        HorizontalDivider(
                            color = AppTheme.divider,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 18.dp)
                        )
                    }
                }
            }
        }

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
                    backdrop = glassBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    SettingsLabels.tr(title),
                    fontSize = 24.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
                )
            }
        }
    }
}

/**
 * Single-field editor — the page an Account row's `>` slides to.
 *
 * Deliberately generic: label, current value, keyboard type and a save lambda
 * that returns null on success or an error string to display. The Account page
 * had four chevron rows that did nothing; this is what they open.
 */
@Composable
fun AccountFieldEditScreen(
    title: String,
    label: String,
    initial: String,
    placeholder: String,
    keyboard: androidx.compose.ui.text.input.KeyboardType =
        androidx.compose.ui.text.input.KeyboardType.Text,
    footnote: String? = null,
    // Static text shown INSIDE the input pill, before what the user types
    // (e.g. "u.allinechat.com/"). Not part of the editable value.
    prefixText: String? = null,
    // Synchronous validation — returns an error string, or null when fine.
    validate: ((String) -> String?)? = null,
    // Debounced remote check: true = free, false = taken, null = unknown.
    checkAvailability: (suspend (String) -> Boolean?)? = null,
    onSave: suspend (String) -> String?,
    onSaved: (String) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Live status. Validation runs on every keystroke (free, instant); the
    // remote availability check is debounced so typing doesn't fire a request
    // per character.
    val trimmed = value.trim()
    val unchanged = trimmed.equals(initial.trim(), ignoreCase = true)
    val localError = remember(trimmed) { validate?.invoke(trimmed) }
    var available by remember { mutableStateOf<Boolean?>(null) }
    var checking by remember { mutableStateOf(false) }

    LaunchedEffect(trimmed, localError) {
        available = null
        if (checkAvailability == null || localError != null || trimmed.isEmpty() || unchanged) {
            checking = false
            return@LaunchedEffect
        }
        checking = true
        kotlinx.coroutines.delay(450)          // debounce
        available = checkAvailability(trimmed)
        checking = false
    }
    val glassBackdrop = rememberGlassBackdrop()
    androidx.activity.compose.BackHandler { onBack() }

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(glassBackdrop)
                .padding(start = 20.dp, end = 20.dp, top = 118.dp)
        ) {
            Text(
                label.uppercase(),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                color = AppTheme.textPrimary.copy(0.4f),
                modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
            )
            // Border/cursor colour follows the field's state (idle → focused →
            // error); animated so a state change eases instead of snapping.
            val fieldAccent by animateColorAsState(
                targetValue = if (error != null || localError != null) Color(0xFFE5484D) else AppTheme.accent,
                animationSpec = tween(220), label = "fieldAccent"
            )
            // Very round — a full stadium shape rather than a rounded rect;
            // 999.dp always exceeds half the field's height so the ends stay
            // fully circular regardless of text size or line count.
            androidx.compose.material3.OutlinedTextField(
                value = value,
                onValueChange = { value = it; error = null },
                placeholder = { Text(placeholder, color = AppTheme.textPrimary.copy(0.32f)) },
                // Inline URL, e.g. "u.allinechat.com/" — sits inside the pill,
                // to the left of what the user types, instead of as a caption
                // underneath. Not part of the value, so it can't be edited or
                // accidentally deleted with backspace.
                prefix = prefixText?.let {
                    { Text(it, color = AppTheme.textPrimary.copy(0.45f), fontSize = 16.sp) }
                },
                singleLine = true,
                enabled = !busy,
                isError = error != null || localError != null,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = keyboard),
                shape = RoundedCornerShape(999.dp),
                textStyle = LocalTextStyle.current.copy(fontSize = 16.sp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedTextColor = AppTheme.textPrimary,
                    unfocusedTextColor = AppTheme.textPrimary,
                    disabledTextColor = AppTheme.textPrimary.copy(0.5f),
                    focusedContainerColor = AppTheme.card,
                    unfocusedContainerColor = AppTheme.card,
                    disabledContainerColor = AppTheme.card,
                    cursorColor = fieldAccent,
                    focusedBorderColor = fieldAccent,
                    unfocusedBorderColor = AppTheme.divider,
                    disabledBorderColor = AppTheme.divider,
                    errorBorderColor = fieldAccent,
                    errorTextColor = AppTheme.textPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )

            // One status line, in priority order: hard error → local validation
            // → remote availability. Never claims "available" while checking.
            // Colour is animated (not the row's presence — that still swaps
            // instantly) so red-to-neutral-to-accent reads as a fade, not a snap.
            val statusText: String?
            val statusColorTarget: Color
            val isAvailableHit = available == true
            when {
                error != null -> { statusText = error; statusColorTarget = Color(0xFFE5484D) }
                localError != null -> { statusText = localError; statusColorTarget = Color(0xFFE5484D) }
                unchanged && trimmed.isNotEmpty() -> {
                    statusText = "This is your current ${label.lowercase()}"
                    statusColorTarget = AppTheme.textPrimary.copy(0.45f)
                }
                checking -> { statusText = "Checking availability…"; statusColorTarget = AppTheme.textPrimary.copy(0.45f) }
                isAvailableHit -> { statusText = "$label available!"; statusColorTarget = AppTheme.accent }
                available == false -> { statusText = "Already taken"; statusColorTarget = Color(0xFFE5484D) }
                else -> { statusText = null; statusColorTarget = Color.Transparent }
            }
            val statusColor by animateColorAsState(statusColorTarget, tween(220), label = "statusColor")
            statusText?.let {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 6.dp, top = 8.dp)
                ) {
                    // Alline's checkmark-in-circle, in the user's own accent —
                    // matches the field's focus colour and the brand tick used
                    // throughout Settings, just ringed for a standalone icon.
                    if (isAvailableHit) {
                        Icon(
                            AppIcons.AllineCheckCircle,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        it,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = statusColor
                    )
                }
            }
            footnote?.let {
                Text(
                    it,
                    fontSize = 12.5.sp,
                    color = AppTheme.textPrimary.copy(0.45f),
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(start = 6.dp, top = 10.dp)
                )
            }

            Spacer(Modifier.height(22.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (busy || localError != null || available == false || trimmed.isEmpty())
                            AppTheme.accent.copy(0.45f) else AppTheme.accent
                    )
                    .clickable(enabled = !busy && localError == null && available != false) {
                        busy = true
                        kotlinx.coroutines.CoroutineScope(scope.coroutineContext).launch {
                            val err = onSave(value.trim())
                            busy = false
                            if (err == null) { onSaved(value.trim()); onBack() } else error = err
                        }
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (busy) "Saving…" else "Save",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Box(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().pageHeaderBackground()
        ) {
            Box(modifier = Modifier.padding(top = 50.dp, bottom = 14.dp).fillMaxWidth().height(48.dp)) {
                GlassBackButton(
                    onClick = onBack,
                    backdrop = glassBackdrop,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp)
                )
                Text(
                    SettingsLabels.tr(title),
                    fontSize = 24.sp,
                    fontFamily = SFFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    letterSpacing = (-0.5).sp,
                    style = TextStyle(platformStyle = PlatformTextStyle(emojiSupportMatch = EmojiSupportMatch.None)),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 72.dp)
                )
            }
        }
    }
}
