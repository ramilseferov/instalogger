package com.instalogger.app.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.CommentMediaCacheManager
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Compact, rounded inline preview card for a comment GIF / sticker attachment.
 * Streams from cloud through the shared deduplicated Coil cache (`cgif_<dedupKey>`)
 * with automatic multi-URL fallback (normalized Giphy CDN, preview, etc.) and software bitmap decoding.
 */
@Composable
fun CommentInlineGifCard(
    comment: PostCommentEntity,
    onOpenGif: (PostCommentEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val candidates = remember(comment.id, comment.mediaAttachmentKey, comment.mediaAttachmentUrl, comment.mediaPreviewUrl) {
        CommentMediaCacheManager.buildCandidateUrls(comment)
    }
    if (candidates.isEmpty()) return

    var candidateIdx by remember(comment.id, candidates) { mutableIntStateOf(0) }
    val activeUrl = candidates.getOrElse(candidateIdx) { candidates.first() }
    val dedupKey = remember(comment.id, comment.mediaAttachmentKey, activeUrl) {
        CommentMediaCacheManager.resolveDedupKey(comment) ?: comment.id
    }
    val imageRequest = remember(dedupKey, activeUrl, candidateIdx) {
        CommentMediaCacheManager.buildInlineImageRequest(
            context = context,
            dedupKey = dedupKey,
            remoteUrl = activeUrl,
            previewUrl = comment.mediaPreviewUrl,
            variantIndex = candidateIdx
        )
    }
    val aspectRatio = remember(comment.mediaWidth, comment.mediaHeight) {
        if (comment.mediaWidth > 0 && comment.mediaHeight > 0) {
            (comment.mediaWidth.toFloat() / comment.mediaHeight.toFloat()).coerceIn(0.75f, 1.75f)
        } else {
            1.28f
        }
    }
    val badgeText = remember(comment.mediaAttachmentType) {
        when (comment.mediaAttachmentType?.lowercase(Locale.ROOT)) {
            "sticker" -> "STICKER"
            "image" -> "MEDIA"
            else -> "GIF"
        }
    }

    Box(
        modifier = modifier
            .widthIn(min = 128.dp, max = 196.dp)
            .heightIn(min = 88.dp, max = 154.dp)
            .aspectRatio(aspectRatio, matchHeightConstraintsFirst = false)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f))
            .border(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                shape = RoundedCornerShape(12.dp)
            )
            .clickable { onOpenGif(comment) }
            .testTag("comment_inline_gif_${comment.id}")
    ) {
        SubcomposeAsyncImage(
            model = imageRequest,
            contentDescription = comment.mediaTitle?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.comment_gif_viewer_title),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            onError = {
                if (candidateIdx + 1 < candidates.size) {
                    candidateIdx += 1
                }
            },
            loading = {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = AccentBlue.copy(alpha = 0.8f)
                    )
                }
            },
            error = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = AccentBlue
                        )
                        Text(
                            text = stringResource(R.string.comment_gif_tap_to_view),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                    }
                }
            }
        )

        // Subtle top gradient for crisp badge legibility
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent)
                    )
                )
        )

        // Top-left media badge
        Surface(
            shape = ShapeTokens.PillShape,
            color = Color.Black.copy(alpha = 0.62f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
        ) {
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        // Top-right expand affordance
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.56f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.OpenInFull,
                contentDescription = stringResource(R.string.comment_gif_tap_to_view),
                tint = Color.White,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

/**
 * Full-screen animated GIF / sticker viewer lightbox.
 * Cycles automatically across normalized candidate URLs on load errors,
 * offers Retry + Open in Browser recovery, and writes to device Downloads
 * ONLY when the user explicitly taps Download.
 */
@Composable
fun CommentGifViewerDialog(
    comment: PostCommentEntity,
    onOpenAuthorProfile: ((PostCommentEntity) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as InstaLoggerApp }
    val scope = rememberCoroutineScope()

    val candidates = remember(comment.id, comment.mediaAttachmentKey, comment.mediaAttachmentUrl, comment.mediaPreviewUrl) {
        CommentMediaCacheManager.buildCandidateUrls(comment)
    }
    if (candidates.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    var candidateIdx by remember(comment.id, candidates) { mutableIntStateOf(0) }
    var retryNonce by remember(comment.id) { mutableIntStateOf(0) }
    val activeUrl = candidates.getOrElse(candidateIdx) { candidates.first() }

    val dedupKey = remember(comment.id, comment.mediaAttachmentKey, activeUrl) {
        CommentMediaCacheManager.resolveDedupKey(comment) ?: comment.id
    }

    val persistedAsset by remember(dedupKey) {
        app.database.commentMediaAssetDao().observeByKey(dedupKey)
    }.collectAsStateWithLifecycle(initialValue = null)

    val imageRequest = remember(dedupKey, activeUrl, candidateIdx, retryNonce) {
        CommentMediaCacheManager.buildAnimatedImageRequest(
            context = context,
            dedupKey = dedupKey,
            remoteUrl = activeUrl,
            variantIndex = candidateIdx + (retryNonce * 10)
        )
    }

    var isDownloading by remember(dedupKey) { mutableStateOf(false) }
    var isSharing by remember(dedupKey) { mutableStateOf(false) }
    var justSaved by remember(dedupKey) { mutableStateOf(false) }

    val alreadySaved = justSaved || !persistedAsset?.localSavedPath.isNullOrBlank()
    val effectiveTitle = persistedAsset?.title?.takeIf { it.isNotBlank() }
        ?: comment.mediaTitle?.takeIf { it.isNotBlank() }
    val effectiveWidth = (persistedAsset?.width ?: 0).takeIf { it > 0 } ?: comment.mediaWidth
    val effectiveHeight = (persistedAsset?.height ?: 0).takeIf { it > 0 } ?: comment.mediaHeight
    val mediaTypeLabel = when ((persistedAsset?.mediaType ?: comment.mediaAttachmentType)?.lowercase(Locale.ROOT)) {
        "sticker" -> "STICKER"
        "image" -> "MEDIA"
        else -> "GIF"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xEE090B10))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                            .let { mod ->
                                if (onOpenAuthorProfile != null) {
                                    mod.clip(RoundedCornerShape(10.dp)).clickable {
                                        onOpenAuthorProfile(comment)
                                    }
                                } else mod
                            },
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = ShapeTokens.PillShape,
                                color = AccentBlue.copy(alpha = 0.22f)
                            ) {
                                Text(
                                    text = mediaTypeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = AccentBlue,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Text(
                                text = "@${comment.authorUsername}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val metaLine = buildList {
                            if (!effectiveTitle.isNullOrBlank()) add(effectiveTitle)
                            if (effectiveWidth > 0 && effectiveHeight > 0) add("${effectiveWidth}×${effectiveHeight}")
                        }.joinToString(" · ")
                        if (metaLine.isNotBlank()) {
                            Text(
                                text = metaLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.68f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .testTag("gif_viewer_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = Color.White
                        )
                    }
                }

                // Animated Media Stage
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xFF131720),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 520.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 200.dp, max = 460.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            SubcomposeAsyncImage(
                                model = imageRequest,
                                contentDescription = effectiveTitle ?: stringResource(R.string.comment_gif_viewer_title),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 200.dp, max = 460.dp)
                                    .padding(6.dp)
                                    .clip(RoundedCornerShape(14.dp)),
                                onError = {
                                    if (candidateIdx + 1 < candidates.size) {
                                        candidateIdx += 1
                                    }
                                },
                                loading = {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(240.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(32.dp),
                                            strokeWidth = 2.5.dp,
                                            color = AccentBlue
                                        )
                                    }
                                },
                                error = {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 24.dp, vertical = 28.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.comment_gif_save_failed),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White.copy(alpha = 0.78f),
                                            textAlign = TextAlign.Center
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    candidateIdx = 0
                                                    retryNonce += 1
                                                },
                                                shape = ShapeTokens.PillShape,
                                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                                modifier = Modifier
                                                    .height(44.dp)
                                                    .testTag("gif_viewer_retry_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = stringResource(R.string.comment_gif_retry),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    runCatching {
                                                        context.startActivity(
                                                            Intent(Intent.ACTION_VIEW, Uri.parse(activeUrl)).apply {
                                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                            }
                                                        )
                                                    }.onFailure {
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(R.string.comment_gif_save_failed),
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                },
                                                shape = ShapeTokens.PillShape,
                                                modifier = Modifier
                                                    .height(44.dp)
                                                    .testTag("gif_viewer_open_browser_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = stringResource(R.string.comment_gif_open_external),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                // Bottom Controls (Cloud-cache hint + Share + Explicit Download)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 520.dp)
                        .align(Alignment.CenterHorizontally)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.comment_gif_cloud_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.56f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (isSharing) return@OutlinedButton
                                isSharing = true
                                scope.launch {
                                    var prepared: Pair<Uri, String>? = null
                                    for (candUrl in candidates) {
                                        prepared = app.commentMediaCacheManager.prepareShareUri(
                                            dedupKey = dedupKey,
                                            remoteUrl = candUrl,
                                            mediaType = comment.mediaAttachmentType
                                        )
                                        if (prepared != null) break
                                    }
                                    isSharing = false
                                    if (prepared != null) {
                                        val (uri, mime) = prepared
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = mime
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(
                                            Intent.createChooser(
                                                shareIntent,
                                                context.getString(R.string.comment_gif_share)
                                            )
                                        )
                                    } else {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.comment_gif_save_failed),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            enabled = !isSharing,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("gif_viewer_share_button")
                        ) {
                            if (isSharing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.comment_gif_share),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Button(
                            onClick = {
                                if (isDownloading) return@Button
                                isDownloading = true
                                scope.launch {
                                    var result = com.instalogger.app.util.SavedCommentMediaResult(success = false)
                                    for (candUrl in candidates) {
                                        result = app.commentMediaCacheManager.saveMediaToDeviceOnDemand(
                                            dedupKey = dedupKey,
                                            remoteUrl = candUrl,
                                            mediaType = comment.mediaAttachmentType
                                        )
                                        if (result.success) break
                                    }
                                    isDownloading = false
                                    if (result.success) {
                                        justSaved = true
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.comment_gif_saved),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.comment_gif_save_failed),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            enabled = !isDownloading,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (alreadySaved) StatusGreen else AccentBlue,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("gif_viewer_download_button")
                        ) {
                            if (isDownloading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.comment_gif_downloading),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                Icon(
                                    imageVector = if (alreadySaved) Icons.Default.CheckCircle else Icons.Default.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        if (alreadySaved) R.string.comment_gif_saved
                                        else R.string.comment_gif_download
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
