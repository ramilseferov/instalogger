package com.instalogger.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.CommentTrackerEntity
import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.engine.comments.CommentAnalyticsSummary
import com.instalogger.app.engine.comments.CommentArchiveJobState
import com.instalogger.app.engine.comments.CommentAuthorInsight
import com.instalogger.app.engine.comments.CommentChainMeta
import com.instalogger.app.engine.comments.CommentExportFormat
import com.instalogger.app.engine.comments.CommentExporter
import com.instalogger.app.engine.comments.CommentFilterMode
import com.instalogger.app.engine.comments.CommentPostBreakdown
import com.instalogger.app.engine.comments.CommentQueryOptions
import com.instalogger.app.engine.comments.CommentSortOrder
import com.instalogger.app.engine.comments.CommentThreadNode
import com.instalogger.app.engine.comments.CommentTreeEngine
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.CommentMediaCacheManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Stable
class CommentsAnalyzerState {
    var subTab by mutableIntStateOf(0) // 0=Feed, 1=Analyze, 2=Trackers, 3=Export
    var searchQuery by mutableStateOf("")
    var sortOrder by mutableStateOf(CommentSortOrder.NEWEST)
    var filterMode by mutableStateOf(CommentFilterMode.ALL)
    var authorFilter by mutableStateOf<String?>(null)
    var postIdFilter by mutableStateOf<String?>(null)
    var expandedThreads by mutableStateOf<Map<String, Boolean>>(emptyMap())

    // Batch scan single-progress state
    var isScanningBatch by mutableStateOf(false)
    var scanDone by mutableIntStateOf(0)
    var scanTotal by mutableIntStateOf(0)
    var scanCurrentShortcode by mutableStateOf("")

    // Trackers state
    var isCheckingTrackers by mutableStateOf(false)
    var showAddTrackerSheet by mutableStateOf(false)
    var prefillTrackerType by mutableStateOf(CommentTrackerEntity.TYPE_USER)
    var prefillTrackerValue by mutableStateOf("")

    // Export studio state
    var selectedExportPostIds by mutableStateOf<Set<String>>(emptySet())
    var exportSelectionInitialized by mutableStateOf(false)
    var exportFormat by mutableStateOf(CommentExportFormat.JSON)
    var exportIncludeDeleted by mutableStateOf(true)
    var exportIncludeRawMetadata by mutableStateOf(true)
    var isExporting by mutableStateOf(false)

    // Inline comment GIF viewer state
    var activeGifComment by mutableStateOf<PostCommentEntity?>(null)

    // Commenter profile quick-action dialog state
    var activeAuthorProfile by mutableStateOf<CommentAuthorSelection?>(null)
}

@Composable
fun rememberCommentsAnalyzerState(username: String): CommentsAnalyzerState {
    return remember(username) { CommentsAnalyzerState() }
}

/**
 * First-class Comments Analyzer, Deleted Inspector, Alert Trackers & Lossless Multi-Post Export tab.
 * Designed to mount directly into ProfileDetailScreen's unified LazyColumn for smooth nested scrolling.
 */
