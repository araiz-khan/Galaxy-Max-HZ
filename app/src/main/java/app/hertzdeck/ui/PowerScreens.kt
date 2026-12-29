package app.hertzdeck.ui

import android.app.TimePickerDialog
import android.os.PowerManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.hertzdeck.App
import app.hertzdeck.core.*
import app.hertzdeck.feature.*
import app.hertzdeck.service.SensorsOff

@Composable
fun ScreenOffScreen(back: () -> Unit, go: (Screen) -> Unit) = Page(Screen.SCREEN_OFF.title, back) {
    LocalPrefsTick.current
    Group("About 8 seconds after the screen turns off") {
        SwitchRow("Turn on power saving", Prefs.psmOff, "Turned off again with the screen, unless you had it on already.") { Prefs.psmOff = it }
        if (Prefs.psmOff) SwitchRow("Not while charging", Prefs.psmIgnoreCharging) { Prefs.psmIgnoreCharging = it }
        SwitchRow("Pause auto-sync", Prefs.syncOff) { Prefs.syncOff = it }
        if (Prefs.syncOff) SwitchRow("Not while charging", Prefs.syncIgnoreCharging) { Prefs.syncIgnoreCharging = it }
    }
    Group("Doze") { LinkRow(Screen.DOZE.title, if (Prefs.quickDoze) "On" else "Off") { go(Screen.DOZE) } }
    Group("Sensors") {
        SwitchRow("Turn on Sensors Off", Prefs.sensorsOff, if (SensorsOff.supported)
            "Add the Sensors Off tile under Developer options, Quick settings developer tiles, and keep it on the first page. The panel opens briefly each time you unlock."
            else "Android 13 and newer block apps from pressing this tile.", SensorsOff.supported) { Prefs.sensorsOff = it }
        if (Prefs.sensorsOff) Note("While sensors are off, the camera, microphone and motion sensors do not work, including for calls.")
    }
    Group("Location in power saving mode") {
        ChoiceRow(null, listOf(-1 to "System default", PowerManager.LOCATION_MODE_NO_CHANGE to "Normal",
            PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF to "No GPS when screen off",
            PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF to "None when screen off",
            PowerManager.LOCATION_MODE_FOREGROUND_ONLY to "Open apps only",
            PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF to "Fewer updates when screen off"), Prefs.locationMode) {
            Prefs.locationMode = it; App.io { Doze.applyLocationMode() } }
    }
}

