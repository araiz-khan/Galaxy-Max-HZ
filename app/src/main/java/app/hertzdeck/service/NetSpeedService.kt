package app.hertzdeck.service

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.TrafficStats
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import app.hertzdeck.App
import app.hertzdeck.R
import app.hertzdeck.core.Policy
import app.hertzdeck.core.Prefs
import app.hertzdeck.feature.Battery

/** Two-line status bar icon, drawn fresh for each value. */
object TextIcon {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }

    @RequiresApi(23)
    fun of(top: String, bottom: String): Icon {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        fun line(t: String, size: Float, y: Float) {
            paint.textSize = size
            val w = paint.measureText(t)
            if (w > 94) paint.textSize = size * 94 / w
            c.drawText(t, 48f, y, paint)
        }
        line(top, 60f, 50f); line(bottom, 40f, 90f)
        return Icon.createWithBitmap(b)
    }
}

class NetSpeedService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var rx = 0L
    private var tx = 0L
    private var at = 0L
    private val tick = object : Runnable {
        override fun run() { sample(); handler.postDelayed(this, Prefs.netIntervalSec.coerceAtLeast(1) * 1000L) }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            handler.removeCallbacks(tick)
            if (i.action == Intent.ACTION_SCREEN_ON) { mark(); handler.postDelayed(tick, 1000) }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(ID, notification(0, 0))
        registerReceiver(screen, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) })
        mark(); handler.postDelayed(tick, 1000)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int) = START_STICKY

    private fun mark() { rx = TrafficStats.getTotalRxBytes(); tx = TrafficStats.getTotalTxBytes(); at = SystemClock.elapsedRealtime() }

    private fun sample() {
        val r0 = rx; val t0 = tx; val a0 = at
        mark()
        val ms = (at - a0).coerceAtLeast(1)
        val n = notification((rx - r0).coerceAtLeast(0) * 1000 / ms, (tx - t0).coerceAtLeast(0) * 1000 / ms)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(ID, n)
    }

    private fun notification(down: Long, up: Long): android.app.Notification {
        val d = Policy.formatSpeed(down, Prefs.netBits)
        val u = Policy.formatSpeed(up, Prefs.netBits)
        val b = Battery.builder(App.CH_STATUS).setContentTitle("↓ ${d.first} ${d.second}   ↑ ${u.first} ${u.second}")
            .setContentText("Network speed").setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
        if (Build.VERSION.SDK_INT >= 23) {
            val sum = Policy.formatSpeed(down + up, Prefs.netBits)
            b.setSmallIcon(when (Prefs.netStream) {
                1 -> TextIcon.of(d.first, d.second)
                2 -> TextIcon.of(u.first, u.second)
                3 -> TextIcon.of("↓${d.first}${d.second.first()}", "↑${u.first}${u.second.first()}")
                else -> TextIcon.of(sum.first, sum.second)
            })
        } else b.setSmallIcon(R.drawable.ic_speed)
        return b.build()
    }

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); unregisterReceiver(screen); super.onDestroy() }

    private companion object { const val ID = 2 }
}
