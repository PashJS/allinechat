package com.alline.chat

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Helpers for fighting the OEM "kill background apps to save battery" wars.
 *
 * Standard Android: ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS works everywhere and is a
 * good first step. Many OEMs (Xiaomi, Oppo, Vivo, Huawei, Samsung) ALSO have separate
 * battery/autostart features that ignore the standard whitelist — see dontkillmyapp.com.
 *
 * For each known offender we expose a deep-link to the relevant settings page so the user
 * can flip the necessary switches without spelunking through five layers of menus. The
 * Activities listed are best-effort and can change between OS versions; tryStartActivity
 * gracefully falls through to a generic settings open if the specific one isn't found.
 */
object OemKeepAlive {

    private const val PREF = "alline_oem"
    private const val KEY_NUDGED = "background_prompt_shown"

    /** True if this device is from a manufacturer known to aggressively kill background apps. */
    fun isProblemOem(): Boolean {
        return when (Build.MANUFACTURER.lowercase()) {
            "xiaomi", "redmi", "poco" -> true
            "oppo", "oneplus", "realme" -> true
            "vivo", "iqoo" -> true
            "huawei", "honor" -> true
            "samsung" -> true   // less aggressive but Deep Sleep still bites
            "asus" -> true      // ZenUI also kills aggressively
            else -> false
        }
    }

    /** Human-readable label for the OEM, e.g. "Xiaomi (MIUI)". */
    fun oemLabel(): String {
        return when (Build.MANUFACTURER.lowercase()) {
            "xiaomi", "redmi", "poco" -> "Xiaomi / MIUI"
            "oppo" -> "Oppo / ColorOS"
            "oneplus" -> "OnePlus / OxygenOS"
            "realme" -> "Realme UI"
            "vivo", "iqoo" -> "Vivo / FuntouchOS"
            "huawei", "honor" -> "Huawei / EMUI"
            "samsung" -> "Samsung / OneUI"
            "asus" -> "Asus / ZenUI"
            else -> Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        }
    }

    /** True if our app is currently exempt from the standard Android Doze whitelist. */
    fun isBatteryOptimizationDisabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /** Asks Android to exempt us from battery optimisations. */
    fun requestBatteryOptimizationDisable(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        tryStart(context, intent) {
            // Fallback: just open the global battery-optimization list.
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    /**
     * Open the OEM-specific autostart / background-activity settings page.
     * Returns true if a known OEM page was launched, false if we just opened the generic
     * app-info screen as a fallback.
     */
    fun openAutoStartSettings(context: Context): Boolean {
        val candidates: List<ComponentName> = when (Build.MANUFACTURER.lowercase()) {
            "xiaomi", "redmi", "poco" -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                ComponentName("com.miui.securitycenter", "com.miui.appmanager.ApplicationsDetailsActivity")
            )
            "oppo", "oneplus", "realme" -> listOf(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")
            )
            "vivo", "iqoo" -> listOf(
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
            )
            "huawei", "honor" -> listOf(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity")
            )
            "samsung" -> listOf(
                ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
                ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")
            )
            "asus" -> listOf(
                ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.entry.FunctionActivity"),
                ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity")
            )
            else -> emptyList()
        }

        for (cn in candidates) {
            val intent = Intent().apply {
                component = cn
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return true
            } catch (_: Exception) { /* try next candidate */ }
        }

        // Fall back to the app's own settings page.
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try { context.startActivity(fallback) } catch (_: Exception) {}
        return false
    }

    /** Per-OEM instructions shown in the prompt. */
    fun instructionsForOem(): List<String> {
        return when (Build.MANUFACTURER.lowercase()) {
            "xiaomi", "redmi", "poco" -> listOf(
                "Find Alline Chat in the Autostart list and turn it ON.",
                "Long-press the app in Recents and tap the lock icon to prevent it from being cleared.",
                "Settings → Battery → Battery saver → Alline Chat → No restrictions."
            )
            "oppo", "oneplus", "realme" -> listOf(
                "Enable App auto-launch / Auto-start.",
                "Allow background activity / Run in background.",
                "Settings → Battery → Alline Chat → Allow background running."
            )
            "vivo", "iqoo" -> listOf(
                "Settings → Battery → Background power consumption → Alline Chat → Allow.",
                "Settings → More settings → Permissions → Autostart → Enable Alline Chat."
            )
            "huawei", "honor" -> listOf(
                "Phone manager → App launch → Alline Chat → Manage manually → enable all three.",
                "Settings → Apps → Alline Chat → Battery → Background activity → Allow."
            )
            "samsung" -> listOf(
                "Settings → Apps → Alline Chat → Battery → Unrestricted.",
                "Settings → Battery → Background usage limits → Never sleeping apps → add Alline Chat.",
                "Disable 'Put unused apps to sleep' for Alline Chat."
            )
            "asus" -> listOf(
                "Mobile Manager → Auto-start manager → Allow Alline Chat.",
                "Settings → Battery → Battery PowerMaster → Auto-start → Allow."
            )
            else -> listOf(
                "Open this app's battery settings and disable any background restriction.",
                "Allow it to run in the background and start automatically."
            )
        }
    }

    /** Tracks whether the user has been shown the post-login prompt at least once. */
    fun hasBeenNudged(context: Context): Boolean = prefs(context).getBoolean(KEY_NUDGED, false)
    fun markNudged(context: Context) = prefs(context).edit().putBoolean(KEY_NUDGED, true).apply()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private inline fun tryStart(
        context: Context,
        intent: Intent,
        fallbackBuilder: () -> Intent
    ) {
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            try { context.startActivity(fallbackBuilder()) } catch (_: Exception) {}
        }
    }
}
