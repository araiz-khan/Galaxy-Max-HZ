package app.hertzdeck.core

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import app.hertzdeck.App

/** What this device supports. */
object Device {
    val display: Display get() =
        (App.ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)

    private fun floating(key: String): String? = runCatching {
        val c = Class.forName("com.samsung.android.feature.SemFloatingFeature")
        val inst = c.getMethod("getInstance").invoke(null)
        c.getMethod("getString", String::class.java).invoke(inst, key) as? String
    }.getOrNull()?.takeIf { it.isNotBlank() }

    @Suppress("DEPRECATION")
    private fun displayRates(): List<Int> = if (Build.VERSION.SDK_INT < 23) listOf(Math.round(display.refreshRate)) else
        display.supportedModes.map { Math.round(it.refreshRate) }.distinct().sorted()

    // Android hides high rates while power saving is on, so remember the widest list we have seen.
    val rates: List<Int> get() {
        val cached = Policy.parseRates(Prefs.state.getString("rates_${panel.name}", null))
        val key = if (panel == Panel.COVER) "SEC_FLOATING_FEATURE_LCD_CONFIG_SUB_HFR_SUPPORTED_REFRESH_RATE"
            else "SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_SUPPORTED_REFRESH_RATE"
        val all = (cached + displayRates() + Policy.parseRates(floating(key))).distinct().sorted()
        if (all != cached) Prefs.state.edit().putString("rates_${panel.name}", all.joinToString(",")).apply()
        return all
    }

    /**
     * A rate below everything in [rates] that the panel can run but One UI does not offer, or null.
     * The Galaxy S20, for one, has a 48 Hz mode that is left out of the display modes that apps are shown.
     * Samsung names it only in the rate list of its standard ("normal speed") mode.
     */
    val hiddenLowRate: Int? get() {
        if (!isSamsung || panel != Panel.MAIN) return null
        val listed = rates.minOrNull() ?: return null
        val alternatives = if (Build.VERSION.SDK_INT < 31) emptyList() else
            display.supportedModes.flatMap { m -> m.alternativeRefreshRates.map { Math.round(it) } }
        return Policy.hiddenLow(listed, alternatives + Policy.parseRates(floating("SEC_FLOATING_FEATURE_LCD_CONFIG_HFR_SUPPORTED_REFRESH_RATE_NS")))
    }

    fun rates(p: Panel): List<Int> =
        if (p == panel) rates else Policy.parseRates(Prefs.state.getString("rates_${p.name}", null)).ifEmpty { rates }

    fun reloadRates() = Prefs.state.edit().remove("rates_MAIN").remove("rates_COVER").apply()

    val foldable: Boolean by lazy {
        Build.VERSION.SDK_INT >= 30 && App.ctx.packageManager.hasSystemFeature("android.hardware.sensor.hinge_angle") &&
            Sys.get(Table.SECURE, "refresh_rate_mode_cover") != null
    }

    val panel: Panel get() {
        if (Build.VERSION.SDK_INT < 30 || !foldable) return Panel.MAIN
        val m = display.mode
        val ratio = maxOf(m.physicalWidth, m.physicalHeight).toFloat() / minOf(m.physicalWidth, m.physicalHeight)
        val book = (App.ctx.resources.configuration.smallestScreenWidthDp >= 580)
        // Book-style foldables open to a near-square panel; a tall panel there means the outer one.
        return if (!book && ratio > 1.6f && Prefs.state.getBoolean("seenInner", false)) Panel.COVER else {
            if (book) Prefs.state.edit().putBoolean("seenInner", true).apply()
            Panel.MAIN
        }
    }

    val isSamsung: Boolean get() = Build.MANUFACTURER.equals("samsung", true)
    val modeKeyPresent: Boolean get() = Sys.get(Table.SECURE, "refresh_rate_mode") != null
    val supportsPassThrough: Boolean get() =
        floating("SEC_FLOATING_FEATURE_BATTERY_SUPPORT_PASS_THROUGH").equals("TRUE", true) || Sys.get(Table.SYSTEM, "pass_through") != null
    val supportsExtraBrightness: Boolean get() =
        floating("SEC_FLOATING_FEATURE_LCD_SUPPORT_EXTRA_BRIGHTNESS").equals("TRUE", true) ||
            Table.entries.any { Sys.get(it, "screen_extra_brightness") != null }
}
