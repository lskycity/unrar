package com.lskycity.unrar

import android.content.Context
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class FileTransferOperation {
    MOVE,
    COPY
}

data class FileTransferRequest(
    val sources: List<File>,
    val operation: FileTransferOperation,
    val root: FileStorageRoot
)

suspend fun transferItemsWithToast(
    context: Context,
    sources: List<File>,
    destinationDirectory: File,
    operation: FileTransferOperation,
    storageRoots: List<File>,
    onSuccess: () -> Unit
): BatchActionSummary {
    val result = withContext(Dispatchers.IO) {
        val destinationPath = destinationDirectory.canonicalFile.toPath()
        val batchMoveIntoSelectedFolder = operation == FileTransferOperation.MOVE &&
            sources.any { source ->
                source.isDirectory && destinationPath.startsWith(source.canonicalFile.toPath())
            }
        sources.map { source ->
            currentCoroutineContext().ensureActive()
            val itemResult = if (batchMoveIntoSelectedFolder) {
                Result.failure<Unit>(
                    IOException("A selected folder cannot be moved into itself or another selected folder.")
                )
            } else {
                try {
                    transferItem(source, destinationDirectory, operation, storageRoots)
                    Result.success(Unit)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
            source to itemResult
        }
    }
    val successCount = result.count { it.second.isSuccess }
    val failures = result.filter { it.second.isFailure }
    if (successCount > 0) onSuccess()
    val verb = if (operation == FileTransferOperation.MOVE) "moved" else "copied"
    val message = if (failures.isEmpty()) {
        "$successCount item(s) $verb successfully."
    } else {
        "$successCount item(s) $verb; ${failures.size} failed. ${failures.first().second.exceptionOrNull()?.message.orEmpty()}"
    }
    Toast.makeText(
        context,
        message,
        if (failures.isEmpty()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
    ).show()
    return BatchActionSummary(successCount, failures.size)
}

private suspend fun transferItem(
    source: File,
    destinationDirectory: File,
    operation: FileTransferOperation,
    storageRoots: List<File>
) {
    currentCoroutineContext().ensureActive()
    if (!source.exists() || Files.isSymbolicLink(source.toPath())) {
        throw IOException("The selected item is unavailable or is a symbolic link.")
    }
    if (!destinationDirectory.isDirectory || !destinationDirectory.canWrite()) {
        throw IOException("The destination folder is unavailable or read-only.")
    }

    val sourcePath = source.canonicalFile.toPath()
    val destinationFolderPath = destinationDirectory.canonicalFile.toPath()
    val isSourceInKnownStorage = storageRoots.any { root ->
        sourcePath.startsWith(root.canonicalFile.toPath())
    }
    val isDestinationInKnownStorage = storageRoots.any { root ->
        destinationFolderPath.startsWith(root.canonicalFile.toPath())
    }
    if (!isSourceInKnownStorage || !isDestinationInKnownStorage) {
        throw IOException("The source or destination is outside available storage.")
    }
    if (destinationFolderPath.startsWith(sourcePath)) {
        throw IOException("A folder cannot be transferred into itself or one of its subfolders.")
    }

    val destination = File(destinationDirectory, source.name)
    val destinationPath = destination.canonicalFile.toPath()
    if (destinationPath == sourcePath) {
        throw IOException("The selected folder is already the item's current folder.")
    }
    if (destination.exists()) {
        throw IOException("An item named ${source.name} already exists in this folder.")
    }

    if (operation == FileTransferOperation.MOVE) {
        val sourceRoot = storageRoots.firstOrNull { sourcePath.startsWith(it.canonicalFile.toPath()) }
        val destinationRoot = storageRoots.firstOrNull {
            destinationFolderPath.startsWith(it.canonicalFile.toPath())
        }
        currentCoroutineContext().ensureActive()
        if (sourceRoot != null && sourceRoot.canonicalFile == destinationRoot?.canonicalFile &&
            runCatching { Files.move(source.toPath(), destination.toPath()) }.isSuccess
        ) {
            return
        }
    }

    currentCoroutineContext().ensureActive()
    copyEntry(source, destination, sourcePath)

    if (operation == FileTransferOperation.MOVE) {
        val sourceRemoved = withContext(NonCancellable) { source.deleteRecursively() }
        if (!sourceRemoved) {
            throw IOException("Copied to the destination, but could not remove the original item.")
        }
    }
}

private suspend fun copyEntry(source: File, destination: File, sourceRoot: java.nio.file.Path) {
    currentCoroutineContext().ensureActive()
    if (Files.isSymbolicLink(source.toPath())) {
        throw IOException("Symbolic links cannot be copied.")
    }
    val canonicalSource = source.canonicalFile.toPath()
    if (!canonicalSource.startsWith(sourceRoot)) {
        throw IOException("The item contains a path outside its original folder.")
    }

    when {
        source.isDirectory -> {
            if (!destination.mkdir()) {
                throw IOException("Failed to create folder ${destination.name}.")
            }
            try {
                source.listFiles()?.forEach { child ->
                    copyEntry(child, File(destination, child.name), sourceRoot)
                } ?: throw IOException("Failed to read folder ${source.name}.")
            } catch (error: Exception) {
                destination.deleteRecursively()
                throw error
            }
        }
        source.isFile -> {
            if (!destination.createNewFile()) {
                throw IOException("An item named ${destination.name} already exists in this folder.")
            }
            try {
                source.inputStream().use { input ->
                    destination.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
            } catch (error: Exception) {
                destination.delete()
                throw error
            }
        }
        else -> throw IOException("Unsupported item type: ${source.name}.")
    }
}
