package app.hertzdeck.core

import android.content.Context
import android.os.PowerManager
import app.hertzdeck.App
import app.hertzdeck.ui.Tiles

/** Combines live device state with the user's settings and applies the resulting refresh rates. */
object Engine {
    @Volatile var screenOn = true
    @Volatile var idle = false
    @Volatile var typing = false
    @Volatile var foreground: String? = null
    @Volatile var holdRate = false
    @Volatile var batteryLevel = 100
    @Volatile var plugged = false
    @Volatile var thermalActive = false

    private val power get() = App.ctx.getSystemService(Context.POWER_SERVICE) as PowerManager

    fun currentMode(): Mode? = Mode.of(Prefs.mode) ?: Mode.of((Sys.get(Table.SECURE, MODE)
        .let { if (it == MODE_FREE) Prefs.state.getString(LOW_SAVED, null) else it })?.toIntOrNull())

    fun powerState(): PowerState = when {
        power.isPowerSaveMode -> PowerState.SAVING
        Prefs.useLowProfile && !plugged && batteryLevel <= Prefs.lowLevel -> PowerState.LOW
        else -> PowerState.NORMAL
    }

    fun target(): RateTarget? {
        val state = powerState()
        val panel = Device.panel
        val rates = Device.rates
        val mode = when {
            state == PowerState.SAVING && !Prefs.keepModeOnPsm -> Mode.STANDARD
            else -> currentMode() ?: return null
        }
        val rule = foreground?.takeIf { Prefs.perApp }?.let { Prefs.rule(it, panel) } ?: AppRule()
        return Policy.rates(RateInput(
            mode = mode, supported = rates, profile = Prefs.profile(state, panel, rates), rule = rule,
            adaptiveMod = Prefs.adaptiveMod, idle = idle, holdRate = holdRate,
            brightness = Sys.getInt(Table.SYSTEM, "screen_brightness", 255), brightnessThreshold = Prefs.brightnessThreshold,
            typing = typing, typingCap = Prefs.typingCap, screenOn = screenOn, lowerWhenOff = Prefs.lowerWhenOff,
            thermalCap = if (Prefs.thermalGuard && thermalActive) Prefs.thermalCap else 0,
        ))
    }

    /** True once the user has set anything up that needs refresh rates to be written. */
    private fun managesRates() = Prefs.mode >= 0 || Prefs.adaptiveMod || Prefs.perApp || Prefs.lowerWhenOff ||
        Prefs.typingCap > 0 || Prefs.thermalGuard || Prefs.sp.all.keys.any { it.startsWith("profile_") }

    fun refresh(writeMode: Boolean = false) = App.io {
        if (Prefs.master && Prefs.lowerWhenOff && !screenOn && enterHiddenLow()) return@io
        leaveHiddenLow()
        if (!Prefs.master || !managesRates()) { releaseRates(); return@io }
        if (writeMode) writeMode()
        val t = target()
        if (t == null) releaseRates() else {
            // Raise max before min, and lower min before max, so min never exceeds max.
            val oldMax = Sys.getInt(Table.SYSTEM, PEAK, 0)
            val steps = listOf(PEAK to t.max, MIN to t.min)
            for ((k, v) in if (t.min > oldMax) steps else steps.reversed()) Sys.put(Table.SYSTEM, k, "$v.0")
        }
    }

    /**
     * Runs the screen-off display at a rate that One UI hides. In its own modes One UI insists on at least
     * 60 Hz and answers a lower request with the highest rate, so the mode is parked on a value without that rule.
     */
    private fun enterHiddenLow(): Boolean {
        val hz = Device.hiddenLowRate ?: return false
        val now = Sys.get(Table.SECURE, MODE) ?: return false
        // Saved before the write, so that a crash or reboot with the screen off can still be undone.
        if (now != MODE_FREE) Prefs.state.edit().putString(LOW_SAVED, now).commit()
        if (!Sys.put(Table.SECURE, MODE, MODE_FREE, remember = false)) return false
        Sys.put(Table.SYSTEM, MIN, "$hz.0")
        Sys.put(Table.SYSTEM, PEAK, "$hz.0")
        return true
    }

    /**
     * Puts the mode back after [enterHiddenLow]. The saved value is kept, because One UI can bring the parked
     * mode back by itself when power saving ends; the next refresh then corrects it.
     */
    fun leaveHiddenLow() {
        val old = Prefs.state.getString(LOW_SAVED, null) ?: return
        if (Sys.get(Table.SECURE, MODE) == MODE_FREE) Sys.put(Table.SECURE, MODE, old, remember = false)
    }

    private fun writeMode() {
        val saving = power.isPowerSaveMode
        if (Prefs.keepModeOnPsm) for (k in PSM_FLAGS) {
            val t = Sys.locate(k, Table.GLOBAL)
            if (Sys.get(t, k) != null) Sys.put(t, k, 0)
        }
        if (saving && !Prefs.keepModeOnPsm) return
        val mode = Mode.of(Prefs.mode) ?: return
        for (k in listOf("refresh_rate_mode", "refresh_rate_mode_cover"))
            if (Sys.get(Table.SECURE, k) != null) Sys.put(Table.SECURE, k, mode.value)
        if (saving && Prefs.enforceCpuLimit) CpuLimit.on() else CpuLimit.off()
    }

    private fun releaseRates() { Sys.restore(Table.SYSTEM, MIN); Sys.restore(Table.SYSTEM, PEAK) }

    fun setMode(mode: Mode) { Prefs.mode = mode.value; refresh(writeMode = true); Tiles.refreshAll() }

    fun cycleMode() {
        val order = Mode.entries.filter { it != Mode.HIGH || !Prefs.preventHigh }
        val next = order[(order.indexOf(currentMode() ?: Mode.STANDARD) + 1) % order.size]
        setMode(next)
    }

    /** Called when "keep mode on power saving" is switched off. */
    fun releasePsmFlags() = App.io {
        for (k in PSM_FLAGS) Table.entries.forEach { Sys.restore(it, k) }
        CpuLimit.off()
    }

    /** The Xposed hook in system_server reads this flag. */
    fun publishBypass() = App.io {
        if (Prefs.master && Prefs.bypassPsmCap) Sys.put(Table.GLOBAL, BYPASS_KEY, 1) else Sys.restore(Table.GLOBAL, BYPASS_KEY)
    }

    private object CpuLimit {
        private const val KEY = "restricted_device_performance"
        fun on() { Sys.put(Table.GLOBAL, KEY, "1,0") }
        fun off() { Sys.restore(Table.GLOBAL, KEY) }
    }

    private const val MODE = "refresh_rate_mode"
    private const val MODE_FREE = "3"
    private const val LOW_SAVED = "modeBeforeLow"
    const val PEAK = "peak_refresh_rate"
    const val MIN = "min_refresh_rate"
    const val BYPASS_KEY = "hertzdeck_bypass_psm_cap"
    private val PSM_FLAGS = listOf("pms_settings_refresh_rate_enabled", "pms_settings_refresh_rate_cover_enabled")
}
