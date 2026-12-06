package com.alline.chat

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alline.liquidglass.GlassSurface
import com.alline.liquidglass.components.GlassIcon
import com.alline.liquidglass.components.GlassTabBar
import com.alline.liquidglass.GlassBackdrop
import com.kyant.shapes.Capsule

// ═══════════════ AUTHENTIC LIQUID SESSION MANAGER ═══════════════
/**
 * Persists the logged-in user record + Bearer auth token.
 *
 * Storage: [EncryptedSharedPreferences] backed by an AES-256-GCM master
 * key in the AndroidKeyStore. The prefs file on disk holds only
 * ciphertext, so malware that can read /data/data/.../shared_prefs gets
 * an unusable blob instead of a Bearer token it could replay.
 *
 * The previous version used plain [SharedPreferences]; we transparently
 * migrate the old `alline_session` XML into the encrypted file on first
 * load if it exists, then delete the plaintext copy.
 */
object SessionManager {
    private const val LEGACY_PREF_NAME = "alline_session"
    private const val ENC_PREF_NAME = "alline_session_enc"
    private const val KEY_USER = "current_user"
    private const val KEY_TOKEN = "auth_token"

    // In-memory fallback holding the session only for the current process when
    // the encrypted store is unavailable. We deliberately DO NOT persist the
    // Bearer token to plaintext disk: a token on disk in cleartext is a
    // replayable credential any malware with fs access could lift. Failing
    // closed here means "re-login on next cold start" instead of a silent
    // downgrade to an unencrypted token file.
    @Volatile private var memUser: String? = null
    @Volatile private var memToken: String? = null
    @Volatile private var encFailed = false

    private fun encPrefs(context: Context): android.content.SharedPreferences {
        val masterKey = androidx.security.crypto.MasterKey.Builder(context)
            .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
            .build()
        return androidx.security.crypto.EncryptedSharedPreferences.create(
            context,
            ENC_PREF_NAME,
            masterKey,
            androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    /** The encrypted store, or null if the keystore is broken (→ in-memory fallback). */
    private fun prefs(context: Context): android.content.SharedPreferences? {
        val enc = runCatching { encPrefs(context) }.getOrNull()
        if (enc == null) {
            // Keystore initialisation failed (very rare — corrupt keystore, OEM
            // bug). FAIL CLOSED: keep the session in memory for this process,
            // never write the token out in cleartext.
            if (!encFailed) {
                encFailed = true
                DebugState.log("Session", "EncryptedSharedPreferences unavailable — session kept in-memory only (NOT persisted in cleartext)")
            }
            return null
        }
        // One-shot migration from legacy plaintext prefs. If the encrypted
        // store is empty and the legacy file has a token, copy it in and
        // wipe the plaintext. After that, every subsequent access reads
        // straight from the encrypted store.
        if (enc.getString(KEY_TOKEN, null) == null) {
            val legacy = context.getSharedPreferences(LEGACY_PREF_NAME, Context.MODE_PRIVATE)
            val legacyUser = legacy.getString(KEY_USER, null)
            val legacyToken = legacy.getString(KEY_TOKEN, null)
            if (legacyUser != null || legacyToken != null) {
                val editor = enc.edit()
                if (legacyUser != null) editor.putString(KEY_USER, legacyUser)
                if (legacyToken != null) editor.putString(KEY_TOKEN, legacyToken)
                editor.apply()
                legacy.edit().clear().apply()
            }
        }
        return enc
    }

    fun saveUser(context: Context, user: UserInfo, token: String? = null) {
        val json = kotlinx.serialization.json.Json.encodeToString(UserInfo.serializer(), user)
        val p = prefs(context)
        if (p == null) {
            // Fail-closed path: hold in memory only.
            memUser = json
            if (token != null) memToken = token
        } else {
            val editor = p.edit().putString(KEY_USER, json)
            if (token != null) editor.putString(KEY_TOKEN, token)
            editor.apply()
        }
        if (token != null) NetworkModule.setAuthToken(token)
        // Every successful sign-in also joins the roster, so the account
        // switcher lists it without a separate "add to switcher" step.
        if (token != null) rememberAccount(context, user, token)
    }

    // ─── Multiple accounts ───
    // Up to [maxAccounts] signed-in identities on one device. Each carries its
    // own bearer token, so switching is a swap of the active pair rather than a
    // re-login. The roster lives in the SAME encrypted store as the session —
    // these are credentials, and none of them may touch plaintext disk.

    const val MAX_ACCOUNTS_FREE = 3
    /** The most any plan allows (Alline Plus 1 TB). */
    const val MAX_ACCOUNTS_PLUS = 100

    /**
     * How many accounts this device may hold: an Alline Plus perk set by the
     * plan, read from the signed-in account's server-verified entitlement —
     * 10 on 256 GB, 50 on 512 GB, 100 on 1 TB. Losing Plus, or moving to a
     * smaller plan, never signs anyone out: it only stops new accounts being
     * added. Must match the server's PLUS_PLANS.
     */
    val maxAccounts: Int get() = if (!PlusState.active) MAX_ACCOUNTS_FREE else when (PlusState.status?.plan) {
        "256" -> 10
        "512" -> 50
        else -> MAX_ACCOUNTS_PLUS
    }
    private const val KEY_ROSTER = "accounts"

    @kotlinx.serialization.Serializable
    data class SavedAccount(val user: UserInfo, val token: String)

    @Volatile private var memRoster: String? = null

    private val rosterJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun accounts(context: Context): List<SavedAccount> {
        val raw = prefs(context)?.getString(KEY_ROSTER, null) ?: memRoster ?: return emptyList()
        return runCatching {
            rosterJson.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(SavedAccount.serializer()), raw
            )
        }.getOrDefault(emptyList())
    }

    private fun writeAccounts(context: Context, list: List<SavedAccount>) {
        val raw = rosterJson.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(SavedAccount.serializer()), list
        )
        val p = prefs(context)
        if (p == null) memRoster = raw else p.edit().putString(KEY_ROSTER, raw).apply()
    }

