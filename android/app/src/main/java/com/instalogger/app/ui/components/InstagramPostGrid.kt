package com.instalogger.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.engine.media.PostDownloadState
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.icons.InstagramIcons
import com.instalogger.app.ui.theme.*
import com.instalogger.app.util.ArchiveDirectoryManager
import com.instalogger.app.util.FormatUtils
import com.instalogger.app.util.VaultPlaybackBridge
import com.instalogger.app.util.cleanDisplayText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

private val TileBottomScrim = Brush.verticalGradient(
    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.56f))
)

@Composable
fun InstagramPostGrid(
    posts: List<PostEntity>,
    onPostClick: (PostEntity) -> Unit,
    downloadStates: Map<String, PostDownloadState> = emptyMap(),
    modifier: Modifier = Modifier
) {
    if (posts.isEmpty()) {
        UnifiedEmptyState(
            title = stringResource(R.string.empty_target_posts),
            description = "",
            icon = InstagramIcons.PostsGrid,
            modifier = modifier.fillMaxSize()
        )
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(1.5.dp),
        horizontalArrangement = Arrangement.spacedBy(1.5.dp),
        verticalArrangement = Arrangement.spacedBy(1.5.dp)
    ) {
        items(posts, key = { it.id }) { post ->
            PostGridItem(
                post = post,
                downloadState = downloadStates[post.id] ?: PostDownloadState.Idle,
                onClick = { onPostClick(post) }
            )
        }
    }
}

/**
 * Modern Instagram 4:5 portrait grid tile with minimal, uncluttered indicators:
 * - Top-right: crisp Reels / Carousel glyph (or compact active download ring)
 * - Top-left: clean Vanished indicator only when removed
 * - Bottom-left: subtle scrim + heart count (if available)
 * - Bottom-right: subtle bookmark dot when archived offline in Vault
 */
@Composable
fun PostGridItem(
    post: PostEntity,
    onClick: () -> Unit,
    downloadState: PostDownloadState = PostDownloadState.Idle,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val resolvedPair by produceState<Pair<Any, Boolean>>(
        initialValue = (post.displayUrl.ifBlank { "" }) to (!post.localPath.isNullOrBlank()),
        key1 = post.id,
        key2 = post.localThumbPath,
        key3 = post.localPath
    ) {
        value = withContext(Dispatchers.IO) {
            val thumbFile = post.localThumbPath?.let { File(it) }
            val localFile = post.localPath?.let { File(it) }
            val localImageFile = localFile?.takeIf {
                !it.name.contains(".mp4", ignoreCase = true) && !it.name.contains(".webm", ignoreCase = true)
            }
            val extArchive = File(ArchiveDirectoryManager.getArchiveDirectory(context), "${post.username}/posts/${post.id}.jpg")
            val model: Any = when {
                thumbFile != null && thumbFile.exists() && thumbFile.length() > 0L -> thumbFile
                localImageFile != null && localImageFile.exists() && localImageFile.length() > 0L -> localImageFile
                extArchive.exists() && extArchive.length() > 0L -> extArchive
                post.displayUrl.isNotBlank() -> post.displayUrl
                else -> ""
            }
            val archived = localFile != null && localFile.exists()
            model to archived
        }
    }
    val resolvedModel = resolvedPair.first
    val isArchivedOffline = resolvedPair.second

    val tileImageRequest = remember(context, resolvedModel) {
        ImageRequest.Builder(context)
            .data(resolvedModel)
            .size(400)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(0.8f) // Authentic modern Instagram 4:5 portrait ratio
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .bouncyClickable(pressScale = 0.97f, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = tileImageRequest,
            contentDescription = post.caption ?: post.id,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        // Subtle bottom gradient only when bottom overlays are visible
        if (post.likeCount > 0 || (isArchivedOffline && !downloadState.isActive)) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(TileBottomScrim)
            )
        }

        if (post.isVanished) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(InstagramVanishedRose.copy(alpha = 0.92f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = stringResource(R.string.badge_vanished),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }

        // Top-right minimal Instagram media indicator (Download Ring / Carousel / Reels)
        if (downloadState.isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(InstagramOverlayScrim),
                contentAlignment = Alignment.Center
            ) {
                if (downloadState is PostDownloadState.Downloading && downloadState.progress > 0f) {
                    CircularProgressIndicator(
                        progress = { (downloadState.progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = AccentBlue,
                        trackColor = Color.White.copy(alpha = 0.25f)
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = AccentBlue
                    )
                }
            }
        } else if (post.slideCount > 1 || post.mediaType == "carousel") {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(InstagramTileScrim),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = InstagramIcons.Carousel,
                    contentDescription = "Carousel",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        } else if (post.isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(InstagramTileScrim),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = InstagramIcons.Reels,
                    contentDescription = "Reel",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }

        // Bottom-left crisp minimal heart count
        if (post.likeCount > 0) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = InstagramIcons.HeartFilled,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    text = FormatUtils.formatCompactNumber(post.likeCount.toLong()),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }

        // Bottom-right subtle Vault Saved Bookmark glyph
        if (isArchivedOffline && !downloadState.isActive) {
            Icon(
                imageVector = InstagramIcons.SaveFilled,
                contentDescription = "Vault Archived",
                tint = StatusGreen,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(13.dp)
            )
        }
    }
}

