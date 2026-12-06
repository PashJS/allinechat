package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.glassSource
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import com.alline.liquidglass.components.GlassBackButton

/**
 * Settings → Account → Alline Plus.
 *
 * The subscription pitch page: brand mark + gradient wordmark, the full
 * perk list on gradient icon chips (blue→magenta, hue shifting down the
 * list like the logo), and a pinned "Subscribe" pill that stays on screen
 * while the list scrolls. Subscriptions aren't wired to a payment
 * processor yet, so the button opens an animated "coming soon" popup.
 */

/** Brand gradient — same stops as `newapplogo.xml` / the Plus disc. */
private val PlusGradient = listOf(Color(0xFF0062FF), Color(0xFF2751FF), Color(0xFFDD00FF))
private val PlusStart = Color(0xFF0062FF)
private val PlusEnd = Color(0xFFDD00FF)

// Resource ids rather than strings: this is a top-level val, so it is built
// once at class-init time where no Composable (and no Context) exists yet.
private data class PlusBenefit(val icon: ImageVector, val title: Int, val subtitle: Int)

// What a subscriber gets TODAY. Every row here is enforced by the server
// (storage quota, badge, turbo upload, transcription) or by the app (accounts)
// — a perk that only exists on this page is a perk someone paid for and
// didn't get. Planned perks live in PlusComing, labelled as such.
private val PlusBenefits = listOf(
    PlusBenefit(AppIcons.Storage, R.string.perk_storage, R.string.perk_storage_sub),
    PlusBenefit(AppIcons.Verified, R.string.perk_badge, R.string.perk_badge_sub),
    PlusBenefit(AppIcons.FlashOn, R.string.perk_turbo, R.string.perk_turbo_sub),
    PlusBenefit(AppIcons.GraphicEq, R.string.perk_transcripts, R.string.perk_transcripts_sub),
    PlusBenefit(AppIcons.SwitchAccount, R.string.perk_accounts, R.string.perk_accounts_sub),
    PlusBenefit(AppIcons.Videocam, R.string.perk_hdcalls, R.string.perk_hdcalls_sub),
    PlusBenefit(AppIcons.VisibilityOff, R.string.perk_incognito, R.string.perk_incognito_sub),
    PlusBenefit(AppIcons.SupportAgent, R.string.perk_support, R.string.perk_support_sub),
    PlusBenefit(AppIcons.CardGiftcard, R.string.perk_gift, R.string.perk_gift_sub)
)

/** Being built for Plus. Shown under its own heading with a "Soon" tag, never as included. */
private val PlusComing = listOf(
    PlusBenefit(AppIcons.Videocam, R.string.perk_watch, R.string.perk_watch_sub),
    PlusBenefit(AppIcons.Palette, R.string.perk_custom, R.string.perk_custom_sub),
    PlusBenefit(AppIcons.CloudUpload, R.string.perk_nolimits, R.string.perk_nolimits_sub),
    PlusBenefit(AppIcons.EmojiEmotions, R.string.perk_emoji, R.string.perk_emoji_sub),
    PlusBenefit(AppIcons.GroupAdd, R.string.perk_communities, R.string.perk_communities_sub),
    PlusBenefit(AppIcons.AttachMoney, R.string.perk_paid, R.string.perk_paid_sub),
    PlusBenefit(AppIcons.RocketLaunch, R.string.perk_early, R.string.perk_early_sub)
)

