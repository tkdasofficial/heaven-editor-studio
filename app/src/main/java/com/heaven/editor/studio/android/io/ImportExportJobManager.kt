package com.heaven.editor.studio.android.io

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Manages asynchronous import/export batch jobs with cooperative cancellation,
 * live progress tracking, and automatic cleanup of temporary staging files.
 */
class ImportExportJobManager(private val scope: CoroutineScope) {

    private val _jobs = MutableStateFlow<List<IoJobProgress>>(emptyList())
    val jobs: StateFlow<List<IoJobProgress>> = _jobs.asStateFlow()

    private val activeHandles = ConcurrentHashMap<String, Job>()

    fun submitJob(
        label: String,
        isExport: Boolean,
        format: FileFormatId,
        tempFiles: List<File> = emptyList(),
        work: suspend (reportProgress: (Float, String) -> Unit) -> Unit
    ): String {
        val jobId = "io_${UUID.randomUUID().toString().take(8)}"
        val initial = IoJobProgress(
            jobId = jobId,
            label = label,
            isExport = isExport,
            format = format,
            progress = 0f,
            state = IoJobState.QUEUED,
            message = "Queued"
        )
        _jobs.update { list -> (list + initial).takeLast(24) }

        val coroutineJob = scope.launch {
            updateJob(jobId, IoJobState.RUNNING, 0.05f, if (isExport) "Exporting…" else "Importing…")
            try {
                work { frac, msg ->
                    coroutineContext.ensureActive()
                    updateJob(jobId, IoJobState.RUNNING, frac.coerceIn(0.05f, 0.99f), msg)
                }
                updateJob(jobId, IoJobState.SUCCEEDED, 1f, "Completed")
                StudioIoLogger.info("JobManager", "$label succeeded (${format.label})")
            } catch (_: CancellationException) {
                updateJob(jobId, IoJobState.CANCELLED, 0f, "Cancelled")
                StudioIoLogger.warn("JobManager", "$label cancelled")
            } catch (t: Throwable) {
                val err = t.localizedMessage ?: t.javaClass.simpleName
                updateJob(jobId, IoJobState.FAILED, 0f, err)
                StudioIoLogger.error("JobManager", "$label failed: $err")
            } finally {
                tempFiles.forEach { tmp ->
                    runCatching { if (tmp.exists()) tmp.deleteRecursively() }
                }
                activeHandles.remove(jobId)
            }
        }
        activeHandles[jobId] = coroutineJob
        return jobId
    }

    fun cancelJob(jobId: String) {
        activeHandles[jobId]?.cancel()
    }

    fun cancelAll() {
        activeHandles.values.forEach { it.cancel() }
    }

    fun clearFinished() {
        _jobs.update { list ->
            list.filter { it.state == IoJobState.QUEUED || it.state == IoJobState.RUNNING }
        }
    }

    private fun updateJob(jobId: String, state: IoJobState, progress: Float, message: String) {
        _jobs.update { list ->
            list.map { item ->
                if (item.jobId == jobId) item.copy(state = state, progress = progress, message = message) else item
            }
        }
    }
}
