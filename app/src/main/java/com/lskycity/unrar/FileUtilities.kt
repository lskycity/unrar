package com.lskycity.unrar

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.util.Size
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import java.io.File
import java.util.Locale
import android.graphics.Color as AndroidColor

fun hasAllFilesAccessPermission(): Boolean = Environment.isExternalStorageManager()

fun shouldRequestNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return false
    }
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) != PackageManager.PERMISSION_GRANTED
}

fun sharedStorageRoot(): File = Environment.getExternalStorageDirectory()

data class FileStorageRoot(
    val name: String,
    val directory: File,
    val isPrimary: Boolean
)

fun availableFileStorageRoots(context: Context): List<FileStorageRoot> {
    val primaryRoot = sharedStorageRoot()
    val roots = mutableListOf(
        FileStorageRoot("Internal storage", primaryRoot, isPrimary = true)
    )
    val storageManager = context.getSystemService(StorageManager::class.java)
    storageManager.storageVolumes
        .asSequence()
        .filterNot { it.isPrimary }
        .filter { it.isRemovable }
        .filter {
            it.state == Environment.MEDIA_MOUNTED ||
                it.state == Environment.MEDIA_MOUNTED_READ_ONLY
        }
        .mapNotNull { volume ->
            val directory = volume.directory ?: return@mapNotNull null
            if (!directory.isDirectory) return@mapNotNull null
            FileStorageRoot(
                name = volume.getDescription(context),
                directory = directory,
                isPrimary = false
            )
        }
        .filterNot { root -> roots.any { it.directory.absolutePath == root.directory.absolutePath } }
        .forEach { roots.add(it) }
    return roots
}

fun File.isWithinDirectory(directory: File): Boolean {
    val path = absoluteFile.toPath().normalize()
    val rootPath = directory.absoluteFile.toPath().normalize()
    return path == rootPath || path.startsWith(rootPath)
}

fun isArchiveFile(file: File): Boolean {
    val lowerName = file.name.lowercase(Locale.US)
    return lowerName.endsWith(".rar") ||
        lowerName.endsWith(".zip") ||
        lowerName.endsWith(".7z") ||
        lowerName.endsWith(".tar") ||
        lowerName.endsWith(".tgz") ||
        lowerName.endsWith(".tar.gz") ||
        lowerName.endsWith(".tbz2") ||
        lowerName.endsWith(".tar.bz2") ||
        lowerName.endsWith(".txz") ||
        lowerName.endsWith(".tar.xz")
}

fun isImageFile(file: File): Boolean = file.extension.lowercase(Locale.US) in setOf(
    "jpg",
    "jpeg",
    "png",
    "gif",
    "bmp",
    "webp",
    "heic",
    "heif"
)

fun compareNaturalFileNames(first: String, second: String): Int {
    var firstIndex = 0
    var secondIndex = 0

    while (firstIndex < first.length && secondIndex < second.length) {
        val firstChar = first[firstIndex]
        val secondChar = second[secondIndex]

        if (firstChar in '0'..'9' && secondChar in '0'..'9') {
            val firstRunStart = firstIndex
            val secondRunStart = secondIndex
            while (firstIndex < first.length && first[firstIndex] in '0'..'9') firstIndex++
            while (secondIndex < second.length && second[secondIndex] in '0'..'9') secondIndex++

            var firstSignificantStart = firstRunStart
            var secondSignificantStart = secondRunStart
            while (firstSignificantStart < firstIndex && first[firstSignificantStart] == '0') {
                firstSignificantStart++
            }
            while (secondSignificantStart < secondIndex && second[secondSignificantStart] == '0') {
                secondSignificantStart++
            }

            val firstSignificantLength = firstIndex - firstSignificantStart
            val secondSignificantLength = secondIndex - secondSignificantStart
            if (firstSignificantLength != secondSignificantLength) {
                return firstSignificantLength.compareTo(secondSignificantLength)
            }
            for (digitOffset in 0 until firstSignificantLength) {
                val digitComparison = first[firstSignificantStart + digitOffset]
                    .compareTo(second[secondSignificantStart + digitOffset])
                if (digitComparison != 0) return digitComparison
            }

            val runLengthComparison = (firstIndex - firstRunStart)
                .compareTo(secondIndex - secondRunStart)
            if (runLengthComparison != 0) return runLengthComparison
        } else {
            val charComparison = firstChar.lowercaseChar().compareTo(secondChar.lowercaseChar())
            if (charComparison != 0) return charComparison
            firstIndex++
            secondIndex++
        }
    }

    val remainingLengthComparison = (first.length - firstIndex)
        .compareTo(second.length - secondIndex)
    if (remainingLengthComparison != 0) return remainingLengthComparison
    return first.compareTo(second)
}

fun isVideoFile(file: File): Boolean = file.extension.lowercase(Locale.US) in setOf(
    "mp4",
    "mkv",
    "avi",
    "mov",
    "wmv",
    "webm",
    "3gp",
    "m4v"
)

