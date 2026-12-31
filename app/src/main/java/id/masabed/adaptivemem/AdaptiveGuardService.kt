package id.masabed.adaptivemem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AdaptiveGuardService : Service() {
    companion object {
        const val CHANNEL_ID = "adaptive_mem_guard_channel"
        const val NOTIF_ID = 4041
        const val ACTION_STOP = "id.masabed.adaptivemem.STOP_SERVICE"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var policyStore: AppPolicyStore
    private lateinit var engine: AdaptiveMemoryEngine

    override fun onCreate() {
        super.onCreate()
        policyStore = AppPolicyStore(this)
        engine = AdaptiveMemoryEngine(this, policyStore)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIF_ID, buildNotification("Memulai pemantauan adaptif (Shizuku)..."))

        scope.launch {
            while (isActive) {
                if (policyStore.isAutoPilotEnabled) {
                    val log = engine.runAdaptiveCycle(forceManual = false)
                    val snap = SystemTelemetryReader.readSnapshot(this@AdaptiveGuardService)
                    val availMb = snap.memAvailableKb / 1024L
                    val text = "Mode ${log.mode.label} • RAM sisa ${availMb} MB • trim ${log.trimmedCount}"
                    updateNotification(text)
                }
                delay(20_000L)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AdaptiveMemGuard",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Status adaptif manajemen RAM & zRAM (Shizuku)"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("AdaptiveMemGuard aktif")
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(content))
    }
}
