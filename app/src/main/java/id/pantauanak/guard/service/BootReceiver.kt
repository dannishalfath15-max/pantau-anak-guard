package id.pantauanak.guard.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import id.pantauanak.guard.data.local.DevicePrefs
import id.pantauanak.guard.data.model.UserRole

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            val prefs = DevicePrefs(context)
            if (prefs.role == UserRole.CHILD &&
                !prefs.pairedChildId.isNullOrBlank() &&
                prefs.isMonitoringActive
            ) {
                ChildMonitorService.start(context)
            }
        }
    }
}
