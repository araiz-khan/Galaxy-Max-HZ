package app.hertzdeck.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.hertzdeck.App
import app.hertzdeck.R
import app.hertzdeck.actions.Action
import app.hertzdeck.actions.Actions
import app.hertzdeck.actions.ShortcutActivity
import app.hertzdeck.core.*
import app.hertzdeck.feature.*
import app.hertzdeck.service.HertzService

private fun Context.open(i: Intent) { runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

@Composable
fun SetupScreen(back: () -> Unit) = Page(Screen.SETUP.title, back) {
    LocalPrefsTick.current
    val ctx = LocalContext.current
    val pkg = Uri.parse("package:${ctx.packageName}")
    var message by remember { mutableStateOf<String?>(null) }
    val system = poll { Sys.canWriteSystem() }
    val secure = poll { Sys.canWriteSecure() }
    val service = poll { HertzService.running }
    val shizuku = poll { if (Shell.shizukuGranted()) 2 else if (Shell.shizukuRunning()) 1 else 0 }
    val battery = poll { Build.VERSION.SDK_INT < 23 || ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    fun mark(ok: Boolean) = if (ok) "Granted" else "Not granted"
    Group("Needed for refresh rates") {
        LinkRow("Change system settings", mark(system)) { if (Build.VERSION.SDK_INT >= 23) ctx.open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg)) }
        LinkRow("Accessibility service", if (service) "Running" else "Off. It detects the open app, touches and typing. Nothing is stored or sent.") {
            App.io { if (!HertzService.enable()) ctx.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
    }
    Group("Needed for modes, power saving and doze") {
        LinkRow("Change secure settings", mark(secure)) {
            if (secure) message = "Already granted." else App.io {
                message = if (Shell.run(Sys.grantCommand()) != null) "Granted." else "Turn on Shizuku or root below, or run the command from a computer."
            }
        }
        LinkRow("Copy the ADB command", "adb shell ${Sys.grantCommand()}") {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ADB command", "adb shell ${Sys.grantCommand()}"))
            message = "Command copied."
        }
    }
    Group("Optional") {
        LinkRow("Shizuku", when (shizuku) { 2 -> "Connected"; 1 -> "Running. Tap to allow access."; else -> "Not running. Used for game limits, doze exemptions and logs." }) {
            when (shizuku) { 1 -> Shell.requestShizuku()
                0 -> ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { ctx.open(it) } ?: run { message = "Shizuku is not installed. Get it from shizuku.rikka.app." } }
        }
        SwitchRow("Use root", Prefs.useRoot, "Only for rooted devices.") { on ->
            if (!on) Prefs.useRoot = false else App.io { if (Shell.tryRoot()) Prefs.useRoot = true else message = "Root access was not granted." } }
        LinkRow("Run in background", if (battery) "Not restricted" else "Restricted. Allow it so the service is not stopped.") {
            if (Build.VERSION.SDK_INT >= 23) @Suppress("BatteryLife") ctx.open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)) }
    }
    message?.let { Text(it) }
}

