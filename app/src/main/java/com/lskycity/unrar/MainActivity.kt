package com.lskycity.unrar

import android.Manifest
import android.graphics.Bitmap
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.Size
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyKeepScreenOnPreference()
        enableEdgeToEdge()
        setContent {
            UnrarTheme {
                MainScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyKeepScreenOnPreference()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val mainViewModel: MainViewModel = viewModel()
    var hasAllFilesAccess by remember { mutableStateOf(hasAllFilesAccessPermission()) }
    var currentPath by rememberSaveable { mutableStateOf(sharedStorageRoot().absolutePath) }
    var refreshToken by remember { mutableStateOf(0) }
    var pendingPermanentDelete by remember { mutableStateOf<File?>(null) }
    var showHiddenItems by remember { mutableStateOf(AppSettings.isShowHiddenItemsEnabled(context)) }
    val rootPath = remember { sharedStorageRoot().absolutePath }
    val scrollPositions = remember { mutableMapOf<String, ScrollPosition>() }
    val extractionDialogState by mainViewModel.extractionDialogState.collectAsState()
    val activeExtractionState by mainViewModel.activeExtractionState.collectAsState()
    val extractionQueueState by mainViewModel.extractionQueueState.collectAsState()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (shouldRequestNotificationPermission(context)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    OnResume {
        hasAllFilesAccess = hasAllFilesAccessPermission()
        showHiddenItems = AppSettings.isShowHiddenItemsEnabled(context)
        (context as? ComponentActivity)?.applyKeepScreenOnPreference()
        if (!File(currentPath).exists()) {
            currentPath = rootPath
        }
    }

    val canNavigateUp = hasAllFilesAccess && currentPath != rootPath

    BackHandler(enabled = canNavigateUp) {
        scrollPositions[currentPath] = ScrollPosition(
            firstVisibleItemIndex = scrollPositions[currentPath]?.firstVisibleItemIndex ?: 0,
            firstVisibleItemScrollOffset = scrollPositions[currentPath]?.firstVisibleItemScrollOffset ?: 0
        )
        val parent = File(currentPath).parentFile
        if (parent != null && parent.absolutePath.startsWith(rootPath)) {
            currentPath = parent.absolutePath
        }
    }

    val currentDirectory = remember(hasAllFilesAccess, currentPath, refreshToken) {
        if (hasAllFilesAccess) File(currentPath) else null
    }
    val entries = remember(hasAllFilesAccess, currentPath, refreshToken, showHiddenItems) {
        if (!hasAllFilesAccess) {
            emptyList()
        } else {
            currentDirectory
                ?.listFiles()
                ?.filter { showHiddenItems || !it.isHidden }
                ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                .orEmpty()
        }
    }

    LaunchedEffect(mainViewModel, context) {
        mainViewModel.events.collect { event ->
            when (event) {
                is ExtractionEvent.Completed -> {
                    refreshToken++
                    Toast.makeText(
                        context,
                        "Extracted to ${event.outputFolderName}",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                is ExtractionEvent.Failed -> {
                    showRedToast(context, event.message)
                }

                is ExtractionEvent.Queued -> {
                    Toast.makeText(
                        context,
                        "${event.archiveName} added to queue (#${event.position}).",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                ExtractionEvent.Cancelled -> {
                    Toast.makeText(context, "Extraction cancelled.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    extractionDialogState.archivePath?.let { archivePath ->
        val rarFile = File(archivePath)
        AlertDialog(
            onDismissRequest = mainViewModel::dismissExtractionDialog,
            title = {
                Text(text = "Extract Archive File")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(text = "Extract ${rarFile.name} into a new folder here?")
                    OutlinedTextField(
                        value = extractionDialogState.password,
                        onValueChange = mainViewModel::updateExtractionPassword,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Password") },
                        placeholder = { Text("Optional") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = { mainViewModel.startExtraction(context) }) {
                    Text(text = "OK")
                }
            },
            dismissButton = {
                Button(onClick = mainViewModel::dismissExtractionDialog) {
                    Text(text = "Cancel")
                }
            }
        )
    }

    pendingPermanentDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingPermanentDelete = null },
            title = { Text("Permanently Delete") },
            text = { Text("Delete ${target.name} permanently? This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        val deleted = if (target.isDirectory) {
                            target.deleteRecursively()
                        } else {
                            target.delete()
                        }
                        if (deleted) {
                            refreshToken++
                            Toast.makeText(context, "${target.name} deleted.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "Failed to delete ${target.name}.", Toast.LENGTH_LONG).show()
                        }
                        pendingPermanentDelete = null
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                Button(onClick = { pendingPermanentDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (hasAllFilesAccess) "Files" else "Permission Required"
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            context.startActivity(Intent(context, TrashActivity::class.java))
                        }
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_trash),
                            contentDescription = "Trash"
                        )
                    }
                    IconButton(
                        onClick = {
                            context.startActivity(Intent(context, SettingsActivity::class.java))
                        }
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_settings),
                            contentDescription = "Settings"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        if (!hasAllFilesAccess) {
            PermissionRequiredScreen(
                modifier = Modifier.padding(innerPadding),
                onOpenSettings = { openAllFilesAccessSettings(context) }
            )
        } else {
            FileBrowserScreen(
                modifier = Modifier.padding(innerPadding),
                currentDirectory = currentDirectory ?: File(rootPath),
                entries = entries,
                initialScrollPosition = scrollPositions[currentPath] ?: ScrollPosition(),
                onSaveScrollPosition = { position ->
                    scrollPositions[currentPath] = position
                },
                onOpenDirectory = { directory, position ->
                    scrollPositions[currentPath] = position
                    currentPath = directory.absolutePath
                },
                onOpenFile = { file -> openFileWithExternalApp(context, file) },
                onShareFile = { file -> shareFile(context, file) },
                onMoveToTrash = { file ->
                    val result = moveItemToTrash(context, file)
                    if (result.isSuccess) {
                        refreshToken++
                        Toast.makeText(context, "${file.name} moved to trash.", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(
                            context,
                            result.exceptionOrNull()?.message ?: "Failed to move item to trash.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onPermanentlyDelete = { file ->
                    pendingPermanentDelete = file
                },
                onRarFileClick = { file ->
                    val archivePath = file.absolutePath
                    val activeTask = extractionQueueState.activeTask
                    val queuedPosition = extractionQueueState.pendingTasks
                        .indexOfFirst { task -> task.archivePath == archivePath }

                    when {
                        activeTask?.archivePath == archivePath -> {
                            Toast.makeText(
                                context,
                                "${file.name} is already extracting.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }

                        queuedPosition >= 0 -> {
                            Toast.makeText(
                                context,
                                "${file.name} is already in queue (#${queuedPosition + 1}).",
                                Toast.LENGTH_SHORT
                            ).show()
                        }

                        else -> {
                            mainViewModel.showExtractionDialog(archivePath)
                        }
                    }
                },
                onNavigateUp = { position ->
                    scrollPositions[currentPath] = position
                    val parent = currentDirectory?.parentFile
                    if (parent != null && parent.absolutePath.startsWith(rootPath)) {
                        currentPath = parent.absolutePath
                    }
                },
                activeExtractionState = activeExtractionState,
                queuePendingCount = extractionQueueState.pendingTasks.size,
                onCancelExtraction = { mainViewModel.cancelExtraction(context) },
                onOpenQueue = {
                    context.startActivity(Intent(context, ExtractionQueueActivity::class.java))
                }
            )
        }
    }
}

@Composable
fun PermissionRequiredScreen(
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "This app needs All files access to browse files and folders on your device.",
            style = MaterialTheme.typography.bodyLarge
        )
        Button(onClick = onOpenSettings) {
            Text(text = "Grant file access")
        }
    }
}

@Composable
fun FileBrowserScreen(
    currentDirectory: File,
    entries: List<File>,
    initialScrollPosition: ScrollPosition,
    onSaveScrollPosition: (ScrollPosition) -> Unit,
    onOpenDirectory: (File, ScrollPosition) -> Unit,
    onOpenFile: (File) -> Unit,
    onShareFile: (File) -> Unit,
    onMoveToTrash: (File) -> Unit,
    onPermanentlyDelete: (File) -> Unit,
    onNavigateUp: (ScrollPosition) -> Unit,
    onRarFileClick: (File) -> Unit,
    activeExtractionState: ActiveExtractionState,
    queuePendingCount: Int,
    onCancelExtraction: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    key(currentDirectory.absolutePath) {
        val gridState = rememberLazyGridState(
            initialFirstVisibleItemIndex = initialScrollPosition.firstVisibleItemIndex,
            initialFirstVisibleItemScrollOffset = initialScrollPosition.firstVisibleItemScrollOffset
        )

        DisposableEffect(currentDirectory.absolutePath, gridState) {
            onDispose {
                onSaveScrollPosition(gridState.toScrollPosition())
            }
        }

        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Current path: ${currentDirectory.absolutePath}",
                style = MaterialTheme.typography.bodyMedium
            )
            if (activeExtractionState.isRunning) {
                ActiveExtractionCard(
                    state = activeExtractionState,
                    queuePendingCount = queuePendingCount,
                    onCancel = onCancelExtraction,
                    onOpenQueue = onOpenQueue
                )
            }
            if (currentDirectory.absolutePath != sharedStorageRoot().absolutePath) {
                Button(onClick = { onNavigateUp(gridState.toScrollPosition()) }) {
                    Text(text = "Up")
                }
            }
            if (entries.isEmpty()) {
                Text(
                    text = "No files or folders found here.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 280.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries, key = { it.absolutePath }) { file ->
                        val menuActions = buildList {
                            if (!file.isDirectory) {
                                add(FileRowMenuAction("Share", onShareFile))
                            }
                            add(FileRowMenuAction("Move to Trash", onMoveToTrash))
                            add(FileRowMenuAction("Permanently Delete", onPermanentlyDelete))
                        }
                        FileEntryRow(
                            file = file,
                            enabled = true,
                            onClick = {
                                if (file.isDirectory) {
                                    onOpenDirectory(file, gridState.toScrollPosition())
                                } else if (isArchiveFile(file)) {
                                    onRarFileClick(file)
                                } else {
                                    onOpenFile(file)
                                }
                            },
                            menuActions = menuActions
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveExtractionCard(
    state: ActiveExtractionState,
    queuePendingCount: Int,
    onCancel: () -> Unit,
    onOpenQueue: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.isCancelling) {
                            "Cancelling ${state.archiveName}..."
                        } else {
                            "Extracting ${state.archiveName} in background"
                        },
                        style = MaterialTheme.typography.bodyLarge
                    )
                    state.progress?.let { progress ->
                        Text(
                            text = "${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (!state.isCancelling) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (queuePendingCount > 0) {
                            TextButton(onClick = onOpenQueue) {
                                Text("Queue ($queuePendingCount)")
                            }
                        }
                        TextButton(onClick = onCancel) {
                            Text("Cancel")
                        }
                    }
                }
            }
            LinearProgressIndicator(
                progress = {
                    state.progress?.coerceIn(0f, 1f) ?: 0f
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileEntryRow(
    file: File,
    enabled: Boolean = true,
    onClick: () -> Unit,
    menuActions: List<FileRowMenuAction>,
    secondaryText: String? = null,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val folderItemCount = remember(file.absolutePath, file.lastModified()) {
        if (file.isDirectory) {
            file.listFiles()?.size ?: 0
        } else {
            null
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick,
                    onLongClick = { menuExpanded = true }
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FileLeadingVisual(file = file)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = file.name.ifBlank { file.absolutePath },
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = if (file.isDirectory) {
                                "$folderItemCount items"
                            } else {
                                formatFileSize(file.length())
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = formatLastModified(file.lastModified()),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (!secondaryText.isNullOrBlank()) {
                        Text(
                            text = secondaryText,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
        ) {
            menuActions.forEach { menuAction ->
                DropdownMenuItem(
                    text = { Text(menuAction.label) },
                    onClick = {
                        menuExpanded = false
                        menuAction.onClick(file)
                    }
                )
            }
        }
    }
}

@Composable
fun FileLeadingVisual(file: File, modifier: Modifier = Modifier) {
    val thumbnailBitmap by produceState<Bitmap?>(initialValue = null, key1 = file.absolutePath, key2 = file.lastModified()) {
        value = if (isImageFile(file)) {
            withContext(Dispatchers.IO) {
                loadImageThumbnail(file, 96)
            }
        } else {
            null
        }
    }

    if (file.isDirectory) {
        Icon(
            painter = painterResource(id = R.drawable.ic_folder),
            contentDescription = "Folder",
            modifier = modifier.size(48.dp),
            tint = Color.Unspecified
        )
        return
    }

    if (thumbnailBitmap != null) {
        Image(
            bitmap = thumbnailBitmap!!.asImageBitmap(),
            contentDescription = "Image thumbnail",
            modifier = modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
        )
        return
    }

    Icon(
        painter = painterResource(id = iconResForFile(file)),
        contentDescription = "File",
        modifier = modifier.size(48.dp),
        tint = Color.Unspecified
    )
}

@Composable
fun OnResume(onResume: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnResume by rememberUpdatedState(onResume)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                currentOnResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
}

private fun hasAllFilesAccessPermission(): Boolean = Environment.isExternalStorageManager()

private fun shouldRequestNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return false
    }
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) != PackageManager.PERMISSION_GRANTED
}

private fun sharedStorageRoot(): File = Environment.getExternalStorageDirectory()

private fun isArchiveFile(file: File): Boolean {
    val lowerName = file.name.lowercase(Locale.US)
    return lowerName.endsWith(".rar") ||
        lowerName.endsWith(".zip") ||
        lowerName.endsWith(".7z") ||
        lowerName.endsWith(".tar") ||
        lowerName.endsWith(".tgz") ||
        lowerName.endsWith(".tar.gz") ||
        lowerName.endsWith(".tbz2") ||
        lowerName.endsWith(".tar.bz2") ||
        lowerName.endsWith(".txz") ||
        lowerName.endsWith(".tar.xz")
}

private fun isImageFile(file: File): Boolean = file.extension.lowercase(Locale.US) in setOf(
    "jpg",
    "jpeg",
    "png",
    "gif",
    "bmp",
    "webp",
    "heic",
    "heif"
)

private fun iconResForFile(file: File): Int {
    val extension = file.extension.lowercase(Locale.US)

    return when {
        extension in setOf("rar", "zip", "7z", "tar", "gz", "bz2", "xz") -> R.drawable.ic_file_archive
        extension in setOf("mp3", "wav", "flac", "aac", "m4a", "ogg") -> R.drawable.ic_file_audio
        extension in setOf("mp4", "mkv", "avi", "mov", "wmv", "webm") -> R.drawable.ic_file_video
        extension in setOf("pdf", "doc", "docx", "txt", "rtf", "md") -> R.drawable.ic_file_document
        else -> R.drawable.ic_file_generic
    }
}

private fun loadImageThumbnail(file: File, targetSize: Int): Bitmap? {
    if (!file.exists() || !file.isFile) {
        return null
    }

    return runCatching {
        ThumbnailUtils.createImageThumbnail(file, Size(targetSize, targetSize), null)
    }.getOrNull()
}

private fun formatLastModified(lastModifiedMillis: Long): String {
    if (lastModifiedMillis <= 0L) {
        return ""
    }

    val zoneId = ZoneId.systemDefault()
    val now = Instant.now()
    val modifiedInstant = Instant.ofEpochMilli(lastModifiedMillis)
    val duration = Duration.between(modifiedInstant, now)
    if (!duration.isNegative && duration < Duration.ofDays(1)) {
        val hours = duration.toHours()
        if (hours >= 1) {
            return "$hours hours ago"
        }
        val minutes = duration.toMinutes().coerceAtLeast(1)
        return "$minutes minutes ago"
    }

    val modifiedDateTime = LocalDateTime.ofInstant(modifiedInstant, zoneId)
    val nowDateTime = LocalDateTime.ofInstant(now, zoneId)
    val formatter = if (modifiedDateTime.year == nowDateTime.year) {
        MONTH_DAY_TIME_FORMATTER
    } else {
        YEAR_MONTH_DAY_TIME_FORMATTER
    }
    return modifiedDateTime.format(formatter)
}

private fun formatFileSize(sizeInBytes: Long): String {
    if (sizeInBytes < 1024) {
        return "$sizeInBytes B"
    }

    val units = listOf("KB", "MB", "GB")
    var value = sizeInBytes.toDouble()
    var unitIndex = -1

    while (value >= 1024 && unitIndex < units.lastIndex) {
        value /= 1024
        unitIndex++
    }

    return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
}

data class ScrollPosition(
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemScrollOffset: Int = 0
)

data class FileRowMenuAction(
    val label: String,
    val onClick: (File) -> Unit
)

private fun LazyGridState.toScrollPosition(): ScrollPosition {
    return ScrollPosition(
        firstVisibleItemIndex = firstVisibleItemIndex,
        firstVisibleItemScrollOffset = firstVisibleItemScrollOffset
    )
}

private val MONTH_DAY_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M-d HH:mm")
private val YEAR_MONTH_DAY_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yy-M-d HH:mm")

class MainViewModel : ViewModel() {
    private val _extractionDialogState = MutableStateFlow(ExtractionDialogState())
    val extractionDialogState = _extractionDialogState.asStateFlow()

    private val localEvents = MutableSharedFlow<ExtractionEvent>(extraBufferCapacity = 4)
    val activeExtractionState = ExtractionRepository.state
    val extractionQueueState = ExtractionRepository.queueState
    val events: Flow<ExtractionEvent> = merge(ExtractionRepository.events, localEvents)

    fun showExtractionDialog(archivePath: String) {
        if (_extractionDialogState.value.archivePath == archivePath) {
            return
        }
        _extractionDialogState.value = ExtractionDialogState(archivePath = archivePath)
    }

    fun updateExtractionPassword(password: String) {
        _extractionDialogState.value = _extractionDialogState.value.copy(password = password)
    }

    fun dismissExtractionDialog() {
        _extractionDialogState.value = ExtractionDialogState()
    }

    fun startExtraction(context: Context) {
        val state = _extractionDialogState.value
        val archivePath = state.archivePath ?: return
        val isRunning = activeExtractionState.value.isRunning
        val queuePosition = RarExtractionService.enqueue(
            context = context.applicationContext,
            archivePath = archivePath,
            password = state.password.ifBlank { null }
        )
        if (isRunning && queuePosition > 0) {
            localEvents.tryEmit(
                ExtractionEvent.Queued(
                    archiveName = File(archivePath).name,
                    position = queuePosition
                )
            )
        }
        _extractionDialogState.value = ExtractionDialogState()
    }

    fun cancelExtraction(context: Context) {
        if (!activeExtractionState.value.isRunning) {
            return
        }
        RarExtractionService.cancel(context.applicationContext)
    }
}


private fun openAllFilesAccessSettings(context: Context) {
    val appSettingsIntent = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.parse("package:${context.packageName}")
    )
    val fallbackIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)

    try {
        context.startActivity(appSettingsIntent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(fallbackIntent)
    }
}

private fun showRedToast(context: Context, message: String) {
    val styledText = SpannableString(message).apply {
        setSpan(
            ForegroundColorSpan(AndroidColor.RED),
            0,
            length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }
    Toast.makeText(context, styledText, Toast.LENGTH_LONG).show()
}

@Preview(showBackground = true)
@Composable
fun PermissionRequiredPreview() {
    UnrarTheme {
        PermissionRequiredScreen(onOpenSettings = {})
    }
}
