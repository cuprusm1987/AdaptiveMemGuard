package id.masabed.adaptivemem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, AdaptiveGuardService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
                // Dicegah agar tidak crash bila dipanggil saat pembatasan background ekstrem
            }
        }

        fun stop(context: Context) {
            ServiceWatchdogReceiver.cancel(context)
            val intent = Intent(context, AdaptiveGuardService::class.java).setAction(ACTION_STOP)
            try {
                context.startService(intent)
            } catch (_: Throwable) {
                context.stopService(Intent(context, AdaptiveGuardService::class.java))
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var monitorJob: Job? = null
    private lateinit var policyStore: AppPolicyStore
    private lateinit var engine: AdaptiveMemoryEngine
    private var userRequestedStop = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        policyStore = AppPolicyStore(this)
        engine = AdaptiveMemoryEngine(this, policyStore)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            userRequestedStop = true
            ServiceWatchdogReceiver.cancel(this)
            stopSelf()
            return START_NOT_STICKY
        }

        userRequestedStop = false
        startForeground(NOTIF_ID, buildNotification("Aktif • menjaga memori di latar belakang"))
        ServiceWatchdogReceiver.scheduleNext(this)

        if (monitorJob?.isActive != true) {
            monitorJob = scope.launch {
                // Terapkan proteksi diri otomatis begitu Shizuku aktif
                if (ShizukuBridge.hasPermission()) {
                    ShizukuBridge.applySelfPersistence(packageName)
                }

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
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Jika pengguna menggeser (swipe) app dari Recent Apps, jadwalkan hidup kembali otomatis
        if (policyStore.isAutoPilotEnabled && !userRequestedStop) {
            ServiceWatchdogReceiver.scheduleNext(this, 3_000L)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        if (!userRequestedStop && policyStore.isAutoPilotEnabled) {
            ServiceWatchdogReceiver.scheduleNext(this, 5_000L)
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AdaptiveMemGuard (Latar Belakang)",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga layanan optimasi memori adaptif tetap aktif"
                setShowBadge(false)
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
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(content))
    }
}