fun LazyListScope.commentsAnalyzerTabItems(
    username: String,
    posts: List<PostEntity>,
    allComments: List<PostCommentEntity>,
    trackers: List<CommentTrackerEntity>,
    state: CommentsAnalyzerState,
    archiveJob: CommentArchiveJobState?,
    analytics: CommentAnalyticsSummary,
    chainMeta: Map<String, CommentChainMeta>,
    displayedNodes: List<CommentThreadNode>,
    onOpenArchiveLauncher: () -> Unit,
    onScanPosts: (List<PostEntity>) -> Unit,
    onStopArchive: () -> Unit,
    onDismissArchiveBanner: () -> Unit,
    onClearProfileComments: () -> Unit,
    onCheckTrackersNow: () -> Unit,
    onQuickTrackUser: (String) -> Unit,
    onToggleTrackerEnabled: (CommentTrackerEntity, Boolean) -> Unit,
    onToggleTrackerEvent: (CommentTrackerEntity, Boolean, Boolean) -> Unit,
    onDeleteTracker: (CommentTrackerEntity) -> Unit,
    onOpenAddTracker: (String, String) -> Unit,
    onOpenPostComments: (PostEntity) -> Unit,
    onExportBatch: (Boolean) -> Unit, // shareSheet = true -> Share, false -> Save only
    onCopyBatchClipboard: () -> Unit,
    onCopyCommentText: (PostCommentEntity) -> Unit
) {
    val activePosts = posts.filter { !it.isVanished }
    val postsById = posts.associateBy { it.id }
    val isArchiveRunning = archiveJob?.isRunning == true

    // 1. Overview & Sub-mode Selector Card
    item(key = "comments_analyzer_header") {
        CommentsAnalyzerHeaderCard(
            username = username,
            analytics = analytics,
            activePosts = activePosts,
            trackersCount = trackers.count { it.isEnabled },
            state = state,
            archiveJob = archiveJob,
            onOpenArchiveLauncher = onOpenArchiveLauncher,
            onStopArchive = onStopArchive,
            onDismissArchiveBanner = onDismissArchiveBanner,
            onClearProfileComments = onClearProfileComments
        )
    }

    when (state.subTab) {
        // ==========================================
        // SUB-TAB 0: FEED & DELETED INSPECTOR
        // ==========================================
        0 -> {
            item(key = "comments_feed_controls") {
                CommentsFeedControls(
                    state = state,
                    analytics = analytics
                )
            }

            if (displayedNodes.isEmpty()) {
                item(key = "comments_feed_empty") {
                    val hasFilter = state.searchQuery.isNotBlank() ||
                        state.filterMode != CommentFilterMode.ALL ||
                        !state.authorFilter.isNullOrBlank() ||
                        !state.postIdFilter.isNullOrBlank()
                    CommentsEmptyCard(
                        icon = if (hasFilter) Icons.Default.SearchOff else com.instalogger.app.ui.icons.InstagramIcons.CommentBubble,
                        title = stringResource(
                            if (hasFilter) R.string.comments_empty_search_title else R.string.comments_empty_title
                        ),
                        description = stringResource(
                            if (hasFilter) R.string.comments_empty_search_desc else R.string.comments_empty_desc
                        ),
                        actionLabel = if (!hasFilter && activePosts.isNotEmpty() && !isArchiveRunning) {
                            stringResource(R.string.comments_btn_archive_bg)
                        } else null,
                        onAction = onOpenArchiveLauncher
                    )
                }
            } else {
                items(displayedNodes, key = { "ca_node_${it.comment.id}" }) { node ->
                    val isExpanded = state.expandedThreads[node.comment.id]
                        ?: (node.matchedReplyCount > 0 || state.filterMode == CommentFilterMode.DELETED_ONLY || state.filterMode == CommentFilterMode.REPLIES_ONLY)
                    AnalyzerCommentThreadCard(
                        node = node,
                        post = postsById[node.comment.postId],
                        chainMeta = chainMeta,
                        searchQuery = state.searchQuery,
                        isExpanded = isExpanded,
                        onToggleExpand = {
                            state.expandedThreads = state.expandedThreads + (node.comment.id to !isExpanded)
                        },
                        onAuthorClick = { comment ->
                            state.activeAuthorProfile = CommentAuthorSelection.fromComment(comment)
                        },
                        onTrackAuthor = { author -> onQuickTrackUser(author) },
                        onPostBadgeClick = { postId ->
                            postsById[postId]?.let { onOpenPostComments(it) }
                                ?: run { state.postIdFilter = postId }
                        },
                        onCopyText = onCopyCommentText,
                        onOpenGif = { c ->
                            if (CommentMediaCacheManager.buildCandidateUrls(c).isNotEmpty()) {
                                state.activeGifComment = c
                            } else {
                                postsById[c.postId]?.let { onOpenPostComments(it) }
                            }
                        },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // ==========================================
        // SUB-TAB 1: ANALYTICS & PEOPLE
        // ==========================================
        1 -> {
            if (analytics.totalComments == 0) {
                item(key = "comments_analytics_empty") {
                    CommentsEmptyCard(
                        icon = Icons.Default.Analytics,
                        title = stringResource(R.string.comments_empty_title),
                        description = stringResource(R.string.comments_empty_desc),
                        actionLabel = if (activePosts.isNotEmpty() && !isArchiveRunning) {
                            stringResource(R.string.comments_btn_archive_bg)
                        } else null,
                        onAction = onOpenArchiveLauncher
                    )
                }
            } else {
                item(key = "comments_hourly_chart") {
                    CommentsHourlyActivityCard(
                        hourlyActivity = analytics.hourlyActivity,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                item(key = "comments_people_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.comments_analytics_people_title, analytics.topAuthors.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.comments_analytics_people_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(analytics.topAuthors.take(35), key = { "ca_author_${it.username}" }) { author ->
                    val isTracked = trackers.any {
                        it.ruleType == CommentTrackerEntity.TYPE_USER &&
                            it.watchedUsername.equals(author.username, ignoreCase = true)
                    }
                    AuthorInsightRowCard(
                        author = author,
                        isTracked = isTracked,
                        onInspectAuthor = {
                            state.authorFilter = author.username
                            state.filterMode = CommentFilterMode.ALL
                            state.subTab = 0
                        },
                        onOpenAuthorProfile = {
                            state.activeAuthorProfile = CommentAuthorSelection.fromInsight(author)
                        },
                        onTrackAuthor = { onQuickTrackUser(author.username) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                if (analytics.postBreakdowns.isNotEmpty()) {
                    item(key = "comments_post_breakdown_header") {
                        Text(
                            text = stringResource(R.string.comments_analytics_posts_title, analytics.postBreakdowns.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                        )
                    }

                    items(analytics.postBreakdowns, key = { "ca_post_${it.postId}" }) { breakdown ->
                        PostBreakdownCard(
                            breakdown = breakdown,
                            onFilterPost = {
                                state.postIdFilter = breakdown.postId
                                state.subTab = 0
                            },
                            onOpenPostSheet = {
                                postsById[breakdown.postId]?.let { onOpenPostComments(it) }
                            },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // ==========================================
        // SUB-TAB 2: COMMENT TRACKERS & ALERTS
        // ==========================================
        2 -> {
            item(key = "comments_trackers_header") {
                CommentTrackersHeaderCard(
                    isChecking = state.isCheckingTrackers,
                    hasTrackers = trackers.isNotEmpty(),
                    onAddClick = { onOpenAddTracker(CommentTrackerEntity.TYPE_USER, "") },
                    onCheckNow = onCheckTrackersNow,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            if (trackers.isEmpty()) {
                item(key = "comments_trackers_empty") {
                    CommentsEmptyCard(
                        icon = Icons.Default.NotificationsActive,
                        title = stringResource(R.string.comments_trackers_empty_title),
                        description = stringResource(R.string.comments_trackers_empty_desc),
                        actionLabel = stringResource(R.string.comments_trackers_btn_add),
                        onAction = { onOpenAddTracker(CommentTrackerEntity.TYPE_USER, "") }
                    )
                }
            } else {
                items(trackers, key = { "ca_tracker_${it.id}" }) { tracker ->
                    CommentTrackerRowCard(
                        tracker = tracker,
                        onToggleEnabled = { enabled -> onToggleTrackerEnabled(tracker, enabled) },
                        onToggleEvents = { onNew, onDel -> onToggleTrackerEvent(tracker, onNew, onDel) },
                        onDelete = { onDeleteTracker(tracker) },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // ==========================================
        // SUB-TAB 3: LOSSLESS MULTI-POST EXPORT STUDIO
        // ==========================================
        3 -> {
            item(key = "comments_export_studio") {
                LosslessExportStudioCard(
                    posts = posts,
                    allComments = allComments,
                    state = state,
                    isArchiveRunning = isArchiveRunning,
                    onScanSelected = { selectedPosts -> onScanPosts(selectedPosts) },
                    onStopArchive = onStopArchive,
                    onSaveOnly = { onExportBatch(false) },
                    onShareFile = { onExportBatch(true) },
                    onCopyClipboard = onCopyBatchClipboard,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun CommentsAnalyzerHeaderCard(
    username: String,
    analytics: CommentAnalyticsSummary,
    activePosts: List<PostEntity>,
    trackersCount: Int,
    state: CommentsAnalyzerState,
    archiveJob: CommentArchiveJobState?,
    onOpenArchiveLauncher: () -> Unit,
    onStopArchive: () -> Unit,
    onDismissArchiveBanner: () -> Unit,
    onClearProfileComments: () -> Unit
) {
    val isRunning = archiveJob?.isRunning == true
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.comments_analyzer_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(
                            R.string.comments_analyzer_subtitle,
                            analytics.totalComments,
                            analytics.deletedComments,
                            analytics.uniqueAuthorsCount
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (analytics.totalComments > 0 && !isRunning) {
                        IconButton(
                            onClick = onClearProfileComments,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("comments_clear_profile_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = stringResource(R.string.comments_clear_profile_action),
                                tint = StatusRed,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (isRunning) {
                        Button(
                            onClick = onStopArchive,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StatusRed,
                                contentColor = Color.White
                            ),
                            shape = ShapeTokens.PillShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("comments_stop_archive_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.comment_archive_btn_stop),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    } else if (activePosts.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = onOpenArchiveLauncher,
                            shape = ShapeTokens.PillShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("comments_scan_posts_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.comments_btn_archive_bg),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Persistent background archive status card (live progress + stop button OR finished summary + dismiss)
            AnimatedVisibility(
                visible = archiveJob != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                if (archiveJob != null) {
                    val accentColor = when {
                        archiveJob.isRunning -> AccentBlue
                        archiveJob.allFailedOrBlocked -> StatusRed
                        archiveJob.wasCancelled -> StatusAmber
                        archiveJob.rateLimited -> StatusAmber
                        archiveJob.failedPosts > 0 -> StatusAmber
                        else -> StatusGreen
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = accentColor.copy(alpha = 0.09f),
                        border = BorderStroke(0.75.dp, accentColor.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = when {
                                            archiveJob.isCancelling -> stringResource(R.string.comment_archive_status_stopping)
                                            archiveJob.isRunning -> stringResource(
                                                R.string.comment_archive_status_running,
                                                archiveJob.completedPosts,
                                                maxOf(archiveJob.totalPosts, 1),
                                                archiveJob.commentsFound,
                                                archiveJob.concurrency
                                            )
                                            archiveJob.wasCancelled -> stringResource(
                                                R.string.comment_archive_status_stopped,
                                                archiveJob.completedPosts,
                                                archiveJob.totalPosts,
                                                archiveJob.commentsFound
                                            )
                                            archiveJob.rateLimited -> stringResource(
                                                R.string.comment_archive_status_ratelimited,
                                                archiveJob.completedPosts,
                                                archiveJob.totalPosts,
                                                archiveJob.commentsFound
                                            )
                                            archiveJob.allFailedOrBlocked && archiveJob.blockedPosts > 0 -> stringResource(
                                                R.string.comment_archive_status_blocked,
                                                archiveJob.blockedPosts
                                            )
                                            archiveJob.allFailedOrBlocked -> stringResource(
                                                R.string.comment_archive_status_failed,
                                                archiveJob.failedPosts
                                            )
                                            else -> stringResource(
                                                R.string.comment_archive_status_done,
                                                archiveJob.completedPosts,
                                                archiveJob.commentsFound
                                            )
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accentColor,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (archiveJob.allFailedOrBlocked) {
                                        Text(
                                            text = stringResource(R.string.comment_archive_blocked_hint),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (!archiveJob.isRunning) {
                                    IconButton(
                                        onClick = onDismissArchiveBanner,
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.action_close),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }

                            if (archiveJob.isRunning) {
                                val progress = archiveJob.progressFraction
                                if (progress > 0f && progress < 1f) {
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(CircleShape),
                                        color = AccentBlue
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(CircleShape),
                                        color = AccentBlue
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Compact metric strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnalyzerMetricChip(
                    label = stringResource(R.string.comments_metric_total),
                    value = analytics.totalComments.toString(),
                    accent = AccentBlue,
                    onClick = {
                        state.filterMode = CommentFilterMode.ALL
                        state.subTab = 0
                    }
                )
                AnalyzerMetricChip(
                    label = stringResource(R.string.comments_metric_deleted),
                    value = analytics.deletedComments.toString(),
                    accent = if (analytics.deletedComments > 0) StatusRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = {
                        state.filterMode = CommentFilterMode.DELETED_ONLY
                        state.sortOrder = CommentSortOrder.RECENTLY_DELETED
                        state.subTab = 0
                    }
                )
                AnalyzerMetricChip(
                    label = stringResource(R.string.comments_metric_replies),
                    value = analytics.repliesCount.toString(),
                    accent = StatusGreen,
                    onClick = {
                        state.filterMode = CommentFilterMode.REPLIES_ONLY
                        state.subTab = 0
                    }
                )
                AnalyzerMetricChip(
                    label = stringResource(R.string.comments_metric_authors),
                    value = analytics.uniqueAuthorsCount.toString(),
                    accent = StatusAmber,
                    onClick = { state.subTab = 1 }
                )
            }

            // Smooth 4-mode segmented selector
            AnimatedSegmentedSelector(
                options = listOf(
                    SegmentedOption(title = stringResource(R.string.comments_subtab_feed)),
                    SegmentedOption(title = stringResource(R.string.comments_subtab_analytics)),
                    SegmentedOption(
                        title = if (trackersCount > 0) {
                            "${stringResource(R.string.comments_subtab_trackers)} ($trackersCount)"
                        } else {
                            stringResource(R.string.comments_subtab_trackers)
                        }
                    ),
                    SegmentedOption(title = stringResource(R.string.comments_subtab_export))
                ),
                selectedIndex = state.subTab,
                onSelected = { state.subTab = it },
                height = 40.dp
            )
        }
    }
}

@Composable
private fun AnalyzerMetricChip(
    label: String,
    value: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CommentsFeedControls(
    state: CommentsAnalyzerState,
    analytics: CommentAnalyticsSummary
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Search Input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (state.searchQuery.isEmpty()) {
                    Text(
                        text = stringResource(R.string.comments_search_placeholder),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = state.searchQuery,
                    onValueChange = { state.searchQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.5.sp
                    ),
                    cursorBrush = SolidColor(AccentBlue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("comments_analyzer_search_input")
                )
            }
            if (state.searchQuery.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { state.searchQuery = "" }
                )
            }
        }

        // Active Author / Post scope chips
        if (!state.authorFilter.isNullOrBlank() || !state.postIdFilter.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.authorFilter?.takeIf { it.isNotBlank() }?.let { author ->
                    InputChip(
                        selected = true,
                        onClick = { state.authorFilter = null },
                        label = { Text("@$author", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold) },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp)) }
                    )
                }
                state.postIdFilter?.takeIf { it.isNotBlank() }?.let { postId ->
                    InputChip(
                        selected = true,
                        onClick = { state.postIdFilter = null },
                        label = {
                            Text(
                                text = stringResource(R.string.comments_filter_post_chip, postId.take(11)),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Photo, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp)) }
                    )
                }
            }
        }

        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AnalyzerFilterPill(
                label = stringResource(R.string.comments_filter_all),
                selected = state.filterMode == CommentFilterMode.ALL,
                accent = AccentBlue,
                onClick = { state.filterMode = CommentFilterMode.ALL }
            )
            AnalyzerFilterPill(
                label = stringResource(R.string.comments_filter_deleted, analytics.deletedComments),
                selected = state.filterMode == CommentFilterMode.DELETED_ONLY,
                accent = StatusRed,
                onClick = {
                    state.filterMode = if (state.filterMode == CommentFilterMode.DELETED_ONLY) {
                        CommentFilterMode.ALL
                    } else {
                        CommentFilterMode.DELETED_ONLY
                    }
                }
            )
            AnalyzerFilterPill(
                label = stringResource(R.string.comments_filter_replies_only),
                selected = state.filterMode == CommentFilterMode.REPLIES_ONLY,
                accent = AccentBlue,
                onClick = {
                    state.filterMode = if (state.filterMode == CommentFilterMode.REPLIES_ONLY) {
                        CommentFilterMode.ALL
                    } else {
                        CommentFilterMode.REPLIES_ONLY
                    }
                }
            )
            AnalyzerFilterPill(
                label = stringResource(R.string.comments_filter_pinned),
                selected = state.filterMode == CommentFilterMode.PINNED_ONLY,
                accent = StatusAmber,
                onClick = {
                    state.filterMode = if (state.filterMode == CommentFilterMode.PINNED_ONLY) {
                        CommentFilterMode.ALL
                    } else {
                        CommentFilterMode.PINNED_ONLY
                    }
                }
            )
            AnalyzerFilterPill(
                label = stringResource(R.string.comments_filter_verified),
                selected = state.filterMode == CommentFilterMode.VERIFIED_ONLY,
                accent = AccentBlue,
                onClick = {
                    state.filterMode = if (state.filterMode == CommentFilterMode.VERIFIED_ONLY) {
                        CommentFilterMode.ALL
                    } else {
                        CommentFilterMode.VERIFIED_ONLY
                    }
                }
            )
        }

        // Sort strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val sortOptions = listOf(
                CommentSortOrder.NEWEST to R.string.comments_sort_newest,
                CommentSortOrder.MOST_LIKED to R.string.comments_sort_most_liked,
                CommentSortOrder.RECENTLY_DELETED to R.string.comments_sort_recently_deleted,
                CommentSortOrder.MOST_REPLIES to R.string.comments_sort_most_replies,
                CommentSortOrder.OLDEST to R.string.comments_sort_oldest
            )
            sortOptions.forEach { (order, labelRes) ->
                val selected = state.sortOrder == order
                FilterChip(
                    selected = selected,
                    onClick = { state.sortOrder = order },
                    label = {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    leadingIcon = if (selected) {
                        { Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(14.dp)) }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        selectedContainerColor = AccentBlue.copy(alpha = 0.14f),
                        selectedLabelColor = AccentBlue,
                        selectedLeadingIconColor = AccentBlue
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        selectedBorderColor = AccentBlue,
                        borderWidth = 0.75.dp,
                        selectedBorderWidth = 1.25.dp
                    )
                )
            }
        }
    }
}

@Composable
private fun AnalyzerFilterPill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceContainer,
        label = "filter_pill_bg"
    )
    val border by animateColorAsState(
        targetValue = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
        label = "filter_pill_border"
    )
    Surface(
        shape = ShapeTokens.PillShape,
        color = bg,
        border = BorderStroke(if (selected) 1.25.dp else 0.75.dp, border),
        modifier = Modifier
            .clip(ShapeTokens.PillShape)
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun AnalyzerCommentThreadCard(
    node: CommentThreadNode,
    post: PostEntity?,
    chainMeta: Map<String, CommentChainMeta>,
    searchQuery: String,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onAuthorClick: (PostCommentEntity) -> Unit,
    onTrackAuthor: (String) -> Unit,
    onPostBadgeClick: (String) -> Unit,
    onCopyText: (PostCommentEntity) -> Unit,
    onOpenGif: (PostCommentEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDeletedRoot = node.comment.isDeleted
    val borderColor = if (isDeletedRoot) {
        StatusRed.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ShapeTokens.MediumShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(if (isDeletedRoot) 1.dp else 0.75.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Post reference chip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { onPostBadgeClick(node.comment.postId) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val thumb = post?.localThumbPath?.takeIf { it.isNotBlank() && File(it).exists() }
                        ?: post?.localPath?.takeIf { it.isNotBlank() && File(it).exists() }
                        ?: post?.displayUrl
                    if (thumb != null) {
                        AsyncImage(
                            model = if (thumb.startsWith("http")) thumb else File(thumb),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Photo,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = post?.caption?.replace("\n", " ")?.take(28)?.takeIf { it.isNotBlank() }
                            ?: node.comment.postId.take(12),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (node.deletedReplyCount > 0 && !isDeletedRoot) {
                    Surface(
                        shape = ShapeTokens.PillShape,
                        color = StatusRed.copy(alpha = 0.13f)
                    ) {
                        Text(
                            text = stringResource(R.string.comments_analytics_person_deleted, node.deletedReplyCount),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = StatusRed,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            AnalyzerCommentItemRow(
                comment = node.comment,
                meta = chainMeta[node.comment.id],
                searchQuery = searchQuery,
                isReply = false,
                onAuthorClick = onAuthorClick,
                onTrackAuthor = onTrackAuthor,
                onCopyText = onCopyText,
                onOpenGif = onOpenGif
            )

            if (node.replies.isNotEmpty() || node.totalReplyCount > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .clip(ShapeTokens.PillShape)
                        .background(AccentBlue.copy(alpha = 0.10f))
                        .clickable(enabled = node.replies.isNotEmpty(), onClick = onToggleExpand)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Reply,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(14.dp)
                    )
                    val label = when {
                        node.replies.isEmpty() -> stringResource(R.string.comments_replies_unloaded, node.totalReplyCount)
                        isExpanded -> stringResource(R.string.comments_hide_replies, node.replies.size)
                        else -> stringResource(R.string.comments_show_replies, node.replies.size)
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentBlue,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (node.replies.isNotEmpty()) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isExpanded && node.replies.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                val guideColor = AccentBlue.copy(alpha = 0.35f)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, start = 8.dp)
                        .drawBehind {
                            val strokePx = 2.dp.toPx()
                            drawLine(
                                color = guideColor,
                                start = Offset(strokePx / 2f, 2.dp.toPx()),
                                end = Offset(strokePx / 2f, size.height - 2.dp.toPx()),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round
                            )
                        }
                        .padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    node.replies.forEach { reply ->
                        val replyBg = if (reply.isDeleted) {
                            StatusRed.copy(alpha = 0.08f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(replyBg)
                                .border(
                                    0.75.dp,
                                    if (reply.isDeleted) StatusRed.copy(alpha = 0.35f) else Color.Transparent,
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(10.dp)
                        ) {
                            AnalyzerCommentItemRow(
                                comment = reply,
                                meta = chainMeta[reply.id],
                                searchQuery = searchQuery,
                                isReply = true,
                                onAuthorClick = onAuthorClick,
                                onTrackAuthor = onTrackAuthor,
                                onCopyText = onCopyText,
                                onOpenGif = onOpenGif
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyzerCommentItemRow(
    comment: PostCommentEntity,
    meta: CommentChainMeta?,
    searchQuery: String,
    isReply: Boolean,
    onAuthorClick: (PostCommentEntity) -> Unit,
    onTrackAuthor: (String) -> Unit,
    onCopyText: (PostCommentEntity) -> Unit,
    onOpenGif: (PostCommentEntity) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
    val shortDateFormat = remember { SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()) }
    val timeText = remember(comment.createdAt) {
        if (comment.createdAt > 0L) dateFormat.format(Date(comment.createdAt)) else "-"
    }
    val avatarSize = if (isReply) 26.dp else 32.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CommentAuthorAvatar(
            username = comment.authorUsername,
            avatarUrl = comment.authorAvatarUrl,
            size = avatarSize,
            onClick = { onAuthorClick(comment) },
            modifier = Modifier.testTag("analyzer_comment_avatar_${comment.id}")
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onAuthorClick(comment) }
                        .padding(end = 4.dp)
                        .testTag("analyzer_comment_author_${comment.id}")
                ) {
                    Text(
                        text = "@${comment.authorUsername}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (comment.isAuthorVerified) {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (isReply) {
                        val replyTarget = meta?.replyToUsername ?: comment.replyToUsername
                        if (!replyTarget.isNullOrBlank()) {
                            Text(
                                text = stringResource(R.string.comments_reply_to_label, replyTarget),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = AccentBlue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (comment.likeCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = null,
                                tint = StatusRed.copy(alpha = 0.85f),
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "${comment.likeCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.NotificationsNone,
                        contentDescription = stringResource(R.string.comments_action_track_user, comment.authorUsername),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onTrackAuthor(comment.authorUsername) }
                    )
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.comments_export_copy),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { onCopyText(comment) }
                    )
                }
            }

            // Status badges (Deleted / Pinned)
            if (comment.isDeleted || comment.isPinned) {
                Row(
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (comment.isDeleted) {
                        val delLabel = comment.deletedAt?.takeIf { it > 0L }?.let { ts ->
                            stringResource(R.string.comments_badge_deleted_at, shortDateFormat.format(Date(ts)))
                        } ?: stringResource(R.string.comments_badge_deleted)
                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = StatusRed.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = delLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = StatusRed,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (comment.isPinned) {
                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = StatusAmber.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = stringResource(R.string.comments_badge_pinned),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = StatusAmber,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(3.dp))
            val highlighted = remember(comment.text, searchQuery) {
                highlightTextQuery(comment.text, searchQuery, AccentBlue)
            }
            if (comment.text.isNotBlank()) {
                Text(
                    text = highlighted,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (comment.isDeleted) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textDecoration = if (comment.isDeleted) TextDecoration.None else TextDecoration.None,
                    lineHeight = 18.sp
                )
            }

            if (!comment.mediaAttachmentUrl.isNullOrBlank() || !comment.mediaPreviewUrl.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                CommentInlineGifCard(
                    comment = comment,
                    onOpenGif = onOpenGif
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                )
                if (comment.hasGifOrMedia && comment.mediaAttachmentUrl.isNullOrBlank() && comment.mediaPreviewUrl.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.comment_gif_badge),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentBlue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(AccentBlue.copy(alpha = 0.14f))
                            .clickable { onOpenGif(comment) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("analyzer_comment_legacy_gif_${comment.id}")
                    )
                }
            }
        }
    }
}

private fun highlightTextQuery(text: String, query: String, highlightColor: Color) = buildAnnotatedString {
    val q = query.trim()
    if (q.isBlank()) {
        append(text)
        return@buildAnnotatedString
    }
    val lower = text.lowercase(Locale.ROOT)
    val qLower = q.lowercase(Locale.ROOT)
    var idx = 0
    while (idx < text.length) {
        val hit = lower.indexOf(qLower, idx)
        if (hit < 0) {
            append(text.substring(idx))
            break
        }
        if (hit > idx) append(text.substring(idx, hit))
        withStyle(
            SpanStyle(
                background = highlightColor.copy(alpha = 0.24f),
                color = highlightColor,
                fontWeight = FontWeight.Bold
            )
        ) {
            append(text.substring(hit, hit + q.length))
        }
        idx = hit + q.length
    }
}

@Composable
private fun CommentsHourlyActivityCard(
    hourlyActivity: List<Int>,
    modifier: Modifier = Modifier
) {
    val maxVal = (hourlyActivity.maxOrNull() ?: 0).coerceAtLeast(1)
    val peakHour = hourlyActivity.indices.maxByOrNull { hourlyActivity[it] } ?: 0
    val peakCount = hourlyActivity.getOrNull(peakHour) ?: 0

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.comments_analytics_hours_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (peakCount > 0) {
                    Text(
                        text = stringResource(R.string.comments_analytics_hours_peak, peakHour, peakCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentBlue,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                hourlyActivity.forEachIndexed { hour, count ->
                    val frac = (count.toFloat() / maxVal.toFloat()).coerceIn(0.06f, 1f)
                    val isPeak = hour == peakHour && count > 0
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(if (count == 0) 0.06f else frac)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(
                                when {
                                    isPeak -> AccentBlue
                                    count > 0 -> AccentBlue.copy(alpha = 0.45f)
                                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                }
                            )
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("00", "06", "12", "18", "23").forEach { lbl ->
                    Text(
                        text = "$lbl:00",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthorInsightRowCard(
    author: CommentAuthorInsight,
    isTracked: Boolean,
    onInspectAuthor: () -> Unit,
    onOpenAuthorProfile: () -> Unit,
    onTrackAuthor: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(ShapeTokens.MediumShape)
            .clickable(onClick = onInspectAuthor),
        shape = ShapeTokens.MediumShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CommentAuthorAvatar(
                username = author.username,
                avatarUrl = author.avatarUrl,
                size = 38.dp,
                onClick = onOpenAuthorProfile,
                modifier = Modifier.testTag("author_insight_avatar_${author.username}")
            )

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "@${author.username}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (author.isVerified) {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (author.deletedCount > 0) {
                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = StatusRed.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = stringResource(R.string.comments_analytics_person_deleted, author.deletedCount),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = StatusRed,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(
                        R.string.comments_analytics_person_meta,
                        author.totalComments,
                        author.replyCount,
                        author.totalLikes
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onOpenAuthorProfile,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("author_insight_profile_btn_${author.username}")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = stringResource(R.string.comment_author_open_instagram),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }

            IconButton(
                onClick = onTrackAuthor,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("author_insight_track_btn_${author.username}")
            ) {
                Icon(
                    imageVector = if (isTracked) Icons.Default.NotificationsActive else Icons.Default.NotificationsNone,
                    contentDescription = stringResource(R.string.comments_action_track_user, author.username),
                    tint = if (isTracked) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun PostBreakdownCard(
    breakdown: CommentPostBreakdown,
    onFilterPost: () -> Unit,
    onOpenPostSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(ShapeTokens.MediumShape)
            .clickable(onClick = onFilterPost),
        shape = ShapeTokens.MediumShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                val thumb = breakdown.thumbPath
                if (!thumb.isNullOrBlank()) {
                    AsyncImage(
                        model = if (thumb.startsWith("http")) thumb else File(thumb),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Photo,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = breakdown.caption.replace("\n", " ").ifBlank { breakdown.postId },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(
                        R.string.comments_analytics_post_meta,
                        breakdown.totalComments,
                        breakdown.repliesCount,
                        breakdown.uniqueAuthors
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (breakdown.deletedComments > 0) {
                Surface(
                    shape = ShapeTokens.PillShape,
                    color = StatusRed.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "-${breakdown.deletedComments}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = StatusRed,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            IconButton(onClick = onOpenPostSheet, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = stringResource(R.string.comments_sheet_title),
                    tint = AccentBlue,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun CommentTrackersHeaderCard(
    isChecking: Boolean,
    hasTrackers: Boolean,
    onAddClick: () -> Unit,
    onCheckNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.comments_trackers_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.comments_trackers_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = isChecking) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.comments_trackers_checking),
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentBlue,
                        fontWeight = FontWeight.SemiBold
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = AccentBlue
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onAddClick,
                    shape = ShapeTokens.MediumShape,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("comments_add_tracker_btn")
                ) {
                    Icon(Icons.Default.AddAlert, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.comments_trackers_btn_add),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                if (hasTrackers) {
                    OutlinedButton(
                        onClick = onCheckNow,
                        enabled = !isChecking,
                        shape = ShapeTokens.MediumShape,
                        modifier = Modifier.testTag("comments_check_trackers_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.comments_trackers_btn_check_now),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentTrackerRowCard(
    tracker: CommentTrackerEntity,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleEvents: (Boolean, Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (typeIcon, typeLabel, targetDisplay, accent) = when (tracker.ruleType) {
        CommentTrackerEntity.TYPE_POST -> Quad(
            Icons.Default.Photo,
            stringResource(R.string.comments_tracker_type_post),
            tracker.postShortcode.orEmpty(),
            StatusGreen
        )
        CommentTrackerEntity.TYPE_KEYWORD -> Quad(
            Icons.Default.Tag,
            stringResource(R.string.comments_tracker_type_keyword),
            "\"${tracker.keyword.orEmpty()}\"",
            StatusAmber
        )
        else -> Quad(
            Icons.Default.Person,
            stringResource(R.string.comments_tracker_type_user),
            "@${tracker.watchedUsername.orEmpty()}",
            AccentBlue
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ShapeTokens.MediumShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(
            0.75.dp,
            if (tracker.isEnabled) accent.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = typeIcon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = targetDisplay,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = accent.copy(alpha = 0.13f)
                        ) {
                            Text(
                                text = typeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (tracker.triggerCount > 0) {
                        Text(
                            text = stringResource(R.string.comments_tracker_triggers_count, tracker.triggerCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Switch(
                    checked = tracker.isEnabled,
                    onCheckedChange = onToggleEnabled
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = tracker.notifyOnNew,
                        onClick = { onToggleEvents(!tracker.notifyOnNew, tracker.notifyOnDelete) },
                        label = { Text(stringResource(R.string.comments_tracker_notify_new), fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = tracker.notifyOnDelete,
                        onClick = { onToggleEvents(tracker.notifyOnNew, !tracker.notifyOnDelete) },
                        label = { Text(stringResource(R.string.comments_tracker_notify_deleted), fontSize = 11.sp) }
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = StatusRed,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun LosslessExportStudioCard(
    posts: List<PostEntity>,
    allComments: List<PostCommentEntity>,
    state: CommentsAnalyzerState,
    isArchiveRunning: Boolean,
    onScanSelected: (List<PostEntity>) -> Unit,
    onStopArchive: () -> Unit,
    onSaveOnly: () -> Unit,
    onShareFile: () -> Unit,
    onCopyClipboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val commentsByPost = remember(allComments) { allComments.groupBy { it.postId } }

    // Default-select all posts that already have archived comments (or top 5 posts) once
    LaunchedEffect(posts, allComments) {
        if (!state.exportSelectionInitialized && posts.isNotEmpty()) {
            val withComments = posts.filter { commentsByPost[it.id].orEmpty().isNotEmpty() }.map { it.id }.toSet()
            state.selectedExportPostIds = if (withComments.isNotEmpty()) withComments else posts.take(5).map { it.id }.toSet()
            state.exportSelectionInitialized = true
        }
    }

    val selectedPosts = remember(posts, state.selectedExportPostIds) {
        posts.filter { it.id in state.selectedExportPostIds }
    }
    val selectedCommentCount = remember(selectedPosts, commentsByPost, state.exportIncludeDeleted) {
        selectedPosts.sumOf { p ->
            val list = commentsByPost[p.id].orEmpty()
            if (state.exportIncludeDeleted) list.size else list.count { !it.isDeleted }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = stringResource(R.string.comments_export_studio_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.comments_export_studio_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Post multi-select header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(
                        R.string.comments_export_select_posts,
                        state.selectedExportPostIds.size,
                        posts.size
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val allExportSelected = posts.isNotEmpty() && state.selectedExportPostIds.size == posts.size
                FilledTonalButton(
                    onClick = {
                        state.selectedExportPostIds = if (allExportSelected) {
                            emptySet()
                        } else {
                            posts.map { it.id }.toSet()
                        }
                    },
                    shape = ShapeTokens.PillShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(32.dp)
                        .testTag("comments_export_select_toggle")
                ) {
                    Icon(
                        imageVector = if (allExportSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = stringResource(
                            if (allExportSelected) R.string.comments_export_clear_selection else R.string.comments_export_select_all
                        ),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            // Scrollable multi-select post checklist
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                posts.forEach { post ->
                    val checked = post.id in state.selectedExportPostIds
                    val pComments = commentsByPost[post.id].orEmpty()
                    val pDeleted = pComments.count { it.isDeleted }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (checked) AccentBlue.copy(alpha = 0.10f) else Color.Transparent)
                            .clickable {
                                state.selectedExportPostIds = if (checked) {
                                    state.selectedExportPostIds - post.id
                                } else {
                                    state.selectedExportPostIds + post.id
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            modifier = Modifier.size(20.dp)
                        )
                        val thumb = post.localThumbPath?.takeIf { it.isNotBlank() && File(it).exists() }
                            ?: post.localPath?.takeIf { it.isNotBlank() && File(it).exists() }
                            ?: post.displayUrl
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!thumb.isNullOrBlank()) {
                                AsyncImage(
                                    model = if (thumb.startsWith("http")) thumb else File(thumb),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Default.Photo, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = post.caption?.replace("\n", " ")?.takeIf { it.isNotBlank() } ?: post.id,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (pComments.isNotEmpty()) {
                                    buildString {
                                        append(stringResource(R.string.comments_post_badge_comments, pComments.size))
                                        if (pDeleted > 0) append(" · -$pDeleted")
                                    }
                                } else {
                                    stringResource(R.string.comments_post_badge_not_scanned)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (pComments.isNotEmpty()) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Scan selected posts in background OR stop active archive
            if (isArchiveRunning) {
                Button(
                    onClick = onStopArchive,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusRed,
                        contentColor = Color.White
                    ),
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.comment_archive_btn_stop))
                }
            } else if (selectedPosts.isNotEmpty()) {
                OutlinedButton(
                    onClick = { onScanSelected(selectedPosts) },
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.comments_export_scan_selected, selectedPosts.size))
                }
            }

            // Metadata switches
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.comments_export_include_deleted),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = state.exportIncludeDeleted,
                    onCheckedChange = { state.exportIncludeDeleted = it }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.comments_export_include_raw),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = state.exportIncludeRawMetadata,
                    onCheckedChange = { state.exportIncludeRawMetadata = it }
                )
            }

            // Format selector
            Text(
                text = stringResource(R.string.comments_export_format_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CommentExportFormat.entries.forEach { fmt ->
                    val selected = state.exportFormat == fmt
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) AccentBlue.copy(alpha = 0.13f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            if (selected) 1.25.dp else 0.75.dp,
                            if (selected) AccentBlue else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { state.exportFormat = fmt }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = fmt.label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) AccentBlue else MaterialTheme.colorScheme.onSurface
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Export Actions (Save to Downloads, Share, Copy)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onSaveOnly,
                    enabled = !state.isExporting && selectedCommentCount > 0,
                    shape = ShapeTokens.MediumShape,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("comments_export_save_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(stringResource(R.string.comments_export_btn_save), fontWeight = FontWeight.Bold, maxLines = 1)
                }

                FilledTonalButton(
                    onClick = onShareFile,
                    enabled = !state.isExporting && selectedCommentCount > 0,
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("comments_export_share_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(stringResource(R.string.comments_export_btn_share), fontWeight = FontWeight.SemiBold, maxLines = 1)
                }

                OutlinedButton(
                    onClick = onCopyClipboard,
                    enabled = !state.isExporting && selectedCommentCount > 0,
                    shape = ShapeTokens.MediumShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.comments_export_copy), modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun CommentsEmptyCard(
    icon: ImageVector,
    title: String,
    description: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    shape = ShapeTokens.PillShape,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Text(text = actionLabel, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Clean neutral modal sheet to create a Person / Post / Keyword comment alert tracker.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddCommentTrackerBottomSheet(
    targetUsername: String,
    posts: List<PostEntity>,
    suggestedAuthors: List<CommentAuthorInsight>,
    initialType: String = CommentTrackerEntity.TYPE_USER,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onSave: (CommentTrackerEntity) -> Unit
) {
    var ruleType by remember { mutableStateOf(initialType) }
    var inputValue by remember { mutableStateOf(initialValue) }
    var selectedPostId by remember {
        mutableStateOf(
            if (initialType == CommentTrackerEntity.TYPE_POST && initialValue.isNotBlank()) initialValue
            else posts.firstOrNull()?.id.orEmpty()
        )
    }
    var notifyOnNew by remember { mutableStateOf(true) }
    var notifyOnDelete by remember { mutableStateOf(true) }

    val typeIndex = when (ruleType) {
        CommentTrackerEntity.TYPE_POST -> 1
        CommentTrackerEntity.TYPE_KEYWORD -> 2
        else -> 0
    }

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismissSheet ->
        com.instalogger.app.util.LanguageManager.ProvideLocalizedContext {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.comments_tracker_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    SheetCloseButton(
                        onClick = dismissSheet,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }

                AnimatedSegmentedSelector(
                    options = listOf(
                        SegmentedOption(title = stringResource(R.string.comments_tracker_type_user)),
                        SegmentedOption(title = stringResource(R.string.comments_tracker_type_post)),
                        SegmentedOption(title = stringResource(R.string.comments_tracker_type_keyword))
                    ),
                    selectedIndex = typeIndex,
                    onSelected = { idx ->
                        ruleType = when (idx) {
                            1 -> CommentTrackerEntity.TYPE_POST
                            2 -> CommentTrackerEntity.TYPE_KEYWORD
                            else -> CommentTrackerEntity.TYPE_USER
                        }
                    },
                    height = 40.dp
                )

                when (ruleType) {
                    CommentTrackerEntity.TYPE_USER -> {
                        OutlinedTextField(
                            value = inputValue,
                            onValueChange = { inputValue = it },
                            singleLine = true,
                            label = { Text(stringResource(R.string.comments_tracker_user_hint)) },
                            leadingIcon = { Icon(Icons.Default.AlternateEmail, contentDescription = null) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = ShapeTokens.MediumShape
                        )

                        if (suggestedAuthors.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.comments_tracker_quick_people),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                suggestedAuthors.take(10).forEach { a ->
                                    SuggestionChip(
                                        onClick = { inputValue = a.username },
                                        label = { Text("@${a.username}", fontSize = 12.sp) }
                                    )
                                }
                            }
                        }
                    }

                    CommentTrackerEntity.TYPE_POST -> {
                        Text(
                            text = stringResource(R.string.comments_tracker_pick_post),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .verticalScroll(rememberScrollState())
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            posts.forEach { p ->
                                val isSel = p.id == selectedPostId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSel) AccentBlue.copy(alpha = 0.14f) else Color.Transparent)
                                        .clickable { selectedPostId = p.id }
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    RadioButton(selected = isSel, onClick = null)
                                    Text(
                                        text = p.caption?.replace("\n", " ")?.takeIf { it.isNotBlank() } ?: p.id,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    CommentTrackerEntity.TYPE_KEYWORD -> {
                        OutlinedTextField(
                            value = inputValue,
                            onValueChange = { inputValue = it },
                            singleLine = true,
                            label = { Text(stringResource(R.string.comments_tracker_keyword_hint)) },
                            leadingIcon = { Icon(Icons.Default.Tag, contentDescription = null) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = ShapeTokens.MediumShape
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = notifyOnNew,
                        onClick = { notifyOnNew = !notifyOnNew },
                        label = { Text(stringResource(R.string.comments_tracker_notify_new)) }
                    )
                    FilterChip(
                        selected = notifyOnDelete,
                        onClick = { notifyOnDelete = !notifyOnDelete },
                        label = { Text(stringResource(R.string.comments_tracker_notify_deleted)) }
                    )
                }

                val canSave = when (ruleType) {
                    CommentTrackerEntity.TYPE_POST -> selectedPostId.isNotBlank()
                    else -> inputValue.trim().trimStart('@').isNotBlank()
                } && (notifyOnNew || notifyOnDelete)

                Button(
                    onClick = {
                        val cleanTarget = targetUsername.trim().trimStart('@').lowercase(Locale.ROOT)
                        val entity = when (ruleType) {
                            CommentTrackerEntity.TYPE_POST -> CommentTrackerEntity(
                                targetUsername = cleanTarget,
                                ruleType = CommentTrackerEntity.TYPE_POST,
                                postShortcode = selectedPostId.trim(),
                                notifyOnNew = notifyOnNew,
                                notifyOnDelete = notifyOnDelete
                            )
                            CommentTrackerEntity.TYPE_KEYWORD -> CommentTrackerEntity(
                                targetUsername = cleanTarget,
                                ruleType = CommentTrackerEntity.TYPE_KEYWORD,
                                keyword = inputValue.trim(),
                                notifyOnNew = notifyOnNew,
                                notifyOnDelete = notifyOnDelete
                            )
                            else -> CommentTrackerEntity(
                                targetUsername = cleanTarget,
                                ruleType = CommentTrackerEntity.TYPE_USER,
                                watchedUsername = inputValue.trim().trimStart('@').lowercase(Locale.ROOT),
                                notifyOnNew = notifyOnNew,
                                notifyOnDelete = notifyOnDelete
                            )
                        }
                        onSave(entity)
                        dismissSheet()
                    },
                    enabled = canSave,
                    shape = ShapeTokens.MediumShape,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("comments_save_tracker_btn")
                ) {
                    Text(
                        text = stringResource(R.string.comments_tracker_btn_save),
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

/**
 * Helper to execute multi-post lossless export (Save to Downloads + optional Android Share sheet).
 */
fun launchBatchCommentExport(
    context: Context,
    scope: CoroutineScope,
    targetUsername: String,
    posts: List<PostEntity>,
    allComments: List<PostCommentEntity>,
    state: CommentsAnalyzerState,
    openShareSheet: Boolean
) {
    if (state.isExporting) return
    val selectedPosts = posts.filter { it.id in state.selectedExportPostIds }
    val bundles = CommentExporter.buildBundlesForBatch(
        selectedPosts = selectedPosts,
        allComments = allComments,
        includeDeleted = state.exportIncludeDeleted
    ).filter { it.nodes.isNotEmpty() }

    if (bundles.isEmpty()) {
        Toast.makeText(
            context,
            context.getString(R.string.comments_export_no_comments_selected),
            Toast.LENGTH_SHORT
        ).show()
        return
    }

    state.isExporting = true
    scope.launch {
        try {
            val res = withContext(Dispatchers.IO) {
                CommentExporter.exportBundlesToShareableFile(
                    context = context,
                    targetUsername = targetUsername,
                    bundles = bundles,
                    format = state.exportFormat,
                    includeRawMetadata = state.exportIncludeRawMetadata
                )
            }
            val toastMsg = if (res.savedToDownloads) {
                context.getString(R.string.comments_export_saved_downloads_toast, res.exportedCount, res.postCount)
            } else {
                context.getString(
                    R.string.comments_export_saved_toast,
                    res.exportedCount,
                    state.exportFormat.extension.uppercase(Locale.US)
                )
            }
            Toast.makeText(context, toastMsg, Toast.LENGTH_LONG).show()

            if (openShareSheet) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = res.mimeType
                    putExtra(Intent.EXTRA_STREAM, res.shareUri)
                    putExtra(
                        Intent.EXTRA_SUBJECT,
                        "@$targetUsername (${res.postCount} posts) comments.${state.exportFormat.extension}"
                    )
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(shareIntent, context.getString(R.string.comments_action_export))
                )
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Export error: ${e.message}", Toast.LENGTH_SHORT).show()
        } finally {
            state.isExporting = false
        }
    }
}

fun launchBatchCommentCopyClipboard(
    context: Context,
    scope: CoroutineScope,
    targetUsername: String,
    posts: List<PostEntity>,
    allComments: List<PostCommentEntity>,
    state: CommentsAnalyzerState
) {
    val selectedPosts = posts.filter { it.id in state.selectedExportPostIds }
    val bundles = CommentExporter.buildBundlesForBatch(
        selectedPosts = selectedPosts,
        allComments = allComments,
        includeDeleted = state.exportIncludeDeleted
    ).filter { it.nodes.isNotEmpty() }

    if (bundles.isEmpty()) {
        Toast.makeText(
            context,
            context.getString(R.string.comments_export_no_comments_selected),
            Toast.LENGTH_SHORT
        ).show()
        return
    }

    scope.launch {
        val rendered = withContext(Dispatchers.Default) {
            CommentExporter.renderBatch(
                targetUsername = targetUsername,
                bundles = bundles,
                format = state.exportFormat,
                includeRawMetadata = state.exportIncludeRawMetadata
            )
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("InstaLogger Comments", rendered))
        Toast.makeText(context, context.getString(R.string.comments_export_copied_toast), Toast.LENGTH_SHORT).show()
    }
}
