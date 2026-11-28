package id.pantauanak.guard.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.pantauanak.guard.data.local.DevicePrefs
import id.pantauanak.guard.data.model.PermissionChecklistState
import id.pantauanak.guard.data.model.UserRole
import id.pantauanak.guard.data.repository.AuthRepository
import id.pantauanak.guard.data.repository.MonitoringRepository
import id.pantauanak.guard.service.ChildMonitorService
import id.pantauanak.guard.util.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChildUiState(
    val isPaired: Boolean = false,
    val childId: String = "",
    val childName: String = "",
    val isMonitoringActive: Boolean = false,
    val permissions: PermissionChecklistState = PermissionChecklistState(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null
)

class ChildViewModel(application: Application) : AndroidViewModel(application) {

    private val authRepository = AuthRepository()
    private val monitoringRepository = MonitoringRepository()
    private val prefs = DevicePrefs(application)

    private val _uiState = MutableStateFlow(
        ChildUiState(
            isPaired = !prefs.pairedChildId.isNullOrBlank(),
            childId = prefs.pairedChildId.orEmpty(),
            childName = prefs.pairedChildName,
            isMonitoringActive = prefs.isMonitoringActive,
            permissions = PermissionHelper.getChecklistState(application)
        )
    )
    val uiState: StateFlow<ChildUiState> = _uiState.asStateFlow()

    fun refreshPermissions() {
        val state = PermissionHelper.getChecklistState(getApplication())
        _uiState.update { it.copy(permissions = state) }
    }

    fun submitPairingCode(code: String) {
        if (code.trim().length != 6) {
            _uiState.update { it.copy(errorMessage = "Masukkan 6 digit kode pairing dari HP Orang Tua.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val authResult = authRepository.ensureChildDeviceAuth()
            if (authResult.isFailure) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = authResult.exceptionOrNull()?.localizedMessage
                            ?: "Gagal menginisialisasi koneksi Firebase."
                    )
                }
                return@launch
            }

            val childDeviceUid = authResult.getOrThrow().uid
            monitoringRepository.claimPairingCode(code, childDeviceUid)
                .onSuccess { profile ->
                    prefs.role = UserRole.CHILD
                    prefs.pairedChildId = profile.childId
                    prefs.pairedParentUid = profile.parentUid
                    prefs.pairedChildName = profile.name

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isPaired = true,
                            childId = profile.childId,
                            childName = profile.name,
                            successMessage = "Berhasil terhubung dengan profil ${profile.name}! Aktifkan seluruh izin di bawah ini."
                        )
                    }
                    refreshPermissions()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.localizedMessage ?: "Kode pairing tidak valid."
                        )
                    }
                }
        }
    }

    fun startMonitoringService() {
        refreshPermissions()
        val state = _uiState.value
        if (!state.isPaired) {
            _uiState.update { it.copy(errorMessage = "Selesaikan pairing 6 digit terlebih dahulu.") }
            return
        }
        if (!state.permissions.allGranted) {
            _uiState.update {
                it.copy(errorMessage = "Aktifkan semua izin wajib terlebih dahulu agar pemantauan berjalan akurat.")
            }
            return
        }

        ChildMonitorService.start(getApplication())
        prefs.isMonitoringActive = true
        _uiState.update {
            it.copy(
                isMonitoringActive = true,
                errorMessage = null,
                successMessage = "Pemantauan PantauAnak Guard aktif berjalan di latar belakang."
            )
        }
    }

    fun stopMonitoringService() {
        ChildMonitorService.stop(getApplication())
        prefs.isMonitoringActive = false
        _uiState.update {
            it.copy(
                isMonitoringActive = false,
                successMessage = "Layanan pemantauan dihentikan sementara."
            )
        }
    }

    fun resetPairing() {
        ChildMonitorService.stop(getApplication())
        prefs.clearSession()
        _uiState.value = ChildUiState(
            permissions = PermissionHelper.getChecklistState(getApplication())
        )
    }
}
