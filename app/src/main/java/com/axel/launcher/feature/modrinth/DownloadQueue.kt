package com.axel.launcher.feature.modrinth

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Semaphore

enum class DownloadStatus { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

data class DownloadItem(
    val id: String, val displayName: String, val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Float = 0f, val error: String? = null,
)

/**
 * Antrian unduhan moderat: 1 worker (2 di profil FULL) agar CPU/IO HP kentang
 * tidak jebol. Setiap item bisa dibatalkan; [close] wajib dipanggil saat
 * manager/ViewModel mati supaya coroutine & OkHttp call tidak bocor.
 */
@OptIn(ExperimentalCoroutinesApi::class) // Semaphore masih experimental di coroutines 1.9
class DownloadQueue(
    private val client: ModrinthClient,
    private val maxConcurrent: Int = 1,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()
    private val semaphore = Semaphore(maxConcurrent)

    /**
     * Background Process Optimization selama gameplay: unduhan yang belum
     * mulai ditunda, yang sedang jalan dibiarkan hemat CPU (semaphore 1).
     * Dipanggil engine saat game berjalan; [resumeAfterGame] membalikkan.
     */
    @Volatile var suspendedForGameplay: Boolean = false

    fun enqueue(id: String, displayName: String, file: ModFile, dest: File) {
        _items.update { it.filterNot { i -> i.id == id } + DownloadItem(id, displayName) }
        jobs[id] = scope.launch {
            while (suspendedForGameplay) delay(1_000)
            semaphore.acquire()
            try {
                setStatus(id, DownloadStatus.RUNNING)
                client.downloadTo(file, dest) { p ->
                    _items.update { list -> list.map { if (it.id == id) it.copy(progress = p) else it } }
                }
                setStatus(id, DownloadStatus.DONE, progress = 1f)
            } catch (e: CancellationException) {
                setStatus(id, DownloadStatus.CANCELLED); throw e
            } catch (e: Exception) {
                setStatus(id, DownloadStatus.FAILED, error = e.message)
            } finally { semaphore.release() }
        }
    }

    fun cancel(id: String) { jobs[id]?.cancel(); jobs.remove(id) }

    /** Dipanggil engine: hentikan unduhan baru sebelum game mulai; resume sesudahnya. */
    fun setSuspendedDuringGameplay(suspended: Boolean) { suspendedForGameplay = suspended }
    fun dismiss(id: String) { cancel(id); _items.update { it.filterNot { i -> i.id == id } } }
    fun close() { jobs.values.forEach { it.cancel() }; jobs.clear(); scope.cancel() }

    private fun setStatus(id: String, s: DownloadStatus, progress: Float? = null, error: String? = null) =
        _items.update { list -> list.map {
            if (it.id == id) it.copy(status = s, progress = progress ?: it.progress, error = error) else it } }
}
