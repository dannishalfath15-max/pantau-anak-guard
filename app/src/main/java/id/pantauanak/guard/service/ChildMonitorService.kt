package id.pantauanak.guard.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Geocoder
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.messaging.FirebaseMessaging
import id.pantauanak.guard.MainActivity
import id.pantauanak.guard.PantauAnakApp
import id.pantauanak.guard.R
import id.pantauanak.guard.data.local.DevicePrefs
import id.pantauanak.guard.data.model.AppUsageRecord
import id.pantauanak.guard.data.model.ChildLocation
import id.pantauanak.guard.data.model.WarningStatus
import id.pantauanak.guard.data.repository.MonitoringRepository
import id.pantauanak.guard.ui.warning.WarningOverlayActivity
import id.pantauanak.guard.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class ChildMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: DevicePrefs
    private lateinit var repository: MonitoringRepository
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var usageStatsManager: UsageStatsManager

    private var usageSyncJob: Job? = null
    private var locationCallback: LocationCallback? = null
    private var warningListener: ListenerRegistration? = null
    private val displayedWarningIds = ConcurrentHashMap.newKeySet<String>()

    override fun onCreate() {
        super.onCreate()
        prefs = DevicePrefs(this)
        repository = MonitoringRepository()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoringAndSelf()
            return START_NOT_STICKY
        }

        val childId = prefs.pairedChildId
        if (childId.isNullOrBlank()) {
            Log.w(TAG, "Child ID belum tersedia, menghentikan layanan.")
            stopSelf()
            return START_NOT_STICKY
        }

        prefs.isMonitoringActive = true
        promoteToForeground()
        registerFcmToken(childId)
        startUsageTrackingLoop(childId)
        startLocationTracking(childId)
        startWarningListener(childId)

        return START_STICKY
    }

    private fun promoteToForeground() {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(
            this,
            PantauAnakApp.CHANNEL_MONITOR_SERVICE
        )
            .setContentTitle("PantauAnak Guard Aktif")
            .setContentText("Perlindungan dan pemantauan keluarga sedang berjalan.")
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            startForeground(NOTIFICATION_ID_MONITOR, notification, serviceType)
        } else {
            startForeground(NOTIFICATION_ID_MONITOR, notification)
        }
    }

    private fun registerFcmToken(childId: String) {
        serviceScope.launch {
            runCatching {
                val token = FirebaseMessaging.getInstance().token.await()
                if (token.isNotBlank()) {
                    repository.updateChildFcmToken(childId, token)
                }
            }.onFailure { err ->
                Log.w(TAG, "Gagal menyinkronkan token FCM: ${err.message}")
            }
        }
    }

    /**
     * Loop pemantauan aplikasi foreground (current app) & screen time harian setiap 10 detik.
     */
    private fun startUsageTrackingLoop(childId: String) {
        usageSyncJob?.cancel()
        usageSyncJob = serviceScope.launch {
            while (isActive) {
                runCatching {
                    val (currentPkg, currentAppName) = detectCurrentForegroundApp()
                    val dailyUsage = collectTodayScreenTime()
                    val (batteryPct, isCharging) = readBatteryStatus()

                    repository.pushChildActivitySnapshot(
                        childId = childId,
                        currentAppName = currentAppName,
                        currentAppPackage = currentPkg,
                        batteryLevel = batteryPct,
                        isCharging = isCharging,
                        usageList = dailyUsage
                    )
                }.onFailure { error ->
                    Log.e(TAG, "Gagal sinkronisasi aktivitas aplikasi", error)
                }
                delay(USAGE_POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * Mendeteksi aplikasi yang sedang dibuka di foreground menggunakan UsageEvents.
     */
    private fun detectCurrentForegroundApp(): Pair<String, String> {
        if (!PermissionHelper.hasUsageStatsPermission(this)) {
            return "" to "Izin Usage Access belum aktif"
        }

        val endTime = System.currentTimeMillis()
        val startTime = endTime - 120_000L // 2 menit terakhir
        val events = usageStatsManager.queryEvents(startTime, endTime)
        val event = UsageEvents.Event()

        var latestForegroundPackage = ""
        var latestTimestamp = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isForegroundEvent =
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    @Suppress("DEPRECATION")
                    (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)

            if (isForegroundEvent && event.timeStamp >= latestTimestamp) {
                latestTimestamp = event.timeStamp
                latestForegroundPackage = event.packageName ?: ""
            }
        }

        if (latestForegroundPackage.isBlank()) {
            val stats = usageStatsManager.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                endTime - 600_000L,
                endTime
            )
            latestForegroundPackage = stats
                ?.filter { it.totalTimeInForeground > 0 }
                ?.maxByOrNull { it.lastTimeUsed }
                ?.packageName
                .orEmpty()
        }

        if (latestForegroundPackage.isBlank()) {
            return "" to "Layar Beranda"
        }

        return latestForegroundPackage to resolveAppLabel(latestForegroundPackage)
    }

    /**
     * Mengumpulkan total durasi pemakaian (Screen Time) hari ini sejak pukul 00:00.
     */
    private fun collectTodayScreenTime(): List<AppUsageRecord> {
        if (!PermissionHelper.hasUsageStatsPermission(this)) return emptyList()

        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfDay = calendar.timeInMillis
        val now = System.currentTimeMillis()

        val aggregatedStats = usageStatsManager.queryAndAggregateUsageStats(startOfDay, now)
        if (aggregatedStats.isEmpty()) return emptyList()

        val ownPackage = packageName
        return aggregatedStats.values
            .filter { stats ->
                stats.totalTimeInForeground >= 10_000L &&
                    stats.packageName != ownPackage &&
                    isUserFacingApp(stats.packageName)
            }
            .map { stats ->
                AppUsageRecord(
                    packageName = stats.packageName,
                    appName = resolveAppLabel(stats.packageName),
                    durationMillis = stats.totalTimeInForeground,
                    lastTimeUsedMillis = stats.lastTimeUsed
                )
            }
            .sortedByDescending { it.durationMillis }
            .take(25)
    }

    private fun isUserFacingApp(pkg: String): Boolean {
        return packageManager.getLaunchIntentForPackage(pkg) != null
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val appInfo = packageManager.getApplicationInfo(pkg, PackageManager.GET_META_DATA)
            packageManager.getApplicationLabel(appInfo).toString()
        }.getOrElse { pkg }
    }

    private fun readBatteryStatus(): Pair<Int, Boolean> {
        val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1

        val pct = if (level >= 0 && scale > 0) ((level * 100) / scale) else 100
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return pct to isCharging
    }

    /**
     * Memulai pelacakan lokasi latar belakang dengan FusedLocationProviderClient + Geocoder.
     */
    @SuppressLint("MissingPermission")
    private fun startLocationTracking(childId: String) {
        if (!PermissionHelper.hasFineLocationPermission(this)) {
            Log.w(TAG, "Izin lokasi belum diberikan.")
            return
        }

        locationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, LOCATION_INTERVAL_MS)
            .setMinUpdateIntervalMillis(LOCATION_FASTEST_INTERVAL_MS)
            .setMinUpdateDistanceMeters(15f)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                serviceScope.launch {
                    val address = reverseGeocodeAddress(loc.latitude, loc.longitude)
                    val childLocation = ChildLocation(
                        latitude = loc.latitude,
                        longitude = loc.longitude,
                        address = address,
                        accuracyMeters = loc.accuracy,
                        updatedAtMillis = System.currentTimeMillis()
                    )
                    runCatching {
                        repository.pushChildLocation(childId, childLocation)
                    }.onFailure { err ->
                        Log.e(TAG, "Gagal mengirim pembaruan lokasi", err)
                    }
                }
            }
        }

        locationCallback = callback
        fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
    }

    private suspend fun reverseGeocodeAddress(lat: Double, lng: Double): String =
        withContext(Dispatchers.IO) {
            runCatching {
                val geocoder = Geocoder(this@ChildMonitorService, Locale("id", "ID"))
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(lat, lng, 1)
                val first = addresses?.firstOrNull()
                first?.getAddressLine(0)
                    ?: String.format(Locale.US, "Koordinat %.5f, %.5f", lat, lng)
            }.getOrElse {
                String.format(Locale.US, "Koordinat %.5f, %.5f", lat, lng)
            }
        }

    /**
     * Firestore Snapshot Listener untuk menangkap peringatan baru dengan status SENT secara instan.
     */
    private fun startWarningListener(childId: String) {
        warningListener?.remove()
        warningListener = FirebaseFirestore.getInstance()
            .collection("warnings")
            .whereEqualTo("childId", childId)
            .whereEqualTo("status", WarningStatus.SENT.value)
            .addSnapshotListener { snapshots, error ->
                if (error != null) {
                    Log.e(TAG, "Error pada listener warning Firestore", error)
                    return@addSnapshotListener
                }

                snapshots?.documents?.forEach { doc ->
                    val warningId = doc.id
                    val message = doc.getString("message") ?: "Peringatan dari Orang Tua"
                    val sentAt = doc.getLong("sentAtMillis") ?: System.currentTimeMillis()

                    if (displayedWarningIds.add(warningId)) {
                        triggerHighPriorityWarningOverlay(warningId, message, sentAt)
                    }
                }
            }
    }

    private fun triggerHighPriorityWarningOverlay(
        warningId: String,
        message: String,
        sentAtMillis: Long
    ) {
        val overlayIntent = WarningOverlayActivity.createIntent(
            context = this,
            warningId = warningId,
            message = message,
            sentAtMillis = sentAtMillis
        )

        // 1. Jika izin Display Over Other Apps aktif, langsung buka Activity layar penuh
        if (PermissionHelper.hasOverlayPermission(this)) {
            runCatching { startActivity(overlayIntent) }
        }

        // 2. Selalu kirim notifikasi Full-Screen Intent prioritas tinggi sebagai cadangan sistem
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            warningId.hashCode(),
            overlayIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val urgentNotification = NotificationCompat.Builder(
            this,
            PantauAnakApp.CHANNEL_URGENT_WARNING
        )
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Peringatan dari Orang Tua")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setOngoing(true)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setContentIntent(fullScreenPendingIntent)
            .build()

        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(warningId.hashCode(), urgentNotification)
    }

    private fun stopMonitoringAndSelf() {
        val childId = prefs.pairedChildId
        prefs.isMonitoringActive = false
        warningListener?.remove()
        locationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        usageSyncJob?.cancel()

        serviceScope.launch {
            if (!childId.isNullOrBlank()) {
                runCatching { repository.setChildOffline(childId) }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        warningListener?.remove()
        locationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        usageSyncJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "ChildMonitorService"
        private const val NOTIFICATION_ID_MONITOR = 1001
        private const val USAGE_POLL_INTERVAL_MS = 10_000L
        private const val LOCATION_INTERVAL_MS = 30_000L
        private const val LOCATION_FASTEST_INTERVAL_MS = 15_000L
        const val ACTION_START = "id.pantauanak.guard.action.START_MONITOR"
        const val ACTION_STOP = "id.pantauanak.guard.action.STOP_MONITOR"

        fun start(context: Context) {
            val intent = Intent(context, ChildMonitorService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ChildMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
