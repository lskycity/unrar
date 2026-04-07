package com.lskycity.unrar

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.IOException

fun getTrashDirectory(): File = File(Environment.getExternalStorageDirectory(), ".LFolderTrash")

private const val TRASH_PREFS_NAME = "trash_registry"

fun moveItemToTrash(context: Context, item: File): Result<File> {
    if (!item.exists()) {
        return Result.failure(IOException("Item is not available."))
    }

    return runCatching {
        val trashDirectory = getTrashDirectory()
        if (!trashDirectory.exists() && !trashDirectory.mkdirs()) {
            throw IOException("Failed to create trash folder.")
        }

        val originalPath = item.absolutePath
        var candidate = File(trashDirectory, item.name)
        var index = 1
        while (candidate.exists()) {
            candidate = File(trashDirectory, buildIndexedName(item.name, index))
            index++
        }

        if (!item.renameTo(candidate)) {
            throw IOException("Failed to move item to trash.")
        }

        rememberTrashOrigin(context, candidate.absolutePath, originalPath)
        candidate
    }
}

fun clearTrash(context: Context): Result<Unit> {
    return runCatching {
        val trashDirectory = getTrashDirectory()
        if (!trashDirectory.exists()) {
            return@runCatching
        }

        trashDirectory.listFiles()?.forEach { item ->
            if (!item.deleteRecursively()) {
                throw IOException("Failed to delete ${item.name}.")
            }
        }

        context.getSharedPreferences(TRASH_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }
}

fun permanentlyDeleteTrashItem(context: Context, item: File): Result<Unit> {
    if (!item.exists()) {
        return Result.failure(IOException("Item is not available."))
    }

    return runCatching {
        if (!item.deleteRecursively()) {
            throw IOException("Failed to delete ${item.name}.")
        }

        removeTrashOrigin(context, item.absolutePath)
    }
}

fun recoverItemFromTrash(context: Context, item: File): Result<File> {
    if (!item.exists()) {
        return Result.failure(IOException("Item is not available."))
    }

    return runCatching {
        val originalPath = getOriginalPath(context, item.absolutePath)
        val preferredDestination = if (originalPath != null) {
            File(originalPath)
        } else {
            File(Environment.getExternalStorageDirectory(), item.name)
        }

        val destinationParent = preferredDestination.parentFile
            ?: throw IOException("Failed to determine recovery folder.")
        if (!destinationParent.exists() && !destinationParent.mkdirs()) {
            throw IOException("Failed to create recovery folder.")
        }

        val candidate = findAvailableDestination(preferredDestination)

        if (!item.renameTo(candidate)) {
            throw IOException("Failed to recover ${item.name}.")
        }

        removeTrashOrigin(context, item.absolutePath)
        candidate
    }
}

fun getTrashItemOriginalPath(context: Context, item: File): String? {
    return getOriginalPath(context, item.absolutePath)
}

private fun rememberTrashOrigin(context: Context, trashPath: String, originalPath: String) {
    context.getSharedPreferences(TRASH_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(trashPath, originalPath)
        .apply()
}

private fun getOriginalPath(context: Context, trashPath: String): String? {
    return context.getSharedPreferences(TRASH_PREFS_NAME, Context.MODE_PRIVATE)
        .getString(trashPath, null)
}

private fun removeTrashOrigin(context: Context, trashPath: String) {
    context.getSharedPreferences(TRASH_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .remove(trashPath)
        .apply()
}

private fun findAvailableDestination(preferredDestination: File): File {
    if (!preferredDestination.exists()) {
        return preferredDestination
    }

    val parent = preferredDestination.parentFile ?: return preferredDestination
    val originalName = preferredDestination.name
    var index = 1
    var candidate = File(parent, buildIndexedName(originalName, index))

    while (candidate.exists()) {
        index++
        candidate = File(parent, buildIndexedName(originalName, index))
    }

    return candidate
}

private fun buildIndexedName(originalName: String, index: Int): String {
    val extensionIndex = originalName.lastIndexOf('.')
    if (extensionIndex <= 0) {
        return "$originalName ($index)"
    }

    val baseName = originalName.substring(0, extensionIndex)
    val extension = originalName.substring(extensionIndex)
    return "$baseName ($index)$extension"
}
