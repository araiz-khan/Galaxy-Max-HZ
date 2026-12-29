package app.hertzdeck.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import app.hertzdeck.actions.Actions
import app.hertzdeck.actions.Plugin

/** Lets Tasker users pick an action and its value. */
class PluginActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val old = runCatching { intent.getBundleExtra(Plugin.BUNDLE) }.getOrNull()
        setContent { AppTheme {
            var id by remember { mutableStateOf(old?.getString("action")) }
            var value by remember { mutableStateOf(old?.getString("value")) }
            Page("Choose an action", { finish() }) {
                Actions.all.filter { it.id != "usb_debugging" }.forEach { a -> Group {
                    ChoiceRow(a.label, remember { a.options().map { it to it.replaceFirstChar(Char::uppercase) } }, value.takeIf { id == a.id }) { v ->
                        id = a.id; value = v
                        setResult(Activity.RESULT_OK, Intent()
                            .putExtra(Plugin.BUNDLE, Bundle().apply { putString("action", a.id); putString("value", v) })
                            .putExtra(Plugin.BLURB, "${a.label}: $v"))
                        finish()
                    }
                } }
            }
        } }
    }
}
