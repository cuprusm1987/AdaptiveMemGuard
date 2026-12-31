package id.masabed.adaptivemem

enum class PressureMode(val label: String, val subtitle: String) {
    SAFE("AMAN", "Pemantauan ringan & idle trim pasif"),
    BALANCED("SEIMBANG", "Batas standby bucket & trim background"),
    AGGRESSIVE("AGRESIF", "Trim COMPLETE (ART GC), reclaim ketat & pembatasan background")
}

data class SystemMemorySnapshot(
    val memTotalKb: Long,
    val memAvailableKb: Long,
    val cachedKb: Long,
    val swapTotalKb: Long,
    val swapFreeKb: Long,
    val psiSomeAvg10: Float?,
    val timestampMs: Long = System.currentTimeMillis()
) {
    val memUsedKb: Long get() = (memTotalKb - memAvailableKb).coerceAtLeast(0L)
    val memAvailablePct: Float
        get() = if (memTotalKb > 0) (memAvailableKb.toFloat() / memTotalKb) * 100f else 0f
    val memUsedPct: Float
        get() = (100f - memAvailablePct).coerceIn(0f, 100f)
    val swapUsedKb: Long get() = (swapTotalKb - swapFreeKb).coerceAtLeast(0L)
    val swapUsedPct: Float
        get() = if (swapTotalKb > 0) (swapUsedKb.toFloat() / swapTotalKb) * 100f else 0f
}

data class AppRamUsage(
    val packageName: String,
    val pssKb: Long
)

data class OptimizationActionLog(
    val timestampMs: Long,
    val mode: PressureMode,
    val reason: String,
    val trimmedCount: Int,
    val cappedCount: Int,
    val stoppedCount: Int,
    val beforeAvailMb: Long,
    val afterAvailMb: Long
) {
    val reclaimedMb: Long get() = (afterAvailMb - beforeAvailMb).coerceAtLeast(0L)
}
