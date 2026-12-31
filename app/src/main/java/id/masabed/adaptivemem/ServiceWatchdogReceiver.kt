package id.masabed.adaptivemem

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/**
 * Penjaga otomatis (watchdog) agar AdaptiveGuardService tetap hidup kembali
 * jika dimatikan oleh OEM battery killer (seperti MIUI/HyperOS).
 */
class ServiceWatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val store = AppPolicyStore(context)
        if (!store.isAutoPilotEnabled) return
        if (!AdaptiveGuardService.isRunning) {
            AdaptiveGuardService.start(context)
        }
        scheduleNext(context, WATCHDOG_INTERVAL_MS)
    }

    companion object {
        const val WATCHDOG_INTERVAL_MS = 5 * 60_000L // cek tiap 5 menit
        private const val REQUEST_CODE = 7701

        fun scheduleNext(context: Context, delayMs: Long = WATCHDOG_INTERVAL_MS) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, ServiceWatchdogReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, ServiceWatchdogReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.cancel(pi)
        }
    }
}
