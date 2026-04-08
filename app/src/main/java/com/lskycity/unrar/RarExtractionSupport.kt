package com.lskycity.unrar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val EXTRACTION_CANCELLED_MESSAGE = "Extraction canceled."
private const val NOTIFICATION_PROGRESS_MAX = 100
private const val NOTIFICATION_MIN_UPDATE_INTERVAL_MS = 500L

data class ExtractionDialogState(
    val archivePath: String? = null,
    val password: String = ""
)

data class ActiveExtractionState(
    val archivePath: String? = null,
    val archiveName: String = "",
    val progress: Float? = null,
    val isRunning: Boolean = false,
    val isCancelling: Boolean = false
)

data class ExtractionTask(
    val id: Long,
    val archivePath: String,
    val password: String?,
    val enqueuedAtMillis: Long
)

data class ExtractionQueueState(
    val activeTask: ExtractionTask? = null,
    val pendingTasks: List<ExtractionTask> = emptyList()
)

sealed interface ExtractionEvent {
    data class Completed(val outputFolderName: String) : ExtractionEvent
    data class Failed(val message: String) : ExtractionEvent
    data class Queued(val archiveName: String, val position: Int) : ExtractionEvent
    data object Cancelled : ExtractionEvent
}

object ExtractionRepository {
    private val _state = MutableStateFlow(ActiveExtractionState())
    val state = _state.asStateFlow()
    private val _queueState = MutableStateFlow(ExtractionQueueState())
    val queueState = _queueState.asStateFlow()

    private val _events = MutableSharedFlow<ExtractionEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()
    private val taskIdGenerator = AtomicLong(0L)

    @Synchronized
    fun enqueueTask(archivePath: String, password: String?): ExtractionTask {
        val task = ExtractionTask(
            id = taskIdGenerator.incrementAndGet(),
            archivePath = archivePath,
            password = password,
            enqueuedAtMillis = System.currentTimeMillis()
        )
        _queueState.value = _queueState.value.copy(
            pendingTasks = _queueState.value.pendingTasks + task
        )
        return task
    }

    @Synchronized
    fun pendingPosition(taskId: Long): Int {
        val index = _queueState.value.pendingTasks.indexOfFirst { it.id == taskId }
        return if (index >= 0) index + 1 else 0
    }

    @Synchronized
    fun dequeueNextPendingTask(): ExtractionTask? {
        val tasks = _queueState.value.pendingTasks
        if (tasks.isEmpty()) {
            return null
        }
        val nextTask = tasks.first()
        _queueState.value = _queueState.value.copy(pendingTasks = tasks.drop(1))
        return nextTask
    }

    @Synchronized
    fun markStarted(task: ExtractionTask) {
        _state.value = ActiveExtractionState(
            archivePath = task.archivePath,
            archiveName = File(task.archivePath).name,
            progress = 0f,
            isRunning = true
        )
        _queueState.value = _queueState.value.copy(activeTask = task)
    }

    @Synchronized
    fun updateProgress(progress: Float?) {
        _state.value = _state.value.copy(progress = progress)
    }

    @Synchronized
    fun markCancelling() {
        _state.value = _state.value.copy(isCancelling = true)
    }

    @Synchronized
    fun markCompleted(outputFolder: File?) {
        _state.value = ActiveExtractionState()
        _queueState.value = _queueState.value.copy(activeTask = null)
        _events.tryEmit(ExtractionEvent.Completed(outputFolder?.name.orEmpty()))
    }

    @Synchronized
    fun markFailed(message: String) {
        _state.value = ActiveExtractionState()
        _queueState.value = _queueState.value.copy(activeTask = null)
        _events.tryEmit(ExtractionEvent.Failed(message))
    }

    @Synchronized
    fun markCancelled() {
        _state.value = ActiveExtractionState()
        _queueState.value = _queueState.value.copy(activeTask = null)
        _events.tryEmit(ExtractionEvent.Cancelled)
    }
}

class RarExtractionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notificationManager by lazy {
        getSystemService(NotificationManager::class.java)
    }
    private var foregroundStarted = false
    private var lastNotifiedPercent: Int? = null
    private var lastNotificationCancellingState: Boolean = false
    private var lastNotificationUpdateAtMillis: Long = 0L
    private var queueJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_EXTRACTION -> {
                if (ExtractionRepository.state.value.isRunning) {
                    ExtractionRepository.markCancelling()
                    updateNotification(
                        archiveName = ExtractionRepository.state.value.archiveName,
                        progress = ExtractionRepository.state.value.progress,
                        isCancelling = true,
                        force = true
                    )
                    RarNative.cancelExtraction()
                } else {
                    stopSelf()
                }
            }

            ACTION_PROCESS_QUEUE -> {
                if (queueJob?.isActive == true) {
                    return START_NOT_STICKY
                }
                queueJob = serviceScope.launch {
                    processQueue()
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        queueJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun processQueue() {
        while (true) {
            val task = ExtractionRepository.dequeueNextPendingTask() ?: break
            processSingleTask(task)
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun processSingleTask(task: ExtractionTask) {
        val archiveFile = File(task.archivePath)
        ExtractionRepository.markStarted(task)
        RarNative.resetCancellation()
        updateNotification(
            archiveName = archiveFile.name,
            progress = 0f,
            isCancelling = false,
            force = true
        )

        val result = extractRarArchive(
            rarFile = archiveFile,
            password = task.password,
            onProgress = { progress ->
                ExtractionRepository.updateProgress(progress)
                updateNotification(
                    archiveName = archiveFile.name,
                    progress = progress,
                    isCancelling = ExtractionRepository.state.value.isCancelling
                )
            }
        )

        when {
            result.isSuccess -> {
                ExtractionRepository.markCompleted(result.getOrNull())
            }

            result.exceptionOrNull()?.message == EXTRACTION_CANCELLED_MESSAGE -> {
                ExtractionRepository.markCancelled()
            }

            else -> {
                ExtractionRepository.markFailed(
                    result.exceptionOrNull()?.message ?: "Failed to extract RAR file."
                )
            }
        }
    }

    private fun updateNotification(
        archiveName: String,
        progress: Float?,
        isCancelling: Boolean,
        force: Boolean = false
    ) {
        val progressPercent = progress
            ?.coerceIn(0f, 1f)
            ?.times(NOTIFICATION_PROGRESS_MAX)
            ?.roundToInt()
        val now = System.currentTimeMillis()
        val stateChanged = progressPercent != lastNotifiedPercent ||
            isCancelling != lastNotificationCancellingState
        val intervalReached = now - lastNotificationUpdateAtMillis >= NOTIFICATION_MIN_UPDATE_INTERVAL_MS
        val shouldUpdate = force || (stateChanged && intervalReached)

        if (!shouldUpdate) {
            return
        }

        val notification = buildNotification(
            archiveName = archiveName,
            progress = progress,
            isCancelling = isCancelling
        )
        if (!foregroundStarted) {
            startForeground(NOTIFICATION_ID, notification)
            foregroundStarted = true
        } else {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
        lastNotifiedPercent = progressPercent
        lastNotificationCancellingState = isCancelling
        lastNotificationUpdateAtMillis = now
    }

    private fun buildNotification(
        archiveName: String,
        progress: Float?,
        isCancelling: Boolean = false
    ): Notification {
        ensureNotificationChannel()

        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RarExtractionService::class.java).apply {
                action = ACTION_CANCEL_EXTRACTION
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val progressPercent = progress
            ?.coerceIn(0f, 1f)
            ?.times(NOTIFICATION_PROGRESS_MAX)
            ?.roundToInt()
        val contentText = when {
            isCancelling -> "Cancelling $archiveName..."
            progressPercent != null -> "Extracting $archiveName ($progressPercent%)"
            else -> "Extracting $archiveName"
        }

        val progressStyle = NotificationCompat.ProgressStyle()
            .setProgress(progressPercent ?: 0)
            .setProgressIndeterminate(progressPercent == null)
            .setStyledByProgress(true)

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_file_archive)
            .setContentTitle("RAR extraction")
            .setContentText(contentText)
            .setContentIntent(contentIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setRequestPromotedOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setStyle(progressStyle)
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "RAR extraction",
            NotificationManager.IMPORTANCE_DEFAULT
        )
        notificationManager.createNotificationChannel(channel)
    }

    companion object {
        private const val ACTION_PROCESS_QUEUE = "com.lskycity.unrar.action.PROCESS_QUEUE"
        private const val ACTION_CANCEL_EXTRACTION = "com.lskycity.unrar.action.CANCEL_EXTRACTION"
        private const val NOTIFICATION_CHANNEL_ID = "rar_extraction"
        private const val NOTIFICATION_ID = 1001

        fun enqueue(
            context: Context,
            archivePath: String,
            password: String?
        ): Int {
            val task = ExtractionRepository.enqueueTask(archivePath, password)
            val position = ExtractionRepository.pendingPosition(task.id)
            startQueueProcessing(context)
            return position
        }

        fun startQueueProcessing(context: Context) {
            val intent = Intent(context, RarExtractionService::class.java).apply {
                action = ACTION_PROCESS_QUEUE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, RarExtractionService::class.java).apply {
                action = ACTION_CANCEL_EXTRACTION
            }
            context.startService(intent)
        }
    }
}

fun extractRarArchive(
    rarFile: File,
    password: String?,
    onProgress: (Float?) -> Unit = {}
): Result<File> {
    if (!rarFile.exists() || !rarFile.isFile) {
        return Result.failure(IOException("RAR file is not available."))
    }

    return runCatching {
        val outputDirectory = createUniqueExtractionDirectory(rarFile)
        val errorMessage = try {
            RarNative.extractArchiveWithProgress(
                archivePath = rarFile.absolutePath,
                outputDirectory = outputDirectory.absolutePath,
                password = password,
                progressListener = RarNative.ProgressListener { processedBytes, totalBytes ->
                    if (totalBytes > 0L) {
                        onProgress(processedBytes.toFloat() / totalBytes.toFloat())
                    } else {
                        onProgress(null)
                    }
                }
            )
        } catch (exception: Throwable) {
            outputDirectory.deleteRecursively()
            throw IOException("Native RAR extraction is unavailable.", exception)
        }

        if (errorMessage != null) {
            outputDirectory.deleteRecursively()
            throw IOException(errorMessage)
        }

        outputDirectory
    }
}

private fun createUniqueExtractionDirectory(rarFile: File): File {
    val parent = rarFile.parentFile ?: throw IOException("Cannot find parent folder for archive.")
    val baseName = rarFile.nameWithoutExtension.ifBlank { rarFile.name }
    var candidate = File(parent, baseName)
    var index = 1

    while (candidate.exists()) {
        candidate = File(parent, "$baseName ($index)")
        index++
    }

    if (!candidate.mkdirs()) {
        throw IOException("Failed to create extraction folder.")
    }

    return candidate
}

object RarNative {
    init {
        System.loadLibrary("unrar_native")
    }

    fun interface ProgressListener {
        fun onProgress(processedBytes: Long, totalBytes: Long)
    }

    external fun extractArchiveWithProgress(
        archivePath: String,
        outputDirectory: String,
        password: String?,
        progressListener: ProgressListener?
    ): String?

    external fun cancelExtraction()

    external fun resetCancellation()
}
