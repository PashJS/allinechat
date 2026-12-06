package com.alline.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/**
 * The account switcher: a short bottom sheet listing every identity signed in
 * on this device, with the active one ticked, and an "Add account" row while
 * there is room for another.
 *
 * Sized to its contents rather than a fixed fraction — with at most
 * [SessionManager.maxAccounts] rows it should sit low on the screen, not
 * dominate it.
 */
@Composable
fun AccountSwitcherSheet(
    activeUsername: String,
    onSwitch: (SessionManager.SavedAccount) -> Unit,
    onAddAccount: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var accounts by remember { mutableStateOf(SessionManager.accounts(context)) }

    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    fun close() { visibleState.targetState = false }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.targetState && !visibleState.currentState) onDismiss()
    }
    androidx.activity.compose.BackHandler { close() }

    Box(modifier = Modifier.fillMaxSize().zIndex(60f)) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(170))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { close() }
            )
        }

        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(250)) { it } + fadeOut(tween(160))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(AppTheme.screenBg)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) {}
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .align(Alignment.CenterHorizontally)
                        .size(width = 38.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(AppTheme.textPrimary.copy(alpha = 0.18f))
                )

                Text(
                    "Accounts",
                    fontSize = 20.sp,
                    fontFamily = SFRoundedFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.textPrimary,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 14.dp, bottom = 4.dp)
                )
                Text(
                    "${accounts.size} of ${SessionManager.maxAccounts} used",
                    fontSize = 12.5.sp,
                    fontFamily = SFFontFamily,
                    color = AppTheme.textPrimary.copy(0.45f),
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 14.dp)
                )

                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Up to 100 accounts: the list scrolls, and "Add account"
                    // below it stays in view.
                    Column(
                        modifier = Modifier
                            .heightIn(max = 430.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                    accounts.forEach { acc ->
                        val isActive = acc.user.username.equals(activeUsername, ignoreCase = true)
                        AccountSwitcherRow(
                            account = acc,
                            active = isActive,
                            onClick = { if (!isActive) { onSwitch(acc); close() } },
                            // The active account signs out through Log Out on
                            // the You page, which does the full teardown; this
                            // × is only for the ones sitting idle in the roster.
                            onRemove = if (isActive) null else {
                                {
                                    SessionManager.forgetAccount(context, acc.user.username)
                                    accounts = SessionManager.accounts(context)
                                }
                            }
                        )
                    }
                    }

                    if (accounts.size < SessionManager.maxAccounts) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(AppTheme.card)
                                .border(0.5.dp, AppTheme.divider, RoundedCornerShape(20.dp))
                                .clickable { onAddAccount(); close() }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(AppTheme.accent.copy(0.13f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(AppIcons.Add, null, tint = AppTheme.accent, modifier = Modifier.size(21.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Text(
                                "Add account",
                                fontSize = 16.sp,
                                fontFamily = SFFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = AppTheme.accent
                            )
                        }
                    } else {
                        Text(
                            if (PlusState.active) "You've reached the limit of ${SessionManager.maxAccounts} accounts on this device." +
                                (if (SessionManager.maxAccounts < SessionManager.MAX_ACCOUNTS_PLUS) " A bigger Alline Plus plan allows more." else "")
                            else "You've reached the limit of ${SessionManager.MAX_ACCOUNTS_FREE} accounts on this device. Alline Plus allows up to ${SessionManager.MAX_ACCOUNTS_PLUS}.",
                            fontSize = 12.5.sp,
                            fontFamily = SFFontFamily,
                            color = AppTheme.textPrimary.copy(0.4f),
                            modifier = Modifier.padding(start = 6.dp, top = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSwitcherRow(
    account: SessionManager.SavedAccount,
    active: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (active) AppTheme.accent.copy(0.10f) else AppTheme.card)
            .border(
                0.5.dp,
                if (active) AppTheme.accent.copy(0.35f) else AppTheme.divider,
                RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidAvatar(
            name = account.user.username,
            avatarUrl = account.user.avatar,
            modifier = Modifier.size(44.dp),
            fontSize = 18.sp
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                account.user.name?.takeIf { it.isNotBlank() } ?: account.user.username,
                fontSize = 16.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary,
                maxLines = 1
            )
            Text(
                "@${account.user.username.lowercase()}",
                fontSize = 12.5.sp,
                fontFamily = SFFontFamily,
                color = AppTheme.textPrimary.copy(0.45f),
                maxLines = 1
            )
        }
        if (active) {
            Icon(AppIcons.Check, "Current account", tint = AppTheme.accent, modifier = Modifier.size(20.dp))
        } else if (onRemove != null) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { onRemove() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    AppIcons.Close, "Remove account",
                    tint = AppTheme.textPrimary.copy(0.3f),
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