    /** Adds or refreshes an account. Signing back into a known account replaces its token. */
    fun rememberAccount(context: Context, user: UserInfo, token: String) {
        val existing = accounts(context)
        val without = existing.filterNot { it.user.username.equals(user.username, ignoreCase = true) }
        // A new identity beyond the cap is dropped rather than evicting someone
        // — the UI stops offering "Add account" at the cap, so this is only a
        // backstop against a race.
        if (without.size >= maxAccounts && without.size == existing.size) return
        writeAccounts(context, without + SavedAccount(user, token))
    }

    /** Makes a roster account the active session. */
    fun switchTo(context: Context, account: SavedAccount) {
        // Drop the previous account's socket before the token changes, or it
        // keeps delivering the old identity's events into the new session.
        NetworkModule.clearSocket()
        val json = kotlinx.serialization.json.Json.encodeToString(UserInfo.serializer(), account.user)
        val p = prefs(context)
        if (p == null) {
            memUser = json
            memToken = account.token
        } else {
            p.edit().putString(KEY_USER, json).putString(KEY_TOKEN, account.token).apply()
        }
        NetworkModule.setAuthToken(account.token)
    }

    /** Forgets one account. Signing out of the ACTIVE one also clears the session. */
    fun forgetAccount(context: Context, username: String) {
        writeAccounts(context, accounts(context).filterNot { it.user.username.equals(username, ignoreCase = true) })
        if (getUser(context)?.username.equals(username, ignoreCase = true)) {
            clearActiveOnly(context)
        }
    }

    /**
     * Signs out of the current session but KEEPS the roster, so the login screen
     * can add another identity without throwing away the ones already there.
     */
    fun clearActiveOnly(context: Context) {
        memUser = null
        memToken = null
        prefs(context)?.edit()?.remove(KEY_USER)?.remove(KEY_TOKEN)?.apply()
        NetworkModule.setAuthToken(null)
        NetworkModule.clearSocket()
    }

    fun getUser(context: Context): UserInfo? {
        val json = prefs(context)?.getString(KEY_USER, null) ?: memUser ?: return null
        return try {
            kotlinx.serialization.json.Json.decodeFromString(UserInfo.serializer(), json)
        } catch (e: Exception) {
            null
        }
    }

    fun getToken(context: Context): String? = prefs(context)?.getString(KEY_TOKEN, null) ?: memToken

    /** Restores the persisted token into NetworkModule on app start. Call once at startup. */
    fun restoreToken(context: Context) {
        NetworkModule.setAuthToken(getToken(context))
    }

    /**
     * Loads the saved session. If a saved user exists but has no auth token
     * (e.g. the install predates token-auth, or tokens.json was wiped server-side),
     * the session is unrecoverable — clear it and return null so the app routes the
     * user back to the login flow exactly once. We never clear on any other condition,
     * so a logged-in user stays logged in across app restarts and network blips.
     */
    fun ensureValidSession(context: Context): UserInfo? {
        val user = getUser(context) ?: return null
        val token = getToken(context)
        if (token.isNullOrBlank()) {
            clear(context)
            return null
        }
        NetworkModule.setAuthToken(token)
        return user
    }

