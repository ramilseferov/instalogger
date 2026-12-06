package com.instalogger.app.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.HighlightEntity
import com.instalogger.app.data.local.HighlightMediaEntity
import com.instalogger.app.engine.media.PostDownloadState
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.VaultPlaybackBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun InstagramStoryViewer(
    highlight: HighlightEntity,
    mediaList: List<HighlightMediaEntity>,
    initialIndex: Int = 0,
    isLoading: Boolean = false,
    hasSession: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onNavigateToSession: (() -> Unit)? = null,
    onDeleteItem: ((HighlightMediaEntity) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as? InstaLoggerApp }
    val viewerScope = rememberCoroutineScope()
    val downloadStates by (app?.mediaDownloadOrchestrator?.downloadStates
        ?: remember { kotlinx.coroutines.flow.MutableStateFlow<Map<String, PostDownloadState>>(emptyMap()) })
        .collectAsStateWithLifecycle()

    val viewerStage = when {
        isLoading && mediaList.isEmpty() -> 0
        mediaList.isEmpty() -> 1
        else -> 2
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        AnimatedContent(
            targetState = viewerStage,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(180))
            },
            label = "story_viewer_stage",
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) { stage ->
            when (stage) {
                0 -> {
                    StorySkeletonLoadingOverlay(
                        highlight = highlight,
                        onDismiss = onDismiss
                    )
                }
                1 -> {
                    HighlightEmptyOverlay(
                        highlight = highlight,
                        hasSession = hasSession,
                        onRetry = onRetry,
                        onNavigateToSession = onNavigateToSession,
                        onDismiss = onDismiss
                    )
                }
                else -> {
                    StoryMediaStage(
                        highlight = highlight,
                        mediaList = mediaList,
                        initialIndex = initialIndex,
                        app = app,
                        downloadStates = downloadStates,
                        viewerScope = viewerScope,
                        onRetry = onRetry,
                        onDeleteItem = onDeleteItem,
                        onDismiss = onDismiss
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryMediaStage(
    highlight: HighlightEntity,
    mediaList: List<HighlightMediaEntity>,
    initialIndex: Int,
    app: InstaLoggerApp?,
    downloadStates: Map<String, PostDownloadState>,
    viewerScope: kotlinx.coroutines.CoroutineScope,
    onRetry: (() -> Unit)?,
    onDeleteItem: ((HighlightMediaEntity) -> Unit)?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    var currentIndex by remember(highlight.id, initialIndex) {
        mutableIntStateOf(initialIndex.coerceIn(0, (mediaList.size - 1).coerceAtLeast(0)))
    }
    var isPaused by remember { mutableStateOf(false) }
    var currentProgress by remember { mutableFloatStateOf(0f) }
    var activeDurationMs by remember { mutableLongStateOf(5000L) }

    val safeIndex = currentIndex.coerceIn(0, mediaList.size - 1)
    val currentMedia = mediaList[safeIndex]
    val isVideo = currentMedia.mediaType == "video" ||
        currentMedia.localPath.contains(".mp4", ignoreCase = true) ||
        currentMedia.localPath.contains(".webm", ignoreCase = true)

    var isMediaFrameReady by remember(currentMedia.id) { mutableStateOf(false) }
    var hasMediaLoadError by remember(currentMedia.id, currentMedia.mediaUrl) { mutableStateOf(false) }

    val mediaMeta by produceState(
        initialValue = StoryMediaResolved(
            localFile = null,
            diskBytes = currentMedia.fileSize,
            isArchivedOnDisk = !currentMedia.localPath.startsWith("http") &&
                (currentMedia.fileSize > 0L || currentMedia.downloadStatus == "complete" || currentMedia.downloadStatus == "completed"),
            videoPlaybackUri = if (isVideo && currentMedia.mediaUrl.isNotBlank()) Uri.parse(currentMedia.mediaUrl) else null,
            imageModel = currentMedia.mediaUrl
        ),
        key1 = currentMedia.id,
        key2 = currentMedia.localPath,
        key3 = currentMedia.downloadStatus
    ) {
        value = withContext(Dispatchers.IO) {
            val file = File(currentMedia.localPath)
            val exists = !currentMedia.localPath.startsWith("http") && file.exists() && file.length() > 0L
            val bytes = if (exists) file.length() else currentMedia.fileSize
            val videoUri = if (isVideo) {
                if (exists) {
                    VaultPlaybackBridge.prepareShareableUri(context, file, "mp4")?.first
                        ?: currentMedia.mediaUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                } else {
                    currentMedia.mediaUrl.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                }
            } else {
                null
            }
            val imgModel: Any = if (exists) file else currentMedia.mediaUrl
            StoryMediaResolved(
                localFile = if (exists) file else null,
                diskBytes = bytes,
                isArchivedOnDisk = exists,
                videoPlaybackUri = videoUri,
                imageModel = imgModel
            )
        }
    }

    val coverModel by produceState<Any?>(
        initialValue = highlight.coverUrl.takeIf { it.isNotBlank() },
        key1 = highlight.localCoverPath,
        key2 = highlight.coverUrl
    ) {
        value = withContext(Dispatchers.IO) {
            highlight.localCoverPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                ?: highlight.coverUrl.takeIf { it.isNotBlank() }
        }
    }

    fun advanceOrDismiss() {
        if (currentIndex < mediaList.size - 1) {
            currentIndex++
            currentProgress = 0f
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(currentMedia.id) {
        currentProgress = 0f
        activeDurationMs = if (isVideo) 15_000L else 5_000L
    }

    // Image story timer (videos drive progress directly via StreamingVideoPlayer)
    val stepIntervalMs = 50L
    LaunchedEffect(safeIndex, isPaused, activeDurationMs, isVideo, isMediaFrameReady, hasMediaLoadError) {
        if (isVideo || !isMediaFrameReady || hasMediaLoadError) return@LaunchedEffect
        if (currentProgress >= 1f) currentProgress = 0f
        while (isActive) {
            delay(stepIntervalMs)
            if (!isPaused) {
                val stepFraction = stepIntervalMs.toFloat() / activeDurationMs.coerceAtLeast(1000L).toFloat()
                currentProgress += stepFraction
                if (currentProgress >= 1f) {
                    currentProgress = 1f
                    advanceOrDismiss()
                    break
                }
            }
        }
    }

    val mediaAlpha by animateFloatAsState(
        targetValue = if (isMediaFrameReady) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "story_media_reveal"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(safeIndex, mediaList.size) {
                    detectTapGestures(
                        onPress = {
                            isPaused = true
                            tryAwaitRelease()
                            isPaused = false
                        },
                        onTap = { offset ->
                            val screenWidth = size.width
                            if (offset.x < screenWidth * 0.35f) {
                                if (currentIndex > 0) {
                                    currentIndex--
                                    currentProgress = 0f
                                } else {
                                    onDismiss()
                                }
                            } else {
                                advanceOrDismiss()
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            if (!isMediaFrameReady) {
                StoryShimmerBackdrop(modifier = Modifier.fillMaxSize())
            }

            if (isVideo) {
                val uri = mediaMeta.videoPlaybackUri
                if (uri != null) {
                    key(currentMedia.id, uri) {
                        StreamingVideoPlayer(
                            mediaUri = uri,
                            showControls = false,
                            loopPlayback = false,
                            externalPaused = isPaused,
                            onDurationReady = { dur ->
                                if (dur > 1_000L) activeDurationMs = dur
                            },
                            onProgressFraction = { frac ->
                                currentProgress = frac.coerceIn(0f, 1f)
                            },
                            onCompleted = { advanceOrDismiss() },
                            onFirstFrameRendered = { isMediaFrameReady = true },
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(mediaAlpha)
                        )
                    }
                }
            } else {
                val imgRequest = remember(context, mediaMeta.imageModel) {
                    ImageRequest.Builder(context)
                        .data(mediaMeta.imageModel)
                        .crossfade(220)
                        .build()
                }
                AsyncImage(
                    model = imgRequest,
                    contentDescription = highlight.title,
                    contentScale = ContentScale.Fit,
                    onSuccess = {
                        hasMediaLoadError = false
                        isMediaFrameReady = true
                    },
                    onError = {
                        hasMediaLoadError = true
                        isMediaFrameReady = true
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(mediaAlpha)
                )
            }

            if (hasMediaLoadError) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 28.dp)
                        .clip(ShapeTokens.MediumShape)
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.highlight_empty_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    if (onRetry != null) {
                        OutlinedButton(
                            onClick = {
                                hasMediaLoadError = false
                                isMediaFrameReady = false
                                onRetry()
                            },
                            shape = ShapeTokens.SmallShape
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_refresh_list),
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                mediaList.forEachIndexed { idx, _ ->
                    val segmentProgress = when {
                        idx < safeIndex -> 1f
                        idx == safeIndex -> currentProgress.coerceIn(0f, 1f)
                        else -> 0f
                    }

                    val barShape = RoundedCornerShape(2.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.5.dp)
                            .clip(barShape)
                            .background(Color.White.copy(alpha = 0.35f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(segmentProgress)
                                .background(Color.White)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = highlight.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = highlight.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (currentMedia.isVanished || (!highlight.id.startsWith("active_story:") && highlight.isVanished)) {
                            Surface(
                                color = Color(0xFFE11D48),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.story_status_deleted),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    val timeFormat = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
                    val sizePart = remember(mediaMeta.diskBytes) {
                        val b = mediaMeta.diskBytes
                        when {
                            b >= 1024L * 1024L -> String.format(Locale.US, " · %.2f MB", b / (1024.0 * 1024.0))
                            b >= 1024L -> String.format(Locale.US, " · %.1f KB", b / 1024.0)
                            b > 0L -> " · $b B"
                            else -> ""
                        }
                    }
                    val normalizedTakenAt = remember(currentMedia.takenAt, currentMedia.archivedAt) {
                        TimestampNormalizer.toEpochMillis(
                            currentMedia.takenAt,
                            fallbackMs = TimestampNormalizer.toEpochMillis(currentMedia.archivedAt, fallbackMs = System.currentTimeMillis())
                        )
                    }
                    Text(
                        text = "${safeIndex + 1}/${mediaList.size} · ${timeFormat.format(Date(normalizedTakenAt))}$sizePart",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }

                val dlState = downloadStates[currentMedia.id]
                val isArchivedOnDisk = mediaMeta.isArchivedOnDisk
                val isActivelyDownloading = dlState?.isActive == true
                val isItemPaused = dlState?.isPaused == true || currentMedia.downloadStatus == "paused"

                if (app != null && !currentMedia.isVanished) {
                    IconButton(
                        onClick = {
                            val hlTitle = if (highlight.id.startsWith("active_story:")) null else highlight.title
                            when {
                                isActivelyDownloading -> {
                                    app.mediaDownloadOrchestrator.pauseDownload(currentMedia.id)
                                    Toast.makeText(context, context.getString(R.string.story_viewer_status_paused), Toast.LENGTH_SHORT).show()
                                }
                                isArchivedOnDisk -> {
                                    Toast.makeText(context, context.getString(R.string.story_viewer_status_archived), Toast.LENGTH_SHORT).show()
                                }
                                else -> {
                                    app.mediaDownloadOrchestrator.enqueueHighlightMedia(
                                        item = currentMedia,
                                        highlightTitle = hlTitle,
                                        userInitiated = true,
                                        forceRedownload = false
                                    )
                                    Toast.makeText(context, context.getString(R.string.story_archive_toast_queued_format, 1), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        when {
                            isActivelyDownloading -> {
                                CircularProgressIndicator(
                                    color = AccentBlue,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            isArchivedOnDisk -> {
                                Icon(
                                    imageVector = Icons.Default.CloudDone,
                                    contentDescription = stringResource(R.string.story_viewer_status_archived),
                                    tint = StatusGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            isItemPaused -> {
                                Icon(
                                    imageVector = Icons.Default.PlayCircleOutline,
                                    contentDescription = stringResource(R.string.dl_action_resume),
                                    tint = StatusAmber,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = stringResource(R.string.story_viewer_btn_archive),
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                if (onDeleteItem != null) {
                    IconButton(
                        onClick = { onDeleteItem(currentMedia) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.story_archive_delete_item_title),
                            tint = Color(0xFFFF6B81),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                val shareableFile = mediaMeta.localFile
                if (shareableFile != null) {
                    IconButton(
                        onClick = {
                            viewerScope.launch {
                                val fallbackExt = if (isVideo) "mp4" else "jpg"
                                val prepared = withContext(Dispatchers.IO) {
                                    VaultPlaybackBridge.prepareShareableUri(context, shareableFile, fallbackExt)
                                }
                                try {
                                    if (prepared != null) {
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = prepared.second
                                            putExtra(Intent.EXTRA_STREAM, prepared.first)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.action_export_media)))
                                    }
                                } catch (_: Exception) {
                                    Toast.makeText(context, context.getString(R.string.error_share_media), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.action_export_media),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                SheetCloseButton(
                    onClick = onDismiss,
                    contentDescription = stringResource(R.string.action_close),
                    isDarkOverlay = true
                )
            }
        }
    }
}

private data class StoryMediaResolved(
    val localFile: File?,
    val diskBytes: Long,
    val isArchivedOnDisk: Boolean,
    val videoPlaybackUri: Uri?,
    val imageModel: Any
)

@Composable
private fun rememberDarkShimmerBrush(): Brush {
    val transition = rememberInfiniteTransition(label = "story_shimmer")
    val translate by transition.animateFloat(
        initialValue = -350f,
        targetValue = 1150f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "story_shimmer_offset"
    )
    return Brush.linearGradient(
        colors = listOf(
            Color(0xFF13161E),
            Color(0xFF232938),
            Color(0xFF13161E)
        ),
        start = Offset(translate - 260f, translate - 260f),
        end = Offset(translate + 260f, translate + 260f)
    )
}

@Composable
private fun StoryShimmerBackdrop(modifier: Modifier = Modifier) {
    val shimmer = rememberDarkShimmerBrush()
    Box(
        modifier = modifier
            .background(Color.Black)
            .padding(horizontal = 14.dp, vertical = 92.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(22.dp))
                .background(shimmer)
        )
    }
}

@Composable
private fun StorySkeletonLoadingOverlay(
    highlight: HighlightEntity,
    onDismiss: () -> Unit
) {
    val shimmer = rememberDarkShimmerBrush()
    val coverModel by produceState<Any?>(
        initialValue = highlight.coverUrl.takeIf { it.isNotBlank() },
        key1 = highlight.localCoverPath,
        key2 = highlight.coverUrl
    ) {
        value = withContext(Dispatchers.IO) {
            highlight.localCoverPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                ?: highlight.coverUrl.takeIf { it.isNotBlank() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        StoryShimmerBackdrop(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val segCount = highlight.mediaCount.coerceIn(1, 6)
                repeat(segCount) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(shimmer)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = highlight.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(shimmer)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = highlight.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .width(110.dp)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(shimmer)
                    )
                }

                SheetCloseButton(
                    onClick = onDismiss,
                    contentDescription = stringResource(R.string.action_close),
                    isDarkOverlay = true
                )
            }
        }
    }
}

@Composable
private fun HighlightEmptyOverlay(
    highlight: HighlightEntity,
    hasSession: Boolean,
    onRetry: (() -> Unit)?,
    onNavigateToSession: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val coverModel by produceState<Any?>(
        initialValue = highlight.coverUrl.takeIf { it.isNotBlank() },
        key1 = highlight.localCoverPath,
        key2 = highlight.coverUrl
    ) {
        value = withContext(Dispatchers.IO) {
            highlight.localCoverPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                ?: highlight.coverUrl.takeIf { it.isNotBlank() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
            .systemBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        SheetCloseButton(
            onClick = onDismiss,
            contentDescription = stringResource(R.string.action_close),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp),
            isDarkOverlay = true
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel,
                    contentDescription = highlight.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape)
                )
            }

            Text(
                text = highlight.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Text(
                text = stringResource(
                    if (!hasSession) R.string.highlight_session_required_title else R.string.highlight_empty_title
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(
                    if (!hasSession) R.string.highlight_session_required_desc else R.string.highlight_empty_desc
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (!hasSession && onNavigateToSession != null) {
                    Button(
                        onClick = {
                            onDismiss()
                            onNavigateToSession()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = ShapeTokens.MediumShape,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                    ) {
                        Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_login_session),
                            maxLines = 2,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                if (onRetry != null) {
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = ShapeTokens.MediumShape
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_refresh_list),
                            color = Color.White,
                            maxLines = 2,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