@Composable
fun InstagramPostViewerDialog(
    post: PostEntity,
    targetAvatarModel: Any? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp

    val assets by app.database.mediaAssetDao()
        .getAssetsForPostFlow(post.id)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val archivedCommentsCount by app.database.postCommentDao()
        .getCommentsCountForPostFlow(post.id)
        .collectAsStateWithLifecycle(initialValue = 0)
    val downloadStates by app.mediaDownloadOrchestrator.downloadStates.collectAsStateWithLifecycle()
    val downloadState = downloadStates[post.id] ?: PostDownloadState.Idle
    var showCommentsSheet by remember(post.id) { mutableStateOf(false) }
    var showDeletePostDialog by remember(post.id) { mutableStateOf(false) }
    val viewerScope = rememberCoroutineScope()

    val timeFormat = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
    val formattedDate = timeFormat.format(Date(post.postedAt))

    // Resolve carousel slides or single-post virtual slide
    val slides: List<ViewerSlide> = remember(post, assets) {
        if (assets.isNotEmpty()) {
            assets.map { asset ->
                val isVid = asset.mediaType == "video"
                val vaultFile = asset.localVaultPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                val thumbFile = asset.thumbVaultPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                val previewModel: Any = when {
                    thumbFile != null -> thumbFile
                    !isVid && vaultFile != null -> vaultFile
                    asset.remoteUrl.isNotBlank() && !isVid -> asset.remoteUrl
                    post.displayUrl.isNotBlank() -> post.displayUrl
                    else -> ""
                }
                ViewerSlide(
                    isVideo = isVid,
                    previewModel = previewModel,
                    mediaFile = vaultFile,
                    providerName = asset.providerName,
                    durationSeconds = asset.durationSeconds
                )
            }
        } else {
            val localFile = post.localPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            val thumbFile = post.localThumbPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            val localImageFile = localFile?.takeIf { !it.name.contains(".mp4", ignoreCase = true) && !it.name.contains(".webm", ignoreCase = true) }
            val extArchive = File(ArchiveDirectoryManager.getArchiveDirectory(context), "${post.username}/posts/${post.id}.jpg")
            val previewModel: Any = when {
                thumbFile != null -> thumbFile
                localImageFile != null -> localImageFile
                extArchive.exists() && extArchive.length() > 0L -> extArchive
                post.displayUrl.isNotBlank() -> post.displayUrl
                else -> ""
            }
            listOf(
                ViewerSlide(
                    isVideo = post.isVideo,
                    previewModel = previewModel,
                    mediaFile = localFile,
                    providerName = post.downloadEngine,
                    durationSeconds = post.durationSeconds
                )
            )
        }
    }

    val pagerState = rememberPagerState(pageCount = { slides.size.coerceAtLeast(1) })
    val activeSlide = slides.getOrElse(pagerState.currentPage) { slides.first() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            color = Color.Black
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .displayCutoutPadding()
            ) {
                // Instagram-style Post Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (targetAvatarModel != null) {
                            AsyncImage(
                                model = targetAvatarModel,
                                contentDescription = post.username,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .border(1.2.dp, InstagramStoryGradientBrush, CircleShape)
                                    .padding(2.dp)
                                    .clip(CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(SurfaceVariantDark),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = InstagramIcons.ProfileOutlined,
                                    contentDescription = post.username,
                                    tint = TextSecondaryDark,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = post.username,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val engineLabel = activeSlide.providerName ?: post.downloadEngine
                                if (!engineLabel.isNullOrBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .clip(ShapeTokens.PillShape)
                                            .background(AccentBlue.copy(alpha = 0.22f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = engineLabel,
                                            color = AccentBlueLight,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                            Text(
                                text = formattedDate,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondaryDark
                            )
                        }
                    }

                    if (slides.size > 1) {
                        Box(
                            modifier = Modifier
                                .clip(ShapeTokens.PillShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "${pagerState.currentPage + 1}/${slides.size}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }

                    SheetCloseButton(
                        onClick = onDismiss,
                        contentDescription = stringResource(R.string.action_close),
                        isDarkOverlay = true
                    )
                }

                // Middle Media Preview Area (HorizontalPager for Carousels & Single Posts)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        val slide = slides[page]
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(
                                model = slide.previewModel,
                                contentDescription = post.caption ?: post.id,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )

                            if (slide.isVideo) {
                                Box(
                                    modifier = Modifier
                                        .size(62.dp)
                                        .clip(CircleShape)
                                        .background(InstagramOverlayScrim)
                                        .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                                        .bouncyClickable {
                                            val file = slide.mediaFile
                                            if (file != null && file.exists()) {
                                                try {
                                                    val prepared = VaultPlaybackBridge.prepareShareableUri(context, file, "mp4")
                                                    if (prepared != null) {
                                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                                            setDataAndType(prepared.first, prepared.second)
                                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        }
                                                        context.startActivity(intent)
                                                    } else {
                                                        Toast.makeText(context, context.getString(R.string.error_open_video_player), Toast.LENGTH_SHORT).show()
                                                    }
                                                } catch (_: Exception) {
                                                    Toast.makeText(context, context.getString(R.string.error_open_video_player), Toast.LENGTH_SHORT).show()
                                                }
                                            } else {
                                                app.mediaDownloadOrchestrator.enqueuePost(
                                                    post = post,
                                                    userInitiated = true,
                                                    forceRedownload = false
                                                )
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (slide.mediaFile != null) InstagramIcons.VideoPlay else Icons.Default.Download,
                                        contentDescription = "Play Video",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (downloadState !is PostDownloadState.Idle) {
                    DownloadStatusStrip(
                        state = downloadState,
                        onCancel = { app.mediaDownloadOrchestrator.cancelDownload(post.id) }
                    )
                }

                // Authentic Instagram Action Chrome (Heart, Comment, Paper-Plane Share ... Save/Bookmark right-aligned)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(InstagramViewerChromeDark)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Likes indicator
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 6.dp)
                            ) {
                                Icon(
                                    imageVector = InstagramIcons.HeartFilled,
                                    contentDescription = stringResource(R.string.likes_count_format, post.likeCount),
                                    tint = InstagramLikeRed,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = FormatUtils.formatCompactNumber(post.likeCount.toLong()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            // Comment button (>= 48dp touch height)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(ShapeTokens.SmallShape)
                                    .testTag("post_viewer_comments_btn")
                                    .bouncyClickable(pressScale = 0.94f) { showCommentsSheet = true }
                                    .padding(horizontal = 8.dp)
                            ) {
                                Icon(
                                    imageVector = InstagramIcons.CommentBubble,
                                    contentDescription = stringResource(R.string.comments_sheet_title),
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                                val displayCommentCount = maxOf(post.commentCount, archivedCommentsCount)
                                Text(
                                    text = FormatUtils.formatCompactNumber(displayCommentCount.toLong()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (archivedCommentsCount > 0) {
                                    Icon(
                                        imageVector = InstagramIcons.Verified,
                                        contentDescription = null,
                                        tint = StatusGreen,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }

                            // Instagram Paper-Plane Share / Export button (48dp touch target)
                            IconButton(
                                onClick = {
                                    val file = activeSlide.mediaFile
                                    if (file != null && file.exists()) {
                                        try {
                                            val fallbackExt = if (activeSlide.isVideo) "mp4" else "jpg"
                                            val prepared = VaultPlaybackBridge.prepareShareableUri(context, file, fallbackExt)
                                            if (prepared != null) {
                                                val intent = Intent(Intent.ACTION_SEND).apply {
                                                    type = prepared.second
                                                    putExtra(Intent.EXTRA_STREAM, prepared.first)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(intent, context.getString(R.string.action_export_media)))
                                            } else {
                                                Toast.makeText(context, context.getString(R.string.error_share_media), Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (_: Exception) {
                                            Toast.makeText(context, context.getString(R.string.error_share_media), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        Toast.makeText(context, context.getString(R.string.error_media_not_local), Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("post_viewer_share_btn")
                            ) {
                                Icon(
                                    imageVector = InstagramIcons.SharePlane,
                                    contentDescription = stringResource(R.string.action_export_media),
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        // Right utility cluster: Open on Instagram, Delete, and Right-aligned Instagram Bookmark (Vault Save/Redownload)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val uri = Uri.parse("https://instagram.com/p/${post.id}")
                                    val intent = Intent(Intent.ACTION_VIEW, uri)
                                    try {
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        Toast.makeText(context, context.getString(R.string.error_open_instagram), Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("post_viewer_open_ig_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = stringResource(R.string.view_on_instagram),
                                    tint = TextSecondaryDark,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            IconButton(
                                onClick = { showDeletePostDialog = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("post_viewer_delete_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_delete_post),
                                    tint = StatusRed,
                                    modifier = Modifier.size(21.dp)
                                )
                            }

                            // Instagram Bookmark = Vault Save / Redownload HD
                            IconButton(
                                onClick = {
                                    if (downloadState.isActive) {
                                        app.mediaDownloadOrchestrator.cancelDownload(post.id)
                                    } else {
                                        app.mediaDownloadOrchestrator.enqueuePost(
                                            post = post,
                                            userInitiated = true,
                                            forceRedownload = true
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("post_viewer_save_btn")
                            ) {
                                Icon(
                                    imageVector = when {
                                        downloadState.isActive -> Icons.Default.Close
                                        activeSlide.mediaFile != null -> InstagramIcons.SaveFilled
                                        else -> InstagramIcons.SaveOutlined
                                    },
                                    contentDescription = stringResource(
                                        if (activeSlide.mediaFile != null) R.string.action_redownload_hd else R.string.action_download_hd
                                    ),
                                    tint = when {
                                        downloadState.isActive -> StatusRed
                                        activeSlide.mediaFile != null -> StatusGreen
                                        else -> Color.White
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    val caption = post.caption?.cleanDisplayText()
                    if (!caption.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        Spacer(modifier = Modifier.height(8.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 120.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 4.dp)
                        ) {
                            Text(
                                text = caption,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.88f),
                                lineHeight = 18.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        TextButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Instagram Caption", caption))
                                Toast.makeText(context, context.getString(R.string.msg_caption_copied), Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_copy_caption),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = AccentBlue
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCommentsSheet) {
        PostCommentsBottomSheet(
            post = post,
            onDismiss = { showCommentsSheet = false }
        )
    }

    if (showDeletePostDialog) {
        AlertDialog(
            onDismissRequest = { showDeletePostDialog = false },
            title = { Text(stringResource(R.string.dialog_delete_post_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.dialog_delete_post_desc, post.id)) },
            confirmButton = {
                Button(
                    onClick = {
                        showDeletePostDialog = false
                        app.mediaDownloadOrchestrator.deleteDownloadedMedia(post.id, deleteVaultFiles = true)
                        viewerScope.launch(Dispatchers.IO) {
                            app.database.mediaAssetDao().deleteAssetsForPost(post.id)
                            app.database.postDao().deletePostById(post.id)
                            app.database.postCommentDao().deleteCommentsForPost(post.id)
                            val remaining = app.database.postDao().getPostsCountForUser(post.username).toLong()
                            app.database.targetDao().getTarget(post.username)?.let { cur ->
                                if (cur.mediaCount > remaining) {
                                    app.database.targetDao().insertTarget(cur.copy(mediaCount = remaining))
                                }
                            }
                        }
                        Toast.makeText(context, context.getString(R.string.msg_post_deleted), Toast.LENGTH_SHORT).show()
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRed)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeletePostDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }
}

private data class ViewerSlide(
    val isVideo: Boolean,
    val previewModel: Any,
    val mediaFile: File?,
    val providerName: String?,
    val durationSeconds: Int?
)

@Composable
private fun DownloadStatusStrip(
    state: PostDownloadState,
    onCancel: () -> Unit
) {
    val label = when (state) {
        is PostDownloadState.Queued -> stringResource(R.string.download_stage_queued)
        is PostDownloadState.Extracting -> stringResource(R.string.download_stage_extracting)
        is PostDownloadState.Downloading -> {
            val base = stringResource(R.string.download_stage_downloading, state.progress.toInt())
            val extra = listOfNotNull(
                state.detail?.takeIf { it.isNotBlank() },
                state.etaSeconds.takeIf { it > 0L }?.let { "${it}s" }
            ).joinToString(" · ")
            if (extra.isNotBlank()) "$base ($extra)" else base
        }
        is PostDownloadState.Merging -> stringResource(R.string.download_stage_merging)
        is PostDownloadState.Encrypting -> stringResource(R.string.download_stage_encrypting)
        is PostDownloadState.Paused -> stringResource(R.string.download_stage_paused)
        is PostDownloadState.Completed -> stringResource(R.string.download_stage_completed)
        is PostDownloadState.Cancelled -> stringResource(R.string.download_stage_cancelled)
        is PostDownloadState.Failed -> stringResource(R.string.download_stage_failed, state.message)
        is PostDownloadState.Idle -> ""
    }

    val accent = when (state) {
        is PostDownloadState.Completed -> StatusGreen
        is PostDownloadState.Failed -> StatusRed
        is PostDownloadState.Paused -> StatusAmber
        is PostDownloadState.Cancelled -> TextSecondaryDark
        else -> AccentBlue
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(InstagramViewerChromeDark)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (state.isActive) {
                TextButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel_download),
                        color = StatusRed,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (state.isActive) {
            if (state is PostDownloadState.Downloading && state.progress > 0f) {
                LinearProgressIndicator(
                    progress = { (state.progress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.15f)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.15f)
                )
            }
        }
    }
}
