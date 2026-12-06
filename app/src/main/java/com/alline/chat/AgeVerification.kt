package com.alline.chat

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.play.agesignals.AgeSignalsAccessRequest
import com.google.android.play.agesignals.AgeSignalsException
import com.google.android.play.agesignals.AgeSignalsManagerFactory
import com.google.android.play.agesignals.AgeSignalsRequest
import com.google.android.play.agesignals.model.AgeSignalsStatus
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Age assurance for **Media Controlling → Show 18+ content**.
 *
 * Tier 1 of the waterfall in `server/src/age.ts`: the Play Store already knows
 * the user's age band, because a parent set it or the user verified it with
 * Google. The Play Age Signals API hands us that band — `0-12`, `13-15`,
 * `16-17`, `18+` — with **no birthdate, no document and no selfie**. Nothing
 * biometric is captured, nothing sensitive is stored, and it costs nothing.
 *
 * This also happens to be what the state App Store Accountability Acts expect
 * developers to consume (Texas in force since 1 Jan 2026, Louisiana 1 Jul 2026),
 * so it is worth having even independently of the 18+ cover.
 *
 * The verdict lives on the **account**, server-side, not on this device — so
 * verifying once on Android carries to web, iOS and Windows. The local mirror
 * here exists only so the UI can render before `/age/v1/status` returns.
 *
 * Tier 2 (an active Alline Plus card) is applied by the server; tiers 3/4
 * (facial estimation, self-declared) are not wired on Android and don't need
 * to be — every Play user has a band available.
 */
object AgeVerification {
    private var prefs: SharedPreferences? = null

    /** Server verdict: this account belongs to an adult. */
    var verified by mutableStateOf(false); private set
    /** How that was established: platform | card | facial | declared. */
    var method by mutableStateOf(""); private set
    /** The band we were told, e.g. "18+" or "13-15". Never an exact age. */
    var band by mutableStateOf(""); private set

    /** The user's own preference. Only meaningful once [verified]. */
    var show18 by mutableStateOf(false); private set

    /** Last failure, for the settings UI to explain itself. */
    var lastError by mutableStateOf<String?>(null)

