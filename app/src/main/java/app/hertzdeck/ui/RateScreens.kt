package app.hertzdeck.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.hertzdeck.App
import app.hertzdeck.core.*
import app.hertzdeck.feature.Extras
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun hz(list: List<Int>) = list.map { it to "$it Hz" }

@Composable
fun RatesScreen(back: () -> Unit, go: (Screen) -> Unit) = Page(Screen.RATES.title, back) {
    LocalPrefsTick.current
    var power by rememberSaveable { mutableStateOf(PowerState.NORMAL) }
    var panel by rememberSaveable { mutableStateOf(Device.panel) }
    val rates = Device.rates(panel)
    val p = Prefs.profile(power, panel, rates)
    fun save(n: RateProfile) { Prefs.setProfile(power, panel, n); Engine.refresh() }
    if (!Device.isSamsung) Group { Note("This device is not a Samsung. Rate limits may still work, but the Standard, Adaptive and High modes are a One UI feature.") }
    Group("Default rates") {
        ChoiceRow("When", PowerState.entries.map { it to it.label }, power) { power = it }
        if (Device.foldable) ChoiceRow("Screen", Panel.entries.map { it to it.label }, panel) { panel = it }
        ChoiceRow("Adaptive: maximum", hz(rates), p.max) { save(p.copy(max = it, min = minOf(p.min, it))) }
        ChoiceRow("Adaptive: minimum", hz(rates), p.min) { save(p.copy(min = it, max = maxOf(p.max, it))) }
        ChoiceRow("Constant high", hz(rates), p.high) { save(p.copy(high = it)) }
        if (power == PowerState.LOW) {
            SwitchRow("Use low battery rates", Prefs.useLowProfile) { Prefs.useLowProfile = it; Engine.refresh() }
            SliderRow("Low battery starts at", Prefs.lowLevel, 5..50, 5, { "$it%" }) { Prefs.lowLevel = it; Engine.refresh() }
        }
        if (power == PowerState.SAVING) Note("Android caps the display at 60 Hz in power saving mode, and switches to Standard unless the option below is on.")
        LinkRow("Reload supported rates") { Device.reloadRates(); Prefs.sp.edit().putLong("reloaded", System.currentTimeMillis()).apply() }
    }
    Group("Power saving mode") {
        SwitchRow("Keep the chosen mode", Prefs.keepModeOnPsm, "Stops power saving from switching to Standard.") {
            Prefs.keepModeOnPsm = it; if (!it) Engine.releasePsmFlags(); Engine.refresh(true) }
        SwitchRow("Still limit CPU speed", Prefs.enforceCpuLimit, "Keeps the power saving CPU limit even in Adaptive or High. One UI 7 and newer.", Prefs.keepModeOnPsm) {
            Prefs.enforceCpuLimit = it; Engine.refresh(true) }
        SwitchRow("Remove the 60 Hz cap", Prefs.bypassPsmCap, "Needs root and the LSPosed module that is built into this app, scoped to System Framework. Reboot after turning the module on.") {
            Prefs.bypassPsmCap = it; Engine.publishBypass(); Engine.refresh() }
    }
    Group("Adaptive mod") {
        SwitchRow("Drop to the minimum when idle", Prefs.adaptiveMod, "Adds adaptive behaviour to devices without it, or reaches a lower minimum. Paused in games and video apps.") {
            Prefs.adaptiveMod = it; Engine.refresh() }
        SliderRow("Idle after", Prefs.idleDelayMs, 500..10000, 500, { "%.1f s".format(it / 1000f) }) { Prefs.idleDelayMs = it }
        SliderRow("Pause below brightness", Prefs.brightnessThreshold, 0..250, 10, { if (it == 0) "Never" else "${it * 100 / 255}%" }) { Prefs.brightnessThreshold = it }
        Note("Raise the brightness limit if you see colours shift in the dark when the rate changes.")
    }
    Group("Other limits") {
        ChoiceRow("While typing", listOf(0 to "No limit") + hz(rates), Prefs.typingCap) { Prefs.typingCap = it; Engine.refresh() }
        SwitchRow("Lowest rate when the screen is off", Prefs.lowerWhenOff,
            "Also applies to Always On Display." + (Device.hiddenLowRate?.let { " This device goes down to $it Hz." } ?: "")) { Prefs.lowerWhenOff = it; Engine.refresh() }
        SwitchRow("Skip High when switching", Prefs.preventHigh, "Hides Constant high from the home screen and the quick settings tile.") { Prefs.preventHigh = it }
        LinkRow(Screen.APPS.title) { go(Screen.APPS) }
    }
}

