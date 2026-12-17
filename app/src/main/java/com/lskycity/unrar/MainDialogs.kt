package com.lskycity.unrar

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

@Composable
fun ExtractionPasswordDialog(
    archivePaths: List<String>,
    password: String,
    deleteArchiveOnFinish: Boolean,
    recentPasswords: List<String>,
    onPasswordChange: (String) -> Unit,
    onDeleteArchiveOnFinishChange: (Boolean) -> Unit,
    onRecentPasswordClick: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val archiveNames = archivePaths.map { File(it).name }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = if (archiveNames.size == 1) "Extract Archive File" else "Extract Archive Files")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (archiveNames.size == 1) {
                        "Extract ${archiveNames.single()} into a new folder here?"
                    } else {
                        "Extract ${archiveNames.size} archives into separate folders?"
                    }
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Password") },
                    placeholder = { Text("Optional") },
                    singleLine = true
                )
                if (recentPasswords.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(recentPasswords) { recentPassword ->
                            AssistChip(
                                onClick = { onRecentPasswordClick(recentPassword) },
                                label = { Text(recentPassword, maxLines = 1) }
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = deleteArchiveOnFinish,
                        onCheckedChange = onDeleteArchiveOnFinishChange
                    )
                    Text("Permanently delete archive after successful extraction")
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(text = "OK")
            }
        },
        dismissButton = {
            Button(onClick = onDismiss) {
                Text(text = "Cancel")
            }
        }
    )
}

@Composable
fun BatchDeleteDialog(
    itemCount: Int,
    canMoveToTrash: Boolean,
    isBusy: Boolean,
    onMoveToTrash: () -> Unit,
    onDeletePermanently: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("Delete selected items") },
        text = { Text("Choose how to delete $itemCount selected item(s).") },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (canMoveToTrash) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isBusy,
                        onClick = onMoveToTrash
                    ) {
                        Text("Move to Trash")
                    }
                }
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy,
                    onClick = onDeletePermanently
                ) {
                    Text("Delete permanently")
                }
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy,
                    onClick = onDismiss
                ) {
                    Text("Cancel")
                }
            }
        }
    )
}

@Composable
fun CreateZipDialog(
    name: String,
    onNameChange: (String) -> Unit,
    isBusy: Boolean,
    onCreate: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("Create ZIP archive") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Archive name") },
                singleLine = true,
                enabled = !isBusy
            )
        },
        confirmButton = {
            Button(enabled = !isBusy, onClick = onCreate) {
                Text(if (isBusy) "Creating…" else "Create")
            }
        },
        dismissButton = {
            Button(enabled = !isBusy, onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun PermanentDeleteDialog(
    target: File,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permanently Delete") },
        text = { Text("Delete ${target.name} permanently? This cannot be undone.") },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("Delete")
            }
        },
        dismissButton = {
            Button(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun RenameItemDialog(
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("New name") },
                singleLine = true
            )
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("Rename")
            }
        },
        dismissButton = {
            Button(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileDetailBottomSheet(
    file: File,
    onDismiss: () -> Unit
) {
    val detailSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = detailSheetState
    ) {
        FileDetailSheetContent(file = file)
    }
}
