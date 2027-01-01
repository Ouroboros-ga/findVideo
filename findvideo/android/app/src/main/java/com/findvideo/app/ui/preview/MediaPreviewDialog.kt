package com.findvideo.app.ui.preview

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.findvideo.app.data.local.DownloadEntity
import com.findvideo.app.data.model.MediaItemDto
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun clampPanOffset(
    offset: Offset,
    scale: Float,
    containerSize: IntSize
): Offset {
    if (scale <= 1.01f || containerSize.width == 0 || containerSize.height == 0) {
        return Offset.Zero
    }
    val maxX = containerSize.width * (scale - 1f) / 2f
    val maxY = containerSize.height * (scale - 1f) / 2f
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY)
    )
}

@Composable
fun MediaPreviewDialog(
    item: DownloadEntity,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val mediaModel: Any = remember(item) {
        if (!item.mediaStoreUri.isNullOrBlank()) Uri.parse(item.mediaStoreUri) else File(item.localPath)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        SideEffect {
            val window = (dialogView.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setDimAmount(0f)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, dialogView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.filename,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭预览", tint = Color.White)
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .clipToBounds()
            ) {
                if (item.mediaType == "video" || item.mediaType == "audio") {
                    val player = remember(item.id) {
                        ExoPlayer.Builder(context).build().apply {
                            val uri = if (!item.mediaStoreUri.isNullOrBlank()) {
                                Uri.parse(item.mediaStoreUri)
                            } else {
                                Uri.fromFile(File(item.localPath))
                            }
                            setMediaItem(MediaItem.fromUri(uri))
                            prepare()
                            playWhenReady = true
                        }
                    }
                    DisposableEffect(player) {
                        onDispose { player.release() }
                    }
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                this.player = player
                                useController = true
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    ZoomableImageBox(
                        model = mediaModel,
                        contentDescription = item.filename,
                        isActivePage = true,
                        onZoomChanged = {}
                    )
                }
            }
        }
    }
}

@Composable
fun RemoteImagePreviewOverlay(
    images: List<MediaItemDto>,
    initialIndex: Int,
    baseUrl: String,
    cookie: String,
    onDownload: (MediaItemDto) -> Unit,
    onDismiss: () -> Unit
) {
    if (images.isEmpty()) return

    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    BackHandler(onBack = onDismiss)

    DisposableEffect(view) {
        val window = context.findActivity()?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, view) }
        val prevLightStatus = controller?.isAppearanceLightStatusBars
        val prevLightNav = controller?.isAppearanceLightNavigationBars
        if (controller != null) {
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
        onDispose {
            if (controller != null) {
                if (prevLightStatus != null) controller.isAppearanceLightStatusBars = prevLightStatus
                if (prevLightNav != null) controller.isAppearanceLightNavigationBars = prevLightNav
            }
        }
    }

    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, images.lastIndex),
        pageCount = { images.size }
    )
    val currentIndex = pagerState.currentPage
    val current = images[currentIndex]

    var isCurrentPageZoomed by remember { mutableStateOf(false) }
    var downloadHint by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentIndex) {
        isCurrentPageZoomed = false
    }

    LaunchedEffect(downloadHint) {
        if (downloadHint != null) {
            delay(1800)
            downloadHint = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Top bar with safe status bar insets
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (images.size > 1) {
                Text(
                    text = "${currentIndex + 1} / ${images.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge
                )
            }
            Text(
                text = current.filename,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭放大预览", tint = Color.White)
            }
        }

        // Middle pager area (never overlaps top or bottom bar)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val item = images[page]
                val imageUrl = if (item.previewUrl.startsWith("http")) {
                    item.previewUrl
                } else {
                    "$baseUrl${item.previewUrl}"
                }
                val request = remember(imageUrl, cookie) {
                    ImageRequest.Builder(context)
                        .data(imageUrl)
                        .apply { if (cookie.isNotBlank()) addHeader("Cookie", cookie) }
                        .build()
                }
                ZoomableImageBox(
                    model = request,
                    contentDescription = item.filename,
                    isActivePage = page == currentIndex,
                    onZoomChanged = { zoomed ->
                        if (page == currentIndex) {
                            isCurrentPageZoomed = zoomed
                        }
                    }
                )
            }

            if (images.size > 1 && !isCurrentPageZoomed) {
                if (currentIndex > 0) {
                    IconButton(
                        onClick = {
                            scope.launch { pagerState.animateScrollToPage(currentIndex - 1) }
                        },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 8.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                            contentDescription = "上一张",
                            tint = Color.White
                        )
                    }
                }
                if (currentIndex < images.lastIndex) {
                    IconButton(
                        onClick = {
                            scope.launch { pagerState.animateScrollToPage(currentIndex + 1) }
                        },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 8.dp)
                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "下一张",
                            tint = Color.White
                        )
                    }
                }
            }

            val hint = downloadHint
            if (hint != null) {
                Surface(
                    color = Color.Black.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                ) {
                    Text(
                        text = hint,
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // Bottom bar with safe navigation bar insets
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.65f))
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = current.label,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    onDownload(current)
                    downloadHint = "已加入下载"
                },
                shape = RoundedCornerShape(999.dp)
            ) {
                Icon(Icons.Outlined.Download, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("下载原图")
            }
        }
    }
}

