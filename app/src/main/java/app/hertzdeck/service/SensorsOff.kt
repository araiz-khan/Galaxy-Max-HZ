package app.hertzdeck.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Switch
import app.hertzdeck.core.Prefs

/**
 * Presses the "Sensors Off" developer tile. Android has no public way to do this, and One UI 5
 * (Android 13) blocks tapping it as well, so it is limited to Android 12L and older.
 */
object SensorsOff {
    val supported get() = Build.VERSION.SDK_INT in 29..32
    private val handler = Handler(Looper.getMainLooper())

    private fun label(c: Context): String = runCatching {
        val r = c.packageManager.getResourcesForApplication("com.android.settings")
        r.getString(r.getIdentifier("sensors_off_quick_settings_title", "string", "com.android.settings"))
    }.getOrDefault("Sensors Off")

    fun toggle(s: AccessibilityService, on: Boolean) {
        if (!supported || on == Prefs.state.getBoolean("sensorsByUs", false)) return
        if (!s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)) return
        press(s, label(s), on, 6)
    }

    private fun press(s: AccessibilityService, label: String, on: Boolean, tries: Int) {
        handler.postDelayed({
            var node: AccessibilityNodeInfo? = s.windows.mapNotNull { it.root }
                .firstNotNullOfOrNull { it.findAccessibilityNodeInfosByText(label)?.firstOrNull() }
            while (node != null && !node.isClickable) node = node.parent
            if (node == null && tries > 0) return@postDelayed press(s, label, on, tries - 1)
            val n = node
            if (n != null) {
                val already = n.className == Switch::class.java.name && n.isCheckable && n.isChecked == on
                if (already || n.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    Prefs.state.edit().putBoolean("sensorsByUs", on).apply()
            }
            s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }, 250)
    }
}
