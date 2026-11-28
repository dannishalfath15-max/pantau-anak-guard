package id.pantauanak.guard.service

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import id.pantauanak.guard.data.local.DevicePrefs
import id.pantauanak.guard.data.repository.MonitoringRepository
import id.pantauanak.guard.ui.warning.WarningOverlayActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PantauAnakMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val prefs = DevicePrefs(applicationContext)
        val childId = prefs.pairedChildId ?: return
        scope.launch {
            runCatching {
                MonitoringRepository().updateChildFcmToken(childId, token)
            }.onFailure { err ->
                Log.w("PantauAnakFCM", "Gagal menyimpan token FCM baru: ${err.message}")
            }
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val type = remoteMessage.data["type"]
        if (type == "REMOTE_WARNING") {
            val warningId = remoteMessage.data["warningId"] ?: return
            val message = remoteMessage.data["message"]
                ?: remoteMessage.notification?.body
                ?: "Peringatan dari Orang Tua"
            val sentAt = remoteMessage.data["sentAtMillis"]?.toLongOrNull()
                ?: System.currentTimeMillis()

            val intent = WarningOverlayActivity.createIntent(
                context = applicationContext,
                warningId = warningId,
                message = message,
                sentAtMillis = sentAt
            )
            runCatching { startActivity(intent) }
        }
    }
}
