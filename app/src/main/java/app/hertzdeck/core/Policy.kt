package app.hertzdeck.core

/** Pure decision logic. Nothing in this file touches Android, so all of it is unit tested. */

enum class Mode(val value: Int, val label: String) {
    STANDARD(0, "Standard"), ADAPTIVE(1, "Adaptive"), HIGH(2, "Constant high");

    companion object {
        fun of(value: Int?) = entries.firstOrNull { it.value == value }
    }
}

enum class PowerState(val label: String) { NORMAL("Normal power"), SAVING("Power saving"), LOW("Low battery") }
enum class Panel(val label: String) { MAIN("Main screen"), COVER("Outer screen") }

/** Default rates for one power state on one panel. */
data class RateProfile(val min: Int, val max: Int, val high: Int)

enum class RuleKind(val label: String) { DEFAULT("Default"), ADAPTIVE("Adaptive"), STATIC("Static") }

data class AppRule(val kind: RuleKind = RuleKind.DEFAULT, val min: Int = 60, val max: Int = 120, val fps: Int = 0) {
    fun encode() = "${kind.name},$min,$max,$fps"

    companion object {
        fun decode(text: String?): AppRule {
            val p = text?.split(',') ?: return AppRule()
            val kind = RuleKind.entries.firstOrNull { it.name == p.getOrNull(0) } ?: return AppRule()
            return AppRule(kind, p.getOrNull(1)?.toIntOrNull() ?: 60, p.getOrNull(2)?.toIntOrNull() ?: 120,
                p.getOrNull(3)?.toIntOrNull() ?: 0)
        }
    }
}

data class RateInput(
    val mode: Mode,
    val supported: List<Int>,
    val profile: RateProfile,
    val rule: AppRule = AppRule(),
    val adaptiveMod: Boolean = false,
    val idle: Boolean = false,
    /** Games and video apps pick their own cadence, so the idle drop is paused for them. */
    val holdRate: Boolean = false,
    val brightness: Int = 255,
    val brightnessThreshold: Int = 0,
    val typing: Boolean = false,
    val typingCap: Int = 0,
    val screenOn: Boolean = true,
    val lowerWhenOff: Boolean = false,
    val thermalCap: Int = 0,
)

data class RateTarget(val min: Int, val max: Int)

object Policy {
    /** Highest supported rate that does not exceed [hz], or the lowest supported one. */
    fun snap(hz: Int, supported: List<Int>): Int {
        if (supported.isEmpty()) return hz
        return supported.filter { it <= hz }.maxOrNull() ?: supported.min()
    }

    /** The lowest of [alternatives] when it is below [listed], the lowest rate the system admits to. */
    fun hiddenLow(listed: Int, alternatives: List<Int>): Int? = alternatives.filter { it in 1 until listed }.minOrNull()

    /** The rates to apply, or null when the system's own Standard mode should be left alone. */
    fun rates(i: RateInput): RateTarget? {
        if (i.supported.isEmpty()) return null
        val lowest = i.supported.min()
        if (!i.screenOn && i.lowerWhenOff) return RateTarget(lowest, lowest)

        var min: Int
        var max: Int
        when (i.mode) {
            Mode.STANDARD -> return null
            Mode.HIGH -> { min = i.profile.high; max = i.profile.high }
            Mode.ADAPTIVE -> when (i.rule.kind) {
                RuleKind.STATIC -> { min = i.rule.max; max = i.rule.max }
                RuleKind.ADAPTIVE -> { min = i.rule.min; max = i.rule.max }
                RuleKind.DEFAULT -> { min = i.profile.min; max = i.profile.max }
            }
        }
        if (min > max) min = max
        val dropAllowed = i.adaptiveMod && i.mode == Mode.ADAPTIVE && !i.holdRate &&
            i.brightness >= i.brightnessThreshold
        if (dropAllowed && i.idle) max = min
        if (i.typing && i.typingCap > 0) max = minOf(max, i.typingCap)
        if (i.thermalCap > 0) max = minOf(max, i.thermalCap)
        max = snap(max, i.supported)
        min = minOf(snap(min, i.supported), max)
        return RateTarget(min, max)
    }

