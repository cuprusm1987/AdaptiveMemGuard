package id.masabed.adaptivemem

import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method

/**
 * Jembatan eksklusif Shizuku (non-root) untuk menjalankan perintah shell elevated secara aman.
 */
object ShizukuBridge {
    private const val REQUEST_CODE = 1001

    private val newProcessMethod: Method? by lazy {
        try {
            Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }
        } catch (_: Throwable) {
            null
        }
    }

    fun isBinderAvailable(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        isBinderAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission() {
        if (!isBinderAvailable() || hasPermission()) return
        try {
            Shizuku.requestPermission(REQUEST_CODE)
        } catch (_: Throwable) {
            // Abaikan jika layanan Shizuku sedang restart
        }
    }

    suspend fun runShell(command: String): Result<String> = withContext(Dispatchers.IO) {
        if (!hasPermission()) {
            return@withContext Result.failure(IllegalStateException("Izin Shizuku belum aktif"))
        }
        val method = newProcessMethod
            ?: return@withContext Result.failure(IllegalStateException("Shizuku.newProcess tidak tersedia"))

        try {
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            val stdout = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            val stderr = BufferedReader(InputStreamReader(process.errorStream)).use { it.readText() }
            val exitCode = process.waitFor()
            if (exitCode == 0) {
                Result.success(stdout.trim())
            } else {
                Result.failure(RuntimeException("Exit $exitCode: ${stderr.ifBlank { stdout }}"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Melindungi AdaptiveMemGuard dan Shizuku dari pembatasan Doze/standby sistem via shell.
     */
    suspend fun applySelfPersistence(packageName: String) {
        if (!hasPermission()) return
        val cmds = listOf(
            "dumpsys deviceidle whitelist +$packageName",
            "am set-standby-bucket $packageName active",
            "cmd appops set $packageName RUN_IN_BACKGROUND allow",
            "cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow",
            "cmd appops set $packageName START_FOREGROUND allow"
        )
        cmds.forEach { runShell(it) }
    }
}
