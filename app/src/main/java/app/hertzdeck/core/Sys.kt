package app.hertzdeck.core

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import app.hertzdeck.App

enum class Table(val id: String) { SYSTEM("system"), SECURE("secure"), GLOBAL("global") }

/** Reads and writes system settings, remembering each original value so everything can be undone. */
object Sys {
    private val cr: ContentResolver get() = App.ctx.contentResolver
    private val originals by lazy { App.ctx.getSharedPreferences("originals", Context.MODE_PRIVATE) }
    private const val UNSET = "\u0000"

    fun canWriteSecure(): Boolean =
        App.ctx.checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun canWriteSystem(): Boolean = android.os.Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(App.ctx)

    fun get(t: Table, key: String): String? = runCatching {
        when (t) {
            Table.SYSTEM -> Settings.System.getString(cr, key)
            Table.SECURE -> Settings.Secure.getString(cr, key)
            Table.GLOBAL -> Settings.Global.getString(cr, key)
        }
    }.getOrNull()

    fun getInt(t: Table, key: String, def: Int = 0): Int = get(t, key)?.trim()?.toFloatOrNull()?.toInt() ?: def

    /** Vendor keys move between tables across One UI versions; prefer the one that already holds it. */
    fun locate(key: String, default: Table): Table =
        if (get(default, key) != null) default else Table.entries.firstOrNull { get(it, key) != null } ?: default

    fun put(t: Table, key: String, value: String?, remember: Boolean = true): Boolean {
        val old = get(t, key)
        if (old == value) return true
        val id = "${t.id}/$key"
        val ok = write(t, key, value)
        if (ok && remember && !originals.contains(id)) originals.edit().putString(id, old ?: UNSET).apply()
        return ok
    }

    fun put(t: Table, key: String, value: Int) = put(t, key, value.toString())

    private fun write(t: Table, key: String, value: String?): Boolean {
        val direct = runCatching {
            when (t) {
                Table.SYSTEM -> Settings.System.putString(cr, key, value)
                Table.SECURE -> Settings.Secure.putString(cr, key, value)
                Table.GLOBAL -> Settings.Global.putString(cr, key, value)
            }
        }.onFailure { Log.w("HertzDeck", "write ${t.id}/$key refused: ${it.message}") }.getOrDefault(false)
        if (direct) return true
        // The shell path blocks; callers on the main thread get a plain failure instead.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper() || !Shell.available()) return false
        val cmd = if (value == null) "settings delete ${t.id} $key" else "settings put ${t.id} $key ${Shell.quote(value)}"
        return Shell.run(cmd) != null
    }

    fun original(t: Table, key: String): String? = originals.getString("${t.id}/$key", null)?.takeIf { it != UNSET }

    /** Puts one key back to what it was before we first changed it. */
    fun restore(t: Table, key: String): Boolean {
        val id = "${t.id}/$key"
        val old = originals.getString(id, null) ?: return true
        val ok = write(t, key, old.takeIf { it != UNSET })
        if (ok) originals.edit().remove(id).apply()
        return ok
    }

    /** Restores every changed setting. Returns the keys that could not be restored. */
    fun restoreAll(): List<String> = originals.all.keys.toList().filterNot { id ->
        val table = Table.entries.first { it.id == id.substringBefore('/') }
        restore(table, id.substringAfter('/'))
    }

    fun grantCommand() = "pm grant ${App.ctx.packageName} android.permission.WRITE_SECURE_SETTINGS"
}
