package com.alline.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * App Lock — an optional biometric / device-credential gate on app open and
 * resume. Defense-in-depth for a stolen/unlocked phone: even with the session
 * token on disk, the UI stays locked until the user authenticates. State is
 * Compose-observable so [MainApp] can render the lock overlay reactively.
 */
object AppLock {
    private const val PREFS = "alline_applock"
    private const val KEY_ENABLED = "enabled"
    private var prefs: SharedPreferences? = null

    /** Whether App Lock is turned on. */
    var enabled by mutableStateOf(false)
        private set
    /** Whether the app is currently locked (needs authentication to proceed). */
    var locked by mutableStateOf(false)

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabled = prefs?.getBoolean(KEY_ENABLED, false) == true
        // Start locked if the feature is on (a cold start should require auth).
        locked = enabled
    }

    /** Can this device actually do biometric OR device-credential auth? */
    fun available(context: Context): Boolean {
        val bm = BiometricManager.from(context)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        return bm.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun setEnabled(context: Context, value: Boolean) {
        enabled = value
        prefs?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
        // Enabling doesn't immediately lock the current foreground session; it
        // takes effect on the next background→foreground transition.
        if (!value) locked = false
    }

    /**
     * When the app was last backgrounded, so [onForeground] can decide whether
     * enough time has passed to re-lock. 0 = not currently backgrounded.
     */
    private var backgroundedAt = 0L

    /** Called when the app goes to background — start the auto-lock clock. */
    fun onBackground() {
        if (!enabled) return
        backgroundedAt = System.currentTimeMillis()
        // Privacy → Auto-lock "Immediately" keeps the original behaviour of
        // locking the instant you leave; any other choice defers to
        // onForeground so a quick app-switch doesn't demand a fingerprint.
        if (PrivacySettings.autoLockMinutes <= 0) locked = true
    }

    /**
     * Called when the app returns to the foreground. Locks only once the
     * user's chosen grace period has actually elapsed.
     */
    fun onForeground() {
        if (!enabled) return
        val since = backgroundedAt
        backgroundedAt = 0L
        if (since == 0L) return
        val graceMs = PrivacySettings.autoLockMinutes.coerceAtLeast(0) * 60_000L
        if (System.currentTimeMillis() - since >= graceMs) locked = true
    }

    /**
     * One-off biometric / device-credential prompt for a sensitive action
     * (e.g. blocking the main device). [onResult] gets true on success.
     */
    fun prompt(activity: FragmentActivity, title: String, subtitle: String, onResult: (Boolean) -> Unit) {
        val executor = ContextCompat.getMainExecutor(activity)
        val bp = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onResult(true) }
            override fun onAuthenticationError(code: Int, err: CharSequence) { onResult(false) }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        runCatching { bp.authenticate(info) }.onFailure { onResult(false) }
    }

    /**
     * Biometrics ONLY — no PIN / pattern / password fallback. Secret chats use
     * this: a device credential is something a person standing over your
     * shoulder can watch you type, which defeats the point of the gate.
     * [onResult] gets false when the user cancels or no biometric is enrolled.
     */
    fun promptBiometricOnly(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onResult: (Boolean) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val bp = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onResult(true) }
            override fun onAuthenticationError(code: Int, err: CharSequence) { onResult(false) }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            // Required when DEVICE_CREDENTIAL isn't allowed — without it the
            // prompt has no way to be dismissed.
            .setNegativeButtonText("Cancel")
            .build()
        runCatching { bp.authenticate(info) }.onFailure { onResult(false) }
    }

    /** Prompt for biometric / device credential; unlocks on success. */
    fun authenticate(activity: FragmentActivity) {
        if (!locked) return
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                locked = false
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Alline Chat")
            .setSubtitle("Verify it's you to continue")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        runCatching { prompt.authenticate(info) }
    }
}
