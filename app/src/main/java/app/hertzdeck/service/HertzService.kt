package app.hertzdeck.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import app.hertzdeck.App
import app.hertzdeck.core.*
import app.hertzdeck.feature.Battery
import app.hertzdeck.feature.ScreenOff
import app.hertzdeck.ui.Tiles

class HertzService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val nm by lazy { getSystemService(NOTIFICATION_SERVICE) as NotificationManager }
    private val dm by lazy { getSystemService(DISPLAY_SERVICE) as DisplayManager }
    private val pm by lazy { getSystemService(POWER_SERVICE) as PowerManager }
    private var touchView: View? = null
    private var hzView: TextView? = null
    private var thermalListener: Any? = null
    private var coolSince = 0L
    private var connected = false

    private val goIdle = Runnable { Engine.idle = true; Engine.refresh() }
    private val recheckThermal = Runnable { if (Build.VERSION.SDK_INT >= 29) onThermal(pm.currentThermalStatus) }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Engine.screenOn = false
                    handler.removeCallbacks(goIdle)
                    Engine.refresh(); ScreenOff.screenOff()
                    if (Prefs.master && Prefs.sensorsOff) SensorsOff.toggle(this@HertzService, true)
                }
                Intent.ACTION_SCREEN_ON -> { Engine.screenOn = true; ScreenOff.screenOn(); activity(); Engine.refresh() }
                Intent.ACTION_USER_PRESENT -> SensorsOff.toggle(this@HertzService, false)
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    Engine.refresh(writeMode = true)
                    // One UI may switch the mode a moment after this broadcast, so check once more.
                    handler.postDelayed({ Engine.refresh(writeMode = true) }, 1500)
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val before = Engine.powerState()
                    Battery.onBattery(i)
                    if (Engine.powerState() != before) Engine.refresh()
                }
                Intent.ACTION_TIME_TICK -> if (Engine.plugged && Prefs.schedules.isNotEmpty()) Battery.update()
            }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (id == 0) showHz() }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        handler.removeCallbacks(rebuild); handler.postDelayed(rebuild, 150)
    }
    private val rebuild = Runnable { setUpViews(); activity() }

    override fun onServiceConnected() {
        if (connected) return
        connected = true
        instance = this
        Engine.screenOn = pm.isInteractive
        registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED); addAction(Intent.ACTION_BATTERY_CHANGED); addAction(Intent.ACTION_TIME_TICK)
        })
        if (Engine.screenOn) ScreenOff.screenOn()
        dm.registerDisplayListener(displayListener, handler)
        Prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        if (Build.VERSION.SDK_INT >= 29) {
            val l = PowerManager.OnThermalStatusChangedListener { s -> handler.post { onThermal(s) } }
            pm.addThermalStatusListener(l); thermalListener = l
        }
        setUpViews()
        activity()
        Engine.refresh(writeMode = true)
        Tiles.refreshAll()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOWS_CHANGED -> { readWindows(); activity() }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> activity()
            // Our own rate read-outs, in the app and in the status bar, must not count as activity:
            // each drop would redraw them and raise the rate again.
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ->
                if (e.packageName?.toString() !in listOf(packageName, "com.android.systemui")) activity()
        }
    }

    override fun onInterrupt() {}

    /** The screen is changing or being touched: go back to the full rate and restart the idle timer. */
    private fun activity() {
        handler.removeCallbacks(goIdle)
        if (Engine.idle) { Engine.idle = false; Engine.refresh() }
        if (Prefs.master && Prefs.adaptiveMod && Engine.screenOn) handler.postDelayed(goIdle, Prefs.idleDelayMs.toLong())
    }

    private fun readWindows() {
        val list = runCatching { windows }.getOrNull().orEmpty()
        val typing = list.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        val app = list.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
            ?: list.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
        val pkg = app?.root?.packageName?.toString() ?: Engine.foreground
        if (typing == Engine.typing && pkg == Engine.foreground) return
        Engine.typing = typing
        if (pkg != Engine.foreground) { Engine.foreground = pkg; Engine.holdRate = isGameOrVideo(pkg) }
        Engine.refresh()
    }

    @Suppress("DEPRECATION")
    private fun isGameOrVideo(pkg: String?): Boolean = runCatching {
        val a = packageManager.getApplicationInfo(pkg!!, 0)
        a.flags and ApplicationInfo.FLAG_IS_GAME != 0 || Build.VERSION.SDK_INT >= 26 &&
            (a.category == ApplicationInfo.CATEGORY_GAME || a.category == ApplicationInfo.CATEGORY_VIDEO)
    }.getOrDefault(false)

    private fun onThermal(status: Int) {
        val now = SystemClock.elapsedRealtime()
        if (status >= Prefs.thermalTrigger) coolSince = 0 else if (coolSince == 0L) coolSince = now
        val wait = Prefs.thermalCooldownSec * 1000L
        val active = Policy.thermalActive(status, Prefs.thermalTrigger, Engine.thermalActive, if (coolSince == 0L) now else coolSince, now, wait)
        handler.removeCallbacks(recheckThermal)
        if (active && status < Prefs.thermalTrigger) handler.postDelayed(recheckThermal, wait + 200)
        if (active != Engine.thermalActive) { Engine.thermalActive = active; Engine.refresh() }
    }

    // ---- overlay views ----

    private fun setUpViews() {
        touchView?.let { runCatching { wm.removeView(it) } }; touchView = null
        hzView?.let { runCatching { wm.removeView(it) } }; hzView = null
        if (Prefs.master && Prefs.adaptiveMod) addTouchWatcher()
        if (Prefs.master && Prefs.hzOverlay) addHzOverlay()
        showHz()
        if (Build.VERSION.SDK_INT >= 29) onThermal(pm.currentThermalStatus)
    }

    private fun params(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)

    /** A one-pixel window that is told about touches elsewhere, without seeing where they are. */
    @SuppressLint("ClickableViewAccessibility")
    private fun addTouchWatcher() {
        val v = View(this)
        v.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) activity(); false }
        val p = params(1, 1, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        p.gravity = Gravity.TOP or Gravity.START
        if (runCatching { wm.addView(v, p) }.isSuccess) touchView = v
    }

    private fun addHzOverlay() {
        val d = resources.displayMetrics.density
        val v = TextView(this).apply {
            textSize = Prefs.hzSize.toFloat(); setTextColor(Color.WHITE); alpha = Prefs.hzAlpha / 100f
            setPadding((8 * d).toInt(), (2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt())
            background = GradientDrawable().apply { setColor(0xB0101418.toInt()); cornerRadius = 10 * d }
        }
        val p = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        p.gravity = when (Prefs.hzCorner) {
            0 -> Gravity.TOP or Gravity.START
            1 -> Gravity.TOP or Gravity.END
            2 -> Gravity.BOTTOM or Gravity.START
            else -> Gravity.BOTTOM or Gravity.END
        }
        p.x = (8 * d).toInt(); p.y = (4 * d).toInt()
        if (runCatching { wm.addView(v, p) }.isSuccess) hzView = v
    }

    private fun showHz() {
        val hz = Math.round(Device.display.refreshRate)
        hzView?.let { if (it.text.toString() != "$hz Hz") it.text = "$hz Hz" }
        if (Prefs.master && Prefs.hzStatusBar && Build.VERSION.SDK_INT >= 23) nm.notify(HZ_ID,
            Battery.builder(App.CH_STATUS).setSmallIcon(TextIcon.of("$hz", "Hz")).setContentTitle("$hz Hz")
                .setContentText("Current refresh rate").setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).build())
        else nm.cancel(HZ_ID)
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Engine.refresh() }

    override fun onDestroy() {
        if (connected) {
            instance = null
            handler.removeCallbacksAndMessages(null)
            runCatching { unregisterReceiver(receiver) }
            dm.unregisterDisplayListener(displayListener)
            Prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
            if (Build.VERSION.SDK_INT >= 29) (thermalListener as? PowerManager.OnThermalStatusChangedListener)?.let(pm::removeThermalStatusListener)
            listOfNotNull(touchView, hzView).forEach { runCatching { wm.removeView(it) } }
            nm.cancel(HZ_ID)
            // Nothing tracks these any more, so do not leave them applied.
            Engine.idle = false; Engine.typing = false; Engine.foreground = null; Engine.thermalActive = false; Engine.screenOn = true
            ScreenOff.screenOn(); App.io { Battery.release() }; Engine.refresh()
        }
        super.onDestroy()
    }

    companion object {
        private const val HZ_ID = 1
        @Volatile var instance: HertzService? = null
            private set
        val running get() = instance != null

        /** Turns the service on without a trip to system settings, when we are allowed to. */
        fun enable(): Boolean {
            if (running) return true
            val key = "enabled_accessibility_services"
            val me = "${App.ctx.packageName}/${HertzService::class.java.name}"
            val list = Sys.get(Table.SECURE, key).orEmpty().split(':').filter { it.isNotBlank() && it != me }
            return Sys.put(Table.SECURE, key, (list + me).joinToString(":"), remember = false) &&
                Sys.put(Table.SECURE, "accessibility_enabled", "1", remember = false)
        }
    }
}
