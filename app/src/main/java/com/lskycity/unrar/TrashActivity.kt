package com.lskycity.unrar

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.lskycity.unrar.ui.theme.UnrarTheme
import java.io.File

class TrashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyKeepScreenOnPreference()
        enableEdgeToEdge()
        setContent {
            UnrarTheme {
                TrashScreen(onBack = { finish() })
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
fun TrashScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refreshToken by remember { mutableStateOf(0) }
    var showClearTrashDialog by remember { mutableStateOf(false) }
    val trashItems = remember(refreshToken) {
        getTrashDirectory()
            .takeIf { it.exists() }
            ?.listFiles()
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .orEmpty()
    }

    if (showClearTrashDialog) {
        AlertDialog(
            onDismissRequest = { showClearTrashDialog = false },
            title = { Text("Clear Trash") },
            text = { Text("Delete all files and folders in trash permanently?") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearTrashDialog = false
                        val result = clearTrash(context)
                        if (result.isSuccess) {
                            refreshToken++
                            Toast.makeText(context, "Trash cleared.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(
                                context,
                                result.exceptionOrNull()?.message ?: "Failed to clear trash.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                Button(onClick = { showClearTrashDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Trash") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (trashItems.isNotEmpty()) {
                        IconButton(onClick = { showClearTrashDialog = true }) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_trash),
                                contentDescription = "Clear trash"
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        if (trashItems.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Trash is empty.",
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 280.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(trashItems, key = { it.absolutePath }) { file ->
                    val originalPath = getTrashItemOriginalPath(context, file)
                    FileEntryRow(
                        file = file,
                        onClick = {
                            if (!file.isDirectory) {
                                openFileInAppOrExternal(context, file)
                            }
                        },
                        menuActions = listOf(
                            FileRowMenuAction("Recover") { item ->
                                val result = recoverItemFromTrash(context, item)
                                if (result.isSuccess) {
                                    refreshToken++
                                    Toast.makeText(
                                        context,
                                        "${item.name} recovered.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        result.exceptionOrNull()?.message ?: "Failed to recover item.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            FileRowMenuAction("Permanently Delete") { item ->
                                val result = permanentlyDeleteTrashItem(context, item)
                                if (result.isSuccess) {
                                    refreshToken++
                                    Toast.makeText(
                                        context,
                                        "${item.name} deleted.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        result.exceptionOrNull()?.message ?: "Failed to delete item.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        ),
                        secondaryText = originalPath?.let { "Origin: $it" }
                    )
                }
            }
        }
    }
}
