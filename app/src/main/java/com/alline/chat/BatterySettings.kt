package com.alline.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * Persistent, reactive store behind **Settings → Battery**.
 *
 * Every control on that page is wired to something that actually happens:
 *
 *  - **Battery saver** is the app's own low-power mode. It caps the call
 *    capture ladder, stretches the background sync interval, drops turbo-upload
 *    parallelism and (with *Reduce animations*) simplifies motion.
 *  - **Match Low Power Mode** mirrors the OS power-save state into that switch,
 *    live, via [PowerManager.ACTION_POWER_SAVE_MODE_CHANGED].
 *  - **Background sync / Background calls** gate what [MessagingService] does,
 *    and together decide whether the service runs at all.
 *  - **Sync frequency** is the real period of the service's connection-health
 *    tick.
 *  - **Pause media on low battery** stops video auto-play below 20% on battery.
 *  - **Dim video in calls** lowers window brightness for the call's duration.
 *
 * The two Info rows are measured, not decorative: we accumulate real foreground
 * and background milliseconds per day and classify from those. Android exposes
 * no per-app battery percentage to apps, so time-on is the honest proxy.
 *
 * Mirrors the [DataSettings] pattern: SharedPreferences-backed, Compose
 * snapshot state, initialised once from MainActivity.
 */
object BatterySettings {
    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    // ── Row titles (shared with the settings page + HomeScreen wiring) ──
    const val TITLE_SAVER = "Battery saver"
    const val TITLE_MATCH = "Match Low Power Mode"
    const val TITLE_REDUCE_ANIM = "Reduce animations"
    const val TITLE_BG_SYNC = "Background sync"
    const val TITLE_BG_CALLS = "Background calls"
    const val TITLE_SYNC_FREQ = "Sync frequency"
    const val TITLE_PAUSE_MEDIA = "Pause media on low battery"
    const val TITLE_DIM_VIDEO = "Dim video in calls"
    const val TITLE_USAGE = "Battery usage"
    const val TITLE_BG_USAGE = "Background usage"
    const val TITLE_BREAKDOWN = "App battery usage"
    const val TITLE_OPTIMIZATION = "Battery optimization"
    const val TITLE_AUTOSTART = "Autostart settings"

    // ── Preferences ──
    var saver by mutableStateOf(false); private set
    var matchLowPower by mutableStateOf(true); private set
    var reduceAnimations by mutableStateOf(false); private set
    var backgroundSync by mutableStateOf(true); private set
    var backgroundCalls by mutableStateOf(true); private set
    var pauseMediaLow by mutableStateOf(true); private set
    var dimVideoCalls by mutableStateOf(false); private set
    var syncMinutes by mutableStateOf(15f); private set

    // ── Live device state (kept current by the receiver below) ──
    var level by mutableStateOf(-1); private set
    var charging by mutableStateOf(false); private set
    var systemPowerSave by mutableStateOf(false); private set

    // ── Measured usage, today ──
    var foregroundMs by mutableStateOf(0L); private set
    var backgroundMs by mutableStateOf(0L); private set
    var callMs by mutableStateOf(0L); private set
    var syncTicks by mutableStateOf(0); private set
    var alertsPosted by mutableStateOf(0); private set

    private var dayStamp = 0L
    private var foregroundSince = 0L
    private var callSince = 0L

    fun init(context: Context) {
        if (prefs != null) return
        appContext = context.applicationContext
        val p = context.applicationContext.getSharedPreferences("battery_settings", Context.MODE_PRIVATE)
        prefs = p

        saver = p.getBoolean(K_SAVER, saver)
        matchLowPower = p.getBoolean(K_MATCH, matchLowPower)
        reduceAnimations = p.getBoolean(K_REDUCE, reduceAnimations)
        backgroundSync = p.getBoolean(K_BGSYNC, backgroundSync)
        backgroundCalls = p.getBoolean(K_BGCALLS, backgroundCalls)
        pauseMediaLow = p.getBoolean(K_PAUSEMEDIA, pauseMediaLow)
        dimVideoCalls = p.getBoolean(K_DIMVIDEO, dimVideoCalls)
        syncMinutes = p.getFloat(K_SYNCFREQ, syncMinutes)

        dayStamp = p.getLong(K_DAY, 0L)
        foregroundMs = p.getLong(K_FG, 0L)
        backgroundMs = p.getLong(K_BG, 0L)
        callMs = p.getLong(K_CALL, 0L)
        syncTicks = p.getInt(K_TICKS, 0)
        alertsPosted = p.getInt(K_ALERTS, 0)
        rollDay()

        registerReceivers(context.applicationContext)
        observeForeground()
    }

    /** Safe to call from a background process (the service) that may start first. */
    fun ensureInit(context: Context) {
        if (prefs == null) init(context)
    }