@Composable
fun AllinePlusScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop, username: String = "") {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? android.app.Activity
    val scope = rememberCoroutineScope()

    val soonVisible = remember { MutableTransitionState(false) }
    var popupTitle by remember { mutableStateOf(context.getString(R.string.plus_coming_soon)) }
    var popupMsg by remember { mutableStateOf("") }
    fun showPopup(title: String, msg: String) {
        popupTitle = title; popupMsg = msg; soonVisible.targetState = true
    }
    fun toast(msg: String) {
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
    }

    // Purchase machinery. `pollUntil` drives the browser-checkout wait loop:
    // the Paddle webhook flips entitlement server-side, we poll status (and
    // the 'plus:status' socket push usually lands first).
    var busy by remember { mutableStateOf(false) }
    var pollUntil by remember { mutableStateOf(0L) }
    var plan by remember { mutableStateOf("1tb") }
    var interval by remember { mutableStateOf("month") }
    // What can actually be bought, from the server. Yearly appears once any
    // size has a yearly price; a plan without a price can't be picked.
    var avail by remember { mutableStateOf<Map<String, Pair<Boolean, Boolean>>?>(null) }
    val yearlyOffered = avail?.values?.any { it.second } == true
    val yearly = interval == "year"
    fun canBuy(id: String): Boolean = avail?.get(id)?.let { if (yearly) it.second else it.first } ?: true
    LaunchedEffect(avail, interval) {
        if (!canBuy(plan)) PlusPlans.lastOrNull { canBuy(it.id) }?.let { plan = it.id }
    }
    val chosen = PlusPlans.first { it.id == plan }
    val plusActive = PlusState.active
    val plusStatus = PlusState.status

    LaunchedEffect(Unit) { PlusState.refresh() }
    LaunchedEffect(Unit) { avail = NetworkModule.plusPlanAvailability() }
    LaunchedEffect(pollUntil) {
        if (pollUntil == 0L) return@LaunchedEffect
        while (System.currentTimeMillis() < pollUntil && !PlusState.active) {
            kotlinx.coroutines.delay(3000)
            PlusState.refresh()
        }
        if (PlusState.active) {
            pollUntil = 0L
            showPopup(context.getString(R.string.plus_active_title), context.getString(R.string.plus_active_body))
        }
    }
    // Play-sheet / socket-driven activation while the screen is open.
    LaunchedEffect(plusActive) { if (plusActive && pollUntil > 0L) pollUntil = 0L }

    fun startSubscribe() {
        if (busy || activity == null) return
        busy = true
        scope.launch {
            val out = PlusBilling.subscribe(activity, username, plan, if (yearlyOffered) interval else "month")
            busy = false
            when (out) {
                PlusBilling.Outcome.Success ->
                    showPopup(context.getString(R.string.plus_active_title), context.getString(R.string.plus_active_body))
                PlusBilling.Outcome.Pending ->
                    showPopup(context.getString(R.string.plus_pending_title), context.getString(R.string.plus_pending_body))
                PlusBilling.Outcome.BrowserOpened -> {
                    pollUntil = System.currentTimeMillis() + 5 * 60_000L
                    toast(context.getString(R.string.plus_browser_body))
                }
                PlusBilling.Outcome.NotConfigured ->
                    showPopup(
                        context.getString(R.string.plus_coming_soon),
                        context.getString(R.string.plus_not_open)
                    )
                PlusBilling.Outcome.Cancelled -> {}
                is PlusBilling.Outcome.Error -> {
                    if (out.code == "wrong_account") showPopup(context.getString(R.string.plus_wrong_account_title), context.getString(R.string.plus_wrong_account_body))
                    else if (out.code == "already_subscribed") toast(context.getString(R.string.plus_already_other_provider))
                    else toast(context.getString(R.string.plus_purchase_failed, out.code))
                }
                PlusBilling.Outcome.PlayUnavailable -> {}
            }
        }
    }

    fun openManage() {
        if (busy) return
        scope.launch {
            when (plusStatus?.provider) {
                "paddle" -> {
                    val url = NetworkModule.paddlePortalUrl()
                    if (url != null) PlusBilling.openUrl(context, url) else toast(context.getString(R.string.plus_manage_failed))
                }
                "google" -> PlusBilling.openUrl(context, PlusBilling.playManageUrl())
                "apple" -> toast(context.getString(R.string.plus_managed_apple))
                "promo" -> toast(context.getString(R.string.plus_managed_promo))
                // Comes with Developer Pro / Max: managed where that was bought.
                "included" -> PlusBilling.openUrl(context, "https://developer.allinechat.com/billing")
                else -> {}
            }
        }
    }

    /**
     * Opposite day — grant this account Plus for free.
     *
     * The gate is entirely server-side (DEV_PLUS_USERS): this call carries no
     * secret, so it is inert for every account that isn't allowlisted. That's
     * deliberate — it means the button can ship without being a bypass. The
     * grant is a real server-verified entitlement, so every Plus gate,
     * `plus:status` push and `/me` field behaves exactly as it would for a
     * paying subscriber, which is what makes it useful for development.
     */
    fun oppositeDay() {
        if (busy) return
        busy = true
        scope.launch {
            val (status, err) = NetworkModule.devPlus(grant = !plusActive)
            busy = false
            when {
                status != null && status.plus -> {
                    PlusState.apply(status)
                    showPopup(
                        context.getString(R.string.plus_opposite_title),
                        context.getString(R.string.plus_opposite_body)
                    )
                }
                status != null -> {
                    PlusState.apply(status)
                    showPopup(context.getString(R.string.plus_opposite_back_title), context.getString(R.string.plus_opposite_back_body))
                }
                err == "forbidden" ->
                    showPopup(
                        context.getString(R.string.plus_forbidden_title),
                        context.getString(R.string.plus_forbidden_body)
                    )
                err == "already_subscribed" ->
                    showPopup(context.getString(R.string.plus_already_title), context.getString(R.string.plus_already_body))
                else -> toast(context.getString(R.string.plus_request_failed, err ?: "unknown"))
            }
        }
    }

    fun startRestore() {
        if (busy) return
        busy = true
        scope.launch {
            val st = PlusBilling.restore(context)
            busy = false
            if (st?.plus == true) showPopup(context.getString(R.string.plus_restored_title), context.getString(R.string.plus_restored_body))
            else toast(context.getString(R.string.plus_no_purchases))
        }
    }

    androidx.activity.compose.BackHandler(enabled = soonVisible.targetState) { soonVisible.targetState = false }
    androidx.activity.compose.BackHandler(enabled = !soonVisible.targetState) { onBack() }

    val contentBackdrop = rememberGlassBackdrop()
    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().glassSource(contentBackdrop),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 118.dp, bottom = 170.dp)
        ) {
            item(key = "hero") { PlusHero() }

            if (!plusActive) item(key = "plans") {
                Column {
                    if (yearlyOffered) {
                        TwoOptionSegmentedToggle(
                            options = listOf(
                                Triple("Monthly", "month", null),
                                Triple("Yearly", "year", "2 months free")
                            ),
                            selected = interval,
                            onChange = { interval = it },
                            modifier = Modifier.padding(top = 22.dp)
                        )
                    }
                    PlusPlanPicker(selected = plan, yearly = yearly, canBuy = { canBuy(it) }, onSelect = { plan = it })
                }
            }

            item(key = "label") {
                Text(
                    stringResource(R.string.plus_whats_included),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.textPrimary.copy(0.4f),
                    letterSpacing = 0.6.sp,
                    modifier = Modifier.padding(start = 8.dp, top = 26.dp, bottom = 8.dp)
                )
            }

            item(key = "benefits") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppTheme.card)
                        .padding(vertical = 4.dp)
                ) {
                    PlusBenefits.forEachIndexed { i, b ->
                        PlusBenefitRow(b, i, PlusBenefits.lastIndex)
                        if (i < PlusBenefits.lastIndex) {
                            HorizontalDivider(
                                color = AppTheme.divider,
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 66.dp)
                            )
                        }
                    }
                }
            }

            item(key = "gift") {
                PlusGiftCard(plusActive = plusActive, onToast = { toast(it) })
            }

            item(key = "redeem") {
                PlusRedeemRow(onRedeemed = { status ->
                    PlusState.apply(status)
                    showPopup(context.getString(R.string.plus_redeem_done_title), context.getString(R.string.plus_redeem_done_body))
                }, onToast = { toast(it) })
            }

            item(key = "coming-label") {
                Text(
                    stringResource(R.string.plus_coming),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.textPrimary.copy(0.4f),
                    letterSpacing = 0.6.sp,
                    modifier = Modifier.padding(start = 8.dp, top = 26.dp, bottom = 8.dp)
                )
            }

            item(key = "coming") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppTheme.card)
                        .padding(vertical = 4.dp)
                ) {
                    PlusComing.forEachIndexed { i, b ->
                        PlusBenefitRow(b, i, PlusComing.lastIndex, soon = true)
                        if (i < PlusComing.lastIndex) {
                            HorizontalDivider(
                                color = AppTheme.divider,
                                thickness = 0.5.dp,
                                modifier = Modifier.padding(start = 66.dp)
                            )
                        }
                    }
                }
            }

            // Developer entitlement toggle. Harmless to ship: the allowlist is
            // server-side, so for anyone but the developer this is a button
            // that returns 403 and shows a joke.
            item(key = "oppositeday") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = if (plusActive) stringResource(R.string.plus_opposite_off) else stringResource(R.string.plus_opposite_on),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PlusEnd.copy(alpha = if (busy) 0.4f else 0.85f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !busy) { oppositeDay() }
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }

            item(key = "foot") {
                Text(
                    "Renews automatically at ${'$'}${if (yearly) chosen.year + "/year" else chosen.price + "/month"} until cancelled. " +
                        stringResource(R.string.plus_footnote),
                    fontSize = 11.5.sp,
                    color = AppTheme.textPrimary.copy(0.35f),
                    textAlign = TextAlign.Center,
                    lineHeight = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp, start = 12.dp, end = 12.dp)
                )
            }
        }

        // Pinned header — glass chevron + centered title, like every sub-page.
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
                    backdrop = contentBackdrop,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 20.dp)
                )
                Text(
                    "Alline Plus",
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

        // Pinned subscribe/manage pill — rides above the scrolling list on a
        // soft fade-to-background scrim so content slides underneath it.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.5f to AppTheme.screenBg.copy(alpha = 0.9f),
                        1f to AppTheme.screenBg
                    )
                )
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Live status line above the pill.
            val statusLine = when {
                pollUntil > 0L -> stringResource(R.string.plus_waiting)
                plusActive && plusStatus != null -> {
                    val date = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault())
                        .format(java.util.Date(plusStatus.until))
                    if (plusStatus.state == "grace") "✦ Plus active — payment issue, update it before $date"
                    else "✦ " + (PlusPlans.firstOrNull { it.id == plusStatus.plan }?.label ?: "Plus") + " · " +
                        (if (plusStatus.interval == "year") "Yearly · " else "") +
                        (plusStatus.includedWith?.let { "Included with $it · " } ?: "") +
                        stringResource(R.string.plus_active_until) + (if (plusStatus.willRenew) "renews $date" else "ends $date")
                }
                else -> null
            }
            if (statusLine != null) {
                Text(
                    statusLine,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.accent,
                    fontFamily = SFFontFamily,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            SubscribePill(
                label = when {
                    busy -> stringResource(R.string.plus_working)
                    plusActive -> stringResource(R.string.plus_manage)
                    else -> "Subscribe for ${'$'}${if (yearly) chosen.year + "/yr" else chosen.price + "/mo"}"
                },
                onClick = { if (plusActive) openManage() else startSubscribe() }
            )
            Text(
                stringResource(R.string.plus_restore),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.45f),
                fontFamily = SFFontFamily,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { startRestore() }
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }

        // Result popup (coming soon / success / pending / wrong account) —
        // same animated scrim + springy card pop as the storage confirm dialog.
        if (soonVisible.currentState || soonVisible.targetState) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AnimatedVisibility(
                    visibleState = soonVisible,
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(160))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { soonVisible.targetState = false }
                    )
                }
                AnimatedVisibility(
                    visibleState = soonVisible,
                    enter = fadeIn(tween(200)) + scaleIn(
                        initialScale = 0.86f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium)
                    ),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.9f, animationSpec = tween(150))
                ) {
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 36.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(28.dp))
                            .background(AppTheme.card)
                            .padding(horizontal = 22.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_alline_plus),
                            contentDescription = null,
                            modifier = Modifier.size(54.dp)
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            popupTitle,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = SFFontFamily,
                            color = AppTheme.textPrimary,
                            letterSpacing = (-0.4).sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            popupMsg,
                            fontSize = 13.5.sp,
                            color = AppTheme.textPrimary.copy(0.55f),
                            textAlign = TextAlign.Center,
                            lineHeight = 19.sp
                        )
                        Spacer(Modifier.height(18.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(23.dp))
                                .background(Brush.linearGradient(PlusGradient))
                                .clickable { soonVisible.targetState = false },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                stringResource(R.string.plus_got_it),
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                fontFamily = SFRoundedFontFamily
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlusHero() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(R.drawable.ic_alline_plus),
            contentDescription = null,
            modifier = Modifier.size(96.dp)
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "Alline Plus",
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = SFFontFamily,
            letterSpacing = (-0.8).sp,
            style = TextStyle(brush = Brush.linearGradient(PlusGradient))
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.plus_tagline),
            fontSize = 13.5.sp,
            color = AppTheme.textPrimary.copy(0.5f),
            textAlign = TextAlign.Center,
            lineHeight = 19.sp
        )
    }
}

