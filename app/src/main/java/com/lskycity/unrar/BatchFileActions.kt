package com.lskycity.unrar

import android.content.Context
import android.widget.Toast
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BatchActionSummary(
    val succeeded: Int,
    val failed: Int
)

suspend fun deleteFilesWithToast(
    context: Context,
    files: List<File>,
    permanently: Boolean,
    storageRoots: List<File>,
    onSuccess: (Int) -> Unit
): BatchActionSummary {
    val results = withContext(Dispatchers.IO) {
        files.map { file ->
            file to runCatching {
                val canonicalPath = file.canonicalFile.toPath()
                if (storageRoots.none { canonicalPath.startsWith(it.canonicalFile.toPath()) }) {
                    throw IOException("${file.name} is outside available storage.")
                }
                if (permanently) {
                    if (!file.deleteRecursively()) throw IOException("Failed to delete ${file.name}.")
                } else {
                    moveItemToTrash(context, file).getOrThrow()
                }
            }
        }
    }
    val succeeded = results.count { it.second.isSuccess }
    val failed = results.filter { it.second.isFailure }
    if (succeeded > 0) onSuccess(succeeded)
    val action = if (permanently) "deleted permanently" else "moved to Trash"
    val message = if (failed.isEmpty()) {
        "$succeeded item(s) $action."
    } else {
        "$succeeded item(s) $action; ${failed.size} failed. ${failed.first().second.exceptionOrNull()?.message.orEmpty()}"
    }
    Toast.makeText(
        context,
        message,
        if (failed.isEmpty()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
    ).show()
    return BatchActionSummary(succeeded, failed.size)
}

suspend fun compressFilesToZipWithToast(
    context: Context,
    files: List<File>,
    currentDirectory: File,
    nameInput: String,
    storageRoots: List<File>,
    onSuccess: () -> Unit
): Boolean {
    val result = withContext(Dispatchers.IO) {
        runCatching {
            createZipArchive(files, currentDirectory, nameInput, storageRoots)
        }
    }
    return result.fold(
        onSuccess = { archive ->
            onSuccess()
            Toast.makeText(context, "Created ${archive.name}.", Toast.LENGTH_SHORT).show()
            true
        },
        onFailure = { error ->
            Toast.makeText(
                context,
                error.message ?: "Failed to create ZIP archive.",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    )
}

private fun createZipArchive(
    files: List<File>,
    currentDirectory: File,
    nameInput: String,
    storageRoots: List<File>
): File {
    val enteredName = nameInput.trim()
    if (!isValidName(enteredName) || enteredName == "." || enteredName == "..") {
        throw IOException("Invalid archive name.")
    }
    val archiveName = if (enteredName.endsWith(".zip", ignoreCase = true)) enteredName else "$enteredName.zip"
    val basePath = currentDirectory.canonicalFile.toPath()
    if (storageRoots.none { basePath.startsWith(it.canonicalFile.toPath()) }) {
        throw IOException("The destination folder is outside available storage.")
    }
    if (!currentDirectory.isDirectory || !currentDirectory.canWrite()) {
        throw IOException("The current folder is unavailable or read-only.")
    }

    val archive = File(currentDirectory, archiveName)
    if (archive.canonicalFile.parentFile?.toPath() != basePath) {
        throw IOException("Invalid archive destination.")
    }
    if (!archive.createNewFile()) {
        throw IOException("An item named $archiveName already exists here.")
    }

    try {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(archive))).use { zip ->
            files.forEach { source ->
                if (source.canonicalFile.parentFile?.toPath() != basePath ||
                    storageRoots.none { source.canonicalFile.toPath().startsWith(it.canonicalFile.toPath()) }
                ) {
                    throw IOException("${source.name} is outside the current folder.")
                }
                addToZip(source, source.name, source.canonicalFile.toPath(), zip)
            }
        }
    } catch (error: Exception) {
        archive.delete()
        throw error
    }
    return archive
}

private fun addToZip(
    source: File,
    entryName: String,
    sourceRoot: java.nio.file.Path,
    zip: ZipOutputStream
) {
    if (Files.isSymbolicLink(source.toPath())) {
        throw IOException("Symbolic links cannot be added to a ZIP archive.")
    }
    if (entryName.isBlank() || entryName == "." || entryName == ".." ||
        entryName.contains('\\') || entryName.startsWith('/')
    ) {
        throw IOException("A selected item has an invalid name.")
    }
    if (!source.canonicalFile.toPath().startsWith(sourceRoot)) {
        throw IOException("${source.name} contains a path outside its folder.")
    }

    if (source.isDirectory) {
        val directoryEntry = ZipEntry("$entryName/")
        zip.putNextEntry(directoryEntry)
        zip.closeEntry()
        val children = source.listFiles() ?: throw IOException("Failed to read ${source.name}.")
        children.sortedBy { it.name }.forEach { child ->
            addToZip(child, "$entryName/${child.name}", sourceRoot, zip)
        }
    } else if (source.isFile) {
        zip.putNextEntry(ZipEntry(entryName))
        BufferedInputStream(FileInputStream(source)).use { input -> input.copyTo(zip) }
        zip.closeEntry()
    } else {
        throw IOException("Unsupported item type: ${source.name}.")
    }
}
