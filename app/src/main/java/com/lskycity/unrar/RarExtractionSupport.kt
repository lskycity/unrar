package com.lskycity.unrar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val EXTRACTION_CANCELLED_MESSAGE = "Extraction canceled."
private const val NOTIFICATION_PROGRESS_MAX = 1000
private const val NOTIFICATION_UPDATE_INTERVAL_MS = 250L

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

sealed interface ExtractionEvent {
    data class Completed(val outputFolderName: String) : ExtractionEvent
    data class Failed(val message: String) : ExtractionEvent
    data object Cancelled : ExtractionEvent
}

object ExtractionRepository {
    private val _state = MutableStateFlow(ActiveExtractionState())
    val state = _state.asStateFlow()

    private val _events = MutableSharedFlow<ExtractionEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    fun markStarted(archivePath: String) {
        _state.value = ActiveExtractionState(
            archivePath = archivePath,
            archiveName = File(archivePath).name,
            progress = 0f,
            isRunning = true
        )
    }

    fun updateProgress(progress: Float?) {
        _state.value = _state.value.copy(progress = progress)
    }

    fun markCancelling() {
        _state.value = _state.value.copy(isCancelling = true)
    }

    fun markCompleted(outputFolder: File?) {
        _state.value = ActiveExtractionState()
        _events.tryEmit(ExtractionEvent.Completed(outputFolder?.name.orEmpty()))
    }

    fun markFailed(message: String) {
        _state.value = ActiveExtractionState()
        _events.tryEmit(ExtractionEvent.Failed(message))
    }

    fun markCancelled() {
        _state.value = ActiveExtractionState()
        _events.tryEmit(ExtractionEvent.Cancelled)
    }
}

class RarExtractionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notificationManager by lazy {
        getSystemService(NotificationManager::class.java)
    }
    private var lastNotifiedProgressValue: Int? = null
    private var lastNotificationUpdatedAtMillis: Long = 0L
    private var lastNotificationCancellingState: Boolean = false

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

            ACTION_START_EXTRACTION -> {
                val archivePath = intent.getStringExtra(EXTRA_ARCHIVE_PATH) ?: return START_NOT_STICKY
                val password = intent.getStringExtra(EXTRA_PASSWORD)
                if (ExtractionRepository.state.value.isRunning) {
                    ExtractionRepository.markFailed("Another extraction is already running.")
                    stopSelf()
                    return START_NOT_STICKY
                }

                updateNotification(
                    archiveName = File(archivePath).name,
                    progress = 0f,
                    isCancelling = false,
                    force = true
                )
                startExtraction(archivePath, password)
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startExtraction(archivePath: String, password: String?) {
        serviceScope.launch {
            ExtractionRepository.markStarted(archivePath)
            RarNative.resetCancellation()

            val result = extractRarArchive(
                rarFile = File(archivePath),
                password = password,
                onProgress = { progress ->
                    ExtractionRepository.updateProgress(progress)
                    updateNotification(
                        archiveName = File(archivePath).name,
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

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun updateNotification(
        archiveName: String,
        progress: Float?,
        isCancelling: Boolean,
        force: Boolean = false
    ) {
        val progressValue = progress
            ?.coerceIn(0f, 1f)
            ?.times(NOTIFICATION_PROGRESS_MAX)
            ?.roundToInt()
        val now = System.currentTimeMillis()
        val shouldUpdate = force ||
            progressValue != lastNotifiedProgressValue ||
            isCancelling != lastNotificationCancellingState ||
            now - lastNotificationUpdatedAtMillis >= NOTIFICATION_UPDATE_INTERVAL_MS

        if (!shouldUpdate) {
            return
        }

        val notification = buildNotification(
            archiveName = archiveName,
            progress = progress,
            isCancelling = isCancelling
        )
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
        )
        notificationManager.notify(NOTIFICATION_ID, notification)
        lastNotifiedProgressValue = progressValue
        lastNotificationUpdatedAtMillis = now
        lastNotificationCancellingState = isCancelling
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

        val normalizedProgress = progress?.coerceIn(0f, 1f)
        val progressPercentText = normalizedProgress?.times(100f)?.let { value ->
            String.format("%.1f%%", value)
        }
        val progressValue = normalizedProgress?.times(NOTIFICATION_PROGRESS_MAX)?.roundToInt()
        val contentText = when {
            isCancelling -> "Cancelling $archiveName..."
            progressPercentText != null -> "Extracting $archiveName ($progressPercentText)"
            else -> "Extracting $archiveName"
        }

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_file_archive)
            .setContentTitle("RAR extraction")
            .setContentText(contentText)
            .setContentIntent(contentIntent)
            .setOngoing(!isCancelling)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(
                NOTIFICATION_PROGRESS_MAX,
                progressValue ?: 0,
                progressValue == null
            )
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
            NotificationManager.IMPORTANCE_LOW
        )
        notificationManager.createNotificationChannel(channel)
    }

    companion object {
        private const val ACTION_START_EXTRACTION = "com.lskycity.unrar.action.START_EXTRACTION"
        private const val ACTION_CANCEL_EXTRACTION = "com.lskycity.unrar.action.CANCEL_EXTRACTION"
        private const val EXTRA_ARCHIVE_PATH = "archive_path"
        private const val EXTRA_PASSWORD = "password"
        private const val NOTIFICATION_CHANNEL_ID = "rar_extraction"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context, archivePath: String, password: String?) {
            val intent = Intent(context, RarExtractionService::class.java).apply {
                action = ACTION_START_EXTRACTION
                putExtra(EXTRA_ARCHIVE_PATH, archivePath)
                putExtra(EXTRA_PASSWORD, password)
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
