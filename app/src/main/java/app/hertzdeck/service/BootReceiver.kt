package app.hertzdeck.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.hertzdeck.feature.Extras

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Extras.applyAll()
    }
}
