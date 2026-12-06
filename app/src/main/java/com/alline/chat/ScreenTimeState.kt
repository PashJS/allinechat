package com.alline.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One screen-time limit.
 *
 *  - `schedule` blocks the app between two clock times (wrapping midnight).
 *  - `manual` is a daily budget of on-screen minutes.
 */
@kotlinx.serialization.Serializable
data class ScreenTimeRule(
    val id: String = "",
    val kind: String = "",
    val startMin: Int = 0,
    val endMin: Int = 0,
    val durationMin: Int = 0,
    val createdAt: Long = 0L,
    val createdBy: String = "",
    val active: Boolean = true
)

@kotlinx.serialization.Serializable
data class ScreenTimePolicy(
    val target: String = "",
    val rules: List<ScreenTimeRule> = emptyList(),
    val history: List<ScreenTimeRule> = emptyList(),
    val editable: Boolean = true
)

/**
 * Screen-time limits that apply to **this** account, plus whatever the user is
 * currently editing for a child.
 *
 * The daily budget is measured, not guessed: it reuses the foreground clock
 * [BatterySettings] already maintains (process-lifecycle bracketed, rolls over
 * at local midnight), so "3 hours" means three hours actually on screen rather
 * than three hours of wall time since the rule was set.
 */
object ScreenTimeState {
    /** Rules targeting me — the only ones that block anything here. */
    var mine by mutableStateOf(ScreenTimePolicy()); private set

    /** Whatever target the settings page is currently showing. */
    var editing by mutableStateOf(ScreenTimePolicy()); private set
    var editingTarget by mutableStateOf(""); private set

    suspend fun refreshMine() {
        NetworkModule.screenTime(null)?.let { mine = it }
    }

    suspend fun load(target: String?) {
        editingTarget = target ?: ""
        NetworkModule.screenTime(target)?.let {
            editing = it
            if (target.isNullOrBlank()) mine = it
        }
    }

    suspend fun add(rule: ScreenTimeRule, target: String?): String? {
        val res = NetworkModule.screenTimeAdd(rule, target)
        if (res != null) {
            editing = res
            if (target.isNullOrBlank()) mine = res
            return null
        }
        return "Couldn't save that limit."
    }

    suspend fun remove(id: String, target: String?) {
        NetworkModule.screenTimeRemove(id, target)?.let {
            editing = it
            if (target.isNullOrBlank()) mine = it
        }
    }

    fun clear() {
        mine = ScreenTimePolicy(); editing = ScreenTimePolicy(); editingTarget = ""
    }

    // ── Enforcement ─────────────────────────────────────────────────────────

    private fun nowMinutes(): Int {
        val c = java.util.Calendar.getInstance()
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
    }

    private fun inWindow(now: Int, start: Int, end: Int): Boolean =
        if (start < end) now in start until end else (now >= start || now < end)

    /** The schedule rule blocking right now, if any. */
    fun activeSchedule(): ScreenTimeRule? {
        val now = nowMinutes()
        return mine.rules.firstOrNull {
            it.kind == "schedule" && it.startMin != it.endMin && inWindow(now, it.startMin, it.endMin)
        }
    }

    /** The tightest daily budget, and whether today's use has passed it. */
    fun exhaustedBudget(): ScreenTimeRule? {
        val budget = mine.rules.filter { it.kind == "manual" }.minByOrNull { it.durationMin }
            ?: return null
        val usedMin = BatterySettings.foregroundMs / 60_000L
        return if (usedMin >= budget.durationMin) budget else null
    }

    /** Minutes left on the tightest budget, or null when there isn't one. */
    fun budgetRemaining(): Long? {
        val budget = mine.rules.filter { it.kind == "manual" }.minByOrNull { it.durationMin }
            ?: return null
        return (budget.durationMin - BatterySettings.foregroundMs / 60_000L).coerceAtLeast(0L)
    }

    fun blocking(): ScreenTimeRule? = activeSchedule() ?: exhaustedBudget()

    /**
     * Whether the person looking at the block screen may lift it. A supervised
     * account cannot — that is the whole feature. A self-imposed limit can be
     * removed, otherwise a curious tap could brick your own app until midnight.
     */
    val selfImposed: Boolean get() = mine.editable

    /** Trailing value for the settings row. */
    fun summaryLabel(): String {
        val rules = mine.rules
        if (rules.isEmpty()) return "Off"
        val sched = rules.count { it.kind == "schedule" }
        val manual = rules.filter { it.kind == "manual" }.minByOrNull { it.durationMin }
        return when {
            manual != null && sched > 0 -> "${durationShort(manual.durationMin)} + $sched schedule"
            manual != null -> durationShort(manual.durationMin)
            sched == 1 -> "1 schedule"
            else -> "$sched schedules"
        }
    }
}

/** "3 hr 20 min", "45 min". */
fun durationShort(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "$m min"
        m == 0 -> "$h hr"
        else -> "$h hr $m min"
    }
}
