package com.alline.chat

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alline.liquidglass.GlassBackdrop
import com.alline.liquidglass.rememberGlassBackdrop
import kotlinx.coroutines.launch
import com.alline.liquidglass.components.GlassBackButton
import com.alline.liquidglass.components.GlassToggle

/**
 * Alline Plus → the ✦ badge shown next to your name.
 *
 * The preference is account-level, not per-device: it governs what OTHER people
 * see, so [NetworkModule.setPlusBadge] persists it on the server and every
 * client the user signs in on reflects it. [PlusState] is the entitlement
 * source; this only controls visibility of a perk the user already has.
 */
object PlusBadgeState {
    /** Mirrors the server's `plusBadge`; defaults ON so the perk is visible
     *  the moment someone subscribes, without hunting for a switch. */
    var enabled by mutableStateOf(true)
        private set

    fun apply(value: Boolean) { enabled = value }

    /** True only when the account is entitled AND hasn't hidden the badge —
     *  the single check every render site should use for YOUR OWN name. */
    val visible: Boolean get() = PlusState.active && enabled

    // ── Other people's badges ────────────────────────────────────────────────
    // The server sends `plus: true|false` alongside usernames in /chats,
    // /users, /search and /api/u — already resolved (entitled AND not hidden),
    // so clients never re-derive it. Anything that learns a username's state
    // records it here, and every render site reads from one place. Backed by a
    // snapshot map so a late arrival recomposes the badge in.
    private val others = mutableStateMapOf<String, Boolean>()

    /** The signed-in account, so [has] can answer for your own name from the
     *  live entitlement rather than a cached server field. */
    private var selfUsername: String = ""
    fun setSelf(username: String?) { selfUsername = username?.trim()?.lowercase().orEmpty() }

    fun note(username: String?, plus: Boolean) {
        val k = username?.trim()?.lowercase().orEmpty()
        if (k.isNotEmpty()) others[k] = plus
    }

    /** Does this user display a badge? Unknown users read as false, so a badge
     *  only ever appears on a positive answer from the server. */
    fun has(username: String?): Boolean {
        val k = username?.trim()?.lowercase().orEmpty()
        if (k.isEmpty()) return false
        if (k.isNotEmpty() && k == selfUsername) return visible
        return others[k] == true
    }
}

/** Badge for [username], or nothing. Drop next to any name in the app. */
@Composable
fun PlusBadgeFor(username: String?, size: Int = 13, leadingSpace: Dp = 4.dp) {
    if (!PlusBadgeState.has(username)) return
    Spacer(Modifier.width(leadingSpace))
    PlusBadgeMark(size = size)
}

/** The ✦ mark itself, in the Plus gradient. Drop next to any name. */
@Composable
fun PlusBadgeMark(size: Int = 13) {
    Text(
        "✦",
        fontSize = size.sp,
        fontWeight = FontWeight.Bold,
        style = LocalTextStyle.current.copy(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF0062FF), Color(0xFFDD00FF))
            )
        )
    )
}

@Composable
fun PlusBadgeScreen(onBack: () -> Unit, masterBackdrop: GlassBackdrop, displayName: String) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(PlusBadgeState.enabled) }
    val isPlus = PlusState.active

    androidx.activity.compose.BackHandler { onBack() }

    // Slow shimmer reused from the Plus visual language.
    val shimmer = rememberInfiniteTransition(label = "badgeGlow")
    val shift by shimmer.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "badgeGlowShift"
    )
    val sweep = if (AppTheme.motionReduced) 0.5f else shift

    Box(modifier = Modifier.fillMaxSize().background(AppTheme.screenBg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 20.dp, end = 20.dp, top = 118.dp)
        ) {
            // Live preview — the user's own name exactly as others would see it.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(AppTheme.card)
                    .padding(vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF0062FF), Color(0xFFDD00FF))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        displayName.take(1).uppercase(),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        displayName,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppTheme.textPrimary
                    )
                    if (enabled && isPlus) {
                        Spacer(Modifier.width(6.dp))
                        PlusBadgeMark(size = 16)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (enabled && isPlus) "This is how others see you" else "Badge hidden",
                    fontSize = 12.5.sp,
                    color = AppTheme.textPrimary.copy(0.45f)
                )
            }

            Spacer(Modifier.height(22.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(AppTheme.card)
                    .padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        "Show Plus badge",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = LocalTextStyle.current.copy(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF0062FF), Color(0xFFDD00FF),
                                    Color(0xFF00E0FF), Color(0xFF0062FF)
                                ),
                                start = Offset(-600f + sweep * 900f, 0f),
                                end = Offset(sweep * 900f, 0f)
                            )
                        )
                    )
                    Text(
                        "Displays ✦ next to your name in chats, groups and your profile.",
                        fontSize = 12.5.sp,
                        color = AppTheme.textPrimary.copy(0.45f),
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
                // The app's own switch, not Material's.
                GlassToggle(
                    checked = enabled && isPlus,
                    onCheckedChange = { want ->
                        if (!isPlus || busy) return@GlassToggle
                        enabled = want            // optimistic — server is authority
                        busy = true
                        scope.launch {
                            val result = NetworkModule.setPlusBadge(want)
                            busy = false
                            if (result == null) enabled = !want   // failed → revert
                            else PlusBadgeState.apply(result)
                        }
                    },
                    backdrop = masterBackdrop,
                    accent = AppTheme.accent
                )
            }

            if (!isPlus) {
                Spacer(Modifier.height(14.dp))
                Text(
                    "The ✦ badge is an Alline Plus feature. Subscribe to turn it on.",
                    fontSize = 13.sp,
                    color = AppTheme.textPrimary.copy(0.5f),
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                )
            }
        }

        // Pinned header — matches every other sub-page.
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
                    backdrop = masterBackdrop,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 20.dp)
                )
                Text(
                    "Plus badge",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppTheme.textPrimary,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }
    }
}
