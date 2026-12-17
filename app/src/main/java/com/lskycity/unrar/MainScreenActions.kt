package com.lskycity.unrar

import android.content.Context
import android.content.Intent
import android.widget.Toast
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

suspend fun moveItemToTrashWithToast(
    context: Context,
    file: File,
    onSuccess: () -> Unit
) {
    val result = withContext(Dispatchers.IO) {
        moveItemToTrash(context, file)
    }
    if (result.isSuccess) {
        onSuccess()
        Toast.makeText(context, "${file.name} moved to trash.", Toast.LENGTH_SHORT).show()
    } else {
        Toast.makeText(
            context,
            result.exceptionOrNull()?.message ?: "Failed to move item to trash.",
            Toast.LENGTH_LONG
        ).show()
    }
}

fun createFolderWithToast(
    context: Context,
    directory: File,
    name: String,
    onSuccess: () -> Unit
): Boolean {
    val folderName = name.trim()
    if (!isValidName(folderName)) {
        Toast.makeText(context, "Invalid folder name.", Toast.LENGTH_SHORT).show()
        return false
    }
    val created = File(directory, folderName).mkdir()
    if (created) {
        onSuccess()
        Toast.makeText(context, "Folder created.", Toast.LENGTH_SHORT).show()
    } else {
        Toast.makeText(context, "Failed to create folder.", Toast.LENGTH_LONG).show()
    }
    return created
}

fun createTextFileWithToast(
    context: Context,
    directory: File,
    name: String,
    onSuccess: () -> Unit
): Boolean {
    val inputName = name.trim()
    if (!isValidName(inputName)) {
        Toast.makeText(context, "Invalid file name.", Toast.LENGTH_SHORT).show()
        return false
    }
    val fileName = if (inputName.contains('.')) inputName else "$inputName.txt"
    val newFile = File(directory, fileName)
    val created = runCatching {
        newFile.createNewFile()
    }.getOrDefault(false)

    if (created) {
        onSuccess()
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
    return created
}

fun renameItemWithToast(
    context: Context,
    target: File,
    newNameInput: String,
    onSuccess: () -> Unit
): Boolean {
    val newName = newNameInput.trim()
    if (!isValidName(newName)) {
        Toast.makeText(context, "Invalid name.", Toast.LENGTH_SHORT).show()
        return false
    }
    if (newName == target.name) {
        return true
    }
    val parent = target.parentFile
    if (parent == null || !parent.exists()) {
        Toast.makeText(context, "Parent folder is unavailable.", Toast.LENGTH_LONG).show()
        return false
    }
    val destination = File(parent, newName)
    if (destination.exists()) {
        Toast.makeText(context, "A file/folder with this name already exists.", Toast.LENGTH_LONG).show()
        return false
    }

    val renamed = target.renameTo(destination)
    if (renamed) {
        onSuccess()
        Toast.makeText(context, "Renamed successfully.", Toast.LENGTH_SHORT).show()
    } else {
        Toast.makeText(context, "Failed to rename ${target.name}.", Toast.LENGTH_LONG).show()
    }
    return renamed
}

private enum class SetItemHiddenResult {
    SUCCESS,
    PARENT_UNAVAILABLE,
    DESTINATION_EXISTS,
    RENAME_FAILED
}

suspend fun setItemHiddenWithToast(
    context: Context,
    target: File,
    hidden: Boolean,
    onSuccess: () -> Unit
): Boolean {
    val currentlyHidden = target.name.startsWith('.')
    if (currentlyHidden == hidden) {
        return true
    }

    val newName = if (hidden) ".${target.name}" else target.name.drop(1)
    if (!isValidName(newName)) {
        Toast.makeText(context, "Invalid name.", Toast.LENGTH_SHORT).show()
        return false
    }

    val result = withContext(Dispatchers.IO) {
        val parent = target.parentFile
        if (parent == null || !parent.exists()) {
            SetItemHiddenResult.PARENT_UNAVAILABLE
        } else {
            val destination = File(parent, newName)
            when {
                destination.exists() -> SetItemHiddenResult.DESTINATION_EXISTS
                target.renameTo(destination) -> SetItemHiddenResult.SUCCESS
                else -> SetItemHiddenResult.RENAME_FAILED
            }
        }
    }

    when (result) {
        SetItemHiddenResult.SUCCESS -> {
            onSuccess()
            Toast.makeText(
                context,
                if (hidden) "${target.name} hidden." else "${target.name} unhidden.",
                Toast.LENGTH_SHORT
            ).show()
            return true
        }
        SetItemHiddenResult.PARENT_UNAVAILABLE -> {
            Toast.makeText(context, "Parent folder is unavailable.", Toast.LENGTH_LONG).show()
        }
        SetItemHiddenResult.DESTINATION_EXISTS -> {
            Toast.makeText(context, "A file/folder with this name already exists.", Toast.LENGTH_LONG).show()
        }
        SetItemHiddenResult.RENAME_FAILED -> {
            Toast.makeText(context, "Failed to update ${target.name}.", Toast.LENGTH_LONG).show()
        }
    }
    return false
}

suspend fun deleteItemPermanentlyWithToast(
    context: Context,
    target: File,
    onSuccess: () -> Unit
) {
    val deleted = withContext(Dispatchers.IO) {
        if (target.isDirectory) {
            target.deleteRecursively()
        } else {
            target.delete()
        }
    }
    if (deleted) {
        onSuccess()
        Toast.makeText(context, "${target.name} deleted.", Toast.LENGTH_SHORT).show()
    } else {
        Toast.makeText(context, "Failed to delete ${target.name}.", Toast.LENGTH_LONG).show()
    }
}

fun handleArchiveClick(
    context: Context,
    file: File,
    queueState: ExtractionQueueState,
    onShowDialog: (String) -> Unit
) {
    val archivePath = file.absolutePath
    val activeTask = queueState.activeTask
    val queuedPosition = queueState.pendingTasks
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
            onShowDialog(archivePath)
        }
    }
}
