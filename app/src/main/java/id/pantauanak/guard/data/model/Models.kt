package id.pantauanak.guard.data.model

import com.google.firebase.Timestamp

enum class UserRole {
    NONE,
    PARENT,
    CHILD
}

enum class WarningStatus(val value: String) {
    SENT("SENT"),
    ACKNOWLEDGED("ACKNOWLEDGED");

    companion object {
        fun fromString(raw: String?): WarningStatus =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: SENT
    }
}

data class ChildLocation(
    val latitude: Double = -6.2088,
    val longitude: Double = 106.8456,
    val address: String = "Menunggu pembaruan lokasi...",
    val accuracyMeters: Float = 0f,
    val updatedAtMillis: Long = 0L
)

data class AppUsageRecord(
    val packageName: String = "",
    val appName: String = "",
    val durationMillis: Long = 0L,
    val lastTimeUsedMillis: Long = 0L
) {
    val durationMinutes: Long
        get() = durationMillis / 60_000L

    fun formattedDuration(): String {
        val totalMinutes = durationMillis / 60_000L
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> "${hours}j ${minutes}m"
            hours > 0 -> "${hours} jam"
            minutes > 0 -> "${minutes} menit"
            durationMillis > 0 -> "< 1 menit"
            else -> "0 menit"
        }
    }
}

data class ChildProfile(
    val childId: String = "",
    val parentUid: String = "",
    val childDeviceUid: String = "",
    val name: String = "",
    val age: Int = 10,
    val pairingCode: String = "",
    val isPaired: Boolean = false,
    val isOnline: Boolean = false,
    val batteryLevel: Int = 100,
    val isCharging: Boolean = false,
    val currentAppName: String = "Layar Beranda",
    val currentAppPackage: String = "",
    val totalScreenTimeMillis: Long = 0L,
    val lastHeartbeatMillis: Long = 0L,
    val fcmToken: String = "",
    val location: ChildLocation = ChildLocation()
)

data class WarningMessage(
    val id: String = "",
    val childId: String = "",
    val parentUid: String = "",
    val message: String = "",
    val status: WarningStatus = WarningStatus.SENT,
    val sentAtMillis: Long = System.currentTimeMillis(),
    val acknowledgedAtMillis: Long? = null
)

data class PairingCodeDoc(
    val code: String = "",
    val childId: String = "",
    val childName: String = "",
    val parentUid: String = "",
    val isUsed: Boolean = false,
    val createdAt: Timestamp = Timestamp.now(),
    val expiresAtMillis: Long = System.currentTimeMillis() + 15 * 60 * 1000L
)

data class PermissionChecklistState(
    val hasUsageStatsAccess: Boolean = false,
    val hasFineLocation: Boolean = false,
    val hasBackgroundLocation: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val hasOverlayPermission: Boolean = false
) {
    val allGranted: Boolean
        get() = hasUsageStatsAccess &&
            hasFineLocation &&
            hasBackgroundLocation &&
            hasNotificationPermission &&
            hasOverlayPermission
}
