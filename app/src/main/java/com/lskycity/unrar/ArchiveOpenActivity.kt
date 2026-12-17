package com.lskycity.unrar

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ArchiveOpenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val request = ArchiveOpenRequest.from(this, intent)
        val activity = this

        setContent {
            UnrarTheme {
                ArchiveOpenScreen(
                    request = request,
                    onOpenSettings = { openAllFilesAccessSettings(activity) },
                    onCancel = { finish() },
                    onExtractionQueued = { destinationDirectory ->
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
                    onExtract = { destinationDirectory, password ->
                        withContext(Dispatchers.IO) {
                            prepareIncomingArchiveExtraction(
                                context = activity,
                                request = request,
                                destinationDirectory = destinationDirectory,
                                password = password
                            )
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveOpenScreen(
    request: ArchiveOpenRequest?,
    onOpenSettings: () -> Unit,
    onCancel: () -> Unit,
    onExtractionQueued: (File) -> Unit,
    onExtract: suspend (File, String?) -> Result<ArchiveExtractionLaunch>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootPath = remember { sharedStorageRoot().absolutePath }
    var hasAllFilesAccess by remember { mutableStateOf(hasAllFilesAccessPermission()) }
    var showHiddenItems by remember { mutableStateOf(AppSettings.isShowHiddenItemsEnabled(context)) }
    var currentPath by rememberSaveable {
        mutableStateOf(request?.defaultDestinationDirectory?.absolutePath ?: rootPath)
    }
    var selectedDestinationPath by rememberSaveable {
        mutableStateOf(request?.defaultDestinationDirectory?.absolutePath)
    }
    var isChoosingDestination by rememberSaveable {
        mutableStateOf(request?.defaultDestinationDirectory == null)
    }
    var password by rememberSaveable { mutableStateOf("") }
    val recentPasswords = remember(request?.sourceFile?.absolutePath) {
        RecentPasswordStore.getRecentPasswords(context)
    }
    var isStartingExtraction by rememberSaveable { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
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
        when {
            isChoosingDestination && currentPath != rootPath -> navigateUp()
            isChoosingDestination && selectedDestinationPath != null -> isChoosingDestination = false
            else -> onCancel()
        }
    }

    errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { errorMessage = null },
            title = { Text("Extraction failed") },
            text = { Text(message) },
            confirmButton = {
                Button(onClick = { errorMessage = null }) {
                    Text("OK")
                }
            }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Extract archive") },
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

        if (request == null) {
            ArchiveOpenErrorContent(
                modifier = Modifier.padding(innerPadding),
                message = "No archive file was found in this request."
            )
            return@Scaffold
        }

        if (!isSupportedIncomingArchive(request)) {
            ArchiveOpenErrorContent(
                modifier = Modifier.padding(innerPadding),
                message = "This archive type is not supported."
            )
            return@Scaffold
        }

        if (isChoosingDestination) {
            val currentDirectory = remember(currentPath) { File(currentPath) }
            val folders = remember(currentPath, showHiddenItems, directoryRefreshToken) {
                runCatching {
                    currentDirectory
                        .listFiles()
                        ?.filter { it.isDirectory && (showHiddenItems || !it.isHidden) }
                        ?.sortedBy { it.name.lowercase(Locale.US) }
                        .orEmpty()
                }.getOrDefault(emptyList())
            }

            DirectoryPickerScreen(
                modifier = Modifier.padding(innerPadding),
                title = request.displayName,
                currentDirectory = currentDirectory,
                rootPath = rootPath,
                folders = folders,
                isBusy = isStartingExtraction,
                onNavigateUp = { navigateUp() },
                onOpenFolder = { folder -> currentPath = folder.absolutePath },
                onChooseCurrentFolder = {
                    selectedDestinationPath = currentDirectory.absolutePath
                    isChoosingDestination = false
                    directoryRefreshToken++
                }
            )
            return@Scaffold
        }

        val selectedDestination = selectedDestinationPath?.let(::File)
        ArchiveExtractConfirmation(
            modifier = Modifier.padding(innerPadding),
            request = request,
            destinationDirectory = selectedDestination,
            password = password,
            recentPasswords = recentPasswords,
            isStartingExtraction = isStartingExtraction,
            onPasswordChange = { password = it },
            onChooseFolder = {
                currentPath = selectedDestinationPath ?: rootPath
                isChoosingDestination = true
            },
            onExtract = {
                val destinationDirectory = selectedDestination
                if (destinationDirectory == null) {
                    isChoosingDestination = true
                    return@ArchiveExtractConfirmation
                }

                scope.launch {
                    isStartingExtraction = true
                    val result = onExtract(
                        destinationDirectory,
                        password.ifBlank { null }
                    )
                    isStartingExtraction = false

                    result
                        .onSuccess { launch ->
                            Toast.makeText(
                                context,
                                "${launch.archiveName} added to extraction queue.",
                                Toast.LENGTH_SHORT
                            ).show()
                            onExtractionQueued(launch.destinationDirectory)
                        }
                        .onFailure { exception ->
                            errorMessage = exception.message ?: "Failed to extract archive."
                        }
                }
            }
        )
    }
}

@Composable
private fun ArchiveExtractConfirmation(
    request: ArchiveOpenRequest,
    destinationDirectory: File?,
    password: String,
    recentPasswords: List<String>,
    isStartingExtraction: Boolean,
    onPasswordChange: (String) -> Unit,
    onChooseFolder: () -> Unit,
    onExtract: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = request.displayName,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        request.sourceFile?.let { sourceFile ->
            Text(
                text = sourceFile.absolutePath,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "Destination",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = destinationDirectory?.absolutePath ?: "Choose a destination folder",
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Password") },
            singleLine = true
        )
        if (recentPasswords.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(recentPasswords.size) { index ->
                    val recentPassword = recentPasswords[index]
                    AssistChip(
                        onClick = { onPasswordChange(recentPassword) },
                        label = { Text(recentPassword, maxLines = 1) }
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !isStartingExtraction,
                onClick = onChooseFolder,
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text("Choose folder")
            }
            Button(
                enabled = destinationDirectory != null && !isStartingExtraction,
                onClick = onExtract,
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                if (isStartingExtraction) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text("Starting")
                    }
                } else {
                    Text("Extract")
                }
            }
        }
    }
}

@Composable
fun DirectoryPickerScreen(
    title: String,
    currentDirectory: File,
    rootPath: String,
    folders: List<File>,
    isBusy: Boolean,
    onNavigateUp: () -> Unit,
    onOpenFolder: (File) -> Unit,
    onChooseCurrentFolder: () -> Unit,
    modifier: Modifier = Modifier,
    storageRoots: List<FileStorageRoot> = emptyList(),
    selectedStorageRoot: FileStorageRoot? = null,
    onSelectStorageRoot: ((FileStorageRoot) -> Unit)? = null,
    onCancel: (() -> Unit)? = null
) {
    var storageMenuExpanded by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (storageRoots.size > 1 && selectedStorageRoot != null && onSelectStorageRoot != null) {
            Box {
                TextButton(
                    enabled = !isBusy,
                    onClick = { storageMenuExpanded = true }
                ) {
                    Text(text = selectedStorageRoot.name)
                    Text(text = "▾")
                }
                DropdownMenu(
                    expanded = storageMenuExpanded,
                    onDismissRequest = { storageMenuExpanded = false }
                ) {
                    storageRoots.forEach { root ->
                        DropdownMenuItem(
                            enabled = !isBusy,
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
                enabled = currentDirectory.absolutePath != rootPath && !isBusy,
                onClick = onNavigateUp,
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text("Up")
            }
            Button(
                enabled = !isBusy,
                onClick = onChooseCurrentFolder,
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text("Use this folder")
            }
            onCancel?.let { cancel ->
                TextButton(onClick = cancel) {
                    Text(if (isBusy) "Cancel transfer" else "Cancel")
                }
            }
        }
        if (folders.isEmpty()) {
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
                    ArchiveDirectoryEntryRow(
                        folder = folder,
                        enabled = !isBusy,
                        onClick = { onOpenFolder(folder) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchiveDirectoryEntryRow(
    folder: File,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val itemCount = remember(folder.absolutePath, folder.lastModified()) {
        folder.listFiles()?.size ?: 0
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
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

@Composable
private fun ArchiveOpenErrorContent(
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

private data class ArchiveOpenRequest(
    val uri: Uri?,
    val displayName: String,
    val mimeType: String?,
    val sourceFile: File?,
    val defaultDestinationDirectory: File?
) {
    companion object {
        fun from(context: Context, intent: Intent): ArchiveOpenRequest? {
            val uri = intent.incomingArchiveUri() ?: return null
            val sourceFile = resolveAccessibleArchiveFile(context, uri)
            val mimeType = intent.type ?: context.contentResolver.getType(uri)
            val displayName = sourceFile?.name
                ?: context.displayNameForIncomingUri(uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: defaultArchiveName(mimeType)
            val defaultDestinationDirectory = sourceFile
                ?.parentFile
                ?.takeIf { it.isDirectory && it.canWrite() }

            return ArchiveOpenRequest(
                uri = uri,
                displayName = displayName,
                mimeType = mimeType,
                sourceFile = sourceFile,
                defaultDestinationDirectory = defaultDestinationDirectory
            )
        }
    }
}

private data class ArchiveExtractionLaunch(
    val archiveName: String,
    val destinationDirectory: File
)

private fun prepareIncomingArchiveExtraction(
    context: Context,
    request: ArchiveOpenRequest?,
    destinationDirectory: File,
    password: String?
): Result<ArchiveExtractionLaunch> {
    if (request == null) {
        return Result.failure(IOException("No archive file was found in this request."))
    }
    if (!destinationDirectory.exists() && !destinationDirectory.mkdirs()) {
        return Result.failure(IOException("Failed to create destination folder."))
    }
    if (!destinationDirectory.isDirectory || !destinationDirectory.canWrite()) {
        return Result.failure(IOException("The selected folder is not writable."))
    }

    return runCatching {
        val directSource = request.sourceFile?.takeIf { it.isFile && it.canRead() }
        val archiveFile = directSource ?: copyIncomingArchiveToCache(context, request)
        if (!isSupportedIncomingArchive(request) || !isSupportedArchiveName(archiveFile.name)) {
            if (directSource == null) {
                archiveFile.delete()
            }
            throw IOException("This archive type is not supported.")
        }

        RarExtractionService.enqueue(
            context = context.applicationContext,
            archivePath = archiveFile.absolutePath,
            password = password,
            outputParentDirectory = destinationDirectory,
            outputFolderName = archiveBaseName(request.displayName),
            deleteArchiveOnFinish = directSource == null
        )

        ArchiveExtractionLaunch(
            archiveName = request.displayName,
            destinationDirectory = destinationDirectory
        )
    }
}

private fun copyIncomingArchiveToCache(context: Context, request: ArchiveOpenRequest): File {
    val uri = request.uri ?: throw IOException("Archive file path is not available.")
    val cacheDirectory = File(context.cacheDir, "incoming_archives")
    if (!cacheDirectory.exists() && !cacheDirectory.mkdirs()) {
        throw IOException("Failed to prepare temporary storage.")
    }

    val cacheFile = uniqueCacheFile(
        cacheDirectory,
        safeCacheFileName(request.displayName, request.mimeType)
    )
    context.contentResolver.openInputStream(uri).use { input ->
        requireNotNull(input) { "Cannot open archive file." }
        cacheFile.outputStream().use { output ->
            input.copyTo(output)
        }
    }
    return cacheFile
}

private fun uniqueCacheFile(directory: File, fileName: String): File {
    var candidate = File(directory, fileName)
    if (!candidate.exists()) {
        return candidate
    }

    val dotIndex = fileName.lastIndexOf('.')
    val hasExtension = dotIndex > 0 && dotIndex < fileName.lastIndex
    val baseName = if (hasExtension) fileName.substring(0, dotIndex) else fileName
    val extension = if (hasExtension) fileName.substring(dotIndex) else ""
    var index = 1

    while (candidate.exists()) {
        candidate = File(directory, "$baseName ($index)$extension")
        index++
    }
    return candidate
}

private fun safeCacheFileName(rawName: String, mimeType: String?): String {
    val safeName = rawName
        .trim()
        .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
        .trim('.', ' ')
        .replace(Regex("""_+"""), "_")
        .ifBlank { "archive.rar" }
    if (isSupportedArchiveName(safeName)) {
        return safeName
    }

    val baseName = safeName.substringBeforeLast('.', safeName).ifBlank { "archive" }
    val extension = archiveExtensionForMimeType(mimeType) ?: return safeName
    return "$baseName.$extension"
}

private fun defaultArchiveName(mimeType: String?): String {
    val extension = archiveExtensionForMimeType(mimeType) ?: "rar"
    return "archive.$extension"
}

private fun archiveBaseName(fileName: String): String {
    val lowerName = fileName.lowercase(Locale.US)
    val archiveSuffixes = listOf(
        ".tar.gz",
        ".tar.bz2",
        ".tar.xz",
        ".rar",
        ".zip",
        ".7z",
        ".tar",
        ".tgz",
        ".tbz2",
        ".txz"
    )
    val suffix = archiveSuffixes.firstOrNull { lowerName.endsWith(it) }
    val baseName = if (suffix != null) {
        fileName.dropLast(suffix.length)
    } else {
        fileName.substringBeforeLast('.', fileName)
    }
    return baseName.ifBlank { fileName }
}

private fun isSupportedArchiveName(fileName: String): Boolean {
    return isArchiveFile(File(fileName))
}

private fun isSupportedIncomingArchive(request: ArchiveOpenRequest): Boolean {
    return isSupportedArchiveName(request.displayName) ||
        request.sourceFile?.let { isSupportedArchiveName(it.name) } == true ||
        archiveExtensionForMimeType(request.mimeType) != null
}

private fun archiveExtensionForMimeType(mimeType: String?): String? {
    return when (mimeType?.lowercase(Locale.US)) {
        "application/rar",
        "application/vnd.rar",
        "application/x-rar",
        "application/x-rar-compressed",
        "application/x-compressed" -> "rar"

        "application/zip",
        "application/x-zip",
        "application/x-zip-compressed",
        "multipart/x-zip" -> "zip"

        "application/7z",
        "application/x-7z",
        "application/x-7z-compressed" -> "7z"

        else -> null
    }
}

private fun resolveAccessibleArchiveFile(context: Context, uri: Uri): File? {
    val path = resolveFilePathFromUri(context, uri) ?: return null
    val file = File(path)
    return file.takeIf {
        it.isFile &&
            it.canRead() &&
            isSupportedArchiveName(it.name)
    }
}

private fun resolveFilePathFromUri(context: Context, uri: Uri): String? {
    if (uri.scheme == ContentResolver.SCHEME_FILE) {
        return uri.path
    }

    if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
        return null
    }

    return when {
        DocumentsContract.isDocumentUri(context, uri) -> resolveDocumentUriPath(context, uri)
        else -> queryDataColumn(context, uri)
    }
}

private fun resolveDocumentUriPath(context: Context, uri: Uri): String? {
    val authority = uri.authority ?: return null
    val documentId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        ?: return null

    return when (authority) {
        "com.android.externalstorage.documents" -> resolveExternalStorageDocumentPath(documentId)
        "com.android.providers.downloads.documents" -> resolveDownloadsDocumentPath(context, documentId)
        "com.android.providers.media.documents" -> resolveMediaDocumentPath(context, documentId)
        else -> queryDataColumn(context, uri)
    }
}

private fun resolveExternalStorageDocumentPath(documentId: String): String? {
    val parts = documentId.split(':', limit = 2)
    val storageType = parts.getOrNull(0)?.lowercase(Locale.US) ?: return null
    val relativePath = parts.getOrNull(1).orEmpty()
    val storageRoot = when (storageType) {
        "primary" -> Environment.getExternalStorageDirectory()
        "home" -> File(Environment.getExternalStorageDirectory(), "Documents")
        else -> File("/storage/$storageType")
    }
    return if (relativePath.isBlank()) {
        storageRoot.absolutePath
    } else {
        File(storageRoot, relativePath).absolutePath
    }
}

private fun resolveDownloadsDocumentPath(context: Context, documentId: String): String? {
    if (documentId.startsWith("raw:")) {
        return documentId.removePrefix("raw:")
    }

    val numericId = documentId.toLongOrNull() ?: return null
    val downloadsUri = ContentUris.withAppendedId(
        Uri.parse("content://downloads/public_downloads"),
        numericId
    )
    return queryDataColumn(context, downloadsUri)
}

private fun resolveMediaDocumentPath(context: Context, documentId: String): String? {
    val parts = documentId.split(':', limit = 2)
    val mediaType = parts.getOrNull(0) ?: return null
    val mediaId = parts.getOrNull(1) ?: return null
    val contentUri = when (mediaType) {
        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else -> return null
    }

    return queryDataColumn(
        context = context,
        uri = contentUri,
        selection = "_id=?",
        selectionArgs = arrayOf(mediaId)
    )
}

private fun queryDataColumn(
    context: Context,
    uri: Uri,
    selection: String? = null,
    selectionArgs: Array<String>? = null
): String? {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DATA),
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            val columnIndex = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
            if (cursor.moveToFirst()) {
                cursor.getString(columnIndex)
            } else {
                null
            }
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

private fun Context.displayNameForIncomingUri(uri: Uri): String? {
    return runCatching {
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) {
                cursor.getString(index)
            } else {
                null
            }
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

@Suppress("DEPRECATION")
private fun Intent.incomingArchiveUri(): Uri? {
    data?.let { return it }
    getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { return it }

    clipData?.let { clipData ->
        for (index in 0 until clipData.itemCount) {
            clipData.getItemAt(index).uri?.let { return it }
        }
    }

    return null
}
