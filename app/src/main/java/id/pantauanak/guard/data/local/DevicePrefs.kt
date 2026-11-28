package id.pantauanak.guard.data.local

import android.content.Context
import android.content.SharedPreferences
import id.pantauanak.guard.data.model.UserRole

class DevicePrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var role: UserRole
        get() = runCatching {
            UserRole.valueOf(prefs.getString(KEY_ROLE, UserRole.NONE.name) ?: UserRole.NONE.name)
        }.getOrDefault(UserRole.NONE)
        set(value) {
            prefs.edit().putString(KEY_ROLE, value.name).apply()
        }

    var pairedChildId: String?
        get() = prefs.getString(KEY_CHILD_ID, null)
        set(value) {
            prefs.edit().putString(KEY_CHILD_ID, value).apply()
        }

    var pairedParentUid: String?
        get() = prefs.getString(KEY_PARENT_UID, null)
        set(value) {
            prefs.edit().putString(KEY_PARENT_UID, value).apply()
        }

    var pairedChildName: String
        get() = prefs.getString(KEY_CHILD_NAME, "Perangkat Anak") ?: "Perangkat Anak"
        set(value) {
            prefs.edit().putString(KEY_CHILD_NAME, value).apply()
        }

    var isMonitoringActive: Boolean
        get() = prefs.getBoolean(KEY_MONITORING_ACTIVE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_MONITORING_ACTIVE, value).apply()
        }

    fun clearSession() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "pantau_anak_guard_prefs"
        private const val KEY_ROLE = "device_role"
        private const val KEY_CHILD_ID = "paired_child_id"
        private const val KEY_PARENT_UID = "paired_parent_uid"
        private const val KEY_CHILD_NAME = "paired_child_name"
        private const val KEY_MONITORING_ACTIVE = "monitoring_active"
    }
}