    fun clear(context: Context) {
        // The cached inbox and message history belong to the session that
        // created them. Cleared HERE rather than at each sign-out call site,
        // so no future one can forget and leave a signed-out account's
        // conversations readable on the device.
        getUser(context)?.username?.let { ChatCache.clearAccount(context, it) }
        // Logging out drops THIS account from the roster but leaves the others
        // intact — signing out of one identity shouldn't forget the rest.
        val remaining = getUser(context)?.username?.let { me ->
            accounts(context).filterNot { it.user.username.equals(me, ignoreCase = true) }
        } ?: accounts(context)
        memUser = null
        memToken = null
        memRoster = null
        prefs(context)?.edit()?.clear()?.apply()
        if (remaining.isNotEmpty()) writeAccounts(context, remaining)
        // Also nuke the legacy file in case anything wrote there.
        context.getSharedPreferences(LEGACY_PREF_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        NetworkModule.setAuthToken(null)
        NetworkModule.clearSocket()
    }
}

// ═══════════════ GLASS: THE LIQUID GLASS LIBRARY'S COMPONENTS ═══════════════
// Every glass control in the app is one of :liquidglass's (GlassButton, GlassIconButton,
// GlassBackButton, GlassTextField, GlassSearchField, GlassToggle, GlassSlider, GlassTabBar,
// GlassMenuButton, GlassSurface), with the library's own styles: the same as the preview app.
// What follows only fits the app's tab content into the glass tab bar.

val LocalLiquidBottomTabScale = staticCompositionLocalOf<() -> Float> { { 1f } }

/** The app's footer: the glass tab bar, with tabs of the app's own ([LiquidBottomTab]). */
@Composable
fun LiquidBottomTabs(
    selectedTabIndex: () -> Int,
    onTabSelected: (index: Int) -> Unit,
    backdrop: GlassBackdrop,
    tabsCount: Int,
    modifier: Modifier = Modifier,
    accentColor: Color = AppTheme.accent,
    /** Landscape: a vertical rail down the right edge, the same glass on its side. */
    vertical: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    // drawn on the bar as they colour themselves, and seen by the indicator in the accent
    GlassTabBar(
        count = tabsCount,
        selected = selectedTabIndex(),
        onSelect = onTabSelected,
        backdrop = backdrop,
        modifier = modifier,
        accent = accentColor,
        barHeight = if (vertical) 64.dp else 58.dp,
        vertical = vertical,
        // Flat: the bar is the docked strip HomeScreen draws, not a floating pill.
        barGlass = !com.alline.liquidglass.GlassMaterial.flat,
    ) { iconScale, interactive ->
        CompositionLocalProvider(
            LocalLiquidBottomTabScale provides iconScale,
            LocalLiquidBottomTabInteractive provides interactive,
        ) {
            content()
        }
    }
}

/** False in the copy of the tabs only the tab bar's indicator sees: it takes no touches. */
val LocalLiquidBottomTabInteractive = staticCompositionLocalOf { true }

/**
 * One tab of [LiquidBottomTabs]. The bar takes every touch itself (a tap picks the tab, a
 * hold or drag takes the indicator), as the preview's tabs do; a click handler here would
 * swallow the touch first and the indicator could never be held, so the tab only tells
 * accessibility what it is.
 */
@Composable
fun RowScope.LiquidBottomTab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val scale = LocalLiquidBottomTabScale.current
    val interactive = LocalLiquidBottomTabInteractive.current
    Column(
        modifier
            .clip(Capsule())
            .then(
                if (interactive) Modifier.semantics {
                    role = Role.Tab
                    onClick { onClick(); true }
                } else Modifier
            )
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val scale = scale()
                scaleX = scale
                scaleY = scale
            },
        verticalArrangement = Arrangement.spacedBy(2f.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

@Composable
fun LiquidChatLogo(modifier: Modifier = Modifier) {
    val scale by rememberInfiniteTransition().animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(3000, easing = EaseInOutCubic), RepeatMode.Reverse)
    )
    Box(
        modifier = modifier
            .size(120.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        contentAlignment = Alignment.Center
    ) {
        // No circular clip and no crop — the mark stands on its own instead of
        // being punched out of a round frame that isn't part of the logo.
        Image(
            painter = painterResource(id = R.drawable.newapplogo),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit
        )
    }
}

/** A disc of glass floating gently, with a symbol in the accent (the sign-up steps). */
@Composable
fun AnimatedLiquidIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, backdrop: GlassBackdrop) {
    val float by rememberInfiniteTransition().animateFloat(
        initialValue = -8f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(tween(2000, easing = EaseInOutSine), RepeatMode.Reverse)
    )
    GlassSurface(
        backdrop,
        Modifier
            .size(100.dp)
            .graphicsLayer { translationY = float.dp.toPx() },
    ) {
        GlassIcon(icon, null, size = 48.dp, tint = AppTheme.accent)
    }
}
