package com.instalogger.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.instalogger.app.data.local.RepostEntity
import com.instalogger.app.data.local.TargetSessionPolicy
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.LanguageManager
import com.instalogger.app.util.RepostMediaResolution
import com.instalogger.app.util.VaultPlaybackBridge
import com.instalogger.app.util.cleanDisplayText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun RepostViewerDialog(
    repost: RepostEntity,
    onDismiss: () -> Unit,
    onOpenAuthorProfile: ((String) -> Unit)? = null
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        LanguageManager.ProvideLocalizedContext {
            RepostViewerDialogContent(
                repost = repost,
                onDismiss = onDismiss,
                onOpenAuthorProfile = onOpenAuthorProfile
            )
        }
    }
}

@Composable
private fun RepostViewerDialogContent(
    repost: RepostEntity,
    onDismiss: () -> Unit,
    onOpenAuthorProfile: ((String) -> Unit)?
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val currentLang by LanguageManager.currentLanguage.collectAsState()

    val liveRepostFlow = remember(app, repost.id) { app.database.repostDao().getByIdFlow(repost.id) }
    val dbRepost by liveRepostFlow.collectAsStateWithLifecycle(initialValue = repost)
    val liveRepost = dbRepost ?: repost

    val commentsCountFlow = remember(app, liveRepost.originalShortcode) {
        app.database.postCommentDao().getCommentsCountForPostFlow(liveRepost.originalShortcode)
    }
    val archivedCommentsCount by commentsCountFlow.collectAsStateWithLifecycle(initialValue = 0)

    var resolution by remember(repost.id) { mutableStateOf<RepostMediaResolution?>(null) }
    var playbackUri by remember(repost.id) { mutableStateOf<Uri?>(null) }
    var isLoading by remember(repost.id) { mutableStateOf(true) }
    var showCommentsSheet by remember(repost.id) { mutableStateOf(false) }
    val allowSessionCookie by produceState(initialValue = true, key1 = liveRepost.targetUsername) {
        value = withContext(Dispatchers.IO) {
            val target = app.database.targetDao().getTarget(liveRepost.targetUsername)
            target?.resolvedSessionPolicy() != TargetSessionPolicy.NO_SESSION
        }
    }

    LaunchedEffect(repost.id) {
        isLoading = true
        val res = app.repostCacheManager.openRepost(repost)
        resolution = res

        // Prepare video URI cleanly (decrypting Vault file to temp playback bridge if needed)
        val uri: Uri? = when (res) {
            is RepostMediaResolution.FromOwnArchive -> {
                if (res.isVideo) withContext(Dispatchers.IO) {
                    VaultPlaybackBridge.prepareShareableUri(context, res.localFile, "mp4")?.first
                } else null
            }
            is RepostMediaResolution.FromCrossAccountArchive -> {
                if (res.isVideo) withContext(Dispatchers.IO) {
                    VaultPlaybackBridge.prepareShareableUri(context, res.localFile, "mp4")?.first
                } else null
            }
            is RepostMediaResolution.FromRepostCache -> {
                if (res.isVideo) withContext(Dispatchers.IO) {
                    VaultPlaybackBridge.prepareShareableUri(context, res.localFile, "mp4")?.first
                } else null
            }
            is RepostMediaResolution.StreamedOnDemand -> {
                if (res.isVideo) {
                    if (res.localFile != null) {
                        withContext(Dispatchers.IO) {
                            VaultPlaybackBridge.prepareShareableUri(context, res.localFile, "mp4")?.first
                        }
                    } else {
                        Uri.parse(res.remoteUrl)
                    }
                } else null
            }
            else -> null
        }
        playbackUri = uri
        isLoading = false
    }

    // Hydrate likeCount, commentCount & caption even when media opened from Tier 1/2 cache
    LaunchedEffect(repost.id) {
        runCatching { app.repostCacheManager.hydrateRepostEngagement(repost) }
    }

    val dateFormatter = remember(currentLang) {
        SimpleDateFormat("dd MMM yyyy, HH:mm", LanguageManager.getLocale(currentLang))
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("repost_viewer_dialog"),
        color = Color(0xFF0A0C10)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Bar with Author Info & Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Repeat,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    val authorLabel = when {
                        liveRepost.isOwnPost -> stringResource(R.string.reposts_own_post_badge)
                        liveRepost.originalAuthorUsername.isNotBlank() -> "@${liveRepost.originalAuthorUsername}"
                        else -> "/p/${liveRepost.originalShortcode}"
                    }
                    Text(
                        text = authorLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = dateFormatter.format(Date(liveRepost.repostedAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }

                if (liveRepost.originalAuthorUsername.isNotBlank() && onOpenAuthorProfile != null && !liveRepost.isOwnPost) {
                    FilledTonalIconButton(
                        onClick = { onOpenAuthorProfile(liveRepost.originalAuthorUsername) },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color.White.copy(alpha = 0.12f),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = stringResource(R.string.target_detail_title),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                SheetCloseButton(
                    onClick = onDismiss,
                    contentDescription = stringResource(R.string.action_close),
                    modifier = Modifier.testTag("repost_viewer_close"),
                    isDarkOverlay = true
                )
            }

            // Source Status Pill & Vanished Indicator Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val (badgeText, badgeColor) = when (val r = resolution) {
                    is RepostMediaResolution.FromOwnArchive ->
                        stringResource(R.string.reposts_source_own_archive) to StatusGreen
                    is RepostMediaResolution.FromCrossAccountArchive ->
                        stringResource(R.string.reposts_source_cross_archive, r.ownerUsername) to StatusGreen
                    is RepostMediaResolution.FromRepostCache ->
                        stringResource(R.string.reposts_source_cached) to Color(0xFFA855F7)
                    is RepostMediaResolution.StreamedOnDemand ->
                        if (r.cachedNow) stringResource(R.string.reposts_source_cached_now) to AccentBlue
                        else stringResource(R.string.reposts_source_online) to AccentBlue
                    is RepostMediaResolution.UnavailableRemoved ->
                        stringResource(R.string.reposts_badge_vanished) to Color(0xFFEF4444)
                    is RepostMediaResolution.Error ->
                        stringResource(R.string.reposts_source_error) to Color(0xFFEF4444)
                    null -> stringResource(R.string.reposts_opening_status) to Color.White.copy(alpha = 0.6f)
                }

                Surface(
                    shape = CircleShape,
                    color = badgeColor.copy(alpha = 0.22f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f))
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                if (liveRepost.isVanished) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFFEF4444).copy(alpha = 0.24f),
                        border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.65f))
                    ) {
                        Text(
                            text = stringResource(R.string.reposts_badge_vanished),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFCA5A5),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // Main Media Stage
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isLoading -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                            Text(
                                text = stringResource(R.string.reposts_opening_status),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.78f)
                            )
                        }
                    }
                    resolution is RepostMediaResolution.UnavailableRemoved -> {
                        UnavailableRepostCard(
                            repost = liveRepost,
                            message = stringResource(R.string.reposts_removed_before_open_desc)
                        )
                    }
                    resolution is RepostMediaResolution.Error -> {
                        UnavailableRepostCard(
                            repost = liveRepost,
                            message = stringResource(R.string.reposts_open_failed_desc)
                        )
                    }
                    playbackUri != null -> {
                        val videoUri = playbackUri!!
                        StreamingVideoPlayer(
                            mediaUri = videoUri,
                            modifier = Modifier.fillMaxSize(),
                            showControls = true,
                            loopPlayback = true,
                            allowSessionCookie = allowSessionCookie,
                            onRequestFreshUrl = {
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        val target = app.database.targetDao().getTarget(liveRepost.targetUsername)
                                        val effectiveCookie = if (target?.resolvedSessionPolicy() == TargetSessionPolicy.NO_SESSION) {
                                            null
                                        } else {
                                            app.sessionManager.getCookieString().takeIf { it.isNotBlank() }
                                        }
                                        val details = app.instagramEngine.fetchPostMediaDetails(
                                            shortcode = liveRepost.originalShortcode,
                                            cookieString = effectiveCookie,
                                            fallbackDisplayUrl = liveRepost.thumbnailUrl,
                                            fallbackVideoUrl = liveRepost.videoUrl,
                                            isVideoHint = true
                                        )
                                        val freshUrl = details?.slides
                                            ?.firstOrNull { !it.videoUrl.isNullOrBlank() }
                                            ?.videoUrl
                                            ?: details?.slides?.firstOrNull()?.displayUrl?.takeIf { it.contains(".mp4", ignoreCase = true) }
                                        freshUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                                    }.getOrNull()
                                }
                            }
                        )
                    }
                    else -> {
                        val imageModel: Any? = when (val r = resolution) {
                            is RepostMediaResolution.FromOwnArchive -> r.localFile
                            is RepostMediaResolution.FromCrossAccountArchive -> r.localFile
                            is RepostMediaResolution.FromRepostCache -> r.localFile
                            is RepostMediaResolution.StreamedOnDemand -> r.localFile ?: r.remoteUrl
                            else -> liveRepost.thumbnailUrl
                        }
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(imageModel)
                                .crossfade(true)
                                .build(),
                            contentDescription = liveRepost.caption ?: liveRepost.originalShortcode,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            // Bottom Engagement (Likes + Comments), Actions & Caption Drawer
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF11141B))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Likes & Comments Engagement Row (matching InstagramPostViewerDialog)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = null,
                                tint = StatusRed,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.likes_count_format, liveRepost.likeCount),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = AccentBlue.copy(alpha = 0.20f),
                            border = BorderStroke(1.dp, AccentBlue.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clip(ShapeTokens.PillShape)
                                .bouncyClickable(pressScale = 0.95f) { showCommentsSheet = true }
                                .testTag("repost_viewer_comments_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ChatBubbleOutline,
                                    contentDescription = stringResource(R.string.comments_sheet_title),
                                    tint = Color(0xFF93C5FD),
                                    modifier = Modifier.size(16.dp)
                                )
                                val displayCommentCount = maxOf(liveRepost.commentCount, archivedCommentsCount)
                                Text(
                                    text = stringResource(R.string.comments_count_format, displayCommentCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFBFDBFE),
                                    fontWeight = FontWeight.Bold
                                )
                                if (archivedCommentsCount > 0) {
                                    Icon(
                                        imageVector = Icons.Default.VerifiedUser,
                                        contentDescription = null,
                                        tint = StatusGreen,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Open on Instagram action
                    IconButton(
                        onClick = {
                            val uri = Uri.parse("https://instagram.com/p/${liveRepost.originalShortcode}")
                            val intent = Intent(Intent.ACTION_VIEW, uri)
                            try {
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, context.getString(R.string.error_open_instagram), Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = stringResource(R.string.view_on_instagram),
                            tint = Color(0xFF93C5FD),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                val cleanCaption = liveRepost.caption?.cleanDisplayText()
                if (!cleanCaption.isNullOrBlank() || liveRepost.vanishedAt != null) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 130.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (liveRepost.vanishedAt != null) {
                            Text(
                                text = stringResource(
                                    R.string.reposts_vanished_at_label,
                                    dateFormatter.format(Date(liveRepost.vanishedAt))
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFCA5A5),
                                fontWeight = FontWeight.Medium
                            )
                        }
                        if (!cleanCaption.isNullOrBlank()) {
                            Text(
                                text = cleanCaption,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.88f),
                                lineHeight = 18.sp
                            )
                            TextButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Instagram Caption", cleanCaption))
                                    Toast.makeText(context, context.getString(R.string.msg_caption_copied), Toast.LENGTH_SHORT).show()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, tint = Color(0xFF93C5FD), modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_copy_caption),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF93C5FD)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCommentsSheet) {
        val isExternalRepost = !liveRepost.isOwnPost
        val syntheticPost = remember(liveRepost, isExternalRepost) {
            PostEntity(
                id = liveRepost.originalShortcode,
                username = if (isExternalRepost) "__repost_cache__" else liveRepost.targetUsername,
                caption = liveRepost.caption,
                displayUrl = liveRepost.thumbnailUrl,
                localPath = liveRepost.cacheLocalPath,
                isVideo = liveRepost.isVideo,
                likeCount = liveRepost.likeCount,
                commentCount = liveRepost.commentCount,
                postedAt = liveRepost.repostedAt,
                mediaType = liveRepost.mediaType,
                localThumbPath = liveRepost.cacheThumbPath,
                isVanished = liveRepost.isVanished,
                vanishedAt = liveRepost.vanishedAt
            )
        }
        PostCommentsBottomSheet(
            post = syntheticPost,
            displayUsernameOverride = liveRepost.originalAuthorUsername.takeIf { it.isNotBlank() },
            isRepostContext = isExternalRepost,
            onDismiss = { showCommentsSheet = false }
        )
    }
}

@Composable
private fun UnavailableRepostCard(
    repost: RepostEntity,
    message: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(Color(0xFFEF4444).copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.HistoryToggleOff,
                contentDescription = null,
                tint = Color(0xFFFCA5A5),
                modifier = Modifier.size(32.dp)
            )
        }
        Text(
            text = stringResource(R.string.reposts_removed_before_open_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.72f),
            lineHeight = 19.sp
        )
    }
}
