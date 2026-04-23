package com.lskycity.unrar

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lskycity.unrar.ui.theme.UnrarTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

class PdfViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyKeepScreenOnPreference()
        enableEdgeToEdge()

        val filePath = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        if (filePath.isBlank()) {
            Toast.makeText(this, "PDF file path is missing.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val pdfFile = File(filePath)
        if (!pdfFile.exists() || !pdfFile.isFile) {
            Toast.makeText(this, "PDF file is not available.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        setContent {
            UnrarTheme {
                PdfViewerScreen(
                    file = pdfFile,
                    onBack = { finish() },
                    onOpenExternal = {
                        openFileWithExternalApp(this, pdfFile)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyKeepScreenOnPreference()
    }

    companion object {
        const val EXTRA_FILE_PATH = "extra_pdf_file_path"
    }
}

private class PdfPageBitmapCache(maxSizeKb: Int) : LruCache<Int, Bitmap>(maxSizeKb) {
    override fun sizeOf(key: Int, value: Bitmap): Int {
        return value.byteCount / 1024
    }
}

private class PdfDocument private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    val pageCount: Int
        get() = renderer.pageCount

    fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? {
        synchronized(renderer) {
            if (pageIndex !in 0 until renderer.pageCount) {
                return null
            }
            return renderer.openPage(pageIndex).use { page ->
                val width = targetWidthPx.coerceAtLeast(1)
                val scale = width.toFloat() / page.width.coerceAtLeast(1).toFloat()
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    fun close() {
        renderer.close()
        descriptor.close()
    }

    companion object {
        fun open(file: File, password: String?): Result<PdfDocument> {
            return runCatching {
                val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                try {
                    val renderer = if (Build.VERSION.SDK_INT >= 35 && !password.isNullOrEmpty()) {
                        val params = LoadParams.Builder()
                            .setPassword(password)
                            .build()
                        PdfRenderer(descriptor, params)
                    } else {
                        PdfRenderer(descriptor)
                    }
                    PdfDocument(descriptor, renderer)
                } catch (error: Throwable) {
                    descriptor.close()
                    throw error
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfViewerScreen(
    file: File,
    onBack: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val context = LocalContext.current
    var openAttempt by rememberSaveable(file.absolutePath) { mutableStateOf(0) }
    var password by rememberSaveable(file.absolutePath) { mutableStateOf("") }
    var showPasswordDialog by rememberSaveable(file.absolutePath) { mutableStateOf(false) }
    var passwordInput by rememberSaveable(file.absolutePath) { mutableStateOf("") }
    val documentResult = remember(file.absolutePath, file.lastModified(), openAttempt, password) {
        PdfDocument.open(file, password.ifBlank { null })
    }
    val document = documentResult.getOrNull()
    val supportsPdfPassword = remember { Build.VERSION.SDK_INT >= 35 }
    val hasMultiplePages = (document?.pageCount ?: 0) > 1
    val bitmapCache = remember(file.absolutePath) {
        val cacheSizeKb = (Runtime.getRuntime().maxMemory() / 1024L / 8L)
            .toInt()
            .coerceIn(8 * 1024, 64 * 1024)
        PdfPageBitmapCache(cacheSizeKb)
    }

    DisposableEffect(document, bitmapCache) {
        onDispose {
            document?.close()
            bitmapCache.evictAll()
        }
    }

    var pageIndex by rememberSaveable(file.absolutePath) { mutableStateOf(0) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var jumpPageInput by remember { mutableStateOf("") }
    val targetWidthPx = remember { 1600 }
    val renderedPage by produceState<Bitmap?>(
        initialValue = null,
        document,
        pageIndex,
        targetWidthPx,
        bitmapCache
    ) {
        value = if (document == null) {
            null
        } else {
            val cached = bitmapCache.get(pageIndex)
            if (cached != null && !cached.isRecycled) {
                cached
            } else {
                withContext(Dispatchers.IO) {
                    document.renderPage(pageIndex, targetWidthPx)
                }?.also { bitmap ->
                    bitmapCache.put(pageIndex, bitmap)
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Text(
                        text = file.name.ifBlank { "PDF Viewer" },
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (document != null) {
                        Box {
                            IconButton(onClick = { moreMenuExpanded = true }) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_more_vert),
                                    contentDescription = "More"
                                )
                            }
                            DropdownMenu(
                                expanded = moreMenuExpanded,
                                onDismissRequest = { moreMenuExpanded = false }
                            ) {
                                if (hasMultiplePages) {
                                    DropdownMenuItem(
                                        text = { Text("Jump to") },
                                        onClick = {
                                            moreMenuExpanded = false
                                            jumpPageInput = ""
                                            showJumpDialog = true
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Open with") },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onOpenExternal()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Save as picture") },
                                    onClick = {
                                        moreMenuExpanded = false
                                        val pageBitmap = renderedPage
                                        if (pageBitmap == null) {
                                            Toast.makeText(context, "Page is not ready yet.", Toast.LENGTH_SHORT).show()
                                        } else {
                                            val result = saveCurrentPageAsPicture(
                                                context = context,
                                                pdfFile = file,
                                                pageNumber = pageIndex + 1,
                                                bitmap = pageBitmap
                                            )
                                            if (result.isSuccess) {
                                                val outputFile = result.getOrNull()
                                                Toast.makeText(
                                                    context,
                                                    "Saved to ${outputFile?.absolutePath}",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            } else {
                                                val reason = result.exceptionOrNull()?.message ?: "Failed to save image."
                                                Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        if (document == null) {
            if (showPasswordDialog && supportsPdfPassword) {
                AlertDialog(
                    onDismissRequest = { showPasswordDialog = false },
                    title = { Text("Open Password PDF") },
                    text = {
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("Password") },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                password = passwordInput
                                showPasswordDialog = false
                                openAttempt++
                            }
                        ) {
                            Text("Open")
                        }
                    },
                    dismissButton = {
                        Button(onClick = { showPasswordDialog = false }) {
                            Text("Cancel")
                        }
                    }
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = documentResult.exceptionOrNull()?.message ?: "Failed to open PDF file.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Button(onClick = onOpenExternal) {
                    Text("Open with another app")
                }
                if (supportsPdfPassword) {
                    Button(
                        onClick = {
                            passwordInput = ""
                            showPasswordDialog = true
                        }
                    ) {
                        Text("Enter password")
                    }
                } else {
                    Text(
                        text = "Password-protected PDF in-app open needs Android 15 or above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
            return@Scaffold
        }

        val safePageCount = document.pageCount.coerceAtLeast(1)
        if (pageIndex >= safePageCount) {
            pageIndex = safePageCount - 1
        }
        if (showJumpDialog) {
            AlertDialog(
                onDismissRequest = { showJumpDialog = false },
                title = { Text("Jump to page") },
                text = {
                    OutlinedTextField(
                        value = jumpPageInput,
                        onValueChange = { jumpPageInput = it.filter(Char::isDigit) },
                        label = { Text("Page number (1-$safePageCount)") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val targetPage = jumpPageInput.toIntOrNull()
                            if (targetPage == null || targetPage !in 1..safePageCount) {
                                Toast.makeText(
                                    context,
                                    "Please input page number between 1 and $safePageCount.",
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@Button
                            }
                            pageIndex = targetPage - 1
                            showJumpDialog = false
                        }
                    ) {
                        Text("Go")
                    }
                },
                dismissButton = {
                    Button(onClick = { showJumpDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        var scale by remember(pageIndex) { mutableStateOf(1f) }
        var offset by remember(pageIndex) { mutableStateOf(Offset.Zero) }
        var containerSize by remember(pageIndex) { mutableStateOf(IntSize.Zero) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Button(
                    enabled = pageIndex > 0,
                    onClick = { pageIndex-- }
                ) {
                    Text("Prev")
                }
                Text(
                    text = "${pageIndex + 1} / ${document.pageCount}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Button(
                    enabled = pageIndex < document.pageCount - 1,
                    onClick = { pageIndex++ }
                ) {
                    Text("Next")
                }
            }

            if (renderedPage == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(top = 24.dp)
                            .size(24.dp)
                    )
                }
            } else {
                val pageBitmap = renderedPage ?: return@Column
                val imageWidth = pageBitmap.width.toFloat().coerceAtLeast(1f)
                val imageHeight = pageBitmap.height.toFloat().coerceAtLeast(1f)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxSize()
                        .onSizeChanged { containerSize = it }
                        .pointerInput(pageIndex, pageBitmap, containerSize) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val updatedScale = (scale * zoom).coerceIn(1f, 4f)
                                val size = containerSize
                                if (size.width <= 0 || size.height <= 0) {
                                    scale = updatedScale
                                    return@detectTransformGestures
                                }

                                val fitScale = min(
                                    size.width / imageWidth,
                                    size.height / imageHeight
                                )
                                val baseWidth = imageWidth * fitScale
                                val baseHeight = imageHeight * fitScale
                                val scaledWidth = baseWidth * updatedScale
                                val scaledHeight = baseHeight * updatedScale
                                val maxX = ((scaledWidth - size.width) / 2f).coerceAtLeast(0f)
                                val maxY = ((scaledHeight - size.height) / 2f).coerceAtLeast(0f)

                                scale = updatedScale
                                offset = if (updatedScale <= 1.01f) {
                                    Offset.Zero
                                } else {
                                    Offset(
                                        x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                        y = (offset.y + pan.y).coerceIn(-maxY, maxY)
                                    )
                                }
                            }
                        }
                ) {
                    Image(
                        bitmap = pageBitmap.asImageBitmap(),
                        contentDescription = "PDF page ${pageIndex + 1}",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                        contentScale = ContentScale.Fit
                    )
                }
            }
        }
    }
}

private fun buildUniquePageImageFile(
    outputDir: File,
    baseName: String,
    pageNumber: Int
): File {
    val safeBase = baseName.ifBlank { "pdf_page" }
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
    val filePrefix = "${safeBase}_page_${pageNumber}"
    var index = 0
    while (true) {
        val suffix = if (index == 0) "" else "_$index"
        val candidate = File(outputDir, "${filePrefix}${suffix}.png")
        if (!candidate.exists()) {
            return candidate
        }
        index++
    }
}

private fun saveCurrentPageAsPicture(
    context: android.content.Context,
    pdfFile: File,
    pageNumber: Int,
    bitmap: Bitmap
): Result<File> {
    return runCatching {
        val outputDir = pdfFile.parentFile
            ?: error("Current folder is not available.")
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            error("Cannot access current folder.")
        }
        val outputFile = buildUniquePageImageFile(
            outputDir = outputDir,
            baseName = pdfFile.nameWithoutExtension.ifBlank { "pdf_page" },
            pageNumber = pageNumber
        )
        FileOutputStream(outputFile).use { stream ->
            val compressed = bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            if (!compressed) {
                error("Failed to encode image.")
            }
            stream.flush()
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(outputFile.absolutePath),
            arrayOf("image/png"),
            null
        )
        outputFile
    }
}