    /**
     * The single question the rest of the app asks. Both halves are required:
     * being an adult doesn't mean wanting explicit media unblurred by default.
     */
    val canReveal: Boolean get() = verified && show18

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("age_verification", Context.MODE_PRIVATE)
        prefs = p
        verified = p.getBoolean(K_VERIFIED, false)
        method = p.getString(K_METHOD, "") ?: ""
        band = p.getString(K_BAND, "") ?: ""
        show18 = p.getBoolean(K_SHOW18, false)
    }

    // `choose…` rather than `set…`: a setShow18 would collide on the JVM with
    // the setter Kotlin generates for the `show18` property.
    fun chooseShow18(value: Boolean) {
        // Can't opt into seeing 18+ media without an adult verdict. The settings
        // row won't offer it, but the store refuses independently so a stale
        // toggle can never leak through.
        val v = value && verified
        show18 = v
        prefs?.edit()?.putBoolean(K_SHOW18, v)?.apply()
    }

    /** Apply a verdict from `/me` or any of the age endpoints. */
    fun apply(status: AgeStatus?) {
        val s = status ?: return
        verified = s.verified
        method = s.method
        band = s.band
        if (!s.verified && show18) {
            // The claim went away (subscription lapsed, or the user reset it) —
            // re-cover immediately rather than waiting for the next launch.
            show18 = false
        }
        prefs?.edit()
            ?.putBoolean(K_VERIFIED, verified)
            ?.putString(K_METHOD, method)
            ?.putString(K_BAND, band)
            ?.putBoolean(K_SHOW18, show18)
            ?.apply()
    }

    /** Pull the authoritative verdict. Safe to call on every launch. */
    suspend fun refresh() {
        apply(NetworkModule.ageStatus())
    }

    // ── Play Age Signals ────────────────────────────────────────────────────

    enum class Outcome {
        /** Band received and posted; read [verified] for the verdict. */
        RESOLVED,
        /** User (or parent) genuinely declined the sharing prompt. */
        DECLINED,
        /** Play needs the user to verify their age in the Play Store first. */
        NEEDS_PLAY_STORE,
        /**
         * The app wasn't installed by Play (adb / sideload / another store), so
         * Play has no ownership record and returns NOT_SHARED without ever
         * showing a prompt. Indistinguishable from [DECLINED] at the API level,
         * which is why we check the install source rather than guessing.
         */
        NOT_PLAY_INSTALL,
        /** Play Age Signals isn't usable here (no Play Store, old version). */
        UNAVAILABLE
    }

    /**
     * Whether Google Play installed this build. Play Age Signals only returns a
     * real band for apps the signed-in account actually owns; a debug APK
     * pushed over adb has `installingPackageName == null` and silently comes
     * back NOT_SHARED.
     */
    fun isPlayInstall(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        val installer = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(context.packageName)
        }
        installer == "com.android.vending"
    }.getOrDefault(false)

    /**
     * Runs the two-step Play flow and posts the resulting band to our server.
     *
     * Step 1 [requestAgeSignalsAccess] may render Play's own consent sheet, so
     * it needs a real Activity. Only when it comes back SHARED are we allowed
     * to read the band in step 2.
     */
    suspend fun requestPlatformSignal(activity: Activity): Outcome {
        lastError = null
        return try {
            val manager = AgeSignalsManagerFactory.create(activity.applicationContext)

            val access = suspendCancellableCoroutine<Int?> { cont ->
                manager.requestAgeSignalsAccess(
                    AgeSignalsAccessRequest.builder().setActivity(activity).build()
                )
                    .addOnSuccessListener { r -> if (cont.isActive) cont.resume(r.ageSignalsStatus()) }
                    .addOnFailureListener { e ->
                        lastError = describe(e)
                        if (cont.isActive) cont.resume(null)
                    }
            } ?: return Outcome.UNAVAILABLE

            DebugState.log("Age", "requestAgeSignalsAccess status=$access")
            when (access) {
                // NOT_SHARED means two very different things. Only call it a
                // refusal if Play could actually have asked.
                AgeSignalsStatus.NOT_SHARED ->
                    return if (isPlayInstall(activity)) Outcome.DECLINED
                    else Outcome.NOT_PLAY_INSTALL
                AgeSignalsStatus.VERIFICATION_REQUIRED -> return Outcome.NEEDS_PLAY_STORE
                AgeSignalsStatus.SHARED -> Unit
                else -> return Outcome.UNAVAILABLE
            }

            val result = suspendCancellableCoroutine<com.google.android.play.agesignals.AgeSignalsResult?> { cont ->
                manager.checkAgeSignals(AgeSignalsRequest.builder().build())
                    .addOnSuccessListener { r -> if (cont.isActive) cont.resume(r) }
                    .addOnFailureListener { e ->
                        lastError = describe(e)
                        if (cont.isActive) cont.resume(null)
                    }
            } ?: return Outcome.UNAVAILABLE

            val lower = result.ageLower()
            val upper = result.ageUpper()
            // An absent band AFTER an explicit SHARED grant is Play's way of
            // saying "verified adult who isn't disclosing a bracket" — a
            // positive claim, not a missing one. The server needs telling
            // apart from a genuine no-signal, hence the explicit flag.
            val sharedAdult = lower == null && upper == null

            apply(
                NetworkModule.postAgePlatformSignal(
                    ageLower = lower,
                    ageUpper = upper,
                    sharedAdult = sharedAdult,
                    source = "android"
                ) ?: return Outcome.UNAVAILABLE
            )
            Outcome.RESOLVED
        } catch (e: Exception) {
            lastError = describe(e)
            Outcome.UNAVAILABLE
        }
    }

    /**
     * Debug builds only: post a synthetic 18+ band so the rest of the pipeline
     * — server round-trip, account verdict, media cover lifting — can be
     * exercised without publishing to an internal test track. Recorded with
     * source `android-debug`, so the server shows it for exactly what it is.
     */
    suspend fun simulateAdultSignal(): Boolean {
        val status = NetworkModule.postAgePlatformSignal(
            ageLower = 18, ageUpper = null, sharedAdult = false, source = "android-debug"
        ) ?: return false
        apply(status)
        return true
    }

    private fun describe(e: Throwable): String = when {
        e is AgeSignalsException -> "Play age signals unavailable (code ${e.errorCode})"
        else -> e.message ?: e.javaClass.simpleName
    }

    private const val K_VERIFIED = "verified"
    private const val K_METHOD = "method"
    private const val K_BAND = "band"
    private const val K_SHOW18 = "show18"
}

/** Verdict payload returned by the age endpoints and embedded in `/me`. */
@kotlinx.serialization.Serializable
data class AgeStatus(
    val verified: Boolean = false,
    val band: String = "",
    val method: String = "",
    val at: Long = 0L
)

/** Response of `POST /media/flags`. */
@kotlinx.serialization.Serializable
data class MediaFlagsResponse(
    val sensitive: List<String> = emptyList(),
    val ageVerified: Boolean = false
)