fun isPdfFile(file: File): Boolean = file.extension.equals("pdf", ignoreCase = true)

fun isTextFile(file: File): Boolean = file.extension.equals("txt", ignoreCase = true)

fun isAudioPlayableFile(file: File): Boolean = file.extension.lowercase(Locale.US) in setOf(
    "ogg",
    "mp3",
    "wav",
    "m4a",
    "aac",
    "flac"
)

private val TEXT_EXTENSIONS = setOf(
    "txt", "log", "md", "markdown", "json", "xml", "yaml", "yml",
    "ini", "cfg", "conf", "properties", "toml", "csv", "tsv",
    "kt", "kts", "java", "groovy", "gradle",
    "c", "h", "cpp", "cc", "cxx", "hpp",
    "py", "js", "jsx", "ts", "tsx",
    "html", "htm", "css", "scss",
    "sh", "bash", "zsh", "bat", "ps1",
    "go", "rs", "swift", "rb", "php", "sql"
)

private val TEXT_FILE_NAMES = setOf(
    "readme",
    "license",
    "changelog",
    "makefile",
    "dockerfile",
    ".gitignore",
    ".gitattributes",
    ".editorconfig"
)

fun isTextLikeFile(file: File): Boolean {
    if (!file.isFile) {
        return false
    }
    val lowerName = file.name.lowercase(Locale.US)
    if (lowerName in TEXT_FILE_NAMES) {
        return true
    }
    val extension = file.extension.lowercase(Locale.US)
    return extension in TEXT_EXTENSIONS
}

fun iconResForFile(file: File): Int {
    val extension = file.extension.lowercase(Locale.US)

    return when (extension) {
        in setOf("rar", "zip", "7z", "tar", "gz", "bz2", "xz") -> R.drawable.ic_file_archive
        in setOf("mp3", "wav", "flac", "aac", "m4a", "ogg") -> R.drawable.ic_file_audio
        in setOf("mp4", "mkv", "avi", "mov", "wmv", "webm") -> R.drawable.ic_file_video
        in setOf("pdf", "doc", "docx", "txt", "rtf", "md") -> R.drawable.ic_file_document
        else -> R.drawable.ic_file_generic
    }
}

fun loadImageThumbnail(file: File, targetSize: Int): Bitmap? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    return runCatching {
        ThumbnailUtils.createImageThumbnail(file, Size(targetSize, targetSize), null)
    }.getOrNull()
}

fun loadVideoThumbnail(file: File, targetSize: Int): Bitmap? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    return runCatching {
        ThumbnailUtils.createVideoThumbnail(file, Size(targetSize, targetSize), null)
    }.getOrNull()
}

fun loadPdfThumbnail(file: File, targetSize: Int): Bitmap? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    return runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                if (renderer.pageCount <= 0) {
                    return@use null
                }
                renderer.openPage(0).use { page ->
                    val pageWidth = page.width.coerceAtLeast(1)
                    val pageHeight = page.height.coerceAtLeast(1)
                    val scale = targetSize.toFloat() / maxOf(pageWidth, pageHeight).toFloat()
                    val bitmapWidth = (pageWidth * scale).toInt().coerceAtLeast(1)
                    val bitmapHeight = (pageHeight * scale).toInt().coerceAtLeast(1)
                    createBitmap(bitmapWidth, bitmapHeight).also { bitmap ->
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }.getOrNull()
}

fun formatLastModified(context: Context, lastModifiedMillis: Long): String {
    if (lastModifiedMillis <= 0L) {
        return ""
    }
    val now = System.currentTimeMillis()
    if (now >= lastModifiedMillis && now - lastModifiedMillis < DateUtils.DAY_IN_MILLIS) {
        return DateUtils.getRelativeTimeSpanString(
            lastModifiedMillis,
            now,
            DateUtils.MINUTE_IN_MILLIS
        ).toString()
    }
    return DateUtils.formatDateTime(
        context,
        lastModifiedMillis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
    )
}

fun formatFileSize(sizeInBytes: Long): String {
    if (sizeInBytes < 1024) {
        return "$sizeInBytes B"
    }

    val units = listOf("KB", "MB", "GB")
    var value = sizeInBytes.toDouble()
    var unitIndex = -1

    while (value >= 1024 && unitIndex < units.lastIndex) {
        value /= 1024
        unitIndex++
    }

    return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
}

fun isValidName(name: String): Boolean {
    if (name.isBlank()) {
        return false
    }
    val invalidChars = setOf('/', '\\')
    return name.none { it in invalidChars }
}

fun openAllFilesAccessSettings(context: Context) {
    val appSettingsIntent = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        "package:${context.packageName}".toUri()
    )
    val fallbackIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)

    try {
        context.startActivity(appSettingsIntent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(fallbackIntent)
    }
}

fun showRedToast(context: Context, message: String) {
    val styledText = SpannableString(message).apply {
        setSpan(
            ForegroundColorSpan(AndroidColor.RED),
            0,
            length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }
    Toast.makeText(context, styledText, Toast.LENGTH_LONG).show()
}
