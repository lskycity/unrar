package com.lskycity.unrar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File

class ExtractionQueueActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            UnrarTheme {
                ExtractionQueueScreen(onBack = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtractionQueueScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val queueState by ExtractionRepository.queueState.collectAsState()
    val activeState by ExtractionRepository.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Extraction Queue") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        val activeTask = queueState.activeTask
        val pendingTasks = queueState.pendingTasks
        if (activeTask == null && pendingTasks.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "No extraction tasks.",
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                activeTask?.let { task ->
                    item {
                        ExtractionTaskRow(
                            task = task,
                            status = "Running",
                            progress = activeState.progress,
                            isCancelling = activeState.isCancelling,
                            onCancel = {
                                RarExtractionService.cancel(context.applicationContext)
                            }
                        )
                    }
                }
                itemsIndexed(pendingTasks, key = { _, task -> task.id }) { index, task ->
                    ExtractionTaskRow(
                        task = task,
                        status = "Queued #${index + 1}",
                        onRemove = {
                            val removed = ExtractionRepository.removePendingTask(task.id)
                            if (removed) {
                                Toast.makeText(context, "Removed from queue.", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Task not found in queue.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExtractionTaskRow(
    task: ExtractionTask,
    status: String,
    progress: Float? = null,
    isCancelling: Boolean = false,
    onCancel: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f)
                )
                onCancel?.let { cancelAction ->
                    TextButton(
                        enabled = !isCancelling,
                        onClick = cancelAction
                    ) {
                        Text(if (isCancelling) "Cancelling..." else "Cancel")
                    }
                }
                onRemove?.let { removeAction ->
                    TextButton(onClick = removeAction) {
                        Text("Remove")
                    }
                }
            }
            Text(
                text = File(task.archivePath).name,
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = task.archivePath,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = if (task.password.isNullOrEmpty()) "Password: empty" else "Password: set",
                style = MaterialTheme.typography.bodySmall
            )
            if (progress != null || isCancelling) {
                val normalizedProgress = progress?.coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { normalizedProgress ?: 0f },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = if (isCancelling) {
                        "Cancelling..."
                    } else {
                        "${((normalizedProgress ?: 0f) * 100).toInt()}%"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
