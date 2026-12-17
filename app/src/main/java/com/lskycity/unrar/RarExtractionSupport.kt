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
import java.io.InputStream
import java.io.OutputStream
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import net.lingala.zip4j.ZipFile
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
private const val BUFFER_SIZE = 8192

data class ExtractionDialogState(
    val archivePaths: List<String> = emptyList(),
    val password: String = "",
    val deleteArchiveOnFinish: Boolean = false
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
    val outputParentDirectoryPath: String?,
    val outputFolderName: String?,
    val deleteArchiveOnFinish: Boolean,
    val enqueuedAtMillis: Long
)

data class ExtractionQueueState(
    val activeTask: ExtractionTask? = null,
    val pendingTasks: List<ExtractionTask> = emptyList()
)

data class ExtractionTaskResult(
    val task: ExtractionTask,
    val succeeded: Boolean,
    val message: String,
    val isPasswordError: Boolean = false,
    val retryTaskId: Long? = null,
    val finishedAtMillis: Long = System.currentTimeMillis()
)

sealed interface ExtractionEvent {
    data class Completed(val outputFolderName: String, val message: String? = null) : ExtractionEvent
    data class Failed(val message: String) : ExtractionEvent
    data class Queued(val archiveName: String, val position: Int) : ExtractionEvent
    data object Cancelled : ExtractionEvent
}

object ExtractionRepository {
    private const val HISTORY_FILE_NAME = "extraction_history.json"
    private const val PREFERENCES_NAME = "extraction_history_state"
    private const val KEY_BANNER_DISMISSED = "result_banner_dismissed"
    private const val MAX_STORED_RESULTS = 100

    private val _state = MutableStateFlow(ActiveExtractionState())
    val state = _state.asStateFlow()
    private val _queueState = MutableStateFlow(ExtractionQueueState())
    val queueState = _queueState.asStateFlow()
    private val _taskResults = MutableStateFlow<List<ExtractionTaskResult>>(emptyList())
    val taskResults = _taskResults.asStateFlow()
    private val _isResultBannerDismissed = MutableStateFlow(false)
    val isResultBannerDismissed = _isResultBannerDismissed.asStateFlow()

    private val _events = MutableSharedFlow<ExtractionEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()
    private val taskIdGenerator = AtomicLong(0L)
    private var historyLoaded = false

    @Synchronized
    fun loadHistory(context: Context) {
        if (historyLoaded) return
        val prefs = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        _isResultBannerDismissed.value = prefs.getBoolean(KEY_BANNER_DISMISSED, false)
        _taskResults.value = runCatching {
            val contents = context.openFileInput(HISTORY_FILE_NAME).bufferedReader().use { it.readText() }
            val json = JSONArray(contents)
            (0 until json.length()).mapNotNull { index ->
                json.optJSONObject(index)?.let(::resultFromJson)
            }.take(MAX_STORED_RESULTS)
        }.getOrDefault(emptyList())
        val largestId = _taskResults.value.maxOfOrNull { maxOf(it.task.id, it.retryTaskId ?: 0L) } ?: 0L
        taskIdGenerator.set(maxOf(taskIdGenerator.get(), largestId))
        historyLoaded = true
    }

