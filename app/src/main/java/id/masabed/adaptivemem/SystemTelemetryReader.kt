package id.masabed.adaptivemem

import android.app.ActivityManager
import android.content.Context
import java.io.File

object SystemTelemetryReader {

    fun readSnapshot(context: Context): SystemMemorySnapshot {
        val memMap = mutableMapOf<String, Long>()
        try {
            File("/proc/meminfo").forEachLine { line ->
                val parts = line.split(":", limit = 2)
                if (parts.size == 2) {
                    val key = parts[0].trim()
                    val num = parts[1].trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
                    if (num != null) memMap[key] = num
                }
            }
        } catch (_: Throwable) {
            // Fallback ke ActivityManager
        }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)

        val memTotalKb = memMap["MemTotal"] ?: (info.totalMem / 1024L)
        val memAvailKb = memMap["MemAvailable"] ?: (info.availMem / 1024L)
        val cachedKb = memMap["Cached"] ?: 0L
        val swapTotalKb = memMap["SwapTotal"] ?: 0L
        val swapFreeKb = memMap["SwapFree"] ?: 0L

        return SystemMemorySnapshot(
            memTotalKb = memTotalKb,
            memAvailableKb = memAvailKb,
            cachedKb = cachedKb,
            swapTotalKb = swapTotalKb,
            swapFreeKb = swapFreeKb,
            psiSomeAvg10 = readPsiSomeAvg10()
        )
    }

    private fun readPsiSomeAvg10(): Float? {
        return try {
            val file = File("/proc/pressure/memory")
            if (!file.canRead()) return null
            val firstLine = file.useLines { lines -> lines.firstOrNull { it.startsWith("some ") } }
            firstLine
                ?.split(" ")
                ?.firstOrNull { it.startsWith("avg10=") }
                ?.removePrefix("avg10=")
                ?.toFloatOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun getForegroundPackage(): String? {
        val res = ShizukuBridge.runShell(
            "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -n 1"
        ).getOrNull() ?: return null
        val match = Regex("([a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+)/").find(res)
        return match?.groupValues?.get(1)
    }

    suspend fun readTopUserAppRam(limit: Int = 20): List<AppRamUsage> {
        val output = ShizukuBridge.runShell("dumpsys meminfo --short").getOrNull() ?: return emptyList()
        val result = mutableListOf<AppRamUsage>()
        var inTotalByProcess = false

        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("Total PSS by process:")) {
                inTotalByProcess = true
                continue
            }
            if (inTotalByProcess && (line.isBlank() || line.startsWith("Total PSS by OOM"))) {
                break
            }
            if (!inTotalByProcess) continue

            val match = Regex("^([0-9,]+)K:\\s+([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)").find(line)
            if (match != null) {
                val pssKb = match.groupValues[1].replace(",", "").toLongOrNull() ?: continue
                val pkg = match.groupValues[2].substringBefore(":")
                if (!pkg.startsWith("com.android.") && !pkg.startsWith("system")) {
                    result.add(AppRamUsage(pkg, pssKb))
                }
            }
        }
        return result
            .groupBy { it.packageName }
            .map { (pkg, entries) -> AppRamUsage(pkg, entries.sumOf { it.pssKb }) }
            .sortedByDescending { it.pssKb }
            .take(limit)
    }
}