    // ─────────────────────────────────────────────────────────────────
    //  Derived behaviour — what the rest of the app actually reads
    // ─────────────────────────────────────────────────────────────────

    /**
     * True when the app should be conserving power: either the user flipped our
     * own switch, or the phone entered its own Low Power Mode and they asked us
     * to follow it.
     */
    val powerSaving: Boolean
        get() = saver || (matchLowPower && systemPowerSave)

    /**
     * Whether motion should be simplified right now. Note this is *only* the
     * battery-driven half — [AppTheme.motionReduced] combines it with the user's
     * own Reduce motion preference, and that is what UI should read.
     */
    val motionSimplified: Boolean
        get() = reduceAnimations && powerSaving

    /** Below 20% and not plugged in, with the toggle on. */
    val mediaPaused: Boolean
        get() = pauseMediaLow && level in 0..20 && !charging

    /** Period of the service's connection-health tick, stretched while saving. */
    val syncIntervalMs: Long
        get() {
            val base = syncMinutes.coerceIn(1f, 60f).toLong() * 60_000L
            return if (powerSaving) base * 2 else base
        }

    /** Turbo upload fans out less aggressively while saving power. */
    fun turboParallelism(default: Int): Int = if (powerSaving) 2 else default

    /** Whether [MessagingService] has any reason to be running. */
    val serviceWanted: Boolean
        get() = backgroundSync || backgroundCalls

    // ─────────────────────────────────────────────────────────────────
    //  Info-row values
    // ─────────────────────────────────────────────────────────────────

    /**
     * Classification from measured on-screen time. Thresholds are the honest
     * part: Android gives apps no per-app battery figure, so this says how hard
     * *you* have been using the app today, not how many mAh it drew.
     */
    fun usageLabel(): String {
        val mins = activeMinutes()
        return when {
            mins < 20 -> "Low"
            mins < 120 -> "Normal"
            else -> "High"
        }
    }

    fun backgroundLabel(): String {
        val mins = backgroundMs / 60_000L
        return when {
            !serviceWanted -> "Off"
            mins < 60 -> "Low"
            mins < 360 -> "Normal"
            else -> "High"
        }
    }

    /** Foreground minutes plus call minutes — calls cost far more than idling. */
    fun activeMinutes(): Long = (foregroundMs + callMs) / 60_000L

    fun optimizationLabel(context: Context): String =
        if (OemKeepAlive.isBatteryOptimizationDisabled(context)) "Unrestricted" else "Restricted"

    fun levelLabel(): String = when {
        level < 0 -> "—"
        charging -> "$level% · charging"
        else -> "$level%"
    }

    // ─────────────────────────────────────────────────────────────────
    //  Mutation
    // ─────────────────────────────────────────────────────────────────

    fun toggleSeed(): Map<String, Boolean> = mapOf(
        TITLE_SAVER to saver,
        TITLE_MATCH to matchLowPower,
        TITLE_REDUCE_ANIM to reduceAnimations,
        TITLE_BG_SYNC to backgroundSync,
        TITLE_BG_CALLS to backgroundCalls,
        TITLE_PAUSE_MEDIA to pauseMediaLow,
        TITLE_DIM_VIDEO to dimVideoCalls
    )

    fun sliderSeed(): Map<String, Float> = mapOf(TITLE_SYNC_FREQ to syncMinutes)

    fun setToggle(title: String, value: Boolean) {
        val e = prefs?.edit() ?: return
        when (title) {
            TITLE_SAVER -> { saver = value; e.putBoolean(K_SAVER, value) }
            TITLE_MATCH -> {
                matchLowPower = value; e.putBoolean(K_MATCH, value)
                if (value) refreshPowerSave()
            }
            TITLE_REDUCE_ANIM -> { reduceAnimations = value; e.putBoolean(K_REDUCE, value) }
            TITLE_BG_SYNC -> { backgroundSync = value; e.putBoolean(K_BGSYNC, value) }
            TITLE_BG_CALLS -> { backgroundCalls = value; e.putBoolean(K_BGCALLS, value) }
            TITLE_PAUSE_MEDIA -> { pauseMediaLow = value; e.putBoolean(K_PAUSEMEDIA, value) }
            TITLE_DIM_VIDEO -> { dimVideoCalls = value; e.putBoolean(K_DIMVIDEO, value) }
            else -> return
        }
        e.apply()
    }

    fun setSlider(title: String, value: Float) {
        if (title != TITLE_SYNC_FREQ) return
        syncMinutes = value
        prefs?.edit()?.putFloat(K_SYNCFREQ, value)?.apply()
    }

    // ─────────────────────────────────────────────────────────────────
    //  Measurement
    // ─────────────────────────────────────────────────────────────────

