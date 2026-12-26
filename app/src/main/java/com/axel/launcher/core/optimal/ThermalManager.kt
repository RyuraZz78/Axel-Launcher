package com.axel.launcher.core.optimal

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.axel.launcher.core.optimal.device.DeviceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ThermalState { NORMAL, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY }

data class ThermalSnapshot(
    val state: ThermalState = ThermalState.NORMAL,
    val headroom: Float = Float.NaN,   // 0..1 dari Thermal API; NaN bila tidak tersedia
    val cpuTempC: Float? = null,       // hanya bila sensor terbaca tanpa root
    val skinTempC: Float? = null,
    val throttledRecently: Boolean = false,
) {
    val isThrottling: Boolean get() = state >= ThermalState.MODERATE
}

/**
 * Thermal Management (Bagian 5 AOE) memakai Android Thermal API
 * (PowerManager.getCurrentThermalStatus + listener), Android 10+.
 * Di Android <10 / perangkat tanpa sensor, state tetap NORMAL dan
 * tidak ada klaim suhu yang dikarang.
 *
 * Scope milik manager ini sendiri dan WAJIB di-[close] saat pemiliknya mati.
 */
class ThermalManager(context: Context) {
    // Hanya applicationContext yang disimpan — tidak ada Activity yang bisa bocor.
    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(PowerManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pollingJob: Job? = null

    private val _snapshot = MutableStateFlow(ThermalSnapshot())
    val snapshot: StateFlow<ThermalSnapshot> = _snapshot.asStateFlow()

    private var listener: PowerManager.OnThermalStatusChangedListener? = null

    fun start(pollMs: Long = 5_000) {
        registerListener()
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                refresh()
                delay(pollMs)
            }
        }
    }

    private fun registerListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return // Thermal API butuh Android 10+
        listener = PowerManager.OnThermalStatusChangedListener { status ->
            _snapshot.value = _snapshot.value.copy(
                state = mapStatus(status),
                throttledRecently = status >= PowerManager.THERMAL_STATUS_MODERATE,
            )
        }
        runCatching { powerManager.addThermalStatusListener(listener!!) }
    }

    fun refresh() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val status = runCatching { powerManager.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        val headroom = runCatching { powerManager.getThermalHeadroom(0) }.getOrDefault(Float.NaN)
        _snapshot.value = ThermalSnapshot(
            state = mapStatus(status),
            headroom = headroom,
            // Sensor suhu sering butuh izin khusus/root — jujur null bila tidak terbaca.
            cpuTempC = null,
            skinTempC = null,
            throttledRecently = status >= PowerManager.THERMAL_STATUS_MODERATE,
        )
    }

    private fun mapStatus(s: Int): ThermalState = when (s) {
        PowerManager.THERMAL_STATUS_NONE, PowerManager.THERMAL_STATUS_LIGHT -> ThermalState.NORMAL
        PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.LIGHT
        PowerManager.THERMAL_STATUS_SEVERE -> ThermalState.MODERATE
        PowerManager.THERMAL_STATUS_CRITICAL -> ThermalState.SEVERE
        PowerManager.THERMAL_STATUS_EMERGENCY -> ThermalState.EMERGENCY
        else -> ThermalState.NORMAL
    }.let {
        // CRITICAL (status API) dipetakan SEVERE; EMERGENCY tetap.
        if (s == PowerManager.THERMAL_STATUS_CRITICAL) ThermalState.SEVERE else it
    }

    /** Apakah GPU plan harus diturunkan untuk thermal saat ini. */
    fun shouldDegrade(state: ThermalState): Boolean =
        state == ThermalState.MODERATE || state == ThermalState.SEVERE || state >= ThermalState.EMERGENCY

    fun thermalWarning(device: DeviceProfile?): String? {
        val s = _snapshot.value.state
        return when {
            s == ThermalState.EMERGENCY -> "Perangkat terlalu panas — turunkan preset atau istirahatkan HP."
            _snapshot.value.headroom.isFinite() && _snapshot.value.headroom > 0.85f ->
                "Ruang thermal menipis (headroom ${_snapshot.value.headroom}). FPS akan diturunkan otomatis."
            device?.batterySaverOn == true -> "Mode hemat baterai aktif — animasi & unduhan dibatasi."
            else -> null
        }
    }

    fun close() {
        pollingJob?.cancel()
        listener?.let { runCatching { powerManager.removeThermalStatusListener(it) } }
        listener = null
        scope.cancel()
    }
}