@Composable
private fun PlusBenefitRow(b: PlusBenefit, index: Int, lastIndex: Int, soon: Boolean = false) {
    // Chip color drifts blue→magenta down the list, echoing the logo.
    val base = lerp(PlusStart, PlusEnd, if (lastIndex == 0) 0f else index.toFloat() / lastIndex)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Not here yet: the whole row recedes, so it can't be read as included.
            .alpha(if (soon) 0.55f else 1f)
            .padding(start = 14.dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(
                    Brush.verticalGradient(listOf(lerp(base, Color.White, 0.14f), base))
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(b.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(b.title),
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary,
                letterSpacing = (-0.2).sp
            )
            Spacer(Modifier.height(1.dp))
            Text(
                stringResource(b.subtitle),
                fontSize = 12.5.sp,
                color = AppTheme.textPrimary.copy(0.45f),
                lineHeight = 16.sp
            )
        }
        if (soon) {
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.plus_soon),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary.copy(0.6f),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(AppTheme.textPrimary.copy(0.08f))
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun SubscribePill(label: String, onClick: () -> Unit) {
    // A soft light streak sweeps across the gradient every few seconds.
    val shimmer = rememberInfiniteTransition(label = "plusShimmer")
    val streakX by shimmer.animateFloat(
        initialValue = -500f,
        targetValue = 1700f,
        animationSpec = infiniteRepeatable(
            tween(3000, delayMillis = 500, easing = FastOutSlowInEasing),
            RepeatMode.Restart
        ),
        label = "streak"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(29.dp))
            .background(Brush.linearGradient(PlusGradient))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.linearGradient(
                        0f to Color.Transparent,
                        0.42f to Color.Transparent,
                        0.5f to Color.White.copy(alpha = 0.22f),
                        0.58f to Color.Transparent,
                        1f to Color.Transparent,
                        start = Offset(streakX, 0f),
                        end = Offset(streakX + 340f, 170f)
                    )
                )
        )
        Text(
            label,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            fontFamily = SFFontFamily,
            letterSpacing = (-0.2).sp
        )
    }
}

