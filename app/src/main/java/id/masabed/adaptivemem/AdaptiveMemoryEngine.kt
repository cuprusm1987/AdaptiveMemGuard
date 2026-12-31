package id.masabed.adaptivemem

import android.content.Context
import kotlinx.coroutines.delay

/**
 * Mesin adaptif 3-tahap via Shizuku:
 * 1. Klasifikasi otomatis tekanan memori (AMAN / SEIMBANG / AGRESIF).
 * 2. Background capping via App Standby Bucket.
 * 3. Memory reclaim & idle ART garbage collection via am send-trim-memory.
 */
class AdaptiveMemoryEngine(
    private val context: Context,
    private val policyStore: AppPolicyStore
) {
    private var lastMode: PressureMode = PressureMode.SAFE
    private var lastActionMs: Long = 0L

    fun evaluateMode(snapshot: SystemMemorySnapshot): Pair<PressureMode, String> {
        val availPct = snapshot.memAvailablePct
        val swapUsedPct = snapshot.swapUsedPct
        val psi = snapshot.psiSomeAvg10 ?: 0f

        return when {
            availPct < 20f || (snapshot.swapTotalKb > 0 && swapUsedPct >= 82f) || psi >= 30f -> {
                val reason = buildString {
                    append("RAM sisa ${"%.1f".format(availPct)}%")
                    if (snapshot.swapTotalKb > 0) append(" • zRAM ${"%.0f".format(swapUsedPct)}%")
                    if (snapshot.psiSomeAvg10 != null) append(" • PSI ${"%.1f".format(psi)}")
                }
                PressureMode.AGGRESSIVE to reason
            }
            availPct < 35f || (snapshot.swapTotalKb > 0 && swapUsedPct >= 65f) || psi >= 10f -> {
                val reason = buildString {
                    append("RAM sisa ${"%.1f".format(availPct)}%")
                    if (snapshot.swapTotalKb > 0) append(" • zRAM ${"%.0f".format(swapUsedPct)}%")
                    if (snapshot.psiSomeAvg10 != null) append(" • PSI ${"%.1f".format(psi)}")
                }
                PressureMode.BALANCED to reason
            }
            else -> {
                PressureMode.SAFE to "RAM lega (${"%.1f".format(availPct)}% tersedia)"
            }
        }
    }

    suspend fun runAdaptiveCycle(forceManual: Boolean = false): OptimizationActionLog {
        val before = SystemTelemetryReader.readSnapshot(context)
        val (mode, reason) = evaluateMode(before)

        val now = System.currentTimeMillis()
        val cooldownMs = when (mode) {
            PressureMode.AGGRESSIVE -> 25_000L
            PressureMode.BALANCED -> 90_000L
            PressureMode.SAFE -> 180_000L
        }
        if (!forceManual && mode == lastMode && (now - lastActionMs) < cooldownMs) {
            return OptimizationActionLog(
                timestampMs = now,
                mode = mode,
                reason = "$reason (cooldown aktif)",
                trimmedCount = 0,
                cappedCount = 0,
                stoppedCount = 0,
                beforeAvailMb = before.memAvailableKb / 1024L,
                afterAvailMb = before.memAvailableKb / 1024L
            )
        }

        lastMode = mode
        lastActionMs = now

        if (!ShizukuBridge.hasPermission()) {
            return OptimizationActionLog(
                timestampMs = now,
                mode = mode,
                reason = "$reason • Shizuku belum aktif",
                trimmedCount = 0,
                cappedCount = 0,
                stoppedCount = 0,
                beforeAvailMb = before.memAvailableKb / 1024L,
                afterAvailMb = before.memAvailableKb / 1024L
            )
        }

        val whitelist = policyStore.getWhitelist()
        val foregroundPkg = SystemTelemetryReader.getForegroundPackage()
        val candidates = SystemTelemetryReader.readTopUserAppRam(24)
            .filter { it.packageName !in whitelist && it.packageName != foregroundPkg }

        var trimmed = 0
        var capped = 0
        var stopped = 0

        when (mode) {
            PressureMode.SAFE -> {
                candidates.take(3).forEach { app ->
                    if (ShizukuBridge.runShell("am send-trim-memory ${app.packageName} UI_HIDDEN").isSuccess) {
                        trimmed++
                    }
                }
            }
            PressureMode.BALANCED -> {
                candidates.take(8).forEach { app ->
                    if (ShizukuBridge.runShell("am set-standby-bucket ${app.packageName} rare").isSuccess) {
                        capped++
                    }
                    if (ShizukuBridge.runShell("am send-trim-memory ${app.packageName} BACKGROUND").isSuccess) {
                        trimmed++
                    }
                }
            }
            PressureMode.AGGRESSIVE -> {
                candidates.take(14).forEach { app ->
                    if (ShizukuBridge.runShell("am set-standby-bucket ${app.packageName} restricted").isSuccess) {
                        capped++
                    }
                    if (ShizukuBridge.runShell("am send-trim-memory ${app.packageName} COMPLETE").isSuccess) {
                        trimmed++
                    }
                }
                if (policyStore.isEmergencyForceStopEnabled && before.memAvailablePct < 12f) {
                    candidates.take(3).forEach { app ->
                        if (ShizukuBridge.runShell("am force-stop ${app.packageName}").isSuccess) {
                            stopped++
                        }
                    }
                }
            }
        }

        delay(1_200L)
        val after = SystemTelemetryReader.readSnapshot(context)

        return OptimizationActionLog(
            timestampMs = now,
            mode = mode,
            reason = reason,
            trimmedCount = trimmed,
            cappedCount = capped,
            stoppedCount = stopped,
            beforeAvailMb = before.memAvailableKb / 1024L,
            afterAvailMb = after.memAvailableKb / 1024L
        )
    }
}
