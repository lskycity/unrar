package com.lskycity.unrar

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TextEditorActivity : ComponentActivity() {
    private var hasUnsavedChanges: Boolean = false
    private var currentFilePath: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val filePath = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        if (filePath.isBlank()) {
            Toast.makeText(this, "File path is missing.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        currentFilePath = filePath

        setContent {
            UnrarTheme {
                TextEditorScreen(
                    file = File(filePath),
                    onDirtyChanged = { hasUnsavedChanges = it },
                    onBack = { finishWithNoUnsaved() },
                    onOpenExternalEdit = {
                        openFileForEditingWithExternalApp(this, File(filePath))
                    },
                    onSaved = { message ->
                        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        cancelUnsavedNotification()
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing && hasUnsavedChanges) {
            showUnsavedNotification()
        }
    }

    private fun finishWithNoUnsaved() {
        hasUnsavedChanges = false
        finish()
    }

    private fun showUnsavedNotification() {
        if (!canPostNotification()) {
            return
        }
        ensureNotificationChannel()
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, TextEditorActivity::class.java).apply {
                putExtra(EXTRA_FILE_PATH, currentFilePath)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_file_document)
            .setContentTitle("Unsaved text changes")
            .setContentText("Tap to continue editing ${File(currentFilePath).name}.")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        notificationManager().notify(UNSAVED_NOTIFICATION_ID, notification)
    }

    private fun cancelUnsavedNotification() {
        notificationManager().cancel(UNSAVED_NOTIFICATION_ID)
    }

    private fun notificationManager(): NotificationManager {
        return getSystemService(NotificationManager::class.java)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }
        notificationManager().createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Text editor reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    private fun canPostNotification(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val EXTRA_FILE_PATH: String = "extra_file_path"
        private const val NOTIFICATION_CHANNEL_ID = "text_editor_reminders"
        private const val UNSAVED_NOTIFICATION_ID = 2001
    }
}

class TextEditorViewModel : ViewModel() {
    var text by mutableStateOf("")
    var previewLines by mutableStateOf<List<String>>(emptyList())
    var isLargeFile by mutableStateOf(false)
    var isPreviewTruncated by mutableStateOf(false)
    var loadErrorMessage by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    var isDirty by mutableStateOf(false)
    var isSaving by mutableStateOf(false)
    var showExitConfirm by mutableStateOf(false)
    var loadedFilePath by mutableStateOf<String?>(null)

    fun prepareForLoad(filePath: String) {
        loadedFilePath = filePath
        loaded = false
        isDirty = false
        isSaving = false
        showExitConfirm = false
        text = ""
        previewLines = emptyList()
        isLargeFile = false
        isPreviewTruncated = false
        loadErrorMessage = null
    }

    fun applyLoadResult(
        editableText: String,
        previewLines: List<String>,
        isLargeFile: Boolean,
        isPreviewTruncated: Boolean,
        errorMessage: String?
    ) {
        text = editableText
        this.previewLines = previewLines
        this.isLargeFile = isLargeFile
        this.isPreviewTruncated = isPreviewTruncated
        loadErrorMessage = errorMessage
        loaded = true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextEditorScreen(
    file: File,
    onDirtyChanged: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenExternalEdit: () -> Unit,
    onSaved: (String) -> Unit,
    editorState: TextEditorViewModel = viewModel()
) {
    val coroutineScope = rememberCoroutineScope()
    var openWithMenuExpanded by remember { mutableStateOf(false) }

    fun saveFile(afterSave: () -> Unit = {}) {
        if (editorState.isSaving || editorState.isLargeFile || editorState.loadErrorMessage != null) {
            return
        }
        val textToSave = editorState.text
        coroutineScope.launch {
            editorState.isSaving = true
            val success = saveTextFile(file, textToSave)
            editorState.isSaving = false
            if (success) {
                if (editorState.text == textToSave) {
                    editorState.isDirty = false
                }
                onSaved("File saved.")
                afterSave()
            } else {
                onSaved("Failed to save file.")
            }
        }
    }

    LaunchedEffect(file.absolutePath) {
        if (editorState.loadedFilePath == file.absolutePath && editorState.loaded) {
            return@LaunchedEffect
        }
        editorState.prepareForLoad(file.absolutePath)
        onDirtyChanged(false)

        val loadResult = withContext(Dispatchers.IO) {
            loadTextFile(file)
        }
        editorState.applyLoadResult(
            editableText = loadResult.editableText,
            previewLines = loadResult.previewLines,
            isLargeFile = loadResult.isLargeFile,
            isPreviewTruncated = loadResult.isPreviewTruncated,
            errorMessage = loadResult.errorMessage
        )
    }

    LaunchedEffect(editorState.isDirty) {
        onDirtyChanged(editorState.isDirty)
    }

    BackHandler {
        if (editorState.isDirty) {
            editorState.showExitConfirm = true
        } else {
            onBack()
        }
    }

    editorState.showExitConfirm.takeIf { it }?.let {
        AlertDialog(
            onDismissRequest = { editorState.showExitConfirm = false },
            title = { Text("Unsaved changes") },
            text = { Text("You have unsaved changes. Save before leaving?") },
            confirmButton = {
                Button(
                    enabled = !editorState.isSaving,
                    onClick = {
                        saveFile {
                            editorState.showExitConfirm = false
                            onBack()
                        }
                    }
                ) {
                    Text(if (editorState.isSaving) "Saving" else "Save")
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        enabled = !editorState.isSaving,
                        onClick = { editorState.showExitConfirm = false }
                    ) {
                        Text("Cancel")
                    }
                    TextButton(
                        enabled = !editorState.isSaving,
                        onClick = {
                            editorState.showExitConfirm = false
                            onBack()
                        }
                    ) {
                        Text("Discard")
                    }
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = file.name.ifBlank { "Text Editor" },
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (editorState.isDirty) {
                                editorState.showExitConfirm = true
                            } else {
                                onBack()
                            }
                        }
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (editorState.isLargeFile || editorState.loadErrorMessage != null) {
                        Box {
                            IconButton(onClick = { openWithMenuExpanded = true }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_more_vert),
                                    contentDescription = "More"
                                )
                            }
                            DropdownMenu(
                                expanded = openWithMenuExpanded,
                                onDismissRequest = { openWithMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Open with") },
                                    onClick = {
                                        openWithMenuExpanded = false
                                        onOpenExternalEdit()
                                    }
                                )
                            }
                        }
                    } else {
                        TextButton(
                            enabled = editorState.loaded &&
                                editorState.loadErrorMessage == null &&
                                !editorState.isSaving,
                            onClick = {
                                saveFile()
                            }
                        ) {
                            Text(if (editorState.isSaving) "Saving" else "Save")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            when {
                !editorState.loaded -> {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                editorState.loadErrorMessage != null -> {
                    Text(
                        text = editorState.loadErrorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    )
                }

                editorState.isLargeFile -> {
                    LargeFilePreview(
                        previewLines = editorState.previewLines,
                        isPreviewTruncated = editorState.isPreviewTruncated
                    )
                }

                else -> {
                    BasicTextField(
                        value = editorState.text,
                        onValueChange = { newText ->
                            editorState.text = newText
                            editorState.isDirty = true
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outline,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        decorationBox = { innerTextField ->
                            if (editorState.text.isEmpty()) {
                                Text(
                                    text = "Text",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            innerTextField()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LargeFilePreview(
    previewLines: List<String>,
    isPreviewTruncated: Boolean
) {
    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        Text(
            text = if (isPreviewTruncated) {
                "Large file preview. Editing is disabled, showing the first 1 MB."
            } else {
                "Large file preview. Editing is disabled."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(12.dp)
                )
        ) {
            items(previewLines) { line ->
                Text(
                    text = line.ifEmpty { " " },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    softWrap = false,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private data class TextFileLoadResult(
    val editableText: String = "",
    val previewLines: List<String> = emptyList(),
    val isLargeFile: Boolean = false,
    val isPreviewTruncated: Boolean = false,
    val errorMessage: String? = null
)

private data class TextPreview(
    val text: String,
    val isTruncated: Boolean
)

private fun loadTextFile(file: File): TextFileLoadResult {
    return runCatching {
        if (!file.exists() || !file.isFile) {
            return@runCatching TextFileLoadResult()
        }
        if (file.length() > LARGE_FILE_EDIT_LIMIT_BYTES) {
            val preview = readTextPreview(file)
            TextFileLoadResult(
                previewLines = preview.text.lineSequence().toList().ifEmpty { listOf("") },
                isLargeFile = true,
                isPreviewTruncated = preview.isTruncated
            )
        } else {
            TextFileLoadResult(editableText = file.readText())
        }
    }.getOrElse {
        TextFileLoadResult(errorMessage = "Failed to load file.")
    }
}

private fun readTextPreview(file: File): TextPreview {
    val buffer = CharArray(LARGE_FILE_PREVIEW_CHAR_LIMIT + 1)
    var offset = 0
    file.bufferedReader().use { reader ->
        while (offset < buffer.size) {
            val readCount = reader.read(buffer, offset, buffer.size - offset)
            if (readCount == -1) {
                break
            }
            offset += readCount
        }
    }

    val isTruncated = offset > LARGE_FILE_PREVIEW_CHAR_LIMIT
    return TextPreview(
        text = String(buffer, 0, minOf(offset, LARGE_FILE_PREVIEW_CHAR_LIMIT)),
        isTruncated = isTruncated
    )
}

private suspend fun saveTextFile(file: File, text: String): Boolean {
    return withContext(Dispatchers.IO) {
        runCatching {
            file.parentFile?.let { parent ->
                if (!parent.exists()) {
                    parent.mkdirs()
                }
            }
            file.writeText(text)
        }.isSuccess
    }
}

private const val LARGE_FILE_EDIT_LIMIT_BYTES: Long = 1L * 1024L * 1024L
private const val LARGE_FILE_PREVIEW_CHAR_LIMIT: Int = 1 * 1024 * 1024
