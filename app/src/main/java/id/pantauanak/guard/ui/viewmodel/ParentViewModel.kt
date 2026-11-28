package id.pantauanak.guard.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import id.pantauanak.guard.data.local.DevicePrefs
import id.pantauanak.guard.data.model.AppUsageRecord
import id.pantauanak.guard.data.model.ChildProfile
import id.pantauanak.guard.data.model.UserRole
import id.pantauanak.guard.data.model.WarningMessage
import id.pantauanak.guard.data.repository.AuthRepository
import id.pantauanak.guard.data.repository.MonitoringRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ParentUiState(
    val isAuthenticated: Boolean = false,
    val parentEmail: String = "",
    val isLoading: Boolean = false,
    val children: List<ChildProfile> = emptyList(),
    val selectedChildId: String? = null,
    val todayAppUsage: List<AppUsageRecord> = emptyList(),
    val warningHistory: List<WarningMessage> = emptyList(),
    val latestPairingCode: String? = null,
    val infoMessage: String? = null,
    val errorMessage: String? = null
) {
    val selectedChild: ChildProfile?
        get() = children.firstOrNull { it.childId == selectedChildId } ?: children.firstOrNull()
}

class ParentViewModel(application: Application) : AndroidViewModel(application) {

    private val authRepository = AuthRepository()
    private val monitoringRepository = MonitoringRepository()
    private val prefs = DevicePrefs(application)

    private val _uiState = MutableStateFlow(ParentUiState())
    val uiState: StateFlow<ParentUiState> = _uiState.asStateFlow()

    private var childrenJob: Job? = null
    private var childDetailJobs: MutableList<Job> = mutableListOf()

    init {
        val currentUser = authRepository.currentUser
        if (currentUser != null && !currentUser.isAnonymous) {
            _uiState.update {
                it.copy(
                    isAuthenticated = true,
                    parentEmail = currentUser.email.orEmpty()
                )
            }
            observeChildren(currentUser.uid)
        }
    }

    fun login(email: String, password: String) {
        if (email.isBlank() || password.length < 6) {
            _uiState.update {
                it.copy(errorMessage = "Masukkan email valid dan kata sandi minimal 6 karakter.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            authRepository.loginParent(email, password)
                .onSuccess { user ->
                    prefs.role = UserRole.PARENT
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isAuthenticated = true,
                            parentEmail = user.email.orEmpty()
                        )
                    }
                    observeChildren(user.uid)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.localizedMessage ?: "Gagal masuk. Periksa email & kata sandi."
                        )
                    }
                }
        }
    }

    fun register(email: String, password: String) {
        if (email.isBlank() || password.length < 6) {
            _uiState.update {
                it.copy(errorMessage = "Masukkan email valid dan kata sandi minimal 6 karakter.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            authRepository.registerParent(email, password)
                .onSuccess { user ->
                    prefs.role = UserRole.PARENT
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isAuthenticated = true,
                            parentEmail = user.email.orEmpty(),
                            infoMessage = "Akun berhasil dibuat. Silakan tambahkan profil anak."
                        )
                    }
                    observeChildren(user.uid)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.localizedMessage ?: "Registrasi gagal."
                        )
                    }
                }
        }
    }

    fun createChildProfile(name: String, age: Int) {
        val parentUid = authRepository.currentUser?.uid ?: return
        if (name.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Nama anak tidak boleh kosong.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            monitoringRepository.createChildAndGeneratePairingCode(parentUid, name, age)
                .onSuccess { child ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            selectedChildId = child.childId,
                            latestPairingCode = child.pairingCode,
                            infoMessage = "Profil ${child.name} dibuat. Masukkan kode 6 digit di HP Anak."
                        )
                    }
                    observeSelectedChildStreams(child.childId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.localizedMessage ?: "Gagal membuat profil anak."
                        )
                    }
                }
        }
    }

    fun regeneratePairingCode() {
        val parentUid = authRepository.currentUser?.uid ?: return
        val child = _uiState.value.selectedChild ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            monitoringRepository.regeneratePairingCode(parentUid, child.childId, child.name)
                .onSuccess { newCode ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            latestPairingCode = newCode,
                            infoMessage = "Kode Pairing baru berhasil dibuat."
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.localizedMessage ?: "Gagal memperbarui kode pairing."
                        )
                    }
                }
        }
    }

    fun selectChild(childId: String) {
        if (_uiState.value.selectedChildId == childId) return
        _uiState.update { it.copy(selectedChildId = childId) }
        observeSelectedChildStreams(childId)
    }

    fun sendWarning(message: String) {
        val parentUid = authRepository.currentUser?.uid ?: return
        val child = _uiState.value.selectedChild ?: run {
            _uiState.update { it.copy(errorMessage = "Belum ada perangkat anak yang dipilih.") }
            return
        }
        if (message.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Tulis pesan peringatan terlebih dahulu.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            monitoringRepository.sendWarning(child.childId, parentUid, message)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            infoMessage = "Peringatan terkirim langsung ke layar ${child.name}."
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.localizedMessage ?: "Gagal mengirim peringatan."
                        )
                    }
                }
        }
    }

    fun signOut() {
        childrenJob?.cancel()
        childDetailJobs.forEach { it.cancel() }
        childDetailJobs.clear()
        authRepository.signOut()
        prefs.clearSession()
        _uiState.value = ParentUiState()
    }

    fun clearBannerMessages() {
        _uiState.update { it.copy(infoMessage = null, errorMessage = null) }
    }

    private fun observeChildren(parentUid: String) {
        childrenJob?.cancel()
        childrenJob = viewModelScope.launch {
            monitoringRepository.observeChildrenForParent(parentUid)
                .catch { err ->
                    _uiState.update { it.copy(errorMessage = err.localizedMessage) }
                }
                .collect { list ->
                    val currentSelected = _uiState.value.selectedChildId
                    val nextSelected = list.firstOrNull { it.childId == currentSelected }?.childId
                        ?: list.firstOrNull()?.childId

                    _uiState.update { state ->
                        state.copy(
                            children = list,
                            selectedChildId = nextSelected,
                            latestPairingCode = list.firstOrNull { it.childId == nextSelected }?.pairingCode
                                ?: state.latestPairingCode
                        )
                    }

                    if (nextSelected != null && nextSelected != currentSelected) {
                        observeSelectedChildStreams(nextSelected)
                    }
                }
        }
    }

    private fun observeSelectedChildStreams(childId: String) {
        childDetailJobs.forEach { it.cancel() }
        childDetailJobs.clear()

        val usageJob = viewModelScope.launch {
            monitoringRepository.observeTodayAppUsage(childId)
                .catch { }
                .collect { records ->
                    _uiState.update { it.copy(todayAppUsage = records) }
                }
        }

        val warningsJob = viewModelScope.launch {
            monitoringRepository.observeWarningsForChild(childId)
                .catch { }
                .collect { history ->
                    _uiState.update { it.copy(warningHistory = history) }
                }
        }

        childDetailJobs.add(usageJob)
        childDetailJobs.add(warningsJob)
    }
}
