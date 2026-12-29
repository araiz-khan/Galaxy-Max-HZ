package app.hertzdeck

import android.content.Intent
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.hertzdeck.actions.Actions
import app.hertzdeck.actions.FireReceiver
import app.hertzdeck.actions.Plugin
import app.hertzdeck.core.*
import app.hertzdeck.feature.Extras
import app.hertzdeck.ui.MainActivity
import app.hertzdeck.ui.Screen
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class AppTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun settle() { repeat(3) { val l = CountDownLatch(1); App.io { l.countDown() }; assertTrue(l.await(20, TimeUnit.SECONDS)) } }

    @Before fun setUp() {
        Prefs.sp.edit().clear().commit(); Prefs.state.edit().clear().commit(); Sys.restoreAll()
        shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        Settings.Secure.putString(ctx.contentResolver, "refresh_rate_mode", "1")
        for (k in listOf("peak_refresh_rate", "min_refresh_rate")) Settings.System.putString(ctx.contentResolver, k, null)
        Prefs.state.edit().putString("rates_MAIN", "10,24,48,60,96,120").commit()
    }

    @Test fun everyScreenOpens() {
        val out = System.getProperty("shots")?.let { File(it).apply { mkdirs() } }
        rule.mainClock.autoAdvance = false
        for (s in Screen.entries) {
            ActivityScenario.launch<MainActivity>(Intent(ctx, MainActivity::class.java).putExtra("screen", s.name)).use {
                rule.mainClock.advanceTimeBy(600)
                rule.onAllNodesWithText(s.title).onFirst().assertExists()
                if (out != null) it.onActivity { a ->
                    val v = a.window.decorView
                    val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                    v.draw(android.graphics.Canvas(b))
                    File(out, "${s.name}.png").outputStream().use { f -> b.compress(Bitmap.CompressFormat.PNG, 90, f) }
                }
            }
        }
    }

    @Test fun modeAndRatesAreWrittenAndUndone() {
        Prefs.setProfile(PowerState.NORMAL, Panel.MAIN, RateProfile(48, 96, 120))
        Engine.setMode(Mode.HIGH); settle()
        assertEquals("2", Sys.get(Table.SECURE, "refresh_rate_mode"))
        assertEquals("120.0", Sys.get(Table.SYSTEM, Engine.PEAK))
        Engine.setMode(Mode.ADAPTIVE); settle()
        assertEquals("96.0", Sys.get(Table.SYSTEM, Engine.PEAK))
        assertEquals("48.0", Sys.get(Table.SYSTEM, Engine.MIN))
        Prefs.master = false; Extras.applyAll(); settle()
        assertNull(Sys.get(Table.SYSTEM, Engine.PEAK))
        Prefs.master = true; Extras.applyAll(); settle()
        assertEquals("96.0", Sys.get(Table.SYSTEM, Engine.PEAK))
        var failed: List<String>? = null
        App.io { failed = Extras.resetAll() }; settle()
        assertEquals(emptyList<String>(), failed)
        assertNull(Sys.get(Table.SYSTEM, Engine.PEAK))
        assertEquals("1", Sys.get(Table.SECURE, "refresh_rate_mode"))
    }

    @Test fun untouchedAppChangesNothing() {
        Extras.applyAll(); settle()
        assertNull(Sys.get(Table.SYSTEM, Engine.PEAK))
        assertNull(Sys.get(Table.GLOBAL, "device_idle_constants"))
        assertNull(Sys.get(Table.GLOBAL, "protect_battery"))
    }

    @Test fun backupRoundTrips() {
        Prefs.chargeMax = 82; Prefs.tileResolutions = setOf("1080x2340")
        Prefs.schedules = listOf(Schedule(true, 1320, 420, 85, 75, false))
        val text = Prefs.export()
        Prefs.sp.edit().clear().commit()
        Prefs.import(text)
        assertEquals(82, Prefs.chargeMax); assertEquals(setOf("1080x2340"), Prefs.tileResolutions); assertEquals(1, Prefs.schedules.size)
        assertThrows(Exception::class.java) { Prefs.import("{\"app\":\"other\"}") }
        assertEquals("a bad file must not wipe settings", 82, Prefs.chargeMax)
    }

    private fun fire(action: String, value: String) {
        FireReceiver().onReceive(ctx, Intent(Plugin.FIRE).putExtra(Plugin.BUNDLE, Bundle().apply { putString("action", action); putString("value", value) }))
        settle()
    }

    @Test fun taskerActions() {
        fire("mode", "high"); assertEquals(Mode.HIGH, Engine.currentMode())
        fire("adaptive_max", "60"); assertEquals(60, Prefs.profile(PowerState.NORMAL, Panel.MAIN, Device.rates).max)
        fire("adaptive_max", "77"); assertEquals("unsupported values are refused", 60, Prefs.profile(PowerState.NORMAL, Panel.MAIN, Device.rates).max)
        fire("battery", "on"); assertTrue(Prefs.chargeLimit)
        fire("usb_debugging", "on"); assertFalse("other apps must not enable debugging", Extras.usbDebugging())
        assertEquals(Actions.all.size, Actions.all.map { it.id }.distinct().size)
    }
}