/** Gift Alline Plus: a week for a friend, three a month, for a paying subscriber. */
@Composable
private fun PlusGiftCard(plusActive: Boolean, onToast: (String) -> Unit) {
    if (!plusActive) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var gifts by remember { mutableStateOf<NetworkModule.PlusGifts?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { gifts = NetworkModule.getPlusGifts() }
    val g = gifts ?: return
    fun share(code: String) {
        val text = context.getString(R.string.plus_gift_share_text, code)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, text)
        }
        context.startActivity(android.content.Intent.createChooser(send, null))
    }
    Column(
        modifier = Modifier
            .padding(top = 26.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AppTheme.card)
            .padding(18.dp)
    ) {
        Text(stringResource(R.string.plus_gift_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                !g.canGift -> stringResource(R.string.plus_gift_paid_only)
                g.remaining > 0 -> stringResource(R.string.plus_gift_left, g.remaining)
                else -> stringResource(R.string.plus_gift_none_left)
            },
            fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.55f), lineHeight = 17.sp
        )
        g.gifts.take(3).forEach { gift ->
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    gift.code, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.weight(1f)
                )
                if (gift.redeemed) {
                    Text(stringResource(R.string.plus_gift_redeemed), fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.45f))
                } else {
                    Text(
                        stringResource(R.string.plus_gift_share), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = AppTheme.accent,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { share(gift.code) }.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
        if (g.canGift && g.remaining > 0) {
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(AppTheme.accent.copy(alpha = if (busy) 0.5f else 1f))
                    .clickable(enabled = !busy) {
                        busy = true
                        scope.launch {
                            val (next, err) = NetworkModule.createPlusGift()
                            busy = false
                            if (next != null) {
                                gifts = next
                                next.gifts.firstOrNull()?.let { share(it.code) }
                            } else onToast(context.getString(R.string.plus_gift_failed, err ?: "unknown"))
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.plus_gift_make), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Redeem a gift or promo code. Open to everyone: it is how a gift arrives. */
@Composable
private fun PlusRedeemRow(onRedeemed: (NetworkModule.PlusStatus) -> Unit, onToast: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AppTheme.card)
            .clickable { open = true }
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(AppIcons.CardGiftcard, contentDescription = null, tint = AppTheme.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.plus_redeem_title), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary)
    }
    if (open) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!busy) open = false },
            title = { Text(stringResource(R.string.plus_redeem_title)) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase().take(40) },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.plus_redeem_hint)) }
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = !busy && code.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch {
                            val (status, err) = NetworkModule.redeemPromo(code.trim())
                            busy = false
                            if (status != null) { open = false; code = ""; onRedeemed(status) }
                            else onToast(context.getString(when (err) {
                                "invalid_code" -> R.string.plus_redeem_err_invalid
                                "code_expired" -> R.string.plus_redeem_err_expired
                                "code_exhausted", "already_redeemed" -> R.string.plus_redeem_err_used
                                "own_gift" -> R.string.plus_redeem_err_own
                                "gift_used" -> R.string.plus_redeem_err_gift_used
                                "already_subscribed" -> R.string.plus_redeem_err_subscribed
                                else -> R.string.plus_redeem_err_invalid
                            }))
                        }
                    }
                ) { Text(stringResource(R.string.plus_redeem_action)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { open = false }) { Text(stringResource(R.string.plus_redeem_cancel)) }
            }
        )
    }
}

