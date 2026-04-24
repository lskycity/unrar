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
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextEditorScreen(
    file: File,
    onDirtyChanged: (Boolean) -> Unit,
    onBack: () -> Unit,
    onSaved: (String) -> Unit
) {
    var text by rememberSaveable { mutableStateOf("") }
    var originalText by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var showExitConfirm by rememberSaveable { mutableStateOf(false) }
    val isDirty by remember { derivedStateOf { loaded && text != originalText } }

    LaunchedEffect(file.absolutePath) {
        text = withContext(Dispatchers.IO) {
            runCatching {
                if (file.exists() && file.isFile) file.readText() else ""
            }.getOrDefault("")
        }
        originalText = text
        loaded = true
    }

    LaunchedEffect(isDirty) {
        onDirtyChanged(isDirty)
    }

    BackHandler {
        if (isDirty) {
            showExitConfirm = true
        } else {
            onBack()
        }
    }

    showExitConfirm.takeIf { it }?.let {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text("Unsaved changes") },
            text = { Text("You have unsaved changes. Save before leaving?") },
            confirmButton = {
                Button(
                    onClick = {
                        val success = runCatching {
                            file.parentFile?.let { parent ->
                                if (!parent.exists()) {
                                    parent.mkdirs()
                                }
                            }
                            file.writeText(text)
                        }.isSuccess
                        if (success) {
                            originalText = text
                            onSaved("File saved.")
                            showExitConfirm = false
                            onBack()
                        } else {
                            onSaved("Failed to save file.")
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showExitConfirm = false }) {
                        Text("Cancel")
                    }
                    TextButton(
                        onClick = {
                            showExitConfirm = false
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
                            if (isDirty) {
                                showExitConfirm = true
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
                    TextButton(
                        enabled = loaded,
                        onClick = {
                            val success = runCatching {
                                file.parentFile?.let { parent ->
                                    if (!parent.exists()) {
                                        parent.mkdirs()
                                    }
                                }
                                file.writeText(text)
                            }.isSuccess
                            if (success) {
                                originalText = text
                                onSaved("File saved.")
                            } else {
                                onSaved("Failed to save file.")
                            }
                        }
                    ) {
                        Text("Save")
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
            BasicTextField(
                value = text,
                onValueChange = { text = it },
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
                    if (text.isEmpty()) {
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
