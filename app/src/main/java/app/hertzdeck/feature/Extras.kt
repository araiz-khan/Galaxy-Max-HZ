package app.hertzdeck.feature

import android.annotation.SuppressLint
import android.graphics.Point
import android.content.Context
import android.content.Intent
import android.os.Build
import app.hertzdeck.App
import app.hertzdeck.core.*
import app.hertzdeck.service.NetSpeedService

@SuppressLint("PrivateApi")
object Resolution {
    // Settings.System writes need API 22 as target, which also keeps these window manager calls reachable.
    private val wm: Any? by lazy {
        runCatching {
            val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "window")
            Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, b)
        }.getOrNull()
    }

    private fun call(name: String, vararg args: Any): Boolean = runCatching {
        val m = wm!!.javaClass.methods.first { it.name == name && it.parameterTypes.size == args.size }
        m.invoke(wm, *args)
    }.onFailure { android.util.Log.w("HertzDeck", "$name refused", it.cause ?: it) }.isSuccess

    /** Native panel size, portrait. */
    fun native(): Pair<Int, Int> {
        val p = Point()
        runCatching { wm!!.javaClass.getMethod("getInitialDisplaySize", Int::class.java, Point::class.java).invoke(wm, 0, p) }
        if (p.x > 0 && p.y > 0) return minOf(p.x, p.y) to maxOf(p.x, p.y)
        if (Build.VERSION.SDK_INT < 23) {
            @Suppress("DEPRECATION") Device.display.getRealSize(p)
            return minOf(p.x, p.y) to maxOf(p.x, p.y)
        }
        val m = Device.display.supportedModes.maxBy { it.physicalWidth.toLong() * it.physicalHeight }
        return minOf(m.physicalWidth, m.physicalHeight) to maxOf(m.physicalWidth, m.physicalHeight)
    }

    fun current(): Pair<Int, Int> {
        val p = Sys.get(Table.GLOBAL, "display_size_forced")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
        return if (p?.size == 2) p[0] to p[1] else native()
    }

    fun options() = native().let { (w, h) -> Policy.resolutions(w, h) }

    private fun nativeDensity(): Int? =
        runCatching { wm!!.javaClass.getMethod("getInitialDisplayDensity", Int::class.java).invoke(wm, 0) as Int }.getOrNull()?.takeIf { it > 0 }

    /** Our own user. The "current user" constant would need a permission that only system apps get. */
    private val userId = android.os.Process.myUid() / 100_000

    private fun density(): Int? = Sys.get(Table.SECURE, "display_density_forced")?.toIntOrNull() ?: nativeDensity()

    /** Changes resolution and scales the density in use with it, so interface elements keep their physical size. */
    fun set(w: Int, h: Int): Boolean {
        val (cw, ch) = current()
        if (w to h == cw to ch) return true
        val dpi = density()
        if (!Prefs.state.contains(ORIGINAL)) Prefs.state.edit().putString(ORIGINAL, "$cw,$ch,${dpi ?: 0}").commit()
        return apply(w, h, dpi?.let { Math.round(it.toFloat() * w / cw) })
    }

    private fun apply(w: Int, h: Int, dpi: Int?): Boolean {
        val ok = if (w to h == native()) call("clearForcedDisplaySize", 0) || Shell.run("wm size reset") != null
            else call("setForcedDisplaySize", 0, w, h) || Shell.run("wm size ${w}x$h") != null
        if (ok && dpi != null && dpi > 0 && !call("setForcedDisplayDensityForUser", 0, dpi, userId) && Shell.run("wm density $dpi") == null)
            android.util.Log.w("HertzDeck", "density $dpi refused")
        return ok
    }

    /** Puts back the resolution and density from before the first change. True if there was nothing to undo. */
    fun undo(): Boolean {
        val o = Prefs.state.getString(ORIGINAL, null)?.split(',')?.mapNotNull { it.toIntOrNull() } ?: return true
        val ok = o.size == 3 && apply(o[0], o[1], o[2])
        if (ok) Prefs.state.edit().remove(ORIGINAL).commit()
        return ok
    }

    private const val ORIGINAL = "resolutionBefore"

    fun reset(): Boolean {
        val ok = call("clearForcedDisplaySize", 0) || Shell.run("wm size reset") != null
        call("clearForcedDisplayDensityForUser", 0, userId) || Shell.run("wm density reset") != null
        return ok
    }

    fun next(): Boolean {
        val all = options().map { it.second }
        val chosen = all.filter { "${it.first}x${it.second}" in Prefs.tileResolutions }.ifEmpty { all }
        val n = chosen[(chosen.indexOf(current()) + 1) % chosen.size]
        return set(n.first, n.second)
    }
}

