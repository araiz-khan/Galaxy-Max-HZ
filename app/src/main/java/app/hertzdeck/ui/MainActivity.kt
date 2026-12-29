package app.hertzdeck.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hertzdeck.core.*
import app.hertzdeck.feature.*
import app.hertzdeck.service.HertzService
import kotlinx.coroutines.delay

enum class Screen(val title: String, val parent: String? = "HOME") {
    HOME("HertzDeck", null), SETUP("Permissions"), RATES("Refresh rate"), APPS("Per-app rates", "RATES"), MONITOR("Refresh rate monitor"),
    SCREEN_OFF("Screen off"), DOZE("Quick doze", "SCREEN_OFF"), BATTERY("Battery protection"), THERMAL("Thermal guard"),
    DISPLAY("Display and animation"), NET("Network speed"), SHORTCUTS("App shortcuts"), SETTINGS("Settings")
}

class MainActivity : ComponentActivity() {
    private var requested by mutableStateOf<String?>(null)

    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(state)
        if (state == null) requested = intent.getStringExtra("screen")
        setContent { AppTheme { Root() } }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); requested = i.getStringExtra("screen") }

    @Composable
    private fun Root() {
        var name by rememberSaveable { mutableStateOf(Screen.HOME.name) }
        LaunchedEffect(requested) { Screen.entries.firstOrNull { it.name == requested }?.let { name = it.name }; requested = null }
        val screen = Screen.valueOf(name)
        val back = { name = screen.parent ?: Screen.HOME.name }
        BackHandler(screen != Screen.HOME) { back() }
        val go: (Screen) -> Unit = { name = it.name }
        when (screen) {
            Screen.HOME -> Home(go)
            Screen.SETUP -> SetupScreen(back)
            Screen.RATES -> RatesScreen(back, go)
            Screen.APPS -> AppsScreen(back)
            Screen.MONITOR -> MonitorScreen(back)
            Screen.SCREEN_OFF -> ScreenOffScreen(back, go)
            Screen.DOZE -> DozeScreen(back)
            Screen.BATTERY -> BatteryScreen(back)
            Screen.THERMAL -> ThermalScreen(back)
            Screen.DISPLAY -> DisplayScreen(back)
            Screen.NET -> NetScreen(back)
            Screen.SHORTCUTS -> ShortcutsScreen(back)
            Screen.SETTINGS -> SettingsScreen(back)
        }
    }
}

/** Re-reads system state every second, for values that no callback reports. */
@Composable
fun <T> poll(read: () -> T): T {
    val v = remember { mutableStateOf(read()) }
    LaunchedEffect(LocalPrefsTick.current) { while (true) { v.value = read(); delay(1000) } }
    return v.value
}

private fun onOff(b: Boolean) = if (b) "On" else "Off"

@Composable
private fun Home(go: (Screen) -> Unit) = Page(Screen.HOME.title, null) {
    LocalPrefsTick.current
    val hz = poll { Math.round(Device.display.refreshRate) }
    val mode = poll { Engine.currentMode() }
    val ready = poll { Sys.canWriteSystem() && Sys.canWriteSecure() && HertzService.running }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("$hz", fontSize = 64.sp, fontWeight = FontWeight.SemiBold, lineHeight = 64.sp)
                Text(" Hz", Modifier.padding(bottom = 8.dp), fontSize = 22.sp)
            }
            Text(listOfNotNull(mode?.label ?: "Mode not reported", Engine.powerState().label.takeIf { Engine.powerState() != PowerState.NORMAL }).joinToString(" · "))
            Spacer(Modifier.height(12.dp))
            val modes = Mode.entries.filter { it != Mode.HIGH || !Prefs.preventHigh || mode == Mode.HIGH }
            @OptIn(ExperimentalMaterial3Api::class)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                modes.forEachIndexed { i, m ->
                    SegmentedButton(mode == m, { Engine.setMode(m) }, SegmentedButtonDefaults.itemShape(i, modes.size), enabled = Prefs.master) {
                        Text(if (m == Mode.HIGH) "High" else m.label)
                    }
                }
            }
        }
    }
    if (!ready) Group { LinkRow("Finish setup", "Some permissions are missing, so parts of the app cannot work yet.") { go(Screen.SETUP) } }
    Group {
        SwitchRow("Master switch", Prefs.master, "Turning this off returns system settings to their earlier values.") { Prefs.master = it; Extras.applyAll() }
    }
    Group("Display") {
        LinkRow(Screen.RATES.title, "Limits, adaptive behaviour and power saving") { go(Screen.RATES) }
        LinkRow(Screen.APPS.title, onOff(Prefs.perApp)) { go(Screen.APPS) }
        LinkRow(Screen.MONITOR.title, onOff(Prefs.hzOverlay || Prefs.hzStatusBar)) { go(Screen.MONITOR) }
        LinkRow(Screen.DISPLAY.title, "Resolution, animation speed, extra brightness") { go(Screen.DISPLAY) }
    }
    Group("Power") {
        LinkRow(Screen.SCREEN_OFF.title, "Power saving, sync and doze while the screen is off") { go(Screen.SCREEN_OFF) }
        LinkRow(Screen.BATTERY.title, if (Prefs.chargeLimit) "Limit ${Prefs.chargeMax}%" else "No limit") { go(Screen.BATTERY) }
        LinkRow(Screen.THERMAL.title, onOff(Prefs.thermalGuard)) { go(Screen.THERMAL) }
    }
    Group("More") {
        LinkRow(Screen.NET.title, onOff(Prefs.netSpeed)) { go(Screen.NET) }
        LinkRow(Screen.SHORTCUTS.title) { go(Screen.SHORTCUTS) }
        LinkRow(Screen.SETUP.title) { go(Screen.SETUP) }
        LinkRow(Screen.SETTINGS.title, "Theme, backup and reset") { go(Screen.SETTINGS) }
    }
}