    @Synchronized
    fun enqueueTask(
        archivePath: String,
        password: String?,
        outputParentDirectoryPath: String? = null,
        outputFolderName: String? = null,
        deleteArchiveOnFinish: Boolean = false
    ): ExtractionTask {
        val task = ExtractionTask(
            id = taskIdGenerator.incrementAndGet(),
            archivePath = archivePath,
            password = password,
            outputParentDirectoryPath = outputParentDirectoryPath,
            outputFolderName = outputFolderName,
            deleteArchiveOnFinish = deleteArchiveOnFinish,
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
    fun removePendingTask(taskId: Long): Boolean {
        val tasks = _queueState.value.pendingTasks
        val updated = tasks.filterNot { it.id == taskId }
        if (updated.size == tasks.size) {
            return false
        }
        _queueState.value = _queueState.value.copy(pendingTasks = updated)
        return true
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
    fun recordCompleted(
        context: Context,
        task: ExtractionTask,
        outputFolder: File?,
        message: String = "Extracted to ${outputFolder?.name.orEmpty()}"
    ) {
        _taskResults.value = (listOf(
            ExtractionTaskResult(
                task = task,
                succeeded = true,
                message = message
            )
        ) + _taskResults.value).take(MAX_STORED_RESULTS)
        _isResultBannerDismissed.value = false
        persistHistory(context)
        _state.value = ActiveExtractionState()
        _queueState.value = _queueState.value.copy(activeTask = null)
        _events.tryEmit(ExtractionEvent.Completed(outputFolder?.name.orEmpty(), message))
    }

    @Synchronized
    fun markFailed(message: String) {
        _state.value = ActiveExtractionState()
        _queueState.value = _queueState.value.copy(activeTask = null)
        _events.tryEmit(ExtractionEvent.Failed(message))
    }

    @Synchronized
    fun recordFailed(context: Context, task: ExtractionTask, message: String) {
        _taskResults.value = (listOf(
            ExtractionTaskResult(
                task = task,
                succeeded = false,
                message = message,
                isPasswordError = looksLikePasswordError(message)
            )
        ) + _taskResults.value).take(MAX_STORED_RESULTS)
        _isResultBannerDismissed.value = false
        persistHistory(context)
        markFailed(message)
    }

    @Synchronized
    fun retryFailedTask(context: Context, result: ExtractionTaskResult, password: String): ExtractionTask? {
        val current = _taskResults.value.firstOrNull { it.task.id == result.task.id } ?: return null
        if (current.succeeded || !current.isPasswordError || current.retryTaskId != null) return null
        val retryTask = enqueueTask(
            archivePath = current.task.archivePath,
            password = password,
            outputParentDirectoryPath = current.task.outputParentDirectoryPath,
            outputFolderName = current.task.outputFolderName,
            deleteArchiveOnFinish = current.task.deleteArchiveOnFinish
        )
        _taskResults.value = _taskResults.value.map {
            if (it.task.id == current.task.id) it.copy(retryTaskId = retryTask.id) else it
        }
        persistHistory(context)
        return retryTask
    }

    @Synchronized
    fun deleteResult(context: Context, taskId: Long) {
        _taskResults.value = _taskResults.value.filterNot { it.task.id == taskId }
        persistHistory(context)
    }

    @Synchronized
    fun clearHistory(context: Context) {
        _taskResults.value = emptyList()
        persistHistory(context)
    }

    @Synchronized
    fun dismissResultBanner(context: Context) {
        _isResultBannerDismissed.value = true
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BANNER_DISMISSED, true).apply()
    }

    @Synchronized
    private fun persistHistory(context: Context) {
        val json = JSONArray().apply {
            _taskResults.value.forEach { result -> put(resultToJson(result)) }
        }
        runCatching {
            context.openFileOutput(HISTORY_FILE_NAME, Context.MODE_PRIVATE).bufferedWriter().use {
                it.write(json.toString())
            }
        }
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BANNER_DISMISSED, _isResultBannerDismissed.value).apply()
    }

    private fun resultToJson(result: ExtractionTaskResult): JSONObject = JSONObject().apply {
        put("id", result.task.id)
        put("archivePath", result.task.archivePath)
        put("outputParentDirectoryPath", result.task.outputParentDirectoryPath)
        put("outputFolderName", result.task.outputFolderName)
        put("deleteArchiveOnFinish", result.task.deleteArchiveOnFinish)
        put("enqueuedAtMillis", result.task.enqueuedAtMillis)
        put("succeeded", result.succeeded)
        put("message", result.message)
        put("isPasswordError", result.isPasswordError)
        put("retryTaskId", result.retryTaskId)
        put("finishedAtMillis", result.finishedAtMillis)
    }

    private fun resultFromJson(json: JSONObject): ExtractionTaskResult? {
        val archivePath = json.optString("archivePath").takeIf(String::isNotEmpty) ?: return null
        val id = json.optLong("id", 0L).takeIf { it > 0L } ?: return null
        val task = ExtractionTask(
            id = id,
            archivePath = archivePath,
            password = null,
            outputParentDirectoryPath = json.optString("outputParentDirectoryPath").takeIf(String::isNotEmpty),
            outputFolderName = json.optString("outputFolderName").takeIf(String::isNotEmpty),
            deleteArchiveOnFinish = json.optBoolean("deleteArchiveOnFinish", false),
            enqueuedAtMillis = json.optLong("enqueuedAtMillis", System.currentTimeMillis())
        )
        return ExtractionTaskResult(
            task = task,
            succeeded = json.optBoolean("succeeded", false),
            message = json.optString("message"),
            isPasswordError = json.optBoolean("isPasswordError", false),
            retryTaskId = json.optLong("retryTaskId").takeIf { it > 0L },
            finishedAtMillis = json.optLong("finishedAtMillis", System.currentTimeMillis())
        )
    }

    private fun looksLikePasswordError(message: String): Boolean {
        val normalized = message.lowercase()
        return listOf(
            "wrong password",
            "password is wrong",
            "incorrect password",
            "password is incorrect",
            "invalid password",
            "password is invalid",
            "password required",
            "password is required",
            "密碼錯誤",
            "密码错误"
        )
            .any(normalized::contains)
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

    override fun onCreate() {
        super.onCreate()
        ExtractionRepository.loadHistory(applicationContext)
    }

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
                    ExtractionCancellation.requestCancel()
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
        val outputParentDirectory = task.outputParentDirectoryPath?.let(::File)
        ExtractionRepository.markStarted(task)
        ExtractionCancellation.reset()
        RarNative.resetCancellation()
        updateNotification(
            archiveName = archiveFile.name,
            progress = 0f,
            isCancelling = false,
            force = true
        )

        val result = extractArchive(
            archiveFile = archiveFile,
            password = task.password,
            outputParentDirectory = outputParentDirectory,
            outputFolderName = task.outputFolderName,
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
                RecentPasswordStore.recordSuccessfulPassword(this, task.password)
                val deleteFailed = task.deleteArchiveOnFinish &&
                    archiveFile.exists() && !archiveFile.delete()
                val outputFolderName = result.getOrNull()?.name.orEmpty()
                val message = if (deleteFailed) {
                    "Extracted to $outputFolderName, but could not delete ${archiveFile.name}."
                } else {
                    "Extracted to $outputFolderName"
                }
                ExtractionRepository.recordCompleted(this, task, result.getOrNull(), message)
            }

            result.exceptionOrNull()?.message == EXTRACTION_CANCELLED_MESSAGE -> {
                ExtractionRepository.markCancelled()
            }

            else -> {
                ExtractionRepository.recordFailed(
                    this,
                    task,
                    result.exceptionOrNull()?.message ?: "Failed to extract archive."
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
            .setContentTitle("Archive extraction")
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
            "Archive extraction",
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
            password: String?,
            outputParentDirectory: File? = null,
            outputFolderName: String? = null,
            deleteArchiveOnFinish: Boolean = false
        ): Int {
            val task = ExtractionRepository.enqueueTask(
                archivePath = archivePath,
                password = password,
                outputParentDirectoryPath = outputParentDirectory?.absolutePath,
                outputFolderName = outputFolderName,
                deleteArchiveOnFinish = deleteArchiveOnFinish
            )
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

fun extractArchive(
    archiveFile: File,
    password: String?,
    outputParentDirectory: File? = null,
    outputFolderName: String? = null,
    onProgress: (Float?) -> Unit = {}
): Result<File> {
    if (!archiveFile.exists() || !archiveFile.isFile) {
        return Result.failure(IOException("Archive file is not available."))
    }

    return runCatching {
        val outputDirectory = createUniqueExtractionDirectory(
            archiveFile = archiveFile,
            outputParentDirectory = outputParentDirectory,
            outputFolderName = outputFolderName
        )
        val errorMessage = try {
            when {
                archiveFile.name.endsWith(".rar", ignoreCase = true) -> {
                    RarNative.extractArchiveWithProgress(
                        archivePath = archiveFile.absolutePath,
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
                }

                archiveFile.name.endsWith(".zip", ignoreCase = true) -> {
                    extractZipArchive(
                        archiveFile = archiveFile,
                        outputDirectory = outputDirectory,
                        password = password,
                        onProgress = onProgress
                    )
                    null
                }

                archiveFile.name.endsWith(".7z", ignoreCase = true) -> {
                    extract7zArchive(
                        archiveFile = archiveFile,
                        outputDirectory = outputDirectory,
                        password = password,
                        onProgress = onProgress
                    )
                    null
                }

                isTarArchiveFileName(archiveFile.name) -> {
                    extractTarArchive(
                        archiveFile = archiveFile,
                        outputDirectory = outputDirectory,
                        password = password,
                        onProgress = onProgress
                    )
                    null
                }

                else -> {
                    "Unsupported archive type."
                }
            }
        } catch (_: ExtractionCancelledException) {
            outputDirectory.deleteRecursively()
            throw IOException(EXTRACTION_CANCELLED_MESSAGE)
        } catch (exception: Throwable) {
            outputDirectory.deleteRecursively()
            if (exception is IOException) {
                throw exception
            }
            throw IOException(exception.message ?: "Archive extraction is unavailable.", exception)
        }

        if (errorMessage != null) {
            outputDirectory.deleteRecursively()
            throw IOException(errorMessage)
        }

        outputDirectory
    }
}

private fun extractZipArchive(
    archiveFile: File,
    outputDirectory: File,
    password: String?,
    onProgress: (Float?) -> Unit
) {
    val zipFile = ZipFile(archiveFile)
    if (!password.isNullOrEmpty()) {
        zipFile.setPassword(password.toCharArray())
    }

    val fileHeaders = zipFile.fileHeaders ?: emptyList()
    val totalBytes = fileHeaders
            .filter { !it.isDirectory && it.uncompressedSize > 0 }
            .sumOf { it.uncompressedSize }
            .coerceAtLeast(1L)
    var processedBytes = 0L

    fileHeaders.forEach { header ->
            ensureNotCancelled()
            val entryName = header.fileName ?: throw IOException("ZIP entry name is invalid.")
            val targetFile = resolveSafeOutputFile(outputDirectory, entryName)
            if (header.isDirectory) {
                if (!targetFile.exists() && !targetFile.mkdirs()) {
                    throw IOException("Failed to create output folder.")
                }
                return@forEach
            }

            targetFile.parentFile?.let { parent ->
                if (!parent.exists() && !parent.mkdirs()) {
                    throw IOException("Failed to create output folder.")
                }
            }

            zipFile.getInputStream(header).use { input ->
                targetFile.outputStream().buffered(BUFFER_SIZE).use { output ->
                    copyWithProgress(
                        input = input,
                        output = output,
                        onChunk = { copied ->
                            processedBytes += copied
                            onProgress(processedBytes.toFloat() / totalBytes.toFloat())
                        }
                    )
                }
            }
    }
}

private fun extract7zArchive(
    archiveFile: File,
    outputDirectory: File,
    password: String?,
    onProgress: (Float?) -> Unit
) {
    val totalBytes = openSevenZFile(archiveFile, password).use { sevenZFile ->
        generateSequence { sevenZFile.nextEntry }
            .filter { !it.isDirectory && it.size > 0 }
            .sumOf { it.size }
            .coerceAtLeast(1L)
    }
    var processedBytes = 0L

    openSevenZFile(archiveFile, password).use { sevenZFile ->
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            ensureNotCancelled()
            val entry = sevenZFile.nextEntry ?: break
            val targetFile = resolveSafeOutputFile(outputDirectory, entry.name)
            if (entry.isDirectory) {
                if (!targetFile.exists() && !targetFile.mkdirs()) {
                    throw IOException("Failed to create output folder.")
                }
                continue
            }

            targetFile.parentFile?.let { parent ->
                if (!parent.exists() && !parent.mkdirs()) {
                    throw IOException("Failed to create output folder.")
                }
            }

            targetFile.outputStream().buffered(BUFFER_SIZE).use { output ->
                while (true) {
                    ensureNotCancelled()
                    val read = sevenZFile.read(buffer)
                    if (read <= 0) {
                        break
                    }
                    output.write(buffer, 0, read)
                    processedBytes += read
                    onProgress(processedBytes.toFloat() / totalBytes.toFloat())
                }
            }
        }
    }
}

private fun openSevenZFile(archiveFile: File, password: String?): SevenZFile {
    return if (password.isNullOrEmpty()) {
        SevenZFile(archiveFile)
    } else {
        SevenZFile(archiveFile, password.toCharArray())
    }
}

private fun isTarArchiveFileName(fileName: String): Boolean {
    val lowerName = fileName.lowercase()
    return lowerName.endsWith(".tar") ||
        lowerName.endsWith(".tgz") ||
        lowerName.endsWith(".tar.gz") ||
        lowerName.endsWith(".tbz2") ||
        lowerName.endsWith(".tar.bz2") ||
        lowerName.endsWith(".txz") ||
        lowerName.endsWith(".tar.xz")
}

private fun extractTarArchive(
    archiveFile: File,
    outputDirectory: File,
    password: String?,
    onProgress: (Float?) -> Unit
) {
    if (!password.isNullOrEmpty()) {
        throw IOException("TAR password is not supported.")
    }

    val totalBytes = archiveFile.length().coerceAtLeast(1L)
    FileInputStream(archiveFile).use { rawInput ->
        val countingInput = CountingInputStream(rawInput)
        val tarInput = tarInputStreamForFileName(archiveFile.name, countingInput)
        tarInput.use { archiveInput ->
            while (true) {
                ensureNotCancelled()
                val entry = archiveInput.nextTarEntry ?: break
                val targetFile = resolveSafeOutputFile(outputDirectory, entry.name)

                if (entry.isDirectory) {
                    if (!targetFile.exists() && !targetFile.mkdirs()) {
                        throw IOException("Failed to create output folder.")
                    }
                    continue
                }

                targetFile.parentFile?.let { parent ->
                    if (!parent.exists() && !parent.mkdirs()) {
                        throw IOException("Failed to create output folder.")
                    }
                }

                targetFile.outputStream().buffered(BUFFER_SIZE).use { output ->
                    copyWithProgress(
                        input = archiveInput,
                        output = output,
                        onChunk = {
                            val normalized = countingInput.bytesRead.coerceAtMost(totalBytes)
                            onProgress(normalized.toFloat() / totalBytes.toFloat())
                        }
                    )
                }
            }
        }
    }
}

private fun tarInputStreamForFileName(fileName: String, input: InputStream): TarArchiveInputStream {
    val bufferedInput = input.buffered(BUFFER_SIZE)
    val lowerName = fileName.lowercase()
    val decompressedInput = when {
        lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") ->
            GzipCompressorInputStream(bufferedInput)

        lowerName.endsWith(".tar.bz2") || lowerName.endsWith(".tbz2") ->
            BZip2CompressorInputStream(bufferedInput)

        lowerName.endsWith(".tar.xz") || lowerName.endsWith(".txz") ->
            XZCompressorInputStream(bufferedInput)

        else -> bufferedInput
    }
    return TarArchiveInputStream(decompressedInput)
}

private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    var bytesRead: Long = 0
        private set

    override fun read(): Int {
        val result = super.read()
        if (result >= 0) {
            bytesRead++
        }
        return result
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val result = super.read(buffer, offset, length)
        if (result > 0) {
            bytesRead += result.toLong()
        }
        return result
    }
}

private fun copyWithProgress(
    input: InputStream,
    output: OutputStream,
    onChunk: (Long) -> Unit
) {
    val buffer = ByteArray(BUFFER_SIZE)
    while (true) {
        ensureNotCancelled()
        val read = input.read(buffer)
        if (read <= 0) {
            break
        }
        output.write(buffer, 0, read)
        onChunk(read.toLong())
    }
}

private fun resolveSafeOutputFile(outputDirectory: File, entryName: String): File {
    val normalizedName = entryName.replace('\\', '/')
    val candidate = File(outputDirectory, normalizedName)
    val rootPath = outputDirectory.canonicalFile.toPath()
    val candidatePath = candidate.canonicalFile.toPath()
    if (!candidatePath.startsWith(rootPath)) {
        throw IOException("Archive contains invalid path.")
    }
    return candidate
}

private fun ensureNotCancelled() {
    if (ExtractionCancellation.isCancellationRequested()) {
        throw ExtractionCancelledException()
    }
}

private class ExtractionCancelledException : RuntimeException()

private object ExtractionCancellation {
    @Volatile
    private var cancelRequested: Boolean = false

    fun requestCancel() {
        cancelRequested = true
    }

    fun reset() {
        cancelRequested = false
    }

    fun isCancellationRequested(): Boolean = cancelRequested
}

private fun createUniqueExtractionDirectory(
    archiveFile: File,
    outputParentDirectory: File? = null,
    outputFolderName: String? = null
): File {
    val parent = outputParentDirectory
        ?: archiveFile.parentFile
        ?: throw IOException("Cannot find parent folder for archive.")
    if (!parent.exists() && !parent.mkdirs()) {
        throw IOException("Failed to create output folder.")
    }
    if (!parent.isDirectory || !parent.canWrite()) {
        throw IOException("Output folder is not writable.")
    }

    val baseName = safeExtractionFolderName(
        outputFolderName ?: archiveFile.nameWithoutExtension.ifBlank { archiveFile.name }
    )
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

private fun safeExtractionFolderName(rawName: String): String {
    val safeName = rawName
        .trim()
        .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
        .trim('.', ' ')
        .replace(Regex("""_+"""), "_")
    return safeName.ifBlank { "extracted" }.take(MAX_EXTRACTION_FOLDER_NAME_LENGTH)
}

private const val MAX_EXTRACTION_FOLDER_NAME_LENGTH = 120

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