@Composable
fun DisplayScreen(back: () -> Unit) = Page(Screen.DISPLAY.title, back) {
    LocalPrefsTick.current
    var message by remember { mutableStateOf<String?>(null) }
    fun attempt(block: () -> Boolean) = App.io { message = if (block()) null else "Not applied. Check Permissions."; Tiles.refreshAll() }
    val res = remember { Resolution.options() }
    val current = poll { Resolution.current() }
    Group("Resolution") {
        ChoiceRow(null, res.map { it.second to "${it.first} ${it.second.first}×${it.second.second}" }, current) { v -> attempt { Resolution.set(v.first, v.second) } }
        LinkRow("Reset resolution and density") { attempt { Resolution.reset() } }
        Note("The quick settings tile switches between:")
        res.forEach { (name, s) ->
            val key = "${s.first}x${s.second}"
            val chosen = Prefs.tileResolutions.ifEmpty { res.map { "${it.second.first}x${it.second.second}" }.toSet() }
            SwitchRow(name, key in chosen) { on -> val n = if (on) chosen + key else chosen - key; if (n.isNotEmpty()) Prefs.tileResolutions = n }
        }
    }
    Group("Animation speed") {
        Extras.animationKeys.forEach { (key, label) ->
            val v = poll { Extras.animation(key) }
            ChoiceRow(label, listOf(0f to "Off", .25f to "0.25×", .5f to "0.5×", .75f to "0.75×", 1f to "1×", 1.5f to "1.5×", 2f to "2×"), v) { n ->
                attempt { Sys.put(Table.GLOBAL, key, "$n") } }
        }
    }
    Group("Brightness") {
        if (Device.supportsExtraBrightness) {
            SwitchRow("Extra brightness", poll { Extras.extraBrightness() }, "Raises the highest manual brightness.") { attempt { Extras.setExtraBrightness(it) } }
            if (poll { Extras.autoBrightness() }) Note("Has no effect while adaptive brightness is on.")
        } else Note("This device does not report extra brightness support.")
    }
    Group("Windows") {
        SwitchRow("Make all apps resizable", Prefs.forceResizable, "Lets any app use split screen and pop-up view. Applied again after each reboot.") {
            Prefs.forceResizable = it; App.io { Extras.applyResizable() } }
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
fun NetScreen(back: () -> Unit) = Page(Screen.NET.title, back) {
    LocalPrefsTick.current
    Group {
        SwitchRow("Show in status bar", Prefs.netSpeed) { Extras.setNetSpeed(it) }
        ChoiceRow("Show", listOf(0 to "Combined", 1 to "Download", 2 to "Upload", 3 to "Both"), Prefs.netStream) { Prefs.netStream = it }
        ChoiceRow("Unit", listOf(false to "Bytes per second", true to "Bits per second"), Prefs.netBits) { Prefs.netBits = it }
        SliderRow("Update every", Prefs.netIntervalSec, 1..10, 1, { "$it s" }) { Prefs.netIntervalSec = it }
    }
}

private fun shortcut(ctx: Context, a: Action) = ShortcutInfoCompat.Builder(ctx, a.id).setShortLabel(a.label)
    .setIcon(IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
    .setIntent(Intent(ctx, ShortcutActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("action", a.id)).build()

@Composable
fun ShortcutsScreen(back: () -> Unit) = Page(Screen.SHORTCUTS.title, back) {
    LocalPrefsTick.current
    val ctx = LocalContext.current
    val max = remember { ShortcutManagerCompat.getMaxShortcutCountPerActivity(ctx).coerceAtMost(5) }
    val usable = remember { Actions.all.filter { Actions.TOGGLE in it.options() } }
    Group {
        Note("Choose up to $max actions. They appear when you hold the app icon, and in Modes and Routines. Each one switches or cycles its setting.")
        usable.forEach { a ->
            val on = a.id in Prefs.shortcuts
            SwitchRow(a.label, on, enabled = on || Prefs.shortcuts.size < max) { v ->
                Prefs.shortcuts = if (v) Prefs.shortcuts + a.id else Prefs.shortcuts - a.id
                publishShortcuts(ctx)
            }
        }
    }
    if (ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) Group("Add to home screen") {
        usable.filter { it.id in Prefs.shortcuts }.forEach { a -> LinkRow(a.label) { ShortcutManagerCompat.requestPinShortcut(ctx, shortcut(ctx, a), null) } }
        if (Prefs.shortcuts.isEmpty()) Note("Choose an action above first.")
    }
}

fun publishShortcuts(ctx: Context) {
    runCatching { ShortcutManagerCompat.setDynamicShortcuts(ctx, Actions.all.filter { it.id in Prefs.shortcuts }.map { shortcut(ctx, it) }) }
}

@Composable
fun SettingsScreen(back: () -> Unit) = Page(Screen.SETTINGS.title, back) {
    LocalPrefsTick.current
    val ctx = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) message = runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Prefs.export().toByteArray()) } }
            .fold({ "Backup saved." }, { "The backup could not be saved." })
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) message = runCatching { Prefs.import(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) }
            .fold({ Extras.applyAll(); publishShortcuts(ctx); "Backup restored." }, { "That file is not a HertzDeck backup." })
    }
    Group("Theme") { ChoiceRow(null, listOf(0 to "System", 1 to "Light", 2 to "Dark"), Prefs.theme) { Prefs.theme = it } }
    Group("Backup") {
        LinkRow("Back up settings") { save.launch("hertzdeck-backup.json") }
        LinkRow("Restore settings") { load.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
    }
    Group("Reset") {
        LinkRow("Undo all changes", "Do this before uninstalling, so no setting is left changed.") { confirm = true }
    }
    Group("About") { InfoRow("Version", remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }) }
    message?.let { Text(it) }
    if (confirm) AlertDialog({ confirm = false }, title = { Text("Undo all changes?") },
        text = { Text("System settings return to what they were before HertzDeck changed them, and your HertzDeck settings are erased.") },
        confirmButton = { TextButton({ confirm = false; App.io {
            val failed = Extras.resetAll()
            message = if (failed.isEmpty()) "Everything was restored." else "Could not restore: ${failed.joinToString()}. Check Permissions and try again."
        } }) { Text("Undo all") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
}
