package app.hertzdeck.core

import android.content.Context
import android.content.SharedPreferences
import app.hertzdeck.App
import org.json.JSONArray
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

data class Schedule(val enabled: Boolean, val from: Int, val to: Int, val max: Int, val resume: Int, val pass: Boolean)

object Prefs {
    val sp: SharedPreferences by lazy { App.ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    /** Runtime markers. Kept out of [sp] so a backup never carries them to another device. */
    val state: SharedPreferences by lazy { App.ctx.getSharedPreferences("state", Context.MODE_PRIVATE) }

    private class BoolPref(val def: Boolean) : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getBoolean(property.name, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) = sp.edit().putBoolean(property.name, value).apply()
    }

    private class IntPref(val def: Int) : ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getInt(property.name, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) = sp.edit().putInt(property.name, value).apply()
    }

    var master by BoolPref(true)
    var useRoot by BoolPref(false)
    var theme by IntPref(0) // 0 system, 1 light, 2 dark

    // Refresh rate
    var mode by IntPref(-1) // -1 = never chosen, leave the system alone
    var preventHigh by BoolPref(false)
    var keepModeOnPsm by BoolPref(false)
    var enforceCpuLimit by BoolPref(false)
    var bypassPsmCap by BoolPref(false)
    var useLowProfile by BoolPref(false)
    var lowLevel by IntPref(15)
    var adaptiveMod by BoolPref(false)
    var idleDelayMs by IntPref(2000)
    var brightnessThreshold by IntPref(0)
    var typingCap by IntPref(0)
    var lowerWhenOff by BoolPref(false)
    var perApp by BoolPref(false)

    // Monitor
    var hzOverlay by BoolPref(false)
    var hzStatusBar by BoolPref(false)
    var hzSize by IntPref(16)
    var hzAlpha by IntPref(80)
    var hzCorner by IntPref(0)

    // Screen off
    var psmOff by BoolPref(false)
    var psmIgnoreCharging by BoolPref(true)
    var syncOff by BoolPref(false)
    var syncIgnoreCharging by BoolPref(true)
    var sensorsOff by BoolPref(false)
    var quickDoze by BoolPref(false)
    var dozeInterval by IntPref(60)
    var dozeWithPsm by BoolPref(false)
    var locationMode by IntPref(-1)

    // Battery
    var chargeLimit by BoolPref(false)
    var chargeMax by IntPref(85)
    var chargeResume by IntPref(75)
    var passThrough by BoolPref(false)
    var passAt by IntPref(50)
    var passAfterMax by BoolPref(false)
    var heatGuard by BoolPref(false)
    var hotAt by IntPref(42)
    var hotCooldown by IntPref(4)
    var notifyPlugged by BoolPref(false)

    // Thermal
    var thermalGuard by BoolPref(false)
    var thermalTrigger by IntPref(2)
    var thermalCap by IntPref(60)
    var thermalCooldownSec by IntPref(60)

    // Extras
    var netSpeed by BoolPref(false)
    var netBits by BoolPref(false)
    var netStream by IntPref(0) // 0 combined, 1 download, 2 upload, 3 both
    var netIntervalSec by IntPref(2)
    var forceResizable by BoolPref(false)

    fun profile(power: PowerState, panel: Panel, rates: List<Int>): RateProfile {
        val top = rates.maxOrNull() ?: 60
        val low = rates.filter { it >= 48 }.minOrNull() ?: rates.minOrNull() ?: 60
        val p = sp.getString("profile_${power.name}_${panel.name}", null)?.split(',')?.mapNotNull { it.toIntOrNull() }
        return if (p?.size == 3) RateProfile(p[0], p[1], p[2]) else RateProfile(low, top, top)
    }

    fun setProfile(power: PowerState, panel: Panel, p: RateProfile) =
        sp.edit().putString("profile_${power.name}_${panel.name}", "${p.min},${p.max},${p.high}").apply()

    fun rule(pkg: String, panel: Panel): AppRule = AppRule.decode(sp.getString("app_${panel.name}_$pkg", null))

    fun setRule(pkg: String, panel: Panel, rule: AppRule) = sp.edit().apply {
        val key = "app_${panel.name}_$pkg"
        if (rule.kind == RuleKind.DEFAULT && rule.fps == 0) remove(key) else putString(key, rule.encode())
    }.apply()

    /** Resolutions that the quick settings tile cycles through, as "WxH". */
    var tileResolutions: Set<String>
        get() = sp.getStringSet("tileResolutions", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("tileResolutions", v).apply()

    var shortcuts: Set<String>
        get() = sp.getStringSet("shortcuts", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("shortcuts", v).apply()

    var schedules: List<Schedule>
        get() = runCatching {
            val a = JSONArray(sp.getString("schedules", "[]"))
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Schedule(o.getBoolean("on"), o.getInt("from"), o.getInt("to"), o.getInt("max"), o.getInt("resume"), o.getBoolean("pass"))
            }
        }.getOrDefault(emptyList())
        set(v) = sp.edit().putString("schedules", JSONArray(v.map {
            JSONObject().put("on", it.enabled).put("from", it.from).put("to", it.to).put("max", it.max)
                .put("resume", it.resume).put("pass", it.pass)
        }).toString()).apply()

    fun export(): String = JSONObject().apply {
        put("app", "HertzDeck"); put("version", 1)
        put("settings", JSONObject().also { o ->
            sp.all.forEach { (k, v) -> o.put(k, if (v is Set<*>) JSONArray(v.toList()) else v) }
        })
    }.toString(2)

    /** Replaces all settings with the backup. Throws if [text] is not one of our backups. */
    fun import(text: String) {
        val root = JSONObject(text)
        require(root.optString("app") == "HertzDeck") { "Not a HertzDeck backup" }
        val o = root.getJSONObject("settings")
        val e = sp.edit().clear()
        for (k in o.keys()) when (val v = o.get(k)) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is String -> e.putString(k, v)
            is JSONArray -> e.putStringSet(k, (0 until v.length()).map { v.getString(it) }.toSet())
        }
        e.apply()
    }
}
