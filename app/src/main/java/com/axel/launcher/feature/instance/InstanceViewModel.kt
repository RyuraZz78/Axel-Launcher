package com.axel.launcher.feature.instance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.axel.launcher.core.memory.MemoryGuard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InstanceUiState(
    val instances: List<Instance> = emptyList(),
    val selectedId: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val ramWarning: String? = null,
)

/**
 * ViewModel TIDAK menyimpan Context. Kapasitas RAM device diteruskan
 * sebagai data sederhana (DeviceMemory) dari Application saat dibuat.
 */
class InstanceViewModel(
    private val repo: InstanceRepository,
    private val deviceMemory: MemoryGuard.DeviceMemory,
) : ViewModel() {

    private val _state = MutableStateFlow(InstanceUiState())
    val state: StateFlow<InstanceUiState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        _state.update { it.copy(loading = true, error = null) }
        runCatching { repo.list() }
            .onSuccess { list -> _state.update { it.copy(instances = list, loading = false,
                selectedId = it.selectedId ?: list.firstOrNull()?.id) } }
            .onFailure { e -> _state.update { it.copy(loading = false, error = e.message) } }
    }

    /**
     * FIX force-close: semua operasi tulis sekarang dibungkus runCatching.
     * Dulu SATU exception (mis. folder belum ada) lolos dari viewModelScope
     * dan membunuh proses. Sekarang error tampil sebagai pesan UI.
     */
    fun create(name: String, mcVersion: String, loader: LoaderType, ramMb: Int) = viewModelScope.launch {
        val warning = MemoryGuard.validate(ramMb, deviceMemory)
        if (warning != null) { _state.update { it.copy(ramWarning = warning) }; return@launch }
        runCatching {
            repo.create(Instance(id = "", name = name.ifBlank { "Instance Baru" },
                minecraftVersion = mcVersion, loader = loader, allocatedRamMb = ramMb))
        }.onSuccess { inst ->
            _state.update { it.copy(instances = it.instances + inst, selectedId = inst.id,
                ramWarning = null, error = null) }
        }.onFailure { e ->
            _state.update { it.copy(error = "Gagal membuat instance: ${e.message}") }
        }
    }

    fun select(id: String) = _state.update { it.copy(selectedId = id) }

    fun rename(id: String, name: String) = viewModelScope.launch {
        runCatching { repo.rename(id, name) }
            .onFailure { e -> _state.update { it.copy(error = "Gagal mengganti nama: ${e.message}") } }
        refresh()
    }

    fun duplicate(id: String) = viewModelScope.launch {
        runCatching { repo.duplicate(id) }
            .onFailure { e -> _state.update { it.copy(error = "Gagal menduplikasi: ${e.message}") } }
        refresh()
    }

    fun delete(id: String) = viewModelScope.launch {
        runCatching { repo.delete(id) }
            .onFailure { e -> _state.update { it.copy(error = "Gagal menghapus: ${e.message}") } }
        _state.update { s -> s.copy(instances = s.instances.filterNot { it.id == id },
            selectedId = s.selectedId?.takeIf { it != id } ?: s.instances.firstOrNull { it.id != id }?.id) }
    }
    fun clearRamWarning() = _state.update { it.copy(ramWarning = null) }

    // ── Operasi kelola instance (spec bagian 5) ──

    fun setRam(id: String, mb: Int) = viewModelScope.launch {
        val warning = MemoryGuard.validate(mb, deviceMemory)
        if (warning != null) { _state.update { it.copy(ramWarning = warning) }; return@launch }
        runCatching { repo.setAllocatedRam(id, mb) }
            .onFailure { e -> _state.update { it.copy(error = "Gagal mengubah RAM: " + e.message) } }
        _state.update { it.copy(ramWarning = null) }
        refresh()
    }

    fun updateLaunchConfig(id: String, javaRuntime: String, width: Int, height: Int, extraJvmArgs: String) =
        viewModelScope.launch {
            runCatching {
                repo.updateInstance(id) {
                    it.copy(javaRuntime = javaRuntime,
                        resolutionWidth = width.coerceIn(320, 3840),
                        resolutionHeight = height.coerceIn(240, 2160),
                        extraJvmArgs = extraJvmArgs)
                }
            }.onFailure { e -> _state.update { it.copy(error = "Gagal menyimpan konfigurasi: " + e.message) } }
            refresh()
        }

    /** Hapus dengan backup opsional: backup.zip disalin keluar folder instance bila keepBackupFile diberikan, baru folder instance dihapus. */
    fun deleteWithBackup(id: String, keepBackupFile: java.io.File?) = viewModelScope.launch {
        runCatching {
            val backup = repo.backupInstance(id)
            if (backup != null && keepBackupFile != null) {
                backup.copyTo(keepBackupFile.apply { parentFile?.mkdirs() }, overwrite = true)
            }
            repo.delete(id)
        }.onFailure { e -> _state.update { it.copy(error = "Gagal menghapus: " + e.message) } }
        _state.update { s -> s.copy(instances = s.instances.filterNot { it.id == id },
            selectedId = s.selectedId?.takeIf { it != id } ?: s.instances.firstOrNull { it.id != id }?.id) }
    }

    fun refreshModCount(id: String) = viewModelScope.launch {
        runCatching { repo.refreshModCount(id) }
            .onFailure { e -> _state.update { it.copy(error = "Gagal menghitung mod: " + e.message) } }
        refresh()
    }

    fun markStatus(id: String, status: InstanceStatus, error: String? = null) = viewModelScope.launch {
        runCatching { repo.setStatus(id, status, error) }
        refresh()
    }

    class Factory(
        private val repo: InstanceRepository,
        private val deviceMemory: MemoryGuard.DeviceMemory,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            InstanceViewModel(repo, deviceMemory) as T
    }
}
