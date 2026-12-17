package com.lskycity.unrar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File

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
    storageRoots: List<FileStorageRoot>,
    selectedStorageRoot: FileStorageRoot,
    initialScrollPosition: ScrollPosition,
    onSaveScrollPosition: (ScrollPosition) -> Unit,
    onOpenDirectory: (File, ScrollPosition) -> Unit,
    onSelectStorageRoot: (FileStorageRoot) -> Unit,
    onOpenFile: (File) -> Unit,
    onShareFile: (File) -> Unit,
    onMove: (File) -> Unit,
    onCopy: (File) -> Unit,
    selectionMode: Boolean,
    selectedPaths: Set<String>,
    onSelectionModeChange: (Boolean) -> Unit,
    onToggleSelected: (File) -> Unit,
    onMoveToTrash: (File) -> Unit,
    onCreateFolder: (directory: File, name: String) -> Boolean,
    onCreateTextFile: (directory: File, name: String) -> Boolean,
    onPermanentlyDelete: (File) -> Unit,
    onViewDetail: (File) -> Unit,
    onRename: (File) -> Unit,
    onToggleHidden: (File) -> Unit,
    onNavigateUp: (ScrollPosition) -> Unit,
    onRarFileClick: (File) -> Unit,
    activeExtractionState: ActiveExtractionState,
    queuePendingCount: Int,
    queueResultCount: Int,
    queueFailedCount: Int,
    onDismissResultsBanner: () -> Unit,
    onCancelExtraction: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    var createMenuExpanded by remember { mutableStateOf(false) }
    var createRequest by remember { mutableStateOf<CreateRequestType?>(null) }
    var createNameInput by remember { mutableStateOf("") }
    var storageMenuExpanded by remember { mutableStateOf(false) }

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
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (storageRoots.size > 1) {
                Box {
                    TextButton(onClick = { storageMenuExpanded = true }) {
                        Text(text = selectedStorageRoot.name)
                        Text(text = "▾")
                    }
                    DropdownMenu(
                        expanded = storageMenuExpanded,
                        onDismissRequest = { storageMenuExpanded = false }
                    ) {
                        storageRoots.forEach { root ->
                            DropdownMenuItem(
                                text = { Text(root.name) },
                                onClick = {
                                    storageMenuExpanded = false
                                    onSelectStorageRoot(root)
                                }
                            )
                        }
                    }
                }
            }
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
            } else if (queueResultCount > 0) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        Text(
                            text = if (queueFailedCount > 0) {
                                "$queueFailedCount extraction failure(s)"
                            } else {
                                "Extraction results available"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .align(Alignment.CenterVertically),
                            softWrap = true,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        TextButton(modifier = Modifier.align(Alignment.CenterVertically), onClick = onOpenQueue) {
                            Text("View results")
                        }
                        IconButton(modifier = Modifier.size(36.dp).align(Alignment.CenterVertically), onClick = onDismissResultsBanner) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = "Dismiss extraction results"
                            )
                        }
                    }
                }
            }
            if (currentDirectory.absolutePath != selectedStorageRoot.directory.absolutePath && !selectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Button(onClick = { onNavigateUp(gridState.toScrollPosition()) }) {
                        Text(text = "Up")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = selectionMode,
                            onCheckedChange = onSelectionModeChange
                        )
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
                                    androidx.compose.material3.OutlinedTextField(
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
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalItemSpacing = 6.dp,
                    horizontalArrangement = spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(entries, key = { it.absolutePath }) { file ->
                        val menuActions = buildList {
                            add(FileRowMenuAction("Detail", onViewDetail))
                            add(FileRowMenuAction("Rename", onRename))
                            add(FileRowMenuAction(
                                if (file.name.startsWith('.')) "Unhide" else "Hide",
                                onToggleHidden
                            ))
                            if (!file.isDirectory) {
                                add(FileRowMenuAction("Share", onShareFile))
                            }
                            add(FileRowMenuAction("Move", onMove))
                            add(FileRowMenuAction("Copy", onCopy))
                            if (selectedStorageRoot.isPrimary) {
                                add(FileRowMenuAction("Move to Trash", onMoveToTrash))
                            }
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
                            menuActions = menuActions,
                            selectionMode = selectionMode,
                            selected = file.absolutePath in selectedPaths,
                            onSelectionChange = { onToggleSelected(file) }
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
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onSelectionChange: () -> Unit = {},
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
                    onClick = { if (selectionMode) onSelectionChange() else onClick() },
                    onLongClick = { if (!selectionMode) menuExpanded = true }
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = { onSelectionChange() })
                }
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
            expanded = menuExpanded && !selectionMode,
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
    if (file.isDirectory) {
        Icon(
            painter = painterResource(id = R.drawable.ic_folder),
            contentDescription = "Folder",
            modifier = modifier.size(48.dp),
            tint = Color.Unspecified
        )
        return
    }

    if (isImageFile(file)) {
        val fallbackPainter = painterResource(id = iconResForFile(file))
        AsyncImage(
            model = file,
            contentDescription = "Image thumbnail",
            placeholder = fallbackPainter,
            error = fallbackPainter,
            fallback = fallbackPainter,
            contentScale = ContentScale.Crop,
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

@Preview(showBackground = true)
@Composable
fun PermissionRequiredPreview() {
    UnrarTheme {
        PermissionRequiredScreen(onOpenSettings = {})
    }
}
