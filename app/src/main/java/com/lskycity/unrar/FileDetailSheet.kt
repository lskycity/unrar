package com.lskycity.unrar

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FileDetailSheetContent(file: File) {
    val details by produceState<FileDetailInfo?>(initialValue = null, key1 = file.absolutePath, key2 = file.lastModified()) {
        value = withContext(Dispatchers.IO) {
            createFileDetailInfo(file)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Detail",
            style = MaterialTheme.typography.titleMedium
        )
        if (details == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Loading...")
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DetailTypeVisual(file = file, modifier = Modifier.size(128.dp))
            }
            DetailRow(label = "Name", value = details!!.name)
            DetailRow(label = "Type", value = details!!.typeText)
            if (!file.isDirectory) {
                DetailRow(label = "Size", value = details!!.sizeText)
            }
            DetailRow(label = "Last Modified", value = details!!.lastModifiedText)
            DetailRow(label = "Path", value = details!!.path)
            details!!.childCountText?.let { childCount ->
                DetailRow(label = "Child Count", value = childCount)
            }
            details!!.resolutionText?.let { resolution ->
                DetailRow(label = "Resolution", value = resolution)
            }
        }
    }
}

@Composable
private fun DetailTypeVisual(file: File, modifier: Modifier = Modifier) {
    if (isImageFile(file)) {
        val fallbackPainter = painterResource(id = iconResForFile(file))
        AsyncImage(
            model = file,
            contentDescription = "Type thumbnail",
            placeholder = fallbackPainter,
            error = fallbackPainter,
            fallback = fallbackPainter,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(8.dp))
        )
        return
    }

    val thumbnailBitmap by produceState<Bitmap?>(initialValue = null, key1 = file.absolutePath, key2 = file.lastModified()) {
        value = withContext(Dispatchers.IO) {
            when {
                isVideoFile(file) -> loadVideoThumbnail(file, 256)
                isPdfFile(file) -> loadPdfThumbnail(file, 256)
                else -> null
            }
        }
    }

    if (thumbnailBitmap != null) {
        Image(
            bitmap = thumbnailBitmap!!.asImageBitmap(),
            contentDescription = "Type thumbnail",
            modifier = modifier.clip(RoundedCornerShape(8.dp))
        )
    } else if (file.isDirectory) {
        Icon(
            painter = painterResource(id = R.drawable.ic_folder),
            contentDescription = "Folder",
            modifier = modifier,
            tint = Color.Unspecified
        )
    } else {
        Icon(
            painter = painterResource(id = iconResForFile(file)),
            contentDescription = "File type",
            modifier = modifier,
            tint = Color.Unspecified
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

private val FILE_DETAIL_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private data class FileDetailInfo(
    val typeText: String,
    val name: String,
    val sizeText: String,
    val lastModifiedText: String,
    val path: String,
    val childCountText: String? = null,
    val resolutionText: String? = null
)

private fun createFileDetailInfo(file: File): FileDetailInfo {
    val sizeText = if (file.isDirectory) {
        "--"
    } else {
        formatFileSize(file.length())
    }
    val childCountText = if (file.isDirectory) {
        "${file.listFiles()?.size ?: 0}"
    } else {
        null
    }
    val resolutionText = when {
        isImageFile(file) -> loadImageResolution(file)
        isVideoFile(file) -> loadVideoResolution(file)
        else -> null
    }

    return FileDetailInfo(
        typeText = resolveFileTypeText(file),
        name = file.name.ifBlank { file.absolutePath },
        sizeText = sizeText,
        lastModifiedText = formatAbsoluteDateTime(file.lastModified()),
        path = file.absolutePath,
        childCountText = childCountText,
        resolutionText = resolutionText
    )
}

private fun resolveFileTypeText(file: File): String {
    if (file.isDirectory) {
        return "Folder"
    }
    return when {
        isImageFile(file) -> "Image"
        isVideoFile(file) -> "Video"
        isPdfFile(file) -> "PDF"
        isArchiveFile(file) -> "Archive"
        else -> "File"
    }
}

private fun formatAbsoluteDateTime(lastModifiedMillis: Long): String {
    if (lastModifiedMillis <= 0L) {
        return "--"
    }
    val dateTime = LocalDateTime.ofInstant(
        Instant.ofEpochMilli(lastModifiedMillis),
        ZoneId.systemDefault()
    )
    return dateTime.format(FILE_DETAIL_TIME_FORMATTER)
}

private fun loadImageResolution(file: File): String? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    val options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
    }
    BitmapFactory.decodeFile(file.absolutePath, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) {
        return null
    }
    return "${options.outWidth} x ${options.outHeight}"
}

private fun loadVideoResolution(file: File): String? {
    if (!file.exists() || !file.isFile) {
        return null
    }
    return runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            if (width != null && height != null && width > 0 && height > 0) {
                "$width x $height"
            } else {
                null
            }
        } finally {
            retriever.release()
        }
    }.getOrNull()
}
