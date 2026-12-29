package app.hertzdeck.feature

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import app.hertzdeck.App
import app.hertzdeck.R
import app.hertzdeck.core.*
import app.hertzdeck.ui.MainActivity
import java.util.Calendar

object Battery {
    @Volatile var state = Policy.ChargeState()
        private set
    @Volatile var temperature = 0f
        private set
    private var applied: Pair<Boolean, Boolean>? = null
    private const val NOTIFICATION = 3

    fun onBattery(i: Intent) {
        Engine.batteryLevel = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
        Engine.plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        temperature = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        update()
    }

    /** Active settings, with the first matching schedule taking over from the defaults. */
    fun config(): Policy.ChargeConfig {
        val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        val s = Prefs.schedules.firstOrNull { it.enabled && Policy.inWindow(now, it.from, it.to) }
        return Policy.ChargeConfig(
            limitOn = Prefs.master && (Prefs.chargeLimit || s != null), max = s?.max ?: Prefs.chargeMax, resume = s?.resume ?: Prefs.chargeResume,
            passOn = Prefs.master && Device.supportsPassThrough && (s?.pass ?: Prefs.passThrough), passAt = Prefs.passAt, passAfterMax = Prefs.passAfterMax,
            heatOn = Prefs.master && Prefs.heatGuard, hotAt = Prefs.hotAt.toFloat(), cooldown = Prefs.hotCooldown.toFloat(),
        )
    }

    fun update() = App.io {
        val c = config()
        state = Policy.charge(c, state, Engine.plugged, Engine.batteryLevel, temperature)
        if (!c.limitOn && !c.passOn && !c.heatOn) release() else {
            val stop = state.suspended || state.hot && !state.pass
            val next = stop to state.pass
            if (next != applied) {
                // One UI pauses charging above its own threshold while this is 1.
                Sys.put(Sys.locate("protect_battery", Table.GLOBAL), "protect_battery", if (stop) 1 else 0)
                if (stop) Sys.locate(THRESHOLD, Table.GLOBAL).let { if (Sys.get(it, THRESHOLD) != null) Sys.put(it, THRESHOLD, 80) }
                if (Prefs.useRoot) Shell.runRoot("echo ${if (stop) 1 else 0} > $SLATE")
                if (Device.supportsPassThrough) Sys.put(Table.SYSTEM, "pass_through", if (state.pass) 1 else 0)
                applied = next
            }
        }
        notify(c)
    }

    /** Hands charging back to the system. */
    fun release() {
        if (applied == null && Sys.original(Table.GLOBAL, "protect_battery") == null) return
        for (t in Table.entries) for (k in listOf("protect_battery", THRESHOLD, "pass_through")) Sys.restore(t, k)
        if (Prefs.useRoot) Shell.runRoot("echo 0 > $SLATE")
        applied = null
    }

    fun status(): String = when {
        !Engine.plugged -> "On battery"
        state.pass -> "Pass-through: running from the charger"
        state.hot -> "Paused: battery is hot (%.1f °C)".format(temperature)
        state.suspended -> "Paused at the charge limit"
        else -> "Charging"
    }

    private fun notify(c: Policy.ChargeConfig) {
        val nm = App.ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!Prefs.notifyPlugged || !Engine.plugged || !(c.limitOn || c.passOn || c.heatOn)) { nm.cancel(NOTIFICATION); return }
        val open = PendingIntent.getActivity(App.ctx, 0, Intent(App.ctx, MainActivity::class.java).putExtra("screen", "BATTERY"),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        nm.notify(NOTIFICATION, builder(App.CH_BATTERY).setSmallIcon(R.drawable.ic_battery).setContentTitle(status())
            .setContentText("%d%% · %.1f °C · limit %d%%".format(Engine.batteryLevel, temperature, c.max)).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).build())
    }

    fun builder(channel: String): Notification.Builder =
        @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 26) Notification.Builder(App.ctx, channel) else Notification.Builder(App.ctx)

    /** Battery details. Rows that this device does not expose are left out. */
    fun info(): List<Pair<String, String>> {
        val out = mutableListOf("Level" to "${Engine.batteryLevel}%", "Temperature" to "%.1f °C".format(temperature))
        val b = "/sys/class/power_supply/battery"
        fun node(n: String) = (Shell.runRoot("cat $b/$n") ?: runCatching { java.io.File("$b/$n").readText().trim() }.getOrNull())?.takeIf { it.isNotBlank() }
        val design = node("charge_full_design")?.toLongOrNull()
        val full = node("charge_full")?.toLongOrNull()
        design?.let { out += "Rated capacity" to "${it / 1000} mAh" }
        if (design != null && full != null && design > 0) out += "Full charge now" to "${full / 1000} mAh (${full * 100 / design}%)"
        node("cycle_count")?.let { out += "Charge cycles" to it }
        val dump = Shell.run("dumpsys battery").orEmpty().lines()
        fun field(k: String) = dump.firstOrNull { it.contains(k) }?.substringAfter(k)?.trim(' ', ':', '[', ']')?.takeIf { it.isNotBlank() }
        field("technology")?.let { out += "Technology" to it }
        field("mSavedBatteryAsoc")?.let { out += "Battery health" to "$it%" }
        field("battery FirstUseDate")?.let { out += "First use" to it }
        field("LLB MAN")?.let { out += "Manufactured" to it }
        return out
    }

    private const val THRESHOLD = "battery_protection_threshold"
    private const val SLATE = "/sys/class/power_supply/battery/batt_slate_mode"
}
