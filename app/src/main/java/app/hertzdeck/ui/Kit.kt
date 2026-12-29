package app.hertzdeck.ui

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.hertzdeck.core.Prefs
import kotlin.math.roundToInt

/**
 * Bumped on every settings change, so that the screens follow [Prefs]. It has to be a static local: that redraws
 * everything below it, while a dynamic one skips rows whose lambda read a setting that Compose cannot see.
 */
val LocalPrefsTick = staticCompositionLocalOf { 0 }

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> tick++ }
        Prefs.sp.registerOnSharedPreferenceChangeListener(l)
        onDispose { Prefs.sp.unregisterOnSharedPreferenceChangeListener(l) }
    }
    CompositionLocalProvider(LocalPrefsTick provides tick) {
        val dark = when (Prefs.theme.also { LocalPrefsTick.current }) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
        MaterialTheme(if (dark) Dark else Light) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content) }
    }
}

private val Dark = darkColorScheme(
    primary = Color(0xFFF2B84B), onPrimary = Color(0xFF2B1D00), primaryContainer = Color(0xFF4A3712), onPrimaryContainer = Color(0xFFFFE2AE),
    secondary = Color(0xFF8FC7C0), onSecondary = Color(0xFF08312D), secondaryContainer = Color(0xFF24413E), onSecondaryContainer = Color(0xFFC9EBE6),
    background = Color(0xFF14171A), onBackground = Color(0xFFE6E8EA), surface = Color(0xFF14171A), onSurface = Color(0xFFE6E8EA),
    surfaceVariant = Color(0xFF2A2F34), onSurfaceVariant = Color(0xFFAEB6BD), surfaceContainer = Color(0xFF1D2125),
    surfaceContainerHigh = Color(0xFF262B30), surfaceContainerHighest = Color(0xFF30363C), outline = Color(0xFF6D767E),
)
private val Light = lightColorScheme(
    primary = Color(0xFF805600), onPrimary = Color.White, primaryContainer = Color(0xFFFFDFA6), onPrimaryContainer = Color(0xFF291800),
    secondary = Color(0xFF2B665F), onSecondary = Color.White, secondaryContainer = Color(0xFFCBE9E4), onSecondaryContainer = Color(0xFF06201D),
    background = Color(0xFFF2F4F5), onBackground = Color(0xFF191C1E), surface = Color(0xFFF2F4F5), onSurface = Color(0xFF191C1E),
    surfaceVariant = Color(0xFFDFE4E7), onSurfaceVariant = Color(0xFF454D53), surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF7F8F9), surfaceContainerHighest = Color(0xFFE4E8EA), outline = Color(0xFF737C83),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: (() -> Unit)?, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = {
            if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
            if (scroll) Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Column {
    if (title != null) Text(title, Modifier.padding(start = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), content = content)
    }
}

private val rowPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

@Composable
private fun Labels(title: String, detail: String?, modifier: Modifier, enabled: Boolean = true) = Column(modifier) {
    Text(title, color = LocalContentColor.current.copy(alpha = if (enabled) 1f else .5f))
    if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun SwitchRow(title: String, checked: Boolean, detail: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Switch, onValueChange = onChange).padding(rowPadding), verticalAlignment = Alignment.CenterVertically) {
        Labels(title, detail, Modifier.weight(1f).padding(end = 12.dp), enabled)
        Switch(checked, null, enabled = enabled)
    }

@Composable
fun LinkRow(title: String, detail: String? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(rowPadding), verticalAlignment = Alignment.CenterVertically) {
        Labels(title, detail, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
fun InfoRow(title: String, value: String) = Row(Modifier.fillMaxWidth().padding(rowPadding)) {
    Text(title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value)
}

@Composable
fun Note(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Slider that saves when released, so dragging does not write settings dozens of times. */
@Composable
fun SliderRow(title: String, value: Int, range: IntRange, step: Int = 1, show: (Int) -> String = { "$it" }, onChange: (Int) -> Unit) {
    var v by remember(value) { mutableIntStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(rowPadding)) {
        Row { Text(title, Modifier.weight(1f)); Text(show(v), color = MaterialTheme.colorScheme.primary) }
        Slider(v.toFloat(), { v = ((it - range.first) / step).roundToInt() * step + range.first }, valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = { if (v != value) onChange(v) })
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun <T> ChoiceRow(title: String?, options: List<Pair<T, String>>, selected: T?, onPick: (T) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    if (title != null) Text(title)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> FilterChip(v == selected, { onPick(v) }, { Text(label) }) }
    }
}
