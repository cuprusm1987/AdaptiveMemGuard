package id.masabed.adaptivemem

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var policyStore: AppPolicyStore
    private lateinit var engine: AdaptiveMemoryEngine

    private val shizukuPermissionState = mutableStateOf(false)
    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* status izin notifikasi diperbarui oleh sistem */ }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        val ready = ShizukuBridge.hasPermission()
        shizukuPermissionState.value = ready
        if (ready) {
            lifecycleScope.launch { ShizukuBridge.applySelfPersistence(packageName) }
        }
    }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        val ready = ShizukuBridge.hasPermission()
        shizukuPermissionState.value = ready
        if (ready) {
            lifecycleScope.launch { ShizukuBridge.applySelfPersistence(packageName) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        policyStore = AppPolicyStore(this)
        engine = AdaptiveMemoryEngine(this, policyStore)
        shizukuPermissionState.value = ShizukuBridge.hasPermission()

        requestNotificationPermissionIfNeeded()

        // FIX UTAMA: langsung jalankan service jika Auto-Pilot sudah ON saat app dibuka
        if (policyStore.isAutoPilotEnabled) {
            AdaptiveGuardService.start(this)
            ServiceWatchdogReceiver.scheduleNext(this)
        }
        if (shizukuPermissionState.value) {
            lifecycleScope.launch { ShizukuBridge.applySelfPersistence(packageName) }
        }

        Shizuku.addBinderReceivedListener(binderListener)
        Shizuku.addRequestPermissionResultListener(permListener)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DashboardScreen(
                        shizukuReady = shizukuPermissionState.value,
                        policyStore = policyStore,
                        engine = engine,
                        onRequestShizuku = { ShizukuBridge.requestPermission() },
                        onRequestIgnoreBattery = { openIgnoreBatteryOptimizations() },
                        onStartService = {
                            AdaptiveGuardService.start(this)
                            ServiceWatchdogReceiver.scheduleNext(this)
                        },
                        onStopService = { AdaptiveGuardService.stop(this) }
                    )
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    @SuppressLint("BatteryLife")
    private fun openIgnoreBatteryOptimizations() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            try {
                startActivity(intent)
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }
}

@Composable
private fun DashboardScreen(
    shizukuReady: Boolean,
    policyStore: AppPolicyStore,
    engine: AdaptiveMemoryEngine,
    onRequestShizuku: () -> Unit,
    onRequestIgnoreBattery: () -> Unit,
    onStartService: () -> Unit,
    onStopService: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val pm = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var snapshot by remember { mutableStateOf(SystemTelemetryReader.readSnapshot(context)) }
    var autoPilot by remember { mutableStateOf(policyStore.isAutoPilotEnabled) }
    var emergencyStop by remember { mutableStateOf(policyStore.isEmergencyForceStopEnabled) }
    var running by remember { mutableStateOf(false) }
    var serviceAlive by remember { mutableStateOf(AdaptiveGuardService.isRunning) }
    var batteryIgnored by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(context.packageName)) }
    var logs by remember { mutableStateOf(listOf<OptimizationActionLog>()) }
    var topApps by remember { mutableStateOf(listOf<AppRamUsage>()) }
    var whitelistVersion by remember { mutableStateOf(0) }

    LaunchedEffect(shizukuReady) {
        while (true) {
            snapshot = SystemTelemetryReader.readSnapshot(context)
            serviceAlive = AdaptiveGuardService.isRunning
            batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)
            if (shizukuReady) {
                topApps = SystemTelemetryReader.readTopUserAppRam(12)
            }
            delay(5_000L)
        }
    }

    val (currentMode, reason) = engine.evaluateMode(snapshot)
    val modeColor = when (currentMode) {
        PressureMode.SAFE -> Color(0xFF22C55E)
        PressureMode.BALANCED -> Color(0xFFF59E0B)
        PressureMode.AGGRESSIVE -> Color(0xFFEF4444)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "AdaptiveMemGuard",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Manajemen RAM adaptif non-root via Shizuku (Aman / Seimbang / Agresif otomatis)",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Kartu Status Proteksi Latar Belakang
        Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Status Proteksi Latar Belakang", fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (serviceAlive) "Layanan Aktif • Watchdog 5 menit & Auto-Start ON"
                    else "Layanan Belum Berjalan — aktifkan Auto-Pilot",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (serviceAlive) Color(0xFF22C55E) else Color(0xFFF59E0B)
                )
                if (!batteryIgnored) {
                    Button(onClick = onRequestIgnoreBattery, modifier = Modifier.fillMaxWidth()) {
                        Text("Bebaskan dari Pembatasan Baterai")
                    }
                } else {
                    Text(
                        "Baterai: Tidak Dibatasi (Doze Whitelist aktif)",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF22C55E)
                    )
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Akses Sistem (Shizuku)", fontWeight = FontWeight.SemiBold)
                    Text(
                        if (shizukuReady) "Terhubung & proteksi diri aktif"
                        else "Belum aktif — buka aplikasi Shizuku lalu izinkan",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (shizukuReady) Color(0xFF22C55E) else Color(0xFFF59E0B)
                    )
                }
                if (!shizukuReady) {
                    Button(onClick = onRequestShizuku) { Text("Izinkan") }
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mode Otomatis Saat Ini", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = currentMode.label,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = modeColor
                )
                Text(currentMode.subtitle, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Alasan telemetri: $reason",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Telemetri Memori Langsung", fontWeight = FontWeight.SemiBold)
                MetricBar(
                    label = "RAM Terpakai (${snapshot.memUsedKb / 1024} / ${snapshot.memTotalKb / 1024} MB)",
                    progress = snapshot.memUsedPct / 100f
                )
                if (snapshot.swapTotalKb > 0) {
                    MetricBar(
                        label = "zRAM / Swap (${snapshot.swapUsedKb / 1024} / ${snapshot.swapTotalKb / 1024} MB)",
                        progress = snapshot.swapUsedPct / 100f
                    )
                }
                snapshot.psiSomeAvg10?.let { psi ->
                    Text(
                        "Tekanan kernel (PSI avg10): ${"%.2f".format(psi)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Pilot Adaptif", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Otomatis memilih Aman / Seimbang / Agresif di latar belakang",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = autoPilot,
                        onCheckedChange = {
                            autoPilot = it
                            policyStore.isAutoPilotEnabled = it
                            if (it) onStartService() else onStopService()
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Force-stop darurat (<12% RAM)", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Opsional: hentikan maks. 3 app non-whitelist paling boros saat kritis",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = emergencyStop,
                        onCheckedChange = {
                            emergencyStop = it
                            policyStore.isEmergencyForceStopEnabled = it
                        }
                    )
                }

                Button(
                    enabled = !running,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        running = true
                        scope.launch {
                            val result = engine.runAdaptiveCycle(forceManual = true)
                            logs = (listOf(result) + logs).take(10)
                            snapshot = SystemTelemetryReader.readSnapshot(context)
                            running = false
                        }
                    }
                ) {
                    Text(if (running) "Mengoptimasi..." else "Jalankan Siklus Adaptif Sekarang")
                }
            }
        }

        if (topApps.isNotEmpty()) {
            key(whitelistVersion) {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Aplikasi Teratas & Whitelist", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Aktifkan sakelar untuk melindungi aplikasi agar tidak dibatasi",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        topApps.forEach { app ->
                            val isDefault = app.packageName in AppPolicyStore.DEFAULT_PROTECTED
                            val isProtected = policyStore.isProtected(app.packageName)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${app.pssKb / 1024} MB PSS" + if (isDefault) " • Sistem/Wajib" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = isProtected,
                                    enabled = !isDefault,
                                    onCheckedChange = {
                                        policyStore.toggleWhitelist(app.packageName)
                                        whitelistVersion++
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (logs.isNotEmpty()) {
            val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Riwayat Optimasi", fontWeight = FontWeight.SemiBold)
                    logs.forEach { log ->
                        Text(
                            "[${fmt.format(Date(log.timestampMs))}] ${log.mode.label} • " +
                                "trim ${log.trimmedCount}, cap ${log.cappedCount}, stop ${log.stoppedCount} • " +
                                "+${log.reclaimedMb} MB",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBar(label: String, progress: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
        )
    }
}
