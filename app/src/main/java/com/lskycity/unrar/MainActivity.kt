package com.lskycity.unrar

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val openDirectoryRequests = MutableStateFlow<Pair<Long, String?>>(0L to null)
    private val storageVolumeRequests = MutableStateFlow(0L)
    private val storageVolumeCallback = object : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) {
            storageVolumeRequests.value = System.nanoTime()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ExtractionRepository.loadHistory(applicationContext)
        updateOpenDirectoryRequest(intent)
        applyKeepScreenOnPreference()
        enableEdgeToEdge()
        setContent {
            UnrarTheme {
                val openDirectoryRequest by openDirectoryRequests.collectAsState()
                val storageVolumeRequest by storageVolumeRequests.collectAsState()
                MainScreen(
                    openDirectoryRequestId = openDirectoryRequest.first,
                    openDirectoryPath = openDirectoryRequest.second,
                    storageVolumeRequestId = storageVolumeRequest
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateOpenDirectoryRequest(intent)
    }

    override fun onResume() {
        super.onResume()
        applyKeepScreenOnPreference()
    }

    override fun onStart() {
        super.onStart()
        getSystemService(StorageManager::class.java)
            .registerStorageVolumeCallback(mainExecutor, storageVolumeCallback)
    }

    override fun onStop() {
        getSystemService(StorageManager::class.java)
            .unregisterStorageVolumeCallback(storageVolumeCallback)
        super.onStop()
    }

    private fun updateOpenDirectoryRequest(intent: Intent?) {
        val path = intent
            ?.getStringExtra(EXTRA_OPEN_DIRECTORY_PATH)
            ?.takeIf { it.isNotBlank() }
            ?: return
        openDirectoryRequests.value = System.nanoTime() to path
    }

    companion object {
        const val EXTRA_OPEN_DIRECTORY_PATH: String = "extra_open_directory_path"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    openDirectoryRequestId: Long = 0L,
    openDirectoryPath: String? = null,
    storageVolumeRequestId: Long = 0L
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainViewModel: MainViewModel = viewModel()
    val rootPath = remember { sharedStorageRoot().absolutePath }
    var hasAllFilesAccess by remember { mutableStateOf(hasAllFilesAccessPermission()) }
    var storageRoots by remember { mutableStateOf(availableFileStorageRoots(context)) }
    var currentPath by rememberSaveable { mutableStateOf(rootPath) }
    var refreshToken by remember { mutableStateOf(0) }
    var pendingPermanentDelete by remember { mutableStateOf<File?>(null) }
    var pendingBatchDelete by remember { mutableStateOf<List<File>?>(null) }
    var pendingZipFiles by remember { mutableStateOf<List<File>?>(null) }
    var zipNameInput by remember { mutableStateOf("Archive.zip") }
    var isBatchActionRunning by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf(emptySet<String>()) }
    var selectionActionMenuExpanded by remember { mutableStateOf(false) }
    var pendingDetailFile by remember { mutableStateOf<File?>(null) }
    var pendingRenameFile by remember { mutableStateOf<File?>(null) }
    var pendingFileTransfer by remember { mutableStateOf<FileTransferRequest?>(null) }
    var folderPickerPath by remember { mutableStateOf<String?>(null) }
    var isPerformingFileTransfer by remember { mutableStateOf(false) }
    var fileTransferJob by remember { mutableStateOf<Job?>(null) }
    var pendingAudioPlayerFile by remember { mutableStateOf<File?>(null) }
    var imageViewerPath by rememberSaveable { mutableStateOf<String?>(null) }
    var renameNameInput by remember { mutableStateOf("") }
    var showHiddenItems by remember { mutableStateOf(AppSettings.isShowHiddenItemsEnabled(context)) }
    var isUpdatingHiddenItem by remember { mutableStateOf(false) }
    val scrollPositions = remember { mutableMapOf<String, ScrollPosition>() }
    val extractionDialogState by mainViewModel.extractionDialogState.collectAsState()
    val activeExtractionState by mainViewModel.activeExtractionState.collectAsState()
    val extractionQueueState by mainViewModel.extractionQueueState.collectAsState()
    val extractionResults by ExtractionRepository.taskResults.collectAsState()
    val resultBannerDismissed by ExtractionRepository.isResultBannerDismissed.collectAsState()
    val selectedStorageRoot = remember(storageRoots, currentPath) {
        val currentDirectory = File(currentPath)
        storageRoots.firstOrNull { currentDirectory.isWithinDirectory(it.directory) }
            ?: storageRoots.first()
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (shouldRequestNotificationPermission(context)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(openDirectoryRequestId, openDirectoryPath, hasAllFilesAccess) {
        val requestedPath = openDirectoryPath ?: return@LaunchedEffect
        if (!hasAllFilesAccess) {
            return@LaunchedEffect
        }

        val requestedDirectory = File(requestedPath)
        val isInsideKnownStorage = storageRoots.any { requestedDirectory.isWithinDirectory(it.directory) }
        if (requestedDirectory.isDirectory && isInsideKnownStorage) {
            currentPath = requestedDirectory.absolutePath
        }
    }

    LaunchedEffect(currentPath) {
        selectionMode = false
        selectedPaths = emptySet()
        selectionActionMenuExpanded = false
    }

    LaunchedEffect(storageVolumeRequestId) {
        val previousPath = currentPath
        storageRoots = availableFileStorageRoots(context)
        if (storageRoots.none { File(previousPath).isWithinDirectory(it.directory) }) {
            currentPath = rootPath
            imageViewerPath = null
            if (previousPath != rootPath) {
                Toast.makeText(context, "USB storage was removed.", Toast.LENGTH_SHORT).show()
            }
        }
        refreshToken++
    }

    OnResume {
        hasAllFilesAccess = hasAllFilesAccessPermission()
        val refreshedStorageRoots = availableFileStorageRoots(context)
        storageRoots = refreshedStorageRoots
        showHiddenItems = AppSettings.isShowHiddenItemsEnabled(context)
        refreshToken++
        (context as? ComponentActivity)?.applyKeepScreenOnPreference()
        if (!File(currentPath).exists() || refreshedStorageRoots.none {
                File(currentPath).isWithinDirectory(it.directory)
            }) {
            currentPath = rootPath
            imageViewerPath = null
        }
    }

    val canNavigateUp = hasAllFilesAccess &&
        currentPath != selectedStorageRoot.directory.absolutePath

    BackHandler(enabled = folderPickerPath != null) {
        val pickerRoot = pendingFileTransfer?.root?.directory
        val parent = File(folderPickerPath!!).parentFile
        if (parent != null && pickerRoot != null && parent.isWithinDirectory(pickerRoot)) {
            folderPickerPath = parent.absolutePath
        } else {
            folderPickerPath = null
            pendingFileTransfer = null
        }
    }

    BackHandler(enabled = selectionMode && folderPickerPath == null) {
        selectionMode = false
        selectedPaths = emptySet()
        selectionActionMenuExpanded = false
    }

    BackHandler(enabled = !selectionMode && folderPickerPath == null && canNavigateUp && imageViewerPath == null) {
        scrollPositions[currentPath] = ScrollPosition(
            firstVisibleItemIndex = scrollPositions[currentPath]?.firstVisibleItemIndex ?: 0,
            firstVisibleItemScrollOffset = scrollPositions[currentPath]?.firstVisibleItemScrollOffset ?: 0
        )
        val parent = File(currentPath).parentFile
        if (parent != null && parent.isWithinDirectory(selectedStorageRoot.directory)) {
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
                ?.sortedWith(Comparator { first, second ->
                    val directoryComparison = (!first.isDirectory).compareTo(!second.isDirectory)
                    if (directoryComparison != 0) {
                        directoryComparison
                    } else {
                        compareNaturalFileNames(first.name, second.name)
                    }
                })
                .orEmpty()
        }
    }
    val selectedFiles = remember(entries, selectedPaths) {
        entries.filter { it.absolutePath in selectedPaths }
    }
    val selectedArchives = remember(selectedFiles) {
        selectedFiles.filter(::isArchiveFile)
    }
    val imagePathsInCurrentFolder = remember(entries) {
        entries.filter { it.isFile && isImageFile(it) }.map { it.absolutePath }
    }

    LaunchedEffect(mainViewModel, context) {
        mainViewModel.events.collect { event ->
            when (event) {
                is ExtractionEvent.Completed -> {
                    refreshToken++
                    Toast.makeText(
                        context,
                        event.message ?: "Extracted to ${event.outputFolderName}",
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

    extractionDialogState.archivePaths.takeIf { it.isNotEmpty() }?.let { archivePaths ->
        ExtractionPasswordDialog(
            archivePaths = archivePaths,
            password = extractionDialogState.password,
            deleteArchiveOnFinish = extractionDialogState.deleteArchiveOnFinish,
            recentPasswords = remember {
                RecentPasswordStore.getRecentPasswords(context)
            },
            onPasswordChange = mainViewModel::updateExtractionPassword,
            onDeleteArchiveOnFinishChange = mainViewModel::updateDeleteArchiveOnFinish,
            onRecentPasswordClick = mainViewModel::updateExtractionPassword,
            onConfirm = { mainViewModel.startExtraction(context) },
            onDismiss = mainViewModel::dismissExtractionDialog
        )
    }

    pendingBatchDelete?.let { files ->
        BatchDeleteDialog(
            itemCount = files.size,
            canMoveToTrash = selectedStorageRoot.isPrimary,
            isBusy = isBatchActionRunning,
            onMoveToTrash = {
                if (!isBatchActionRunning) {
                    scope.launch {
                        isBatchActionRunning = true
                        try {
                            deleteFilesWithToast(
                                context = context,
                                files = files,
                                permanently = false,
                                storageRoots = storageRoots.map { it.directory }
                            ) { if (it > 0) refreshToken++ }
                        } finally {
                            isBatchActionRunning = false
                            pendingBatchDelete = null
                            selectionMode = false
                            selectedPaths = emptySet()
                        }
                    }
                }
            },
            onDeletePermanently = {
                if (!isBatchActionRunning) {
                    scope.launch {
                        isBatchActionRunning = true
                        try {
                            deleteFilesWithToast(
                                context = context,
                                files = files,
                                permanently = true,
                                storageRoots = storageRoots.map { it.directory }
                            ) { if (it > 0) refreshToken++ }
                        } finally {
                            isBatchActionRunning = false
                            pendingBatchDelete = null
                            selectionMode = false
                            selectedPaths = emptySet()
                        }
                    }
                }
            },
            onDismiss = { pendingBatchDelete = null }
        )
    }

    pendingZipFiles?.let { files ->
        CreateZipDialog(
            name = zipNameInput,
            onNameChange = { zipNameInput = it },
            isBusy = isBatchActionRunning,
            onCreate = {
                if (!isBatchActionRunning) {
                    scope.launch {
                        isBatchActionRunning = true
                        try {
                            val succeeded = compressFilesToZipWithToast(
                                context = context,
                                files = files,
                                currentDirectory = File(currentPath),
                                nameInput = zipNameInput,
                                storageRoots = storageRoots.map { it.directory }
                            ) { refreshToken++ }
                            if (succeeded) pendingZipFiles = null
                        } finally {
                            isBatchActionRunning = false
                        }
                    }
                }
            },
            onDismiss = {
                if (!isBatchActionRunning) {
                    pendingZipFiles = null
                    zipNameInput = "Archive.zip"
                }
            }
        )
    }

    pendingPermanentDelete?.let { target ->
        PermanentDeleteDialog(
            target = target,
            onConfirm = {
                pendingPermanentDelete = null
                scope.launch {
                    deleteItemPermanentlyWithToast(context, target) {
                        refreshToken++
                    }
                }
            },
            onDismiss = { pendingPermanentDelete = null }
        )
    }

    pendingDetailFile?.let { target ->
        FileDetailBottomSheet(
            file = target,
            onDismiss = { pendingDetailFile = null }
        )
    }

    pendingRenameFile?.let { target ->
        RenameItemDialog(
            value = renameNameInput,
            onValueChange = { renameNameInput = it },
            onConfirm = {
                val renamedOrUnchanged = renameItemWithToast(
                    context = context,
                    target = target,
                    newNameInput = renameNameInput
                ) {
                    refreshToken++
                }
                if (renamedOrUnchanged) {
                    pendingRenameFile = null
                    renameNameInput = ""
                }
            },
            onDismiss = {
                pendingRenameFile = null
                renameNameInput = ""
            }
        )
    }

    pendingAudioPlayerFile?.let { target ->
        AudioPlayerBottomSheet(
            file = target,
            onDismiss = { pendingAudioPlayerFile = null }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        if (selectionMode) {
                            ActionTooltipIconButton(
                                label = "Exit selection mode",
                                iconRes = R.drawable.ic_close,
                                onClick = {
                                    selectionMode = false
                                    selectedPaths = emptySet()
                                    selectionActionMenuExpanded = false
                                }
                            )
                        }
                    },
                    title = {
                        Text(
                            text = if (selectionMode) {
                                "${selectedFiles.size} selected"
                            } else if (hasAllFilesAccess) {
                                "Files"
                            } else {
                                "Permission Required"
                            }
                        )
                    },
                    actions = {
                        if (selectionMode) {
                            if (selectedFiles.isNotEmpty()) {
                                ActionTooltipIconButton(
                                    label = "Move",
                                    iconRes = R.drawable.ic_move,
                                    onClick = {
                                        pendingFileTransfer = FileTransferRequest(
                                            sources = selectedFiles,
                                            operation = FileTransferOperation.MOVE,
                                            root = selectedStorageRoot
                                        )
                                        folderPickerPath = currentPath
                                        selectionMode = false
                                        selectedPaths = emptySet()
                                    }
                                )
                                ActionTooltipIconButton(
                                    label = "Compress",
                                    iconRes = R.drawable.ic_file_archive,
                                    onClick = {
                                        pendingZipFiles = selectedFiles
                                        zipNameInput = "Archive.zip"
                                        selectionMode = false
                                        selectedPaths = emptySet()
                                    }
                                )
                                ActionTooltipIconButton(
                                    label = "Delete",
                                    iconRes = R.drawable.ic_trash,
                                    onClick = { pendingBatchDelete = selectedFiles }
                                )
                            }
                            Box {
                                ActionTooltipIconButton(
                                    label = "More selection actions",
                                    iconRes = R.drawable.ic_more_vert,
                                    onClick = { selectionActionMenuExpanded = true }
                                )
                                DropdownMenu(
                                    expanded = selectionActionMenuExpanded,
                                    onDismissRequest = { selectionActionMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        enabled = entries.isNotEmpty(),
                                        text = {
                                            Text(
                                                if (selectedFiles.size == entries.size) {
                                                    "Deselect all"
                                                } else {
                                                    "Select all"
                                                }
                                            )
                                        },
                                        onClick = {
                                            selectedPaths = if (selectedFiles.size == entries.size) {
                                                emptySet()
                                            } else {
                                                entries.mapTo(mutableSetOf<String>()) { it.absolutePath }
                                            }
                                            selectionActionMenuExpanded = false
                                        }
                                    )
                                    if (selectedArchives.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("Extract ${selectedArchives.size} archive(s)") },
                                            onClick = {
                                                val queuedPaths = extractionQueueState.pendingTasks
                                                    .mapTo(mutableSetOf()) { it.archivePath }
                                                val activePath = extractionQueueState.activeTask?.archivePath
                                                val notAlreadyQueued = selectedArchives.filterNot {
                                                    it.absolutePath == activePath || it.absolutePath in queuedPaths
                                                }
                                                if (notAlreadyQueued.isNotEmpty()) {
                                                    mainViewModel.showExtractionDialog(
                                                        notAlreadyQueued.map { it.absolutePath }
                                                    )
                                                }
                                                if (notAlreadyQueued.size < selectedArchives.size) {
                                                    Toast.makeText(
                                                        context,
                                                        "Already extracting or queued archives were skipped.",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                                selectionMode = false
                                                selectedPaths = emptySet()
                                                selectionActionMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        } else {
                            ActionTooltipIconButton(
                                label = "Trash",
                                iconRes = R.drawable.ic_trash,
                                onClick = {
                                    context.startActivity(Intent(context, TrashActivity::class.java))
                                }
                            )
                            ActionTooltipIconButton(
                                label = "Settings",
                                iconRes = R.drawable.ic_settings,
                                onClick = {
                                    context.startActivity(Intent(context, SettingsActivity::class.java))
                                }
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
            } else if (folderPickerPath != null && pendingFileTransfer != null) {
                val request = pendingFileTransfer!!
                val pickerDirectory = File(folderPickerPath!!)
                val folders = remember(folderPickerPath, refreshToken, showHiddenItems) {
                    runCatching {
                        pickerDirectory.listFiles()
                            ?.filter { it.isDirectory && (showHiddenItems || !it.isHidden) }
                            ?.sortedWith(Comparator { first, second ->
                                compareNaturalFileNames(first.name, second.name)
                            })
                            .orEmpty()
                    }.getOrDefault(emptyList())
                }
                DirectoryPickerScreen(
                    modifier = Modifier.padding(innerPadding),
                    title = if (request.operation == FileTransferOperation.MOVE) {
                        if (request.sources.size == 1) "Move ${request.sources.single().name}"
                        else "Move ${request.sources.size} items"
                    } else {
                        if (request.sources.size == 1) "Copy ${request.sources.single().name}"
                        else "Copy ${request.sources.size} items"
                    },
                    currentDirectory = pickerDirectory,
                    rootPath = request.root.directory.absolutePath,
                    folders = folders,
                    isBusy = isPerformingFileTransfer,
                    onNavigateUp = {
                        val parent = pickerDirectory.parentFile
                        if (parent != null && parent.isWithinDirectory(request.root.directory)) {
                            folderPickerPath = parent.absolutePath
                        }
                    },
                    onOpenFolder = { folder ->
                        if (!isPerformingFileTransfer) folderPickerPath = folder.absolutePath
                    },
                    onChooseCurrentFolder = {
                        if (!isPerformingFileTransfer) {
                            val job = scope.launch(start = CoroutineStart.LAZY) {
                                isPerformingFileTransfer = true
                                try {
                                    transferItemsWithToast(
                                        context = context,
                                        sources = request.sources,
                                        destinationDirectory = pickerDirectory,
                                        operation = request.operation,
                                        storageRoots = storageRoots.map { it.directory }
                                    ) {
                                        refreshToken++
                                    }
                                    folderPickerPath = null
                                    pendingFileTransfer = null
                                } catch (_: CancellationException) {
                                    refreshToken++
                                    Toast.makeText(
                                        context,
                                        "Transfer cancelled. Items already transferred remain in the destination.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    folderPickerPath = null
                                    pendingFileTransfer = null
                                } finally {
                                    isPerformingFileTransfer = false
                                    fileTransferJob = null
                                }
                            }
                            fileTransferJob = job
                            job.start()
                        }
                    },
                    storageRoots = storageRoots,
                    selectedStorageRoot = request.root,
                    onSelectStorageRoot = { root ->
                        pendingFileTransfer = request.copy(root = root)
                        folderPickerPath = root.directory.absolutePath
                    },
                    onCancel = {
                        val job = fileTransferJob
                        if (job?.isActive == true) {
                            job.cancel()
                        } else {
                            folderPickerPath = null
                            pendingFileTransfer = null
                        }
                    }
                )
            } else {
                FileBrowserScreen(
                    modifier = Modifier.padding(innerPadding),
                    currentDirectory = currentDirectory ?: File(rootPath),
                    entries = entries,
                    storageRoots = storageRoots,
                    selectedStorageRoot = selectedStorageRoot,
                    initialScrollPosition = scrollPositions[currentPath] ?: ScrollPosition(),
                    onSaveScrollPosition = { position ->
                        scrollPositions[currentPath] = position
                    },
                    onOpenDirectory = { directory, position ->
                        scrollPositions[currentPath] = position
                        currentPath = directory.absolutePath
                    },
                    onSelectStorageRoot = { root ->
                        scrollPositions[currentPath] = scrollPositions[currentPath] ?: ScrollPosition()
                        currentPath = root.directory.absolutePath
                        refreshToken++
                    },
                    onOpenFile = { file ->
                        if (isImageFile(file)) {
                            if (file.absolutePath in imagePathsInCurrentFolder) {
                                imageViewerPath = file.absolutePath
                            }
                            return@FileBrowserScreen
                        }
                        if (isAudioPlayableFile(file)) {
                            pendingAudioPlayerFile = file
                            return@FileBrowserScreen
                        }
                        val openTxtWithEditor = AppSettings.isOpenTxtWithEditorEnabled(context)
                        if (isTextLikeFile(file) && openTxtWithEditor) {
                            context.startActivity(
                                Intent(context, TextEditorActivity::class.java).apply {
                                    putExtra(TextEditorActivity.EXTRA_FILE_PATH, file.absolutePath)
                                }
                            )
                        } else {
                            openFileInAppOrExternal(context, file)
                        }
                    },
                    onShareFile = { file -> shareFile(context, file) },
                    selectionMode = selectionMode,
                    selectedPaths = selectedPaths,
                    onSelectionModeChange = { enabled ->
                        selectionMode = enabled
                        if (!enabled) selectedPaths = emptySet()
                    },
                    onToggleSelected = { file ->
                        selectedPaths = if (file.absolutePath in selectedPaths) {
                            selectedPaths - file.absolutePath
                        } else {
                            selectedPaths + file.absolutePath
                        }
                    },
                    onMove = { file ->
                        pendingFileTransfer = FileTransferRequest(
                            sources = listOf(file),
                            operation = FileTransferOperation.MOVE,
                            root = selectedStorageRoot
                        )
                        folderPickerPath = currentPath
                    },
                    onCopy = { file ->
                        pendingFileTransfer = FileTransferRequest(
                            sources = listOf(file),
                            operation = FileTransferOperation.COPY,
                            root = selectedStorageRoot
                        )
                        folderPickerPath = currentPath
                    },
                    onMoveToTrash = { file ->
                        scope.launch {
                            moveItemToTrashWithToast(context, file) {
                                refreshToken++
                            }
                        }
                    },
                    onCreateFolder = { directory, name ->
                        createFolderWithToast(context, directory, name) {
                            refreshToken++
                        }
                    },
                    onCreateTextFile = { directory, name ->
                        createTextFileWithToast(context, directory, name) {
                            refreshToken++
                        }
                    },
                    onPermanentlyDelete = { file ->
                        pendingPermanentDelete = file
                    },
                    onViewDetail = { file ->
                        pendingDetailFile = file
                    },
                    onRename = { file ->
                        pendingRenameFile = file
                        renameNameInput = file.name
                    },
                    onToggleHidden = { file ->
                        if (!isUpdatingHiddenItem) {
                            isUpdatingHiddenItem = true
                            scope.launch {
                                try {
                                    setItemHiddenWithToast(
                                        context = context,
                                        target = file,
                                        hidden = !file.name.startsWith('.')
                                    ) {
                                        refreshToken++
                                    }
                                } finally {
                                    isUpdatingHiddenItem = false
                                }
                            }
                        }
                    },
                    onRarFileClick = { file ->
                        handleArchiveClick(context, file, extractionQueueState, mainViewModel::showExtractionDialog)
                    },
                    onNavigateUp = { position ->
                        scrollPositions[currentPath] = position
                        val parent = currentDirectory?.parentFile
                        if (parent != null && parent.isWithinDirectory(selectedStorageRoot.directory)) {
                            currentPath = parent.absolutePath
                        }
                    },
                    activeExtractionState = activeExtractionState,
                    queuePendingCount = extractionQueueState.pendingTasks.size,
                    queueResultCount = if (resultBannerDismissed) 0 else extractionResults.size,
                    queueFailedCount = extractionResults.count { !it.succeeded },
                    onDismissResultsBanner = {
                        ExtractionRepository.dismissResultBanner(context.applicationContext)
                    },
                    onCancelExtraction = { mainViewModel.cancelExtraction(context) },
                    onOpenQueue = {
                        context.startActivity(Intent(context, ExtractionQueueActivity::class.java))
                    }
                )
            }
        }

        imageViewerPath?.let { currentImagePath ->
            if (imagePathsInCurrentFolder.isNotEmpty()) {
                ImageViewerScreen(
                    imagePaths = imagePathsInCurrentFolder,
                    initialIndex = imagePathsInCurrentFolder.indexOf(currentImagePath).coerceAtLeast(0),
                    onClose = { imageViewerPath = null },
                    onCurrentImageChanged = { imageViewerPath = it },
                    onViewDetails = { file -> pendingDetailFile = file },
                    onOpenWith = { file -> openFileWithExternalApp(context, file) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionTooltipIconButton(
    label: String,
    iconRes: Int,
    onClick: () -> Unit
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        IconButton(onClick = onClick) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label
            )
        }
    }
}

class MainViewModel : ViewModel() {
    private val _extractionDialogState = MutableStateFlow(ExtractionDialogState())
    val extractionDialogState = _extractionDialogState.asStateFlow()

    private val localEvents = MutableSharedFlow<ExtractionEvent>(extraBufferCapacity = 4)
    val activeExtractionState = ExtractionRepository.state
    val extractionQueueState = ExtractionRepository.queueState
    val events: Flow<ExtractionEvent> = merge(ExtractionRepository.events, localEvents)

    fun showExtractionDialog(archivePath: String) = showExtractionDialog(listOf(archivePath))

    fun showExtractionDialog(archivePaths: List<String>) {
        val distinctPaths = archivePaths.distinct()
        if (distinctPaths.isEmpty()) return
        if (_extractionDialogState.value.archivePaths == distinctPaths) {
            return
        }
        _extractionDialogState.value = ExtractionDialogState(archivePaths = distinctPaths)
    }

    fun updateExtractionPassword(password: String) {
        _extractionDialogState.value = _extractionDialogState.value.copy(password = password)
    }

    fun updateDeleteArchiveOnFinish(delete: Boolean) {
        _extractionDialogState.value = _extractionDialogState.value.copy(
            deleteArchiveOnFinish = delete
        )
    }

    fun dismissExtractionDialog() {
        _extractionDialogState.value = ExtractionDialogState()
    }

    fun startExtraction(context: Context) {
        val state = _extractionDialogState.value
        if (state.archivePaths.isEmpty()) return
        state.archivePaths.forEachIndexed { index, archivePath ->
            val isRunning = activeExtractionState.value.isRunning
            val queuePosition = RarExtractionService.enqueue(
                context = context.applicationContext,
                archivePath = archivePath,
                password = state.password.ifBlank { null },
                deleteArchiveOnFinish = state.deleteArchiveOnFinish
            )
            if ((isRunning || index > 0) && queuePosition > 0) {
                localEvents.tryEmit(
                    ExtractionEvent.Queued(
                        archiveName = File(archivePath).name,
                        position = queuePosition
                    )
                )
            }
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
