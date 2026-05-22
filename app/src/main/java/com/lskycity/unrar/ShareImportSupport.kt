package com.lskycity.unrar

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ShareImportPayload(
    val fileUris: List<Uri>,
    val text: String?,
    val subject: String?
) {
    val isEmpty: Boolean
        get() = fileUris.isEmpty() && text.isNullOrBlank()

    companion object {
        fun from(intent: Intent): ShareImportPayload {
            val uris = linkedSetOf<Uri>()

            when (intent.action) {
                Intent.ACTION_SEND -> {
                    intent.extraStreamUri()?.let { uris.add(it) }
                }

                Intent.ACTION_SEND_MULTIPLE -> {
                    uris.addAll(intent.extraStreamUris())
                }
            }

            intent.clipData?.let { clipData ->
                for (index in 0 until clipData.itemCount) {
                    clipData.getItemAt(index).uri?.let { uris.add(it) }
                }
            }

            return ShareImportPayload(
                fileUris = uris.toList(),
                text = intent.sharedTextFromExtrasOrClip(),
                subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
            )
        }
    }
}

data class ShareImportResult(
    val importedFiles: List<File>,
    val failures: List<String>
) {
    val hasFailures: Boolean
        get() = failures.isNotEmpty()
}

fun importSharedPayload(
    context: Context,
    payload: ShareImportPayload,
    destinationDirectory: File
): ShareImportResult {
    if (payload.isEmpty) {
        return ShareImportResult(
            importedFiles = emptyList(),
            failures = listOf("No shared files or text were found.")
        )
    }

    val failures = mutableListOf<String>()
    val importedFiles = mutableListOf<File>()

    val directoryReady = runCatching {
        if (!destinationDirectory.exists()) {
            destinationDirectory.mkdirs()
        }
        destinationDirectory.isDirectory && destinationDirectory.canWrite()
    }.getOrDefault(false)

    if (!directoryReady) {
        return ShareImportResult(
            importedFiles = emptyList(),
            failures = listOf("The selected folder is not writable.")
        )
    }

    payload.text?.takeIf { it.isNotBlank() }?.let { text ->
        runCatching {
            writeSharedTextFile(payload.subject, text, destinationDirectory)
        }.onSuccess { importedFiles.add(it) }
            .onFailure { failures.add("Text: ${it.message ?: "failed to save"}") }
    }

    payload.fileUris.forEach { uri ->
        val displayName = context.displayNameForUri(uri)
        runCatching {
            copySharedUriToDirectory(context, uri, displayName, destinationDirectory)
        }.onSuccess { importedFiles.add(it) }
            .onFailure {
                failures.add("${displayName ?: uri}: ${it.message ?: "failed to copy"}")
            }
    }

    return ShareImportResult(importedFiles = importedFiles, failures = failures)
}

private fun writeSharedTextFile(
    subject: String?,
    text: String,
    destinationDirectory: File
): File {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val rawName = subject?.takeIf { it.isNotBlank() } ?: "shared_text_$timestamp"
    val fileName = safeFileName(rawName).ensureExtension("txt")
    val destination = uniqueDestinationFile(destinationDirectory, fileName)

    destination.writeText(text)
    return destination
}

private fun copySharedUriToDirectory(
    context: Context,
    uri: Uri,
    displayName: String?,
    destinationDirectory: File
): File {
    val rawName = displayName
        ?: uri.lastPathSegment?.substringAfterLast('/')
        ?: "shared_file"
    val fileName = safeFileName(rawName).withMimeExtensionIfMissing(context, uri)
    val destination = uniqueDestinationFile(destinationDirectory, fileName)

    context.contentResolver.openInputStream(uri).use { input ->
        requireNotNull(input) { "Cannot open shared file." }
        destination.outputStream().use { output ->
            input.copyTo(output)
        }
    }
    return destination
}

private fun Context.displayNameForUri(uri: Uri): String? {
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

private fun uniqueDestinationFile(directory: File, fileName: String): File {
    val safeName = fileName.ifBlank { "shared_file" }
    var destination = File(directory, safeName)
    if (!destination.exists()) {
        return destination
    }

    val dotIndex = safeName.lastIndexOf('.')
    val hasExtension = dotIndex > 0 && dotIndex < safeName.lastIndex
    val baseName = if (hasExtension) safeName.substring(0, dotIndex) else safeName
    val extension = if (hasExtension) safeName.substring(dotIndex) else ""

    var suffix = 1
    while (destination.exists()) {
        destination = File(directory, "$baseName ($suffix)$extension")
        suffix++
    }
    return destination
}

private fun safeFileName(rawName: String): String {
    val replaced = rawName
        .trim()
        .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
        .trim('.', ' ')
    val collapsed = replaced.replace(Regex("""_+"""), "_")
    if (collapsed.length <= MAX_FILE_NAME_LENGTH) {
        return collapsed.ifBlank { "shared_file" }
    }

    val dotIndex = collapsed.lastIndexOf('.')
    val hasExtension = dotIndex > 0 && dotIndex < collapsed.lastIndex
    if (!hasExtension) {
        return collapsed.take(MAX_FILE_NAME_LENGTH).ifBlank { "shared_file" }
    }

    val extension = collapsed.substring(dotIndex).take(MAX_EXTENSION_LENGTH)
    val baseLength = (MAX_FILE_NAME_LENGTH - extension.length).coerceAtLeast(1)
    val baseName = collapsed.substring(0, dotIndex).take(baseLength).trim('.', ' ')
    return "${baseName.ifBlank { "shared_file" }}$extension"
}

private fun String.ensureExtension(extension: String): String {
    return if (endsWith(".$extension", ignoreCase = true)) this else "$this.$extension"
}

private fun String.withMimeExtensionIfMissing(context: Context, uri: Uri): String {
    if (lastIndexOf('.') > 0) {
        return this
    }

    val mimeType = context.contentResolver.getType(uri) ?: return this
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: return this
    return ensureExtension(extension)
}

@Suppress("DEPRECATION")
private fun Intent.extraStreamUri(): Uri? {
    return getParcelableExtra(Intent.EXTRA_STREAM)
}

@Suppress("DEPRECATION")
private fun Intent.extraStreamUris(): List<Uri> {
    return getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
}

private fun Intent.sharedTextFromExtrasOrClip(): String? {
    getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let {
        return it
    }

    clipData?.let { clipData ->
        val textItems = buildList {
            for (index in 0 until clipData.itemCount) {
                clipData.getItemAt(index).text?.toString()?.takeIf { it.isNotBlank() }?.let {
                    add(it)
                }
            }
        }
        if (textItems.isNotEmpty()) {
            return textItems.joinToString(separator = "\n")
        }
    }

    return null
}

private const val MAX_FILE_NAME_LENGTH = 120
private const val MAX_EXTENSION_LENGTH = 16