    /** Rolls the daily counters over at local midnight. */
    private fun rollDay() {
        val today = System.currentTimeMillis() / 86_400_000L
        if (dayStamp == today) return
        dayStamp = today
        foregroundMs = 0L; backgroundMs = 0L; callMs = 0L
        syncTicks = 0; alertsPosted = 0
        prefs?.edit()
            ?.putLong(K_DAY, today)?.putLong(K_FG, 0L)?.putLong(K_BG, 0L)?.putLong(K_CALL, 0L)
            ?.putInt(K_TICKS, 0)?.putInt(K_ALERTS, 0)?.apply()
    }

    private fun observeForeground() {
        // Foreground time is measured, not estimated: the process lifecycle
        // brackets exactly the window where our UI is on screen.
        //
        // Posted to the main looper because ensureInit can be reached from a
        // socket thread (a notification posted by the background service), and
        // ProcessLifecycleOwner is main-thread-only.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching {
                ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) {
                        rollDay()
                        foregroundSince = System.currentTimeMillis()
                    }

                    override fun onStop(owner: LifecycleOwner) {
                        if (foregroundSince > 0L) {
                            addForeground(System.currentTimeMillis() - foregroundSince)
                            foregroundSince = 0L
                        }
                    }
                })
            }
        }
    }

    private fun addForeground(ms: Long) {
        if (ms <= 0) return
        rollDay()
        foregroundMs += ms
        prefs?.edit()?.putLong(K_FG, foregroundMs)?.apply()
    }

    /** Called by [MessagingService] as it runs, so background time is real. */
    fun addBackground(ms: Long) {
        if (ms <= 0) return
        rollDay()
        backgroundMs += ms
        prefs?.edit()?.putLong(K_BG, backgroundMs)?.apply()
    }

    fun noteSyncTick() {
        rollDay()
        syncTicks += 1
        prefs?.edit()?.putInt(K_TICKS, syncTicks)?.apply()
    }

    fun noteAlert() {
        rollDay()
        alertsPosted += 1
        prefs?.edit()?.putInt(K_ALERTS, alertsPosted)?.apply()
    }

    fun callStarted() { callSince = System.currentTimeMillis() }
    fun callEnded() {
        if (callSince <= 0L) return
        val ms = System.currentTimeMillis() - callSince
        callSince = 0L
        if (ms <= 0) return
        rollDay()
        callMs += ms
        prefs?.edit()?.putLong(K_CALL, callMs)?.apply()
    }

    fun resetUsage() {
        foregroundMs = 0L; backgroundMs = 0L; callMs = 0L
        syncTicks = 0; alertsPosted = 0
        foregroundSince = if (foregroundSince > 0L) System.currentTimeMillis() else 0L
        prefs?.edit()
            ?.putLong(K_FG, 0L)?.putLong(K_BG, 0L)?.putLong(K_CALL, 0L)
            ?.putInt(K_TICKS, 0)?.putInt(K_ALERTS, 0)?.apply()
    }

    // ─────────────────────────────────────────────────────────────────
    //  Device state
    // ─────────────────────────────────────────────────────────────────

    private var receiver: BroadcastReceiver? = null

    private fun registerReceivers(context: Context) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_BATTERY_CHANGED -> readBattery(intent)
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> refreshPowerSave()
                }
            }
        }
        receiver = r
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        // ACTION_BATTERY_CHANGED is sticky, so this returns the current state
        // immediately — no need to seed level/charging separately.
        runCatching {
            val sticky = androidx.core.content.ContextCompat.registerReceiver(
                context, r, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            if (sticky != null) readBattery(sticky)
        }
        refreshPowerSave()
    }

    private fun readBattery(intent: Intent) {
        val raw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (raw >= 0 && scale > 0) level = (raw * 100f / scale).toInt()
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun refreshPowerSave() {
        val ctx = appContext ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        systemPowerSave = runCatching { pm.isPowerSaveMode }.getOrDefault(false)
    }

    private const val K_SAVER = "saver"
    private const val K_MATCH = "matchLowPower"
    private const val K_REDUCE = "reduceAnimations"
    private const val K_BGSYNC = "backgroundSync"
    private const val K_BGCALLS = "backgroundCalls"
    private const val K_PAUSEMEDIA = "pauseMediaLow"
    private const val K_DIMVIDEO = "dimVideoCalls"
    private const val K_SYNCFREQ = "syncMinutes"
    private const val K_DAY = "dayStamp"
    private const val K_FG = "foregroundMs"
    private const val K_BG = "backgroundMs"
    private const val K_CALL = "callMs"
    private const val K_TICKS = "syncTicks"
    private const val K_ALERTS = "alertsPosted"
}