@Composable
private fun ZoomableImageBox(
    model: Any,
    contentDescription: String,
    isActivePage: Boolean,
    onZoomChanged: (Boolean) -> Unit
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isActivePage) {
        if (!isActivePage && (scale != 1f || offset != Offset.Zero)) {
            scale = 1f
            offset = Offset.Zero
            onZoomChanged(false)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.2f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = 2.5f
                            val centerX = containerSize.width / 2f
                            val centerY = containerSize.height / 2f
                            val rawOffset = Offset(
                                x = (centerX - tapOffset.x) * (targetScale - 1f),
                                y = (centerY - tapOffset.y) * (targetScale - 1f)
                            )
                            scale = targetScale
                            offset = clampPanOffset(rawOffset, targetScale, containerSize)
                        }
                        onZoomChanged(scale > 1.02f)
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val touchSlop = viewConfiguration.touchSlop
                    var zoomAcc = 1f
                    var panAcc = Offset.Zero
                    var pastTouchSlop = false

                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val pointerCount = event.changes.count { it.pressed }
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (!pastTouchSlop) {
                                zoomAcc *= zoomChange
                                panAcc += panChange
                                val centroidSize = event.changes.size
                                val zoomMotion = abs(1f - zoomAcc) * (if (centroidSize > 1) 100f else 0f)
                                val panMotion = panAcc.getDistance()
                                if (pointerCount >= 2 || zoomMotion > touchSlop || panMotion > touchSlop) {
                                    pastTouchSlop = true
                                }
                            }

                            if (pastTouchSlop) {
                                val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
                                val zoomed = nextScale > 1.01f
                                if (pointerCount >= 2) {
                                    // Pinch zoom + multi-finger pan: always handle and consume
                                    scale = nextScale
                                    offset = if (zoomed) {
                                        clampPanOffset(offset + panChange, nextScale, containerSize)
                                    } else {
                                        Offset.Zero
                                    }
                                    onZoomChanged(nextScale > 1.02f)
                                    event.changes.forEach {
                                        if (it.positionChanged()) it.consume()
                                    }
                                } else if (scale > 1.01f) {
                                    // Single-finger pan when zoomed: yield horizontal swipe if pinned at left/right edge
                                    val candidate = clampPanOffset(offset + panChange, nextScale, containerSize)
                                    val pinnedAtHorizontalEdge = abs(candidate.x - offset.x) < 0.5f &&
                                        abs(panChange.x) > 0.5f &&
                                        abs(panChange.x) > abs(panChange.y)
                                    if (!pinnedAtHorizontalEdge) {
                                        scale = nextScale
                                        offset = candidate
                                        onZoomChanged(nextScale > 1.02f)
                                        event.changes.forEach {
                                            if (it.positionChanged()) it.consume()
                                        }
                                    }
                                }
                                // When pointerCount == 1 and scale <= 1.01f, leave unconsumed for HorizontalPager
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        AsyncImage(
            model = model,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        )
    }
}
