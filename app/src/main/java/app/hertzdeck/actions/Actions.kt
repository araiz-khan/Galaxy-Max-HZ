package app.hertzdeck.actions

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import app.hertzdeck.App
import app.hertzdeck.core.*
import app.hertzdeck.feature.*
import app.hertzdeck.ui.Tiles

/** One thing that Tasker, a launcher shortcut or a quick settings tile can do. */
class Action(val id: String, val label: String, val options: () -> List<String>, val run: (String) -> Boolean)

object Actions {
    const val TOGGLE = "toggle"
    private val onOff = { listOf(TOGGLE, "on", "off") }

    private fun switch(id: String, label: String, get: () -> Boolean, set: (Boolean) -> Boolean) = Action(id, label, onOff) { arg ->
        when (arg) { TOGGLE -> set(!get()); "on" -> set(true); "off" -> set(false); else -> false }
    }

    private fun setRate(edit: (RateProfile, Int) -> RateProfile): (String) -> Boolean = { arg ->
        val hz = arg.toIntOrNull()
        if (hz == null || hz !in Device.rates) false else {
            val s = Engine.powerState(); val p = Device.panel
            Prefs.setProfile(s, p, edit(Prefs.profile(s, p, Device.rates), hz)); Engine.refresh(); true
        }
    }

    private val rateOptions = { Device.rates.map { it.toString() } }

    val all: List<Action> = listOf(
        switch("master", "Master switch", { Prefs.master }) { Prefs.master = it; Extras.applyAll(); true },
        Action("mode", "Refresh rate mode", { listOf(TOGGLE) + Mode.entries.map { it.name.lowercase() } }) { arg ->
            if (arg == TOGGLE) { Engine.cycleMode(); true }
            else Mode.entries.firstOrNull { it.name.equals(arg, true) }?.let { Engine.setMode(it); true } ?: false
        },
        Action("adaptive_max", "Adaptive mode: maximum rate", rateOptions, setRate { p, hz -> p.copy(max = hz, min = minOf(p.min, hz)) }),
        Action("adaptive_min", "Adaptive mode: minimum rate", rateOptions, setRate { p, hz -> p.copy(min = hz, max = maxOf(p.max, hz)) }),
        Action("high_rate", "Constant high: rate", rateOptions, setRate { p, hz -> p.copy(high = hz) }),
        switch("keep_mode", "Keep mode in power saving", { Prefs.keepModeOnPsm }) {
            Prefs.keepModeOnPsm = it; if (!it) Engine.releasePsmFlags(); Engine.refresh(true); true },
        switch("per_app", "Per-app refresh rates", { Prefs.perApp }) { Prefs.perApp = it; Engine.refresh(); true },
        switch("monitor", "Refresh rate monitor", { Prefs.hzStatusBar || Prefs.hzOverlay }) {
            Prefs.hzStatusBar = it; if (!it) Prefs.hzOverlay = false; true },
        Action("resolution", "Screen resolution", { listOf(TOGGLE) + Resolution.options().map { "${it.second.first}x${it.second.second}" } }) { arg ->
            if (arg == TOGGLE) Resolution.next()
            else Resolution.options().map { it.second }.firstOrNull { "${it.first}x${it.second}" == arg }?.let { Resolution.set(it.first, it.second) } ?: false
        },
        switch("battery", "Battery charge limit", { Prefs.chargeLimit }) { Prefs.chargeLimit = it; Battery.update(); true },
        switch("pass_through", "Pass-through charging", { Prefs.passThrough }) { Prefs.passThrough = it; Battery.update(); true },
        switch("auto_sync", "Pause auto-sync when screen is off", { Prefs.syncOff }) { Prefs.syncOff = it; true },
        switch("psm_off", "Power saving when screen is off", { Prefs.psmOff }) { Prefs.psmOff = it; true },
        switch("quick_doze", "Quick doze", { Prefs.quickDoze }) { Prefs.quickDoze = it; App.io { Doze.apply() }; true },
        switch("sensors_off", "Sensors off when screen is off", { Prefs.sensorsOff }) { Prefs.sensorsOff = it; true },
        switch("net_speed", "Network speed indicator", { Prefs.netSpeed }) { Extras.setNetSpeed(it); true },
        switch("extra_brightness", "Extra brightness", { Extras.extraBrightness() }) { Extras.setExtraBrightness(it) },
        switch("usb_debugging", "USB debugging", { Extras.usbDebugging() }) { Extras.setUsbDebugging(it) },
    )

    fun find(id: String?) = all.firstOrNull { it.id == id }

    /** Runs on the worker thread and reports a failure to the user. */
    fun run(id: String?, arg: String?) {
        val a = find(id) ?: return
        App.io {
            val ok = a.run(arg ?: TOGGLE)
            Tiles.refreshAll()
            if (!ok) android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(App.ctx, "${a.label}: not applied. Open HertzDeck to check permissions.", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Implements the Locale plug-in protocol that Tasker and similar apps use. */
object Plugin {
    const val BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val FIRE = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
}

class FireReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        // This receiver is exported, so only known ids with listed values get through.
        val b = (if (i.action == Plugin.FIRE) runCatching { i.getBundleExtra(Plugin.BUNDLE) }.getOrNull() else null) ?: return
        val id = b.getString("action")
        // Any app can send this broadcast. Debugging access must stay behind the tile and shortcut.
        if (id == "usb_debugging") return
        val arg = b.getString("value") ?: return
        App.io { if (Actions.find(id)?.options?.invoke()?.contains(arg) == true) Actions.run(id, arg) }
    }
}

/** Invisible target of launcher shortcuts. */
class ShortcutActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Actions.run(intent.getStringExtra("action"), Actions.TOGGLE)
        finish()
    }
}
