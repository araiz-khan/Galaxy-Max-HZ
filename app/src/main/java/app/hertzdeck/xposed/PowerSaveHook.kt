package app.hertzdeck.xposed

import android.content.ContentResolver
import android.provider.Settings
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Lifts the 60 Hz power saving cap. DisplayModeDirector reads the low_power setting to decide on
 * the cap, so while it does that, and only on that thread, low_power is reported as off.
 */
class PowerSaveHook : IXposedHookLoadPackage {
    private val inside = ThreadLocal<Boolean>()

    override fun handleLoadPackage(p: XC_LoadPackage.LoadPackageParam) {
        if (p.packageName != "android") return
        val observer = listOf("com.android.server.display.mode.DisplayModeDirector\$SettingsObserver",
            "com.android.server.display.DisplayModeDirector\$SettingsObserver")
            .firstNotNullOfOrNull { runCatching { Class.forName(it, false, p.classLoader) }.getOrNull() }
        val methods = observer?.declaredMethods?.filter { it.name.startsWith("updateLowPowerMode") }.orEmpty()
        if (methods.isEmpty()) { XposedBridge.log("HertzDeck: no low power display method on this system"); return }

        methods.forEach {
            XposedBridge.hookMethod(it, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) { inside.set(true) }
                override fun afterHookedMethod(param: MethodHookParam) { inside.remove() }
            })
        }
        val getInt = Settings.Global::class.java.getMethod("getInt", ContentResolver::class.java, String::class.java, Int::class.java)
        XposedBridge.hookMethod(getInt, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (inside.get() != true || param.args[1] != "low_power") return
                val on = Settings.Global.getString(param.args[0] as ContentResolver, "hertzdeck_bypass_psm_cap") == "1"
                if (on) param.setResult(0)
            }
        })
    }
}