/** Alline Plus comes in three sizes. Prices must match the server's PLUS_PLANS
 *  (`price` per month, `year` per year: two months free). */
private data class PlusPlan(val id: String, val label: String, val price: String, val year: String, val note: String)

private val PlusPlans = listOf(
    PlusPlan("256", "256 GB", "3.99", "39.99", "10 accounts · every Plus feature except gifts"),
    PlusPlan("512", "512 GB", "5.49", "54.99", "50 accounts · every Plus feature"),
    PlusPlan("1tb", "1 TB", "6.99", "69.99", "100 accounts · every Plus feature")
)

@Composable
private fun PlusPlanPicker(selected: String, yearly: Boolean, canBuy: (String) -> Boolean, onSelect: (String) -> Unit) {
    Column(
        modifier = Modifier.padding(top = if (yearly) 12.dp else 22.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PlusPlans.forEach { p ->
            val on = p.id == selected
            val ok = canBuy(p.id)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(AppTheme.card)
                    .border(2.dp, if (on) AppTheme.accent else Color.Transparent, RoundedCornerShape(22.dp))
                    .clickable(enabled = ok, onClickLabel = p.label) { onSelect(p.id) }
                    .alpha(if (ok) 1f else 0.45f)
                    .padding(horizontal = 18.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(p.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary)
                    Text(if (ok) p.note else "Not available yet", fontSize = 12.5.sp, color = AppTheme.textPrimary.copy(0.5f))
                }
                Text("${'$'}${if (yearly) p.year else p.price}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.textPrimary)
                Text(if (yearly) " /yr" else " /mo", fontSize = 13.sp, color = AppTheme.textPrimary.copy(0.5f))
            }
        }
    }
}