data class AppItem(val pkg: String, val label: String, val system: Boolean, val game: Boolean)

@Suppress("DEPRECATION")
suspend fun loadApps(launcherOnly: Boolean): List<AppItem> = withContext(Dispatchers.IO) {
    val pm = App.ctx.packageManager
    val infos: List<ApplicationInfo> = if (launcherOnly)
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.applicationInfo }
    else pm.getInstalledApplications(0)
    infos.distinctBy { it.packageName }.filter { it.packageName != App.ctx.packageName }.map {
        AppItem(it.packageName, it.loadLabel(pm).toString(), it.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            it.flags and ApplicationInfo.FLAG_IS_GAME != 0 || Build.VERSION.SDK_INT >= 26 && it.category == ApplicationInfo.CATEGORY_GAME)
    }.sortedBy { it.label.lowercase() }
}

@Composable
fun AppIcon(pkg: String) {
    val pm = LocalContext.current.packageManager
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) { runCatching { pm.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(36.dp)) { bmp?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

private fun describe(r: AppRule) = when (r.kind) {
    RuleKind.DEFAULT -> "Default"
    RuleKind.ADAPTIVE -> "Adaptive ${r.min} to ${r.max} Hz"
    RuleKind.STATIC -> "Static ${r.max} Hz"
} + if (r.fps > 0) " · ${r.fps} FPS limit" else ""

@Composable
fun AppsScreen(back: () -> Unit) = Page(Screen.APPS.title, back, scroll = false) {
    LocalPrefsTick.current
    var query by rememberSaveable { mutableStateOf("") }
    var everything by rememberSaveable { mutableStateOf(false) }
    var customOnly by rememberSaveable { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf(Device.panel) }
    var editing by remember { mutableStateOf<AppItem?>(null) }
    val apps by produceState<List<AppItem>?>(null, everything) { value = loadApps(!everything) }
    Group { SwitchRow("Use per-app rates", Prefs.perApp, "Applies in Adaptive mode. Some apps choose their own rate and ignore this.") { Prefs.perApp = it; Engine.refresh() } }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search apps") })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(customOnly, { customOnly = !customOnly }, { Text("Customised") })
        FilterChip(everything, { everything = !everything }, { Text("Without launcher icon") })
        if (Device.foldable) FilterChip(panel == Panel.COVER, { panel = if (panel == Panel.COVER) Panel.MAIN else Panel.COVER }, { Text(Panel.COVER.label) })
    }
    val shown = apps?.filter { (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true)) &&
        (!customOnly || Prefs.rule(it.pkg, panel) != AppRule()) }
    if (shown == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else if (shown.isEmpty()) Note("No apps match.")
    else LazyColumn(Modifier.weight(1f)) {
        items(shown, key = { it.pkg }) { a ->
            Row(Modifier.fillMaxWidth().clickable { editing = a }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.pkg)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(a.label)
                    Text(describe(Prefs.rule(a.pkg, panel)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    editing?.let { a -> RuleDialog(a, panel) { editing = null } }
}

@Composable
private fun RuleDialog(app: AppItem, panel: Panel, close: () -> Unit) {
    val rates = Device.rates(panel)
    val old = Prefs.rule(app.pkg, panel)
    var r by remember { mutableStateOf(if (old.kind == RuleKind.DEFAULT) old.copy(min = rates.first(), max = rates.last()) else old) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(close, title = { Text(app.label) }, text = {
        Column {
            ChoiceRow(null, RuleKind.entries.map { it to it.label }, r.kind) { r = r.copy(kind = it) }
            if (r.kind == RuleKind.STATIC) ChoiceRow("Rate", hz(rates), r.max) { r = r.copy(max = it) }
            if (r.kind == RuleKind.ADAPTIVE) {
                ChoiceRow("Maximum", hz(rates), r.max) { r = r.copy(max = it, min = minOf(r.min, it)) }
                ChoiceRow("Minimum", hz(rates), r.min) { r = r.copy(min = it, max = maxOf(r.max, it)) }
            }
            if (app.game && Build.VERSION.SDK_INT >= 33) {
                ChoiceRow("Game FPS limit", listOf(0 to "None") + listOf(30, 40, 45, 60, 90, 120).map { it to "$it" }, r.fps) { r = r.copy(fps = it) }
                Note("Needs Shizuku or root. Takes effect the next time the game starts.")
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        TextButton({
            fun save() { Prefs.setRule(app.pkg, panel, r); Engine.refresh() }
            if (r.fps == old.fps) { save(); close() } else App.io {
                if (Extras.setGameFps(app.pkg, r.fps)) { save(); close() } else error = "Could not set the FPS limit. Check that Shizuku or root is available."
            }
        }) { Text("Save") }
    }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
fun MonitorScreen(back: () -> Unit) = Page(Screen.MONITOR.title, back) {
    LocalPrefsTick.current
    Group {
        SwitchRow("Show in status bar", Prefs.hzStatusBar, "Can lag slightly, because Android limits how often icons update.") { Prefs.hzStatusBar = it }
        SwitchRow("Show on screen", Prefs.hzOverlay, "On some devices, redrawing this label raises the refresh rate for a moment.") { Prefs.hzOverlay = it }
    }
    if (Prefs.hzOverlay) Group("On-screen label") {
        ChoiceRow("Position", listOf(0 to "Top left", 1 to "Top right", 2 to "Bottom left", 3 to "Bottom right"), Prefs.hzCorner) { Prefs.hzCorner = it }
        SliderRow("Text size", Prefs.hzSize, 10..32) { Prefs.hzSize = it }
        SliderRow("Opacity", Prefs.hzAlpha, 20..100, 10, { "$it%" }) { Prefs.hzAlpha = it }
    }
}

@Composable
fun ThermalScreen(back: () -> Unit) = Page(Screen.THERMAL.title, back) {
    LocalPrefsTick.current
    val names = listOf("None", "Light", "Moderate", "Severe", "Critical", "Emergency", "Shutdown")
    if (Build.VERSION.SDK_INT < 29) { Group { Note("Needs Android 10 or newer.") }; return@Page }
    val pm = LocalContext.current.getSystemService(android.os.PowerManager::class.java)
    val status = poll { pm.currentThermalStatus }
    Group {
        SwitchRow("Limit the rate when hot", Prefs.thermalGuard, "Lowers the refresh rate while Android reports that the device is hot.") { Prefs.thermalGuard = it; Engine.refresh() }
        InfoRow("Heat level now", names.getOrElse(status) { "$status" })
        InfoRow("Limit", if (Prefs.thermalGuard && Engine.thermalActive) "Active, ${Prefs.thermalCap} Hz" else "Not active")
    }
    Group("Behaviour") {
        ChoiceRow("Limit from", (1..5).map { it to names[it] }, Prefs.thermalTrigger) { Prefs.thermalTrigger = it }
        ChoiceRow("Limit to", Device.rates.map { it to "$it Hz" }, Prefs.thermalCap) { Prefs.thermalCap = it; Engine.refresh() }
        SliderRow("Lift after cooling for", Prefs.thermalCooldownSec, 0..300, 15, { "$it s" }) { Prefs.thermalCooldownSec = it }
    }
}
