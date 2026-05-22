package com.lskycity.unrar

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ShareImportActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val payload = ShareImportPayload.from(intent)
        val activity = this

        setContent {
            UnrarTheme {
                ShareImportScreen(
                    payload = payload,
                    onOpenSettings = { openAllFilesAccessSettings(activity) },
                    onCancel = { finish() },
                    onOpenImportedFolder = { destinationDirectory ->
                        startActivity(
                            Intent(activity, MainActivity::class.java).apply {
                                putExtra(
                                    MainActivity.EXTRA_OPEN_DIRECTORY_PATH,
                                    destinationDirectory.absolutePath
                                )
                                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                        )
                        finish()
                    },
                    onImport = { destinationDirectory ->
                        withContext(Dispatchers.IO) {
                            importSharedPayload(activity, payload, destinationDirectory)
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareImportScreen(
    payload: ShareImportPayload,
    onOpenSettings: () -> Unit,
    onCancel: () -> Unit,
    onOpenImportedFolder: (File) -> Unit,
    onImport: suspend (File) -> ShareImportResult
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootPath = remember { sharedStorageRoot().absolutePath }
    var currentPath by rememberSaveable { mutableStateOf(rootPath) }
    var hasAllFilesAccess by remember { mutableStateOf(hasAllFilesAccessPermission()) }
    var showHiddenItems by remember { mutableStateOf(AppSettings.isShowHiddenItemsEnabled(context)) }
    var isImporting by rememberSaveable { mutableStateOf(false) }
    var dialogState by remember { mutableStateOf<ShareImportDialogState?>(null) }
    var showCreateFolderDialog by rememberSaveable { mutableStateOf(false) }
    var createFolderNameInput by rememberSaveable { mutableStateOf("") }
    var directoryRefreshToken by remember { mutableStateOf(0) }

    fun navigateUp() {
        val parent = File(currentPath).parentFile
        if (parent != null && parent.absolutePath.startsWith(rootPath)) {
            currentPath = parent.absolutePath
        }
    }

    OnResume {
        hasAllFilesAccess = hasAllFilesAccessPermission()
        showHiddenItems = AppSettings.isShowHiddenItemsEnabled(context)
        if (!File(currentPath).exists()) {
            currentPath = rootPath
        }
    }

    BackHandler(enabled = true) {
        if (hasAllFilesAccess && currentPath != rootPath) {
            navigateUp()
        } else {
            onCancel()
        }
    }

    dialogState?.let { state ->
        val shouldOfferReturnChoice = state.openDirectoryOnConfirm != null
        AlertDialog(
            onDismissRequest = {
                if (!shouldOfferReturnChoice) {
                    dialogState = null
                }
            },
            title = { Text(state.title) },
            text = { Text(state.message) },
            confirmButton = {
                Button(
                    onClick = {
                        dialogState = null
                        val destinationDirectory = state.openDirectoryOnConfirm
                        if (destinationDirectory != null) {
                            onOpenImportedFolder(destinationDirectory)
                        }
                    }
                ) {
                    Text(if (shouldOfferReturnChoice) "Stay in this app" else "OK")
                }
            },
            dismissButton = {
                if (shouldOfferReturnChoice) {
                    TextButton(
                        onClick = {
                            dialogState = null
                            onCancel()
                        }
                    ) {
                        Text("Return to origin app")
                    }
                }
            }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Import shared items") },
                actions = {
                    TextButton(onClick = onCancel) {
                        Text("Cancel")
                    }
                }
            )
        }
    ) { innerPadding ->
        if (!hasAllFilesAccess) {
            PermissionRequiredScreen(
                modifier = Modifier.padding(innerPadding),
                onOpenSettings = onOpenSettings
            )
            return@Scaffold
        }

        val currentDirectory = remember(currentPath) { File(currentPath) }
        val folders = remember(currentPath, showHiddenItems, directoryRefreshToken) {
            runCatching {
                currentDirectory
                    .listFiles()
                    ?.filter { it.isDirectory && (showHiddenItems || !it.isHidden) }
                    ?.sortedBy { it.name.lowercase() }
                    .orEmpty()
            }.getOrDefault(emptyList())
        }

        if (showCreateFolderDialog) {
            AlertDialog(
                onDismissRequest = {
                    showCreateFolderDialog = false
                    createFolderNameInput = ""
                },
                title = { Text("Create Folder") },
                text = {
                    OutlinedTextField(
                        value = createFolderNameInput,
                        onValueChange = { createFolderNameInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Name") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val folderName = createFolderNameInput.trim()
                            val created = createFolderWithToast(
                                context = context,
                                directory = currentDirectory,
                                name = folderName
                            ) {
                                directoryRefreshToken++
                            }
                            if (created) {
                                currentPath = File(currentDirectory, folderName).absolutePath
                                showCreateFolderDialog = false
                                createFolderNameInput = ""
                            }
                        }
                    ) {
                        Text("Create")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showCreateFolderDialog = false
                            createFolderNameInput = ""
                        }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ShareImportSummary(payload = payload)

            Text(
                text = "Destination",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = currentDirectory.absolutePath,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    enabled = currentPath != rootPath && !isImporting,
                    onClick = { navigateUp() },
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Text("Up")
                }
                Button(
                    enabled = !isImporting,
                    onClick = { showCreateFolderDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Text("Create folder")
                }
                Button(
                    enabled = !payload.isEmpty && !isImporting,
                    onClick = {
                        scope.launch {
                            isImporting = true
                            val result = onImport(currentDirectory)
                            isImporting = false

                            dialogState = ShareImportDialogState(
                                title = when {
                                    result.importedFiles.isEmpty() -> "Import failed"
                                    result.hasFailures -> "Imported with issues"
                                    else -> "Import complete"
                                },
                                message = result.toShareImportMessage(),
                                openDirectoryOnConfirm = currentDirectory
                                    .takeIf { result.importedFiles.isNotEmpty() }
                            )
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    if (isImporting) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Text("Importing")
                        }
                    } else {
                        Text("Save here")
                    }
                }
            }

            if (payload.isEmpty) {
                Text(
                    text = "No shared files or text were found.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else if (folders.isEmpty()) {
                Text(
                    text = "No folders found here.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(folders, key = { it.absolutePath }) { folder ->
                        DirectoryEntryRow(
                            folder = folder,
                            onClick = { currentPath = folder.absolutePath }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareImportSummary(payload: ShareImportPayload) {
    val fileText = when (payload.fileUris.size) {
        0 -> "Files: none"
        1 -> "Files: 1"
        else -> "Files: ${payload.fileUris.size}"
    }
    val textText = if (payload.text.isNullOrBlank()) "Text: none" else "Text: yes"

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Shared content",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = "$fileText    $textText",
            style = MaterialTheme.typography.bodyMedium
        )
        payload.text?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { preview ->
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DirectoryEntryRow(
    folder: File,
    onClick: () -> Unit
) {
    val itemCount = remember(folder.absolutePath, folder.lastModified()) {
        folder.listFiles()?.size ?: 0
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_folder),
                contentDescription = "Folder",
                modifier = Modifier.size(48.dp),
                tint = Color.Unspecified
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = folder.name.ifBlank { folder.absolutePath },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$itemCount items",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private fun ShareImportResult.toShareImportMessage(): String {
    val importedText = when (importedFiles.size) {
        0 -> "No items imported."
        1 -> "Imported ${importedFiles.first().name}."
        else -> "Imported ${importedFiles.size} items."
    }

    if (failures.isEmpty()) {
        return importedText
    }

    val shownFailures = failures.take(MAX_FAILURES_IN_MESSAGE).joinToString(separator = "\n")
    val hiddenCount = failures.size - MAX_FAILURES_IN_MESSAGE
    val remaining = if (hiddenCount > 0) "\n$hiddenCount more failed." else ""
    return "$importedText\n$shownFailures$remaining"
}

private data class ShareImportDialogState(
    val title: String,
    val message: String,
    val openDirectoryOnConfirm: File?
)

private const val MAX_FAILURES_IN_MESSAGE = 3