object Extras {
    val animationKeys = listOf("window_animation_scale" to "Window animations", "transition_animation_scale" to "Transitions",
        "animator_duration_scale" to "Animator duration")

    fun animation(key: String) = Sys.get(Table.GLOBAL, key)?.toFloatOrNull() ?: 1f

    fun applyResizable() {
        if (Prefs.master && Prefs.forceResizable) Sys.put(Table.GLOBAL, "force_resizable_activities", 1)
        else Sys.restore(Table.GLOBAL, "force_resizable_activities")
    }

    private const val EXTRA = "screen_extra_brightness"
    fun extraBrightness() = Sys.getInt(Sys.locate(EXTRA, Table.SECURE), EXTRA) == 1
    fun setExtraBrightness(on: Boolean) = Sys.put(Sys.locate(EXTRA, Table.SECURE), EXTRA, if (on) 1 else 0)
    fun autoBrightness() = Sys.getInt(Table.SYSTEM, "screen_brightness_mode") == 1

    fun usbDebugging() = Sys.getInt(Table.GLOBAL, "adb_enabled") == 1
    fun setUsbDebugging(on: Boolean): Boolean {
        if (on) Sys.put(Table.GLOBAL, "development_settings_enabled", "1", remember = false)
        return Sys.put(Table.GLOBAL, "adb_enabled", if (on) "1" else "0", remember = false)
    }

    fun setNetSpeed(on: Boolean) { Prefs.netSpeed = on; syncNetSpeed() }

    fun syncNetSpeed() {
        val i = Intent(App.ctx, NetSpeedService::class.java)
        if (!Prefs.master || !Prefs.netSpeed) App.ctx.stopService(i)
        else if (Build.VERSION.SDK_INT >= 26) App.ctx.startForegroundService(i) else App.ctx.startService(i)
    }

    /** Caps a game through Android's own game manager. 0 removes the cap. */
    fun setGameFps(pkg: String, fps: Int): Boolean {
        require(pkg.matches(Regex("[A-Za-z0-9_.]+")))
        if (Build.VERSION.SDK_INT < 33) return false
        if (fps <= 0) return Shell.run("cmd game reset $pkg") != null
        return Shell.run("cmd game set --fps $fps $pkg && (cmd game mode custom $pkg || true)") != null
    }

    /** Re-applies everything that lives in system settings; used at boot, on restore and by the master switch. */
    fun applyAll() {
        Engine.publishBypass()
        if (!Prefs.keepModeOnPsm || !Prefs.master) Engine.releasePsmFlags()
        Engine.refresh(writeMode = true)
        Battery.update()
        App.io { Doze.apply(); Doze.applyLocationMode(); applyResizable(); Doze.removed.forEach { Doze.setWhitelisted(it, false) } }
        syncNetSpeed()
    }

    /** Undoes every change to the system. Returns what could not be undone. */
    fun resetAll(): List<String> {
        val failed = mutableListOf<String>()
        ScreenOff.screenOn()
        Engine.leaveHiddenLow()
        val games = Prefs.sp.all.filterKeys { it.startsWith("app_") }.filterValues { AppRule.decode(it as? String).fps > 0 }
            .keys.map { it.substringAfter('_').substringAfter('_') }.distinct()
        if (games.isNotEmpty() && games.any { !setGameFps(it, 0) }) failed += "game FPS limits"
        if (Doze.removed.isNotEmpty() && !Doze.resetWhitelist()) failed += "doze whitelist"
        Prefs.sp.edit().clear().commit()
        Doze.apply()
        if (Prefs.state.getBoolean("dozeConfig", false)) failed += "doze tuning"
        Battery.release()
        if (!Resolution.undo()) failed += "resolution"
        failed += Sys.restoreAll().map { it.substringAfter('/') }
        syncNetSpeed()
        return failed
    }
}
