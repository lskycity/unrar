package com.lskycity.unrar

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

fun openFileWithExternalApp(context: Context, file: File) {
    if (!file.exists() || !file.isFile) {
        Toast.makeText(context, "File is not available.", Toast.LENGTH_SHORT).show()
        return
    }

    val fileUri = createExternalFileUri(context, file) ?: return
    val mimeType = resolveMimeType(file)

    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(fileUri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    try {
        context.startActivity(viewIntent)
    } catch (_: ActivityNotFoundException) {
        if (mimeType != "*/*") {
            val fallbackIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(fileUri, "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            try {
                context.startActivity(fallbackIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall through to the message below.
            }
        }

        Toast.makeText(context, "No app can open this file type.", Toast.LENGTH_SHORT).show()
    }
}

fun openFileForEditingWithExternalApp(context: Context, file: File) {
    if (!file.exists() || !file.isFile) {
        Toast.makeText(context, "File is not available.", Toast.LENGTH_SHORT).show()
        return
    }

    val fileUri = createExternalFileUri(context, file) ?: return
    val mimeType = resolveMimeType(file)

    val editIntent = Intent(Intent.ACTION_EDIT).apply {
        setDataAndType(fileUri, mimeType)
        clipData = ClipData.newUri(context.contentResolver, file.name, fileUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    try {
        context.startActivity(Intent.createChooser(editIntent, "Open with").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    } catch (_: ActivityNotFoundException) {
        openFileWithExternalApp(context, file)
    }
}

fun openFileInAppOrExternal(context: Context, file: File) {
    if (isPdfFile(file)) {
        val intent = Intent(context, PdfViewerActivity::class.java).apply {
            putExtra(PdfViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            openFileWithExternalApp(context, file)
        }
        return
    }
    openFileWithExternalApp(context, file)
}

fun shareFile(context: Context, file: File) {
    if (!file.exists() || !file.isFile) {
        Toast.makeText(context, "File is not available.", Toast.LENGTH_SHORT).show()
        return
    }

    val fileUri = createExternalFileUri(context, file) ?: return
    val mimeType = resolveMimeType(file)

    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, fileUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    try {
        context.startActivity(Intent.createChooser(shareIntent, "Share file").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app can share this file.", Toast.LENGTH_SHORT).show()
    }
}

fun resolveMimeType(file: File): String {
    val extension = file.extension.lowercase(Locale.US)
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
}

private fun createExternalFileUri(context: Context, file: File): Uri? {
    val isInAvailableStorage = availableFileStorageRoots(context).any { root ->
        file.isWithinDirectory(root.directory)
    }
    if (!file.isFile || !isInAvailableStorage) {
        Toast.makeText(context, "File is no longer available on this storage.", Toast.LENGTH_SHORT).show()
        return null
    }

    return try {
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    } catch (_: IllegalArgumentException) {
        Toast.makeText(context, "File cannot be shared from this storage.", Toast.LENGTH_SHORT).show()
        null
    }
}
