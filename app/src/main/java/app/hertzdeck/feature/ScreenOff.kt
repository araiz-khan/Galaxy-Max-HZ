package app.hertzdeck.feature

import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import app.hertzdeck.App
import app.hertzdeck.core.*

/** Things that switch on a few seconds after the screen goes off, and back when it comes on. */
object ScreenOff {
    private val handler = Handler(Looper.getMainLooper())
    private const val DELAY_MS = 8000L
    private val enter = Runnable { App.io { apply() } }

    fun screenOff() {
        if (!Prefs.master || !(Prefs.psmOff || Prefs.syncOff || Prefs.quickDoze && Prefs.dozeWithPsm)) return
        // Without a wake lock the CPU can sleep before the delay is over.
        (App.ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hertzdeck:screenoff").acquire(DELAY_MS + 3000)
        handler.removeCallbacks(enter)
        handler.postDelayed(enter, DELAY_MS)
    }

    private fun apply() {
        if (Engine.screenOn) return
        val psm = Prefs.psmOff && !(Prefs.psmIgnoreCharging && Engine.plugged) || Prefs.quickDoze && Prefs.dozeWithPsm && !Engine.plugged
        if (psm && Sys.getInt(Table.GLOBAL, "low_power") == 0) {
            mark("psmByUs", true)
            if (!Sys.put(Table.GLOBAL, "low_power", "1", remember = false)) mark("psmByUs", false)
        }
        if (Prefs.syncOff && !(Prefs.syncIgnoreCharging && Engine.plugged) && ContentResolver.getMasterSyncAutomatically()) {
            mark("syncByUs", true)
            ContentResolver.setMasterSyncAutomatically(false)
        }
    }

    /** Also called on service start, so a crash or reboot with the screen off cannot leave these stuck. */
    fun screenOn() {
        handler.removeCallbacks(enter)
        App.io {
            if (Prefs.state.getBoolean("psmByUs", false)) {
                Sys.put(Table.GLOBAL, "low_power", "0", remember = false); mark("psmByUs", false)
            }
            if (Prefs.state.getBoolean("syncByUs", false)) {
                ContentResolver.setMasterSyncAutomatically(true); mark("syncByUs", false)
            }
        }
    }

    private fun mark(k: String, v: Boolean) { Prefs.state.edit().putBoolean(k, v).commit() }
}

object Doze {
    private const val KEY = "device_idle_constants"

    /** Applies or removes the tuning. Must run off the main thread. */
    fun apply() {
        if (Prefs.master && Prefs.quickDoze) {
            val c = Policy.dozeConstants(Prefs.dozeInterval)
            Sys.put(Table.GLOBAL, KEY, c.entries.joinToString(",") { "${it.key}=${it.value}" })
            // Android 11 to 13 read these from DeviceConfig rather than from the global setting.
            if (Build.VERSION.SDK_INT >= 30 && Shell.available()) {
                Shell.run(c.entries.joinToString("; ") { "device_config put device_idle ${it.key} ${it.value}" })
                Prefs.state.edit().putBoolean("dozeConfig", true).apply()
            }
        } else {
            Sys.restore(Table.GLOBAL, KEY)
            if (Prefs.state.getBoolean("dozeConfig", false) &&
                Shell.run(Policy.dozeConstants(0).keys.joinToString("; ") { "device_config delete device_idle $it" }) != null)
                Prefs.state.edit().remove("dozeConfig").apply()
        }
    }

    fun history(): String? = Shell.run("dumpsys deviceidle")?.lines()
        ?.dropWhile { !it.contains("Idling history") }?.drop(1)?.takeWhile { it.startsWith("    ") }
        ?.joinToString("\n") { it.trim() }

    /** package -> true if on the system (except idle) list. Null without elevated access. */
    fun systemWhitelist(): List<String>? = Shell.run("dumpsys deviceidle whitelist")?.lines()
        ?.filter { it.startsWith("system,") }?.mapNotNull { it.split(',').getOrNull(1) }?.distinct()?.sorted()

    val removed: Set<String> get() = Prefs.sp.getStringSet("dozeRemoved", emptySet())!!.toSet()

    fun setWhitelisted(pkg: String, on: Boolean): Boolean {
        require(pkg.matches(Regex("[A-Za-z0-9_.]+")))
        if (Shell.run("dumpsys deviceidle sys-whitelist ${if (on) "+" else "-"}$pkg") == null) return false
        Prefs.sp.edit().putStringSet("dozeRemoved", if (on) removed - pkg else removed + pkg).apply()
        return true
    }

    fun resetWhitelist(): Boolean {
        val ok = Shell.run("dumpsys deviceidle sys-whitelist reset") != null
        if (ok) Prefs.sp.edit().remove("dozeRemoved").apply()
        return ok
    }

    /** Adds the chosen location behaviour to the battery saver policy without dropping other entries. */
    fun applyLocationMode() {
        val key = "battery_saver_constants"
        if (!Prefs.master || Prefs.locationMode < 0) { Sys.restore(Table.GLOBAL, key); return }
        val name = if (Build.VERSION.SDK_INT >= 30) "location_mode" else "gps_mode"
        val kept = Sys.get(Table.GLOBAL, key).orEmpty().split(',').filter { it.isNotBlank() && !it.startsWith("$name=") }
        Sys.put(Table.GLOBAL, key, (kept + "$name=${Prefs.locationMode}").joinToString(","))
    }
}