@Composable
fun DozeScreen(back: () -> Unit) = Page(Screen.DOZE.title, back) {
    LocalPrefsTick.current
    var list by remember { mutableStateOf<List<String>?>(null) }
    var log by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    val need = "This needs Shizuku or root. See Permissions."
    fun load() = App.io { list = Doze.systemWhitelist().also { if (it == null) message = need } }
    Group {
        SwitchRow("Quick doze", Prefs.quickDoze, "Skips the long idle checks, so the phone sleeps deeply about 2 minutes after the screen turns off.") {
            Prefs.quickDoze = it; App.io { Doze.apply() } }
        SwitchRow("Use power saving too", Prefs.dozeWithPsm, "Starts doze even sooner by turning on power saving while the screen is off.", Prefs.quickDoze) { Prefs.dozeWithPsm = it }
        ChoiceRow("First maintenance break after", listOf(15 to "15 min", 30 to "30 min", 60 to "1 h", 120 to "2 h", 240 to "4 h", 0 to "24 h"), Prefs.dozeInterval) {
            Prefs.dozeInterval = it; App.io { Doze.apply() } }
        Note("Apps sync and fetch data during these breaks. Longer gaps save more battery but can delay some notifications. Calls, SMS and high-priority messages still arrive.")
    }
    Group("Apps exempt from doze") {
        Note("The system lets these apps ignore doze. Turn one off to let Android manage its battery use. It may then deliver notifications late.")
        val l = list
        if (l == null) LinkRow("Show exempt apps") { load() } else {
            (l + Doze.removed).distinct().sorted().forEach { pkg ->
                val on = pkg in l
                val label = remember(pkg) { runCatching { App.ctx.packageManager.run { getApplicationInfo(pkg, 0).loadLabel(this).toString() } }.getOrDefault(pkg) }
                SwitchRow(label, on, pkg) { v -> App.io { if (!Doze.setWhitelisted(pkg, v)) message = "$label could not be changed."; load() } }
            }
            LinkRow("Restore the original list") { confirmReset = true }
        }
    }
    Group("Recent doze log") {
        LinkRow("Load log") { App.io { val h = Doze.history(); log = h?.ifBlank { "No entries yet. Check again after the phone has been idle and unplugged." }; if (h == null) message = need } }
        log?.let { Note(it) }
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (confirmReset) AlertDialog({ confirmReset = false }, title = { Text("Restore the original list?") },
        text = { Text("Every app that was exempt when the phone shipped becomes exempt again.") },
        confirmButton = { TextButton({ confirmReset = false; App.io { if (!Doze.resetWhitelist()) message = need; load() } }) { Text("Restore") } },
        dismissButton = { TextButton({ confirmReset = false }) { Text("Cancel") } })
}

private fun clock(m: Int) = "%02d:%02d".format(m / 60, m % 60)

@Composable
fun BatteryScreen(back: () -> Unit) = Page(Screen.BATTERY.title, back) {
    LocalPrefsTick.current
    val status = poll { Battery.status() }
    val temp = poll { Battery.temperature }
    val ctx = LocalContext.current
    fun apply(block: () -> Unit) { block(); Battery.update() }
    Group {
        InfoRow("Status", status)
        InfoRow("Battery temperature", "%.1f °C".format(temp))
        SwitchRow("Notification while plugged in", Prefs.notifyPlugged) { apply { Prefs.notifyPlugged = it } }
    }
    Group("Charge limit") {
        SwitchRow("Limit charging", Prefs.chargeLimit) { apply { Prefs.chargeLimit = it } }
        SliderRow("Stop at", Prefs.chargeMax, 50..100, 1, { "$it%" }) { v -> apply { Prefs.chargeMax = v; if (Prefs.chargeResume >= v) Prefs.chargeResume = v - 1 } }
        SliderRow("Resume at", Prefs.chargeResume, 20..99, 1, { "$it%" }) { v -> apply { Prefs.chargeResume = minOf(v, Prefs.chargeMax - 1) } }
        if (Prefs.chargeMax < 80) Note("Samsung's own limiter does not act below about 80%. Lower limits need root.")
    }
    Group("Pass-through") {
        if (Device.supportsPassThrough) {
            SwitchRow("Run from the charger", Prefs.passThrough, "Bypasses the battery, which keeps it cooler. Needs a USB PD PPS charger of 25 W or more.") { apply { Prefs.passThrough = it } }
            SliderRow("From battery level", Prefs.passAt, 20..100, 5, { "$it%" }) { apply { Prefs.passAt = it } }
            SwitchRow("Charge to the limit first", Prefs.passAfterMax) { apply { Prefs.passAfterMax = it } }
        } else Note("This device does not report pass-through support.")
    }
    Group("Heat") {
        SwitchRow("Pause charging when hot", Prefs.heatGuard) { apply { Prefs.heatGuard = it } }
        SliderRow("Pause at", Prefs.hotAt, 35..50, 1, { "$it °C" }) { apply { Prefs.hotAt = it } }
        SliderRow("Resume after cooling by", Prefs.hotCooldown, 1..10, 1, { "$it °C" }) { apply { Prefs.hotCooldown = it } }
    }
    Group("Schedules") {
        Note("During a schedule, its limits replace the ones above. If two overlap, the first one is used.")
        val all = Prefs.schedules
        fun edit(i: Int, s: Schedule?) = apply { Prefs.schedules = all.toMutableList().apply { if (s == null) removeAt(i) else set(i, s) } }
        all.forEachIndexed { i, s ->
            SwitchRow("${clock(s.from)} to ${clock(s.to)}", s.enabled, if (s.from == s.to) "All day" else if (s.to < s.from) "Ends the next day" else null) { edit(i, s.copy(enabled = it)) }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton({ TimePickerDialog(ctx, { _, h, m -> edit(i, s.copy(from = h * 60 + m)) }, s.from / 60, s.from % 60, true).show() }) { Text("Start") }
                TextButton({ TimePickerDialog(ctx, { _, h, m -> edit(i, s.copy(to = h * 60 + m)) }, s.to / 60, s.to % 60, true).show() }) { Text("End") }
                TextButton({ edit(i, null) }) { Text("Delete") }
            }
            SliderRow("Stop at", s.max, 50..100, 1, { "$it%" }) { edit(i, s.copy(max = it, resume = minOf(s.resume, it - 1))) }
            SliderRow("Resume at", s.resume, 20..99, 1, { "$it%" }) { edit(i, s.copy(resume = minOf(it, s.max - 1))) }
            if (Device.supportsPassThrough) SwitchRow("Pass-through", s.pass) { edit(i, s.copy(pass = it)) }
            HorizontalDivider()
        }
        LinkRow("Add schedule") { apply { Prefs.schedules = all + Schedule(true, 22 * 60, 7 * 60, 85, 75, false) } }
    }
    Group("Battery information") {
        val info by produceState(emptyList<Pair<String, String>>()) { App.io { value = Battery.info() } }
        info.forEach { InfoRow(it.first, it.second) }
        Note("Health and cycle count appear only when Shizuku or root is available and the device reports them.")
    }
}
