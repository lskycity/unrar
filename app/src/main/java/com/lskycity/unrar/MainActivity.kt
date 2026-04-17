package com.lskycity.unrar

import android.Manifest
import android.graphics.Bitmap
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.graphics.pdf.PdfRenderer
import android.text.format.DateUtils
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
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
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.rememberModalBottomSheetState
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
    var pendingDetailFile by remember { mutableStateOf<File?>(null) }
    var pendingRenameFile by remember { mutableStateOf<File?>(null) }
    var renameNameInput by remember { mutableStateOf("") }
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
        refreshToken++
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

    pendingDetailFile?.let { target ->
        val detailSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { pendingDetailFile = null },
            sheetState = detailSheetState
        ) {
            FileDetailSheetContent(file = target)
        }
    }

    pendingRenameFile?.let { target ->
        AlertDialog(
            onDismissRequest = {
                pendingRenameFile = null
                renameNameInput = ""
            },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = renameNameInput,
                    onValueChange = { renameNameInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("New name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val newName = renameNameInput.trim()
                        if (!isValidName(newName)) {
                            Toast.makeText(context, "Invalid name.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (newName == target.name) {
                            pendingRenameFile = null
                            renameNameInput = ""
                            return@Button
                        }
                        val parent = target.parentFile
                        if (parent == null || !parent.exists()) {
                            Toast.makeText(context, "Parent folder is unavailable.", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        val destination = File(parent, newName)
                        if (destination.exists()) {
                            Toast.makeText(context, "A file/folder with this name already exists.", Toast.LENGTH_LONG).show()
                            return@Button
                        }

                        val renamed = target.renameTo(destination)
                        if (renamed) {
                            refreshToken++
                            Toast.makeText(context, "Renamed successfully.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "Failed to rename ${target.name}.", Toast.LENGTH_LONG).show()
                        }
                        pendingRenameFile = null
                        renameNameInput = ""
                    }
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                Button(
                    onClick = {
                        pendingRenameFile = null
                        renameNameInput = ""
                    }
                ) {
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
                onOpenFile = { file ->
                    val openTxtWithEditor = AppSettings.isOpenTxtWithEditorEnabled(context)
                    if (isTextFile(file) && openTxtWithEditor) {
                        context.startActivity(
                            Intent(context, TextEditorActivity::class.java).apply {
                                putExtra(TextEditorActivity.EXTRA_FILE_PATH, file.absolutePath)
                            }
                        )
                    } else {
                        openFileWithExternalApp(context, file)
                    }
                },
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
                onCreateFolder = { directory, name ->
                    val folderName = name.trim()
                    if (!isValidName(folderName)) {
                        Toast.makeText(context, "Invalid folder name.", Toast.LENGTH_SHORT).show()
                        return@FileBrowserScreen false
                    }
                    val created = File(directory, folderName).mkdir()
                    if (created) {
                        refreshToken++
                        Toast.makeText(context, "Folder created.", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Failed to create folder.", Toast.LENGTH_LONG).show()
                    }
                    created
                },
                onCreateTextFile = { directory, name ->
                    val inputName = name.trim()
                    if (!isValidName(inputName)) {
                        Toast.makeText(context, "Invalid file name.", Toast.LENGTH_SHORT).show()
                        return@FileBrowserScreen false
                    }
                    val fileName = if (inputName.contains('.')) inputName else "$inputName.txt"
                    val newFile = File(directory, fileName)
                    val created = runCatching {
                        newFile.createNewFile()
                    }.getOrDefault(false)

                    if (created) {
                        refreshToken++
                        Toast.makeText(context, "Text file created.", Toast.LENGTH_SHORT).show()
                        context.startActivity(
                            Intent(context, TextEditorActivity::class.java).apply {
                                putExtra(TextEditorActivity.EXTRA_FILE_PATH, newFile.absolutePath)
                            }
                        )
                    } else {
                        Toast.makeText(
                            context,
                            if (newFile.exists()) "File already exists." else "Failed to create file.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    created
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
    onCreateFolder: (directory: File, name: String) -> Boolean,
    onCreateTextFile: (directory: File, name: String) -> Boolean,
    onPermanentlyDelete: (File) -> Unit,
    onViewDetail: (File) -> Unit,
    onRename: (File) -> Unit,
    onNavigateUp: (ScrollPosition) -> Unit,
    onRarFileClick: (File) -> Unit,
    activeExtractionState: ActiveExtractionState,
    queuePendingCount: Int,
    onCancelExtraction: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    var createMenuExpanded by remember { mutableStateOf(false) }
    var createRequest by remember { mutableStateOf<CreateRequestType?>(null) }
    var createNameInput by remember { mutableStateOf("") }

    key(currentDirectory.absolutePath) {
        val gridState = rememberLazyStaggeredGridState(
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
            createRequest?.let { requestType ->
                AlertDialog(
                    onDismissRequest = {
                        createRequest = null
                        createNameInput = ""
                    },
                    title = {
                        Text(
                            text = if (requestType == CreateRequestType.FOLDER) {
                                "Create Folder"
                            } else {
                                "Create Text File"
                            }
                        )
                    },
                    text = {
                        OutlinedTextField(
                            value = createNameInput,
                            onValueChange = { createNameInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Name") },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val ok = when (requestType) {
                                    CreateRequestType.FOLDER -> onCreateFolder(currentDirectory, createNameInput)
                                    CreateRequestType.TEXT_FILE -> onCreateTextFile(currentDirectory, createNameInput)
                                }
                                if (ok) {
                                    createRequest = null
                                    createNameInput = ""
                                }
                            }
                        ) {
                            Text("Create")
                        }
                    },
                    dismissButton = {
                        Button(
                            onClick = {
                                createRequest = null
                                createNameInput = ""
                            }
                        ) {
                            Text("Cancel")
                        }
                    }
                )
            }
            if (activeExtractionState.isRunning) {
                ActiveExtractionCard(
                    state = activeExtractionState,
                    queuePendingCount = queuePendingCount,
                    onCancel = onCancelExtraction,
                    onOpenQueue = onOpenQueue
                )
            }
            if (currentDirectory.absolutePath != sharedStorageRoot().absolutePath) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Button(onClick = { onNavigateUp(gridState.toScrollPosition()) }) {
                        Text(text = "Up")
                    }
                    Box {
                        IconButton(onClick = { createMenuExpanded = true }) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_add),
                                contentDescription = "Create"
                            )
                        }
                        DropdownMenu(
                            expanded = createMenuExpanded,
                            onDismissRequest = { createMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Create Folder") },
                                onClick = {
                                    createMenuExpanded = false
                                    createRequest = CreateRequestType.FOLDER
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Create Text File") },
                                onClick = {
                                    createMenuExpanded = false
                                    createRequest = CreateRequestType.TEXT_FILE
                                }
                            )
                        }
                    }
                }
            }
            if (entries.isEmpty()) {
                Text(
                    text = "No files or folders found here.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Adaptive(minSize = 360.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    verticalItemSpacing = 6.dp,
                    horizontalArrangement = spacedBy(6.dp),
                ) {
                    items(entries, key = { it.absolutePath }) { file ->
                        val menuActions = buildList {
                            add(FileRowMenuAction("Detail", onViewDetail))
                            add(FileRowMenuAction("Rename", onRename))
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
private fun FileDetailSheetContent(file: File) {
    val details by produceState<FileDetailInfo?>(initialValue = null, key1 = file.absolutePath, key2 = file.lastModified()) {
        value = withContext(Dispatchers.IO) {
            createFileDetailInfo(file)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Detail",
            style = MaterialTheme.typography.titleMedium
        )
        if (details == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Loading...")
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DetailTypeVisual(file = file, modifier = Modifier.size(128.dp))
            }
            DetailRow(label = "Name", value = details!!.name)
            DetailRow(label = "Type", value = details!!.typeText)
            if (!file.isDirectory) {
                DetailRow(label = "Size", value = details!!.sizeText)
            }
            DetailRow(label = "Last Modified", value = details!!.lastModifiedText)
            DetailRow(label = "Path", value = details!!.path)
            details!!.childCountText?.let { childCount ->
                DetailRow(label = "Child Count", value = childCount)
            }
            details!!.resolutionText?.let { resolution ->
                DetailRow(label = "Resolution", value = resolution)
            }
        }
    }
}

@Composable
private fun DetailTypeVisual(file: File, modifier: Modifier = Modifier) {
    val thumbnailBitmap by produceState<Bitmap?>(initialValue = null, key1 = file.absolutePath, key2 = file.lastModified()) {
        value = withContext(Dispatchers.IO) {
            when {
                isImageFile(file) -> loadImageThumbnail(file, 256)
                isVideoFile(file) -> loadVideoThumbnail(file, 256)
                isPdfFile(file) -> loadPdfThumbnail(file, 256)
                else -> null
            }
        }
    }

    if (thumbnailBitmap != null) {
        Image(
            bitmap = thumbnailBitmap!!.asImageBitmap(),
            contentDescription = "Type thumbnail",
            modifier = modifier.clip(RoundedCornerShape(8.dp))
        )
    } else if (file.isDirectory) {
        Icon(
            painter = painterResource(id = R.drawable.ic_folder),
            contentDescription = "Folder",
            modifier = modifier,
            tint = Color.Unspecified
        )
    } else {
        Icon(
            painter = painterResource(id = iconResForFile(file)),
            contentDescription = "File type",
            modifier = modifier,
            tint = Color.Unspecified
        )
    }

}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium
        )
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
    val context = LocalContext.current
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
                            text = formatLastModified(context, file.lastModified()),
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

private fun isVideoFile(file: File): Boolean = file.extension.lowercase(Locale.US) in setOf(
    "mp4",
    "mkv",
    "avi",
    "mov",
    "wmv",
    "webm",
    "3gp",
    "m4v"
)

private fun isPdfFile(file: File): Boolean = file.extension.equals("pdf", ignoreCase = true)
private fun isTextFile(file: File): Boolean = file.extension.equals("txt", ignoreCase = true)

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

private fun formatLastModified(context: Context, lastModifiedMillis: Long): String {
    if (lastModifiedMillis <= 0L) {
        return ""
    }
    val now = System.currentTimeMillis()
    if (now >= lastModifiedMillis && now - lastModifiedMillis < DateUtils.DAY_IN_MILLIS) {
        return DateUtils.getRelativeTimeSpanString(
            lastModifiedMillis,
            now,
            DateUtils.MINUTE_IN_MILLIS
        ).toString()
    }
    return DateUtils.formatDateTime(
        context,
        lastModifiedMillis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
    )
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

private fun isValidName(name: String): Boolean {
    if (name.isBlank()) {
        return false
    }
    val invalidChars = setOf('/', '\\')
    return name.none { it in invalidChars }
}

data class ScrollPosition(
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemScrollOffset: Int = 0
)

data class FileRowMenuAction(
    val label: String,
    val onClick: (File) -> Unit
)

private enum class CreateRequestType {
    FOLDER,
    TEXT_FILE
}

private fun LazyStaggeredGridState.toScrollPosition(): ScrollPosition {
    return ScrollPosition(
        firstVisibleItemIndex = firstVisibleItemIndex,
        firstVisibleItemScrollOffset = firstVisibleItemScrollOffset
    )
}

private val FILE_DETAIL_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private data class FileDetailInfo(
    val typeText: String,
    val name: String,
    val sizeText: String,
    val lastModifiedText: String,
    val path: String,
    val childCountText: String? = null,
    val resolutionText: String? = null
)

private fun createFileDetailInfo(file: File): FileDetailInfo {
    val sizeText = if (file.isDirectory) {
        "--"
    } else {
        formatFileSize(file.length())
    }
    val childCountText = if (file.isDirectory) {
        "${file.listFiles()?.size ?: 0}"
    } else {
        null
    }
    val resolutionText = when {
        isImageFile(file) -> loadImageResolution(file)
        isVideoFile(file) -> loadVideoResolution(file)
        else -> null
    }

    return FileDetailInfo(
        typeText = resolveFileTypeText(file),
        name = file.name.ifBlank { file.absolutePath },
        sizeText = sizeText,
        lastModifiedText = formatAbsoluteDateTime(file.lastModified()),
        path = file.absolutePath,
        childCountText = childCountText,
        resolutionText = resolutionText
    )
}

private fun resolveFileTypeText(file: File): String {
    if (file.isDirectory) {
        return "Folder"
    }
    return when {
        isImageFile(file) -> "Image"
        isVideoFile(file) -> "Video"
        isPdfFile(file) -> "PDF"
        isArchiveFile(file) -> "Archive"
        else -> "File"
    }
}

private fun formatAbsoluteDateTime(lastModifiedMillis: Long): String {
    if (lastModifiedMillis <= 0L) {
        return "--"
    }
    val dateTime = LocalDateTime.ofInstant(
        Instant.ofEpochMilli(lastModifiedMillis),
        ZoneId.systemDefault()
    )
    return dateTime.format(FILE_DETAIL_TIME_FORMATTER)
}

private fun loadImageResolution(file: File): String? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    val options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
    }
    BitmapFactory.decodeFile(file.absolutePath, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) {
        return null
    }
    return "${options.outWidth} x ${options.outHeight}"
}

private fun loadVideoResolution(file: File): String? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    return runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            if (width != null && height != null && width > 0 && height > 0) {
                "$width x $height"
            } else {
                null
            }
        } finally {
            retriever.release()
        }
    }.getOrNull()
}

private fun loadVideoThumbnail(file: File, targetSize: Int): Bitmap? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    return runCatching {
        ThumbnailUtils.createVideoThumbnail(file, Size(targetSize, targetSize), null)
    }.getOrNull()
}

private fun loadPdfThumbnail(file: File, targetSize: Int): Bitmap? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    return runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                if (renderer.pageCount <= 0) {
                    return@use null
                }
                renderer.openPage(0).use { page ->
                    val pageWidth = page.width.coerceAtLeast(1)
                    val pageHeight = page.height.coerceAtLeast(1)
                    val scale = targetSize.toFloat() / maxOf(pageWidth, pageHeight).toFloat()
                    val bitmapWidth = (pageWidth * scale).toInt().coerceAtLeast(1)
                    val bitmapHeight = (pageHeight * scale).toInt().coerceAtLeast(1)
                    Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888).also { bitmap ->
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }.getOrNull()
}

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