    data class ChargeConfig(
        val limitOn: Boolean, val max: Int, val resume: Int,
        val passOn: Boolean, val passAt: Int, val passAfterMax: Boolean,
        val heatOn: Boolean, val hotAt: Float, val cooldown: Float,
    )

    data class ChargeState(val suspended: Boolean = false, val hot: Boolean = false, val pass: Boolean = false)

    /** Next charging state, with hysteresis so charging does not flap around a threshold. */
    fun charge(c: ChargeConfig, prev: ChargeState, plugged: Boolean, level: Int, temp: Float): ChargeState {
        if (!plugged) return ChargeState()
        val hot = c.heatOn && if (prev.hot) temp > c.hotAt - c.cooldown else temp >= c.hotAt
        val full = c.limitOn && if (prev.suspended) level > minOf(c.resume, c.max - 1) else level >= c.max
        val pass = c.passOn && (hot || prev.pass && level >= c.passAt ||
            if (c.passAfterMax) level >= maxOf(c.max, c.passAt) else level >= c.passAt)
        return ChargeState(suspended = full, hot = hot, pass = pass)
    }

    /** Thermal cap with a cool-down delay before the limit is lifted. */
    fun thermalActive(status: Int, trigger: Int, active: Boolean, coolSince: Long, now: Long, cooldownMs: Long): Boolean =
        status >= trigger || active && now - coolSince < cooldownMs

    /** True when [minute] of the day falls in [from, to), including windows that cross midnight. */
    fun inWindow(minute: Int, from: Int, to: Int): Boolean = when {
        from == to -> true
        from < to -> minute in from until to
        else -> minute >= from || minute < to
    }

    fun formatSpeed(bytesPerSec: Long, bits: Boolean): Pair<String, String> {
        val units = if (bits) listOf("kb/s", "Mb/s", "Gb/s") else listOf("kB/s", "MB/s", "GB/s")
        var v = (if (bits) bytesPerSec * 8 else bytesPerSec) / 1000.0
        var u = 0
        while (v >= 999.5 && u < units.lastIndex) { v /= 1000; u++ }
        val text = if (u == 0 || v >= 99.95) "%.0f".format(java.util.Locale.US, v) else "%.1f".format(java.util.Locale.US, v)
        return text to units[u]
    }

    /** Doze tuning. [intervalMin] is the first maintenance interval; 0 means no windows for a day. */
    fun dozeConstants(intervalMin: Int): Map<String, String> {
        val ms = if (intervalMin <= 0) 86_400_000L else intervalMin * 60_000L
        return linkedMapOf(
            "inactive_to" to "60000", "sensing_to" to "0", "locating_to" to "0",
            "motion_inactive_to" to "0", "idle_after_inactive_to" to "0",
            "quick_doze_delay_to" to "60000", "light_after_inactive_to" to "30000",
            "idle_to" to "$ms", "max_idle_to" to "${maxOf(ms, 21_600_000L)}", "idle_factor" to "2.0",
            "min_time_to_alarm" to "60000",
        )
    }

    /** Resolution options derived from the native panel size, always with even dimensions. */
    fun resolutions(w: Int, h: Int): List<Pair<String, Pair<Int, Int>>> {
        val names = listOf(1440 to "WQHD+", 1080 to "FHD+", 720 to "HD+")
        val short = minOf(w, h)
        val long = maxOf(w, h)
        val out = mutableListOf((names.firstOrNull { it.first == short }?.second ?: "Native") to (short to long))
        for ((target, name) in names) if (target < short) {
            val l = Math.round(long.toDouble() * target / short / 2).toInt() * 2
            out += name to (target to l)
        }
        return out
    }

    /** Parses SEC_FLOATING_FEATURE_*_SUPPORTED_REFRESH_RATE values such as "48,60,120". */
    fun parseRates(text: String?): List<Int> =
        Regex("\\d+").findAll(text.orEmpty()).mapNotNull { it.value.toIntOrNull() }.filter { it in 1..240 }.distinct().sorted().toList()
}
