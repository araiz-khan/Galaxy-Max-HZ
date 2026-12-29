package app.hertzdeck

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import java.util.concurrent.Executors

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ctx = this
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Live indicators", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_BATTERY, "Battery protection", NotificationManager.IMPORTANCE_LOW))
        }
    }

    companion object {
        lateinit var ctx: Context
            private set
        const val CH_STATUS = "status"
        const val CH_BATTERY = "battery"

        /** Single worker so that blocking and order-sensitive writes never run in parallel. */
        private val worker = Executors.newSingleThreadExecutor()
        fun io(block: () -> Unit) { worker.execute { runCatching(block).onFailure { android.util.Log.e("HertzDeck", "task failed", it) } } }
    }
}
