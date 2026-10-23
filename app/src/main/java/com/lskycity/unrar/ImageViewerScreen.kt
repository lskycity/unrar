package com.lskycity.unrar

import android.app.Activity
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.request.ImageRequest
import me.saket.telephoto.ExperimentalTelephotoApi
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewerScreen(
    imagePaths: List<String>,
    initialIndex: Int,
    onClose: () -> Unit,
    onCurrentImageChanged: (String) -> Unit,
    onViewDetails: (File) -> Unit,
    onOpenWith: (File) -> Unit
) {
    if (imagePaths.isEmpty()) {
        return
    }

    BackHandler(onBack = onClose)

    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(imagePaths.indices),
        pageCount = { imagePaths.size }
    )
    var toolbarVisible by rememberSaveable { mutableStateOf(true) }
    var menuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(pagerState.currentPage, imagePaths) {
        menuExpanded = false
        onCurrentImageChanged(imagePaths[pagerState.currentPage.coerceIn(imagePaths.indices)])
    }
    val currentFile = remember(pagerState.currentPage, imagePaths) {
        File(imagePaths[pagerState.currentPage.coerceIn(imagePaths.indices)])
    }
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val window = remember(context) { context.findActivity()?.window }
    val toolbarVisibility by rememberUpdatedState(toolbarVisible)
    val insetsController = remember(window, view) {
        window?.let { WindowCompat.getInsetsController(it, view) }
    }

    SideEffect {
        insetsController?.apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (toolbarVisible) {
                show(WindowInsetsCompat.Type.systemBars())
            } else {
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(insetsController, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (toolbarVisibility) {
                    insetsController?.show(WindowInsetsCompat.Type.systemBars())
                } else {
                    insetsController?.hide(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        HorizontalPager(
            state = pagerState,
            key = { page -> imagePaths[page] },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            ZoomableImage(
                imagePath = imagePaths[page],
                onClick = { toolbarVisible = !toolbarVisible }
            )
        }

        if (toolbarVisible) {
            Surface(
                color = Color.Black.copy(alpha = 0.62f),
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                    Text(
                        text = currentFile.name,
                        color = Color.White,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_more_vert),
                                contentDescription = "More options",
                                tint = Color.White
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Details") },
                                onClick = {
                                    menuExpanded = false
                                    onViewDetails(currentFile)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Open with") },
                                onClick = {
                                    menuExpanded = false
                                    onOpenWith(currentFile)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomableImage(imagePath: String, onClick: () -> Unit) {
    val context = LocalContext.current
    val imageFile = remember(imagePath) { File(imagePath) }
    var loadFailed by remember(imagePath) { mutableStateOf(false) }
    val imageRequest = remember(imageFile, context) {
        ImageRequest.Builder(context)
            .data(imageFile)
            .listener(
                onSuccess = { _, _ -> loadFailed = false },
                onError = { _, _ -> loadFailed = true }
            )
            .build()
    }
    val zoomableState = rememberZoomableState(
        zoomSpec = ZoomSpec(maxZoomFactor = 6f)
    )

    Box(modifier = Modifier.fillMaxSize()) {
        ZoomableAsyncImage(
            model = imageRequest,
            state = rememberZoomableImageState(zoomableState),
            contentDescription = imageFile.name,
            contentScale = ContentScale.Fit,
            onDoubleClick = steppedDoubleClickZoom,
            onClick = { onClick() },
            modifier = Modifier.fillMaxSize()
        )
        if (loadFailed) {
            Icon(
                painter = painterResource(id = iconResForFile(imageFile)),
                contentDescription = imageFile.name,
                tint = Color.Unspecified,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

@OptIn(ExperimentalTelephotoApi::class)
private val steppedDoubleClickZoom = DoubleClickToZoomListener { state, centroid ->
    val transformation = state.contentTransformation
        .takeIf { it.isSpecified }
        ?: return@DoubleClickToZoomListener
    val scaleMetadata = transformation.scaleMetadata
    if ((state.zoomFraction ?: 0f) >= 0.99f) {
        state.resetZoom()
        return@DoubleClickToZoomListener
    }

    val currentZoom = scaleMetadata.userZoom
    when {
        currentZoom < 1.4f -> {
            state.zoomBy(zoomFactor = 1.8f / currentZoom, centroid = centroid)
        }
        currentZoom < 2.5f -> {
            state.zoomBy(zoomFactor = 3.2f / currentZoom, centroid = centroid)
        }
        currentZoom < 4.6f -> {
            state.zoomBy(zoomFactor = 6f / currentZoom, centroid = centroid)
        }
        else -> state.resetZoom()
    }
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
