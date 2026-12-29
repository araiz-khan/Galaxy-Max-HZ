package app.hertzdeck.core

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import app.hertzdeck.App
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Runs inside the Shizuku server process (shell or root uid) and executes commands for us. */
class PrivilegedService() : Binder() {
    @Suppress("unused") constructor(context: Context) : this()

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = when (code) {
        EXEC -> {
            data.enforceInterface(TOKEN)
            val result = runProcess(arrayOf("sh", "-c", data.readString().orEmpty()))
            reply?.writeInt(if (result == null) 0 else 1)
            reply?.writeString(result)
            true
        }
        DESTROY -> exitProcess(0)
        else -> super.onTransact(code, data, reply, flags)
    }

    companion object {
        const val TOKEN = "app.hertzdeck.PrivilegedService"
        const val EXEC = IBinder.FIRST_CALL_TRANSACTION
        const val DESTROY = 16777115 // reserved by Shizuku for shutting down user services
    }
}

/** Output of the command, or null if it could not run or exited with an error. */
internal fun runProcess(command: Array<String>): String? = try {
    val p = ProcessBuilder(*command).redirectErrorStream(true).start()
    p.outputStream.close()
    // Drain on another thread so that a command that hangs cannot block past the timeout.
    val out = StringBuffer()
    val reader = Thread {
        runCatching { p.inputStream.bufferedReader().use { r -> r.forEachLine { if (out.length < 200_000) out.append(it).append('\n') } } }
    }.apply { start() }
    val exit = Thread { runCatching { p.waitFor() } }.apply { start() }
    exit.join(20_000)
    if (exit.isAlive) { p.destroy(); null } else {
        reader.join(1000)
        if (p.exitValue() == 0) out.toString().trim() else null
    }
} catch (e: Exception) {
    Log.w("HertzDeck", "command failed", e); null
}

/** Elevated commands through Shizuku or root. All calls block, so keep them off the main thread. */
object Shell {
    @Volatile private var binder: IBinder? = null
    @Volatile private var rootState: Boolean? = null

    fun shizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun shizukuGranted(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestShizuku() { runCatching { Shizuku.requestPermission(1) } }

    /** Only returns true after the user has opted in to root, so su never prompts by surprise. */
    fun rootGranted(): Boolean = Prefs.useRoot && (rootState ?: tryRoot())

    fun tryRoot(): Boolean = (runProcess(arrayOf("su", "-c", "id"))?.contains("uid=0") == true).also { rootState = it }

    fun available(): Boolean = shizukuGranted() || rootGranted()

    fun run(command: String): String? {
        if (rootGranted()) return runProcess(arrayOf("su", "-c", command))
        if (!shizukuGranted()) return null
        val b = service() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedService.TOKEN)
            data.writeString(command)
            b.transact(PrivilegedService.EXEC, data, reply, 0)
            val ok = reply.readInt() == 1
            reply.readString().takeIf { ok }
        } catch (e: Exception) {
            binder = null; null
        } finally {
            data.recycle(); reply.recycle()
        }
    }

    /** sysfs nodes are only writable by root; shell uid is refused by SELinux. */
    fun runRoot(command: String): String? = if (rootGranted()) runProcess(arrayOf("su", "-c", command)) else null

    @Synchronized private fun service(): IBinder? {
        binder?.takeIf { it.pingBinder() }?.let { return it }
        val latch = CountDownLatch(1)
        val args = Shizuku.UserServiceArgs(ComponentName(App.ctx.packageName, PrivilegedService::class.java.name))
            .daemon(false).processNameSuffix("shell").version(1)
        runCatching {
            Shizuku.bindUserService(args, object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) { binder = service; latch.countDown() }
                override fun onServiceDisconnected(name: ComponentName?) { binder = null }
            })
        }.onFailure { return null }
        latch.await(8, TimeUnit.SECONDS)
        return binder
    }

    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
}
