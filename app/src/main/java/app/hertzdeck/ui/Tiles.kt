package app.hertzdeck.ui

import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import app.hertzdeck.App
import app.hertzdeck.R
import app.hertzdeck.actions.Actions
import app.hertzdeck.core.*
import app.hertzdeck.feature.*

object Tiles {
    fun refreshAll() {
        if (Build.VERSION.SDK_INT < 24) return
        for (c in listOf(ModeTile::class, MonitorTile::class, ResolutionTile::class, NetSpeedTile::class, BatteryTile::class,
            ExtraBrightnessTile::class, UsbTile::class))
            runCatching { TileService.requestListeningState(App.ctx, ComponentName(App.ctx, c.java)) }
    }
}

@RequiresApi(24)
abstract class ActionTile(private val action: String, private val name: String, private val icon: Int) : TileService() {
    abstract fun active(): Boolean
    open fun detail(): String = if (active()) "On" else "Off"

    override fun onStartListening() {
        val t = qsTile ?: return
        t.icon = Icon.createWithResource(this, icon)
        t.state = if (active()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) { t.label = name; t.subtitle = detail() } else t.label = "$name: ${detail()}"
        t.updateTile()
    }

    override fun onClick() { if (action == "usb_debugging" && isLocked) unlockAndRun { Actions.run(action, Actions.TOGGLE) } else Actions.run(action, Actions.TOGGLE) }
}

@RequiresApi(24) class ModeTile : ActionTile("mode", "Refresh rate", R.drawable.ic_hz) {
    override fun active() = Engine.currentMode().let { it != null && it != Mode.STANDARD }
    override fun detail() = Engine.currentMode()?.label ?: "Unknown"
}
@RequiresApi(24) class MonitorTile : ActionTile("monitor", "Hz monitor", R.drawable.ic_hz) {
    override fun active() = Prefs.hzStatusBar || Prefs.hzOverlay
}
@RequiresApi(24) class ResolutionTile : ActionTile("resolution", "Resolution", R.drawable.ic_resolution) {
    override fun active() = true
    override fun detail() = Resolution.current().let { c -> Resolution.options().firstOrNull { it.second == c }?.first ?: "${c.first}x${c.second}" }
}
@RequiresApi(24) class NetSpeedTile : ActionTile("net_speed", "Net speed", R.drawable.ic_speed) { override fun active() = Prefs.netSpeed }
@RequiresApi(24) class BatteryTile : ActionTile("battery", "Charge limit", R.drawable.ic_battery) {
    override fun active() = Prefs.chargeLimit
    override fun detail() = if (active()) "${Prefs.chargeMax}%" else "Off"
}
@RequiresApi(24) class ExtraBrightnessTile : ActionTile("extra_brightness", "Extra brightness", R.drawable.ic_bright) {
    override fun active() = Extras.extraBrightness()
}
@RequiresApi(24) class UsbTile : ActionTile("usb_debugging", "USB debugging", R.drawable.ic_usb) { override fun active() = Extras.usbDebugging() }
