package com.alline.chat

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.shapes.Capsule
import com.alline.liquidglass.glass
import com.alline.liquidglass.rememberGlassState

/**
 * Which 1:1 chats are secret, mirrored on-device.
 *
 * The server owns the truth (`/chats` reports `secret`), but several things
 * need the answer synchronously and off the main thread — the encryption choke
 * point, the screenshot flag, the biometric gate — so the flag is cached here
 * as each chat list arrives.
 */
object SecretChatStore {
    private const val PREFS = "alline_secret"
    private const val KEY = "secret_peers"

    /** Lowercased peer usernames. Snapshot state, so the UI tracks it live. */
    var peers by mutableStateOf<Set<String>>(emptySet())
        private set

    private var loaded = false

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ensure(context: Context) {
        if (loaded) return
        loaded = true
        peers = prefs(context).getStringSet(KEY, emptySet())?.toSet() ?: emptySet()
    }

    fun isSecret(context: Context, peer: String?): Boolean {
        if (peer.isNullOrBlank()) return false
        ensure(context)
        return peers.contains(peer.trim().lowercase())
    }

    /** Same question without a Context — for call sites deep in the send path. */
    fun isSecret(peer: String?): Boolean {
        if (peer.isNullOrBlank()) return false
        return peers.contains(peer.trim().lowercase())
    }

    fun set(context: Context, peer: String, secret: Boolean) {
        ensure(context)
        val p = peer.trim().lowercase()
        val next = if (secret) peers + p else peers - p
        if (next == peers) return
        peers = next
        // getStringSet hands back a shared instance you must not mutate.
        prefs(context).edit().putStringSet(KEY, next.toMutableSet()).apply()
    }

    /** Reconciles the cache with a freshly-fetched chat list. */
    fun sync(context: Context, secretPeers: Collection<String>) {
        ensure(context)
        val next = secretPeers.map { it.trim().lowercase() }.toSet()
        if (next == peers) return
        peers = next
        prefs(context).edit().putStringSet(KEY, next.toMutableSet()).apply()
    }
}

/**
 * "Start a secret chat?" — the confirmation before a request goes out. Deliberately
 * spells out that the other person has to agree, because nothing happens until
 * they do and a silent "nothing happened" would read as a bug.
 */
@Composable
fun SecretChatRequestDialog(
    contactName: String,
    onRequest: () -> Unit,
    onDismiss: () -> Unit
) {
    if (com.alline.liquidglass.GlassMaterial.flat) {
        FlatAlert(
            "Start a secret chat?",
            "You and $contactName will start a secret chat after they approve your request.",
            listOf(FlatAlertAction("Cancel", onClick = onDismiss), FlatAlertAction("Request", preferred = true, onClick = onRequest)),
            onDismiss
        )
        return
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(34.dp))
                .background(AppTheme.card)
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(AppTheme.accent.copy(0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.Lock, null, tint = AppTheme.accent, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Start a secret chat?",
                color = AppTheme.textPrimary,
                fontSize = 20.sp,
                fontFamily = SFRoundedFontFamily,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "You and $contactName will start a secret chat after they approve your request.",
                color = AppTheme.textPrimary.copy(alpha = 0.7f),
                fontSize = 14.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(20.dp))
            SecretPill("Request", AppTheme.accent, Color.White, onRequest)
            Spacer(Modifier.height(10.dp))
            SecretPill("Cancel", AppTheme.cardAlt, AppTheme.accent, onDismiss)
        }
    }
}

@Composable
private fun SecretPill(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 17.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
    }
}

/**
 * The incoming-request banner: a full-width liquid-glass capsule pinned under
 * the chat header, with a lock, who's asking, and the two answers.
 *
 * [waiting] flips it to the sender's side of the same request — same capsule,
 * no buttons — so the person who asked can see their request is still open
 * rather than wondering whether it sent.
 */
@Composable
fun SecretRequestPill(
    visible: Boolean,
    contactName: String,
    waiting: Boolean,
    backdrop: com.alline.liquidglass.GlassBackdrop,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)) + expandVertically(tween(260)) + scaleIn(tween(240), initialScale = 0.94f),
        exit = fadeOut(tween(160)) + shrinkVertically(tween(200)) + scaleOut(tween(180), targetScale = 0.94f),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .glass(backdrop, rememberGlassState(backdrop))
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(AppIcons.Lock, null, tint = AppTheme.accent, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                if (waiting) "Secret chat requested. Waiting for $contactName."
                else "$contactName sent you a secret chat request.",
                fontSize = 13.sp,
                fontFamily = SFFontFamily,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.textPrimary,
                maxLines = 2,
                modifier = Modifier.weight(1f)
            )
            if (!waiting) {
                Spacer(Modifier.width(8.dp))
                SecretMiniButton("Approve", AppTheme.accent, Color.White, onApprove)
                Spacer(Modifier.width(6.dp))
                SecretMiniButton("Decline", AppTheme.textPrimary.copy(0.10f), AppTheme.textPrimary, onDecline)
            }
        }
    }
}

@Composable
private fun SecretMiniButton(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = onClick
            )
            .padding(horizontal = 13.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontSize = 12.5.sp, fontFamily = SFRoundedFontFamily, fontWeight = FontWeight.Bold)
    }
}
