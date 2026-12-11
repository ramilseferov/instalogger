package com.instalogger.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.QrCode2
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.service.InstaLoggerForegroundService
import com.instalogger.app.data.local.AvatarHistoryEntity
import com.instalogger.app.data.local.ChangeLogEntity
import com.instalogger.app.data.local.CommentTrackerEntity
import com.instalogger.app.data.local.HighlightEntity
import com.instalogger.app.data.local.HighlightMediaEntity
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.data.local.RepostEntity
import com.instalogger.app.data.local.TargetEntity
import com.instalogger.app.util.RepostQuickBadgeInfo
import com.instalogger.app.engine.PostSyncStatus
import com.instalogger.app.engine.comments.CommentQueryOptions
import com.instalogger.app.engine.comments.CommentTreeEngine
import com.instalogger.app.engine.media.PostDownloadState
import com.instalogger.app.engine.pool.FollowerPoolEngine
import com.instalogger.app.engine.pool.FollowerPoolMode
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.components.*
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.ArchiveDirectoryManager
import com.instalogger.app.util.FormatUtils
import com.instalogger.app.util.LanguageManager
import com.instalogger.app.util.TimestampNormalizer
import com.instalogger.app.util.cleanDisplayText
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileDetailScreen(
    username: String,
    initialTab: Int = 0,
    onBack: () -> Unit,
    onNavigateToSession: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val detailListState = rememberLazyListState()
    val cleanUserLower = remember(username) { username.trim().trimStart('@').lowercase() }
    val targetFlow = remember(app, cleanUserLower) { app.database.targetDao().getTargetFlow(cleanUserLower).distinctUntilChanged() }
    val logsFlow = remember(app, cleanUserLower) { app.database.changeLogDao().getLogsForTarget(cleanUserLower).distinctUntilChanged() }
    val avatarsFlow = remember(app, cleanUserLower) { app.database.avatarHistoryDao().getAvatarsForTarget(cleanUserLower).distinctUntilChanged() }
    val highlightsFlow = remember(app, cleanUserLower) { app.database.highlightDao().getHighlightsForUser(cleanUserLower).distinctUntilChanged() }
    val archivedStoriesFlow = remember(app, cleanUserLower) { app.database.highlightDao().getArchivedStoriesForUser(cleanUserLower).distinctUntilChanged() }
    val allHighlightMediaFlow = remember(app, cleanUserLower) { app.database.highlightDao().getAllHighlightMediaForUser(cleanUserLower).distinctUntilChanged() }
    val postsFlow = remember(app, cleanUserLower) { app.database.postDao().getPostsForUser(cleanUserLower).distinctUntilChanged() }
    val repostsFlow = remember(app, cleanUserLower) { app.database.repostDao().getRepostsForUser(cleanUserLower).distinctUntilChanged() }
    val historyFlow = remember(app, cleanUserLower) { app.database.followerHistoryDao().getHistoryForTarget(cleanUserLower).distinctUntilChanged() }
    val auditsFlow = remember(app, cleanUserLower) { app.database.followerAuditDao().getAuditsForTarget(cleanUserLower).distinctUntilChanged() }
    val allCommentsFlow = remember(app, cleanUserLower) { app.database.postCommentDao().getCommentsForTargetFlow(cleanUserLower).distinctUntilChanged() }
    val commentTrackersFlow = remember(app, cleanUserLower) { app.database.commentTrackerDao().getTrackersForTargetFlow(cleanUserLower).distinctUntilChanged() }

    val target by targetFlow.collectAsStateWithLifecycle(initialValue = null)
    val logs by logsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val avatars by avatarsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val highlights by highlightsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val archivedStories by archivedStoriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val allHighlightMedia by allHighlightMediaFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val posts by postsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val reposts by repostsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val history by historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val audits by auditsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val allComments by allCommentsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val commentTrackers by commentTrackersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val syncStateMap by app.profileInspector.postSyncState.collectAsStateWithLifecycle()
    val repostSyncStateMap by app.profileInspector.repostSyncState.collectAsStateWithLifecycle()
    val repostIndexingProgressMap by app.profileInspector.repostIndexingProgress.collectAsStateWithLifecycle()
    val backfillProgressMap by app.profileInspector.postBackfillProgress.collectAsStateWithLifecycle()
    val downloadStates by app.mediaDownloadOrchestrator.downloadStates.collectAsStateWithLifecycle()
    val repostsEnabled by app.settingsManager.repostsEnabled.collectAsStateWithLifecycle()
    val repostsReuseArchives by app.settingsManager.repostsReuseArchives.collectAsStateWithLifecycle()
    val activeArchivedStories = remember(archivedStories) {
        val cutoff = System.currentTimeMillis() - (24L * 60L * 60L * 1000L)
        archivedStories.filter { !it.isVanished && TimestampNormalizer.toEpochMillis(it.takenAt, it.archivedAt) >= cutoff }
    }
    val hasActiveStoryEffective = (target?.hasActiveStory == true) || activeArchivedStories.isNotEmpty()
    val commentArchiveJobs by app.commentArchiveManager.jobs.collectAsStateWithLifecycle()
    val activeCommentJob = commentArchiveJobs[cleanUserLower]
    val targetSyncStatus = syncStateMap[cleanUserLower] ?: PostSyncStatus.IDLE
    val targetRepostSyncStatus = repostSyncStateMap[cleanUserLower] ?: PostSyncStatus.IDLE
    val repostIndexingFoundCount = repostIndexingProgressMap[cleanUserLower] ?: 0
    val backfillProgress = backfillProgressMap[cleanUserLower]
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasSession by remember { mutableStateOf(app.sessionManager.hasSession()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasSession = app.sessionManager.hasSession()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var isRefreshing by remember { mutableStateOf(false) }
    var refreshViaPull by remember { mutableStateOf(false) }
    var isFetchingPosts by remember { mutableStateOf(posts.isEmpty()) }
    var selectedTab by remember(username, initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 5)) }
    val commentsState = rememberCommentsAnalyzerState(username)
    var selectedPostForCommentsSheet by remember { mutableStateOf<PostEntity?>(null) }
    var showCommentArchiveLauncher by remember { mutableStateOf(false) }
    var showConfirmClearComments by remember { mutableStateOf(false) }
    val commentAnalytics = remember(allComments, posts) {
        CommentTreeEngine.computeAnalytics(allComments, posts)
    }
    val commentChainMeta = remember(allComments) {
        CommentTreeEngine.resolveChainMeta(allComments)
    }
    val displayedCommentNodes = remember(
        allComments,
        commentsState.searchQuery,
        commentsState.sortOrder,
        commentsState.filterMode,
        commentsState.authorFilter,
        commentsState.postIdFilter
    ) {
        CommentTreeEngine.queryTree(
            comments = allComments,
            options = CommentQueryOptions(
                searchQuery = commentsState.searchQuery,
                sortOrder = commentsState.sortOrder,
                filterMode = commentsState.filterMode,
                authorFilter = commentsState.authorFilter,
                postIdFilter = commentsState.postIdFilter
            )
        )
    }
    var repostFilterMode by remember { mutableStateOf(RepostFilterMode.ALL) }
    var selectedRepostForViewer by remember { mutableStateOf<RepostEntity?>(null) }
    var repostBadgeMap by remember { mutableStateOf<Map<String, RepostQuickBadgeInfo>>(emptyMap()) }
    var previewImagePath by remember { mutableStateOf<String?>(null) }
    var previewIsCurrentProfileAvatar by remember { mutableStateOf(false) }
    var selectedPostForViewer by remember { mutableStateOf<PostEntity?>(null) }
    var activeHighlight by remember { mutableStateOf<HighlightEntity?>(null) }
    var activeHighlightMedia by remember { mutableStateOf<List<HighlightMediaEntity>>(emptyList()) }
    var activeHighlightStartIndex by remember { mutableIntStateOf(0) }
    var isLoadingHighlightMedia by remember { mutableStateOf(false) }
    var showAuditSheet by remember { mutableStateOf(false) }
    var auditInitialTab by remember { mutableIntStateOf(0) }
    var showPoolSheet by remember { mutableStateOf(false) }
    var showAccountCard by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var avatarToDelete by remember { mutableStateOf<AvatarHistoryEntity?>(null) }
    var storyItemToDelete by remember { mutableStateOf<HighlightMediaEntity?>(null) }
    var highlightToDelete by remember { mutableStateOf<HighlightEntity?>(null) }
    var showClearStoriesDialog by remember { mutableStateOf(false) }
    var logToDelete by remember { mutableStateOf<ChangeLogEntity?>(null) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var isSyncingStories by remember { mutableStateOf(false) }
    val globalPoolMode by app.settingsManager.poolMode.collectAsStateWithLifecycle()
    val currentLang by LanguageManager.currentLanguage.collectAsState()
    val activeLocale = remember(currentLang) { LanguageManager.getLocale(currentLang) }

    val storyTree = remember(archivedStories) { buildStoryChronologicalTree(archivedStories) }
    var expandedStoryYears by remember(username) { mutableStateOf<Set<String>>(emptySet()) }
    var expandedStoryMonths by remember(username) { mutableStateOf<Set<String>>(emptySet()) }
    var expandedStoryDays by remember(username) { mutableStateOf<Set<String>>(emptySet()) }
    var storyTreeAutoExpanded by remember(username) { mutableStateOf(false) }

    LaunchedEffect(storyTree) {
        val hasValidExpandedYear = expandedStoryYears.any { yk -> storyTree.any { it.yearKey == yk } }
        if ((!storyTreeAutoExpanded || !hasValidExpandedYear) && storyTree.isNotEmpty()) {
            val firstYear = storyTree.first()
            val firstMonth = firstYear.months.firstOrNull()
            val firstDay = firstMonth?.days?.firstOrNull()
            expandedStoryYears = setOf(firstYear.yearKey)
            expandedStoryMonths = firstMonth?.let { setOf(it.monthKey) } ?: emptySet()
            expandedStoryDays = firstDay?.let { setOf(it.dayKey) } ?: emptySet()
            storyTreeAutoExpanded = true
        }
    }

    val logShortcodeRegex = remember { Regex("""/(?:p|reel|tv)/([A-Za-z0-9_-]{5,32})""") }
    fun openMediaFromHistoryLog(log: ChangeLogEntity) {
        scope.launch {
            val type = log.eventType.lowercase(Locale.ROOT)
            val cleanUser = username.trim().removePrefix("@").lowercase(Locale.ROOT)
            val rawRef = log.refId?.trim().orEmpty()
            val shortcode = when {
                rawRef.contains(":") -> rawRef.substringAfter(":").trim()
                rawRef.isNotBlank() && !rawRef.contains(" ") -> rawRef
                else -> logShortcodeRegex.find("${log.oldValue.orEmpty()} ${log.newValue.orEmpty()} ${log.subtitleMeta.orEmpty()}")?.groupValues?.getOrNull(1).orEmpty()
            }
            if (type.startsWith("repost_")) {
                val found = withContext(Dispatchers.IO) {
                    val dao = app.database.repostDao()
                    (if (shortcode.isNotBlank()) dao.getById("${cleanUser}_$shortcode") ?: dao.getById("$cleanUser:$shortcode") ?: dao.findByShortcode(shortcode) else null)
                        ?: shortcode.takeIf { it.isNotBlank() }?.let { code ->
                            val parsedAuthor = log.subtitleMeta?.substringBefore("·")?.trim()?.removePrefix("@").orEmpty()
                            val mType = log.mediaType.orEmpty().lowercase(Locale.ROOT)
                            RepostEntity(
                                id = "${cleanUser}_$code",
                                targetUsername = cleanUser,
                                originalShortcode = code,
                                originalAuthorUsername = parsedAuthor,
                                mediaType = when {
                                    mType.contains("reel") -> "reel"
                                    mType.contains("video") -> "video"
                                    mType.contains("carousel") -> "carousel"
                                    else -> "image"
                                },
                                caption = log.subtitleMeta?.takeIf { it.contains("·") }?.substringAfter("·")?.trim(),
                                thumbnailUrl = log.mediaThumbnailPath?.takeIf { it.startsWith("http") }.orEmpty(),
                                repostedAt = log.timestamp,
                                firstSeenAt = log.timestamp,
                                lastSeenAt = log.timestamp,
                                isVanished = type == "repost_vanished",
                                vanishedAt = if (type == "repost_vanished") log.timestamp else null
                            )
                        }
                }
                if (found != null) {
                    selectedRepostForViewer = found
                }
            } else if (type.startsWith("post_")) {
                val foundPost = posts.firstOrNull { it.id == shortcode }
                    ?: withContext(Dispatchers.IO) {
                        shortcode.takeIf { it.isNotBlank() }?.let { app.database.postDao().getPostById(it) }
                    }
                if (foundPost != null) {
                    selectedPostForViewer = foundPost
                } else if (shortcode.isNotBlank()) {
                    val mType = log.mediaType.orEmpty().lowercase(Locale.ROOT)
                    selectedRepostForViewer = RepostEntity(
                        id = "${cleanUser}_$shortcode",
                        targetUsername = cleanUser,
                        originalShortcode = shortcode,
                        originalAuthorUsername = cleanUser,
                        mediaType = when {
                            mType.contains("reel") -> "reel"
                            mType.contains("video") -> "video"
                            mType.contains("carousel") -> "carousel"
                            else -> "image"
                        },
                        caption = log.subtitleMeta?.takeIf { !it.startsWith("/p/") },
                        thumbnailUrl = log.mediaThumbnailPath?.takeIf { it.startsWith("http") }.orEmpty(),
                        repostedAt = log.timestamp,
                        firstSeenAt = log.timestamp,
                        lastSeenAt = log.timestamp,
                        isVanished = type == "post_vanished",
                        vanishedAt = if (type == "post_vanished") log.timestamp else null
                    )
                }
            }
        }
    }

    // Auto-fetch posts & highlights upon opening screen ONLY if empty (avoids redundant API key hits on every screen open)
    LaunchedEffect(username) {
        app.profileInspector.deduplicateAvatars(username)
        val hasLocalPosts = withContext(Dispatchers.IO) {
            app.database.postDao().getActivePostsCountForUser(username.trim().trimStart('@').lowercase()) > 0
        }
        val hasLocalHighlights = withContext(Dispatchers.IO) {
            app.database.highlightDao().getHighlightsListForUser(username.trim().trimStart('@').lowercase()).isNotEmpty()
        }
        if (!hasLocalPosts && !hasLocalHighlights) {
            isFetchingPosts = true
            try {
                app.profileInspector.inspectHighlightsAndPosts(username)
            } finally {
                isFetchingPosts = false
            }
        } else {
            isFetchingPosts = false
        }
    }

    // Resolve quick archive/cache badges for repost cards on IO dispatcher
    LaunchedEffect(reposts, posts.size, repostsReuseArchives) {
        if (reposts.isEmpty()) {
            repostBadgeMap = emptyMap()
        } else {
            val resolved = withContext(Dispatchers.IO) {
                reposts.associate { r -> r.id to app.repostCacheManager.resolveQuickBadge(r) }
            }
            repostBadgeMap = resolved
        }
    }

    // Lazy background metadata-only sync when opening the Reposts tab for the first time
    LaunchedEffect(selectedTab, username, repostsEnabled) {
        if (selectedTab == 3 && repostsEnabled && reposts.isEmpty() && targetRepostSyncStatus == PostSyncStatus.IDLE) {
            app.profileInspector.triggerBackgroundRepostSync(username, force = false)
        }
    }

    fun refreshTargetData(fromPull: Boolean = false) {
        if (isRefreshing) return
        scope.launch {
            refreshViaPull = fromPull
            isRefreshing = true
            if (posts.isEmpty()) isFetchingPosts = true
            InstaLoggerForegroundService.resetTargetBackoff(username)
            val result = app.profileInspector.inspectTarget(username)
            val syncStatus = if (result.isSuccess) {
                if (repostsEnabled) {
                    app.profileInspector.triggerBackgroundRepostSync(username, force = true)
                }
                app.profileInspector.inspectHighlightsAndPosts(username)
            } else {
                PostSyncStatus.FAILED
            }
            isRefreshing = false
            refreshViaPull = false
            isFetchingPosts = false
            if (result.isSuccess) {
                val feedback = when (syncStatus) {
                    PostSyncStatus.COMPLETED -> context.getString(R.string.msg_target_checked, username)
                    PostSyncStatus.RATE_LIMITED -> context.getString(R.string.msg_target_checked_rate_limited, username)
                    PostSyncStatus.REQUIRES_SESSION -> context.getString(R.string.msg_target_checked_session_needed, username)
                    else -> context.getString(R.string.msg_target_checked_media_partial, username)
                }
                snackbarHostState.showSnackbar(feedback)
            } else {
                snackbarHostState.showSnackbar(context.getString(R.string.msg_check_failed, result.exceptionOrNull()?.message ?: ""))
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            InstaLoggerTopBar(
                title = "@$username",
                subtitle = stringResource(R.string.target_detail_title),
                navigationIcon = Icons.AutoMirrored.Filled.ArrowBack,
                onNavigationClick = onBack,
                actions = {
                    val actionBtnShape = RoundedCornerShape(12.dp)
                    Box(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(38.dp)
                            .testTag("btn_account_card_topbar")
                            .clip(actionBtnShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, actionBtnShape)
                            .bouncyClickable(pressScale = 0.90f, onClick = {
                                if (target != null) showAccountCard = true
                            }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = stringResource(R.string.account_card_action),
                            tint = AccentBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(38.dp)
                            .clip(actionBtnShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, actionBtnShape),
                        contentAlignment = Alignment.Center
                    ) {
                        RotatingRefreshButton(
                            isRefreshing = isRefreshing && !refreshViaPull,
                            onClick = { refreshTargetData(fromPull = false) }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(38.dp)
                            .clip(actionBtnShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, actionBtnShape)
                            .bouncyClickable(pressScale = 0.90f, onClick = { showPoolSheet = true }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(R.string.pool_global_title),
                            tint = AccentBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .size(38.dp)
                            .clip(actionBtnShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, actionBtnShape)
                            .bouncyClickable(pressScale = 0.90f, onClick = { showDeleteDialog = true }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing && refreshViaPull,
            onRefresh = { refreshTargetData(fromPull = true) },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // UNIFIED SEAMLESS SCROLLABLE CONTAINER
            LazyColumn(
                state = detailListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 108.dp)
            ) {
                // 1. Profile Hero Card
                item(key = "hero_card") {
                    if (target != null) {
                        val currentTarget = target!!
                        val openActiveStory: () -> Unit = {
                            val virtualHl = HighlightEntity(
                                id = "active_story:${currentTarget.username.lowercase()}",
                                username = currentTarget.username.lowercase(),
                                title = context.getString(R.string.story_viewer_active_title, currentTarget.username),
                                coverUrl = currentTarget.avatarUrl.orEmpty(),
                                localCoverPath = currentTarget.localAvatarPath,
                                mediaCount = activeArchivedStories.size,
                                archivedAt = currentTarget.latestStoryAt.takeIf { it > 0L }
                                    ?: activeArchivedStories.maxOfOrNull { TimestampNormalizer.toEpochMillis(it.takenAt, it.archivedAt) }
                                    ?: System.currentTimeMillis()
                            )
                            activeHighlight = virtualHl
                            activeHighlightStartIndex = 0
                            activeHighlightMedia = activeArchivedStories
                            isLoadingHighlightMedia = activeArchivedStories.isEmpty()
                            if (activeArchivedStories.isEmpty()) {
                                scope.launch {
                                    try {
                                        activeHighlightMedia = app.profileInspector.fetchActiveStoriesOnDemand(currentTarget)
                                    } finally {
                                        isLoadingHighlightMedia = false
                                    }
                                }
                            }
                        }
                        val resolvedPoolPolicy = remember(currentTarget, globalPoolMode) {
                            app.settingsManager.resolvePoolPolicy(currentTarget, isFollowing = false)
                        }
                        val effectivePoolThreshold = remember(currentTarget, resolvedPoolPolicy) {
                            FollowerPoolEngine.resolveEffectiveThreshold(
                                mode = resolvedPoolPolicy.mode,
                                fixedThreshold = resolvedPoolPolicy.fixedThreshold,
                                percentThreshold = resolvedPoolPolicy.percentThreshold,
                                referenceCount = maxOf(currentTarget.followersCount, currentTarget.poolFollowerBaseline)
                            )
                        }
                        ProfileHeroSection(
                            target = currentTarget,
                            hasActiveStory = hasActiveStoryEffective,
                            localPostsCount = posts.size,
                            effectivePoolMode = resolvedPoolPolicy.mode,
                            effectivePoolThreshold = effectivePoolThreshold,
                            onAvatarClick = { avatarPath ->
                                previewIsCurrentProfileAvatar = true
                                previewImagePath = avatarPath
                            },
                            onStoryBadgeClick = openActiveStory,
                            onPoolBadgeClick = { showPoolSheet = true },
                            onAccountCardClick = { showAccountCard = true },
                            onFollowersClick = {
                                auditInitialTab = 0
                                showAuditSheet = true
                            },
                            onFollowingClick = {
                                auditInitialTab = 1
                                showAuditSheet = true
                            }
                        )
                    } else {
                        SkeletonProfileHero()
                    }
                }

                // 2. Instagram Highlights Row (if available)
                if (highlights.isNotEmpty()) {
                    item(key = "highlights_row") {
                        InstagramHighlightRow(
                            highlights = highlights,
                            onHighlightClick = { hl ->
                                val cachedItems = allHighlightMedia.filter { it.highlightId == hl.id }
                                val needsRefresh = cachedItems.isEmpty() || cachedItems.any {
                                    !it.isVanished && (it.localPath.startsWith("http") || it.fileSize == 0L)
                                }
                                activeHighlight = hl
                                activeHighlightStartIndex = 0
                                activeHighlightMedia = cachedItems
                                isLoadingHighlightMedia = cachedItems.isEmpty()
                                if (needsRefresh) {
                                    scope.launch {
                                        val fetched = app.profileInspector.fetchHighlightMediaOnDemand(hl)
                                        if (activeHighlight?.id == hl.id) {
                                            if (fetched.isNotEmpty() || cachedItems.isEmpty()) {
                                                activeHighlightMedia = fetched
                                            }
                                            isLoadingHighlightMedia = false
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }

                // 3. Follower Growth Trend Chart Card
                item(key = "growth_chart") {
                    FollowerGrowthChart(
                        history = history,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                // 3b. Activity Rhythm & Contribution Heatmap Card (zero extra API calls)
                item(key = "activity_heatmap") {
                    ActivityHeatmapCard(
                        posts = posts,
                        archivedStories = archivedStories,
                        highlightMedia = allHighlightMedia,
                        reposts = reposts,
                        changeLogs = logs,
                        comments = allComments,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                // 4. Sliding Pill Tab Selector
                val activePosts = posts.filter { !it.isVanished }
                val totalPostsCount = target?.let { maxOf(it.mediaCount, activePosts.size.toLong()).toInt() } ?: activePosts.size
                val totalStoryArchiveCount = archivedStories.size + allHighlightMedia.size
                item(key = "tab_selector") {
                    SlidingPillTabRow(
                        tabs = listOf(
                            TabItem(
                                title = stringResource(R.string.tab_audit_short, logs.size),
                                icon = Icons.Default.History
                            ),
                            TabItem(
                                title = stringResource(R.string.tab_posts_short, totalPostsCount),
                                icon = Icons.Default.GridOn
                            ),
                            TabItem(
                                title = stringResource(R.string.tab_comments_short, allComments.size),
                                icon = Icons.Default.Forum
                            ),
                            TabItem(
                                title = stringResource(R.string.tab_reposts_short, reposts.size),
                                icon = Icons.Default.Repeat
                            ),
                            TabItem(
                                title = stringResource(R.string.tab_stories_short, totalStoryArchiveCount),
                                icon = Icons.Rounded.AutoStories
                            ),
                            TabItem(
                                title = stringResource(R.string.tab_avatars_short, avatars.size),
                                icon = Icons.Default.Image
                            )
                        ),
                        selectedIndex = selectedTab,
                        onTabSelected = { selectedTab = it },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }

                // 5. Selected Tab Content Items
                when (selectedTab) {
                    0 -> {
                        if (logs.isEmpty()) {
                            item(key = "empty_logs") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.empty_target_logs),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            item(key = "history_actions_bar") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.history_records_count_format, logs.size),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    TextButton(
                                        onClick = { showClearHistoryDialog = true },
                                        colors = ButtonDefaults.textButtonColors(contentColor = StatusRed),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.testTag("clear_profile_history_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteSweep,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = stringResource(R.string.btn_clear_history),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            items(logs, key = { "log_${it.id}" }) { log ->
                                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                                    if (log.eventType == "avatar_change") {
                                        AvatarComparisonCard(
                                            log = log,
                                            onDeleteClick = { logToDelete = log },
                                            modifier = Modifier.animateItem()
                                        )
                                    } else {
                                        val canOpenMedia = log.eventType.lowercase(Locale.ROOT) in setOf(
                                            "repost_added", "repost_vanished", "post_added", "post_vanished"
                                        )
                                        AuditLogCard(
                                            log = log,
                                            onDeleteClick = { logToDelete = log },
                                            onMediaClick = if (canOpenMedia) {
                                                { openMediaFromHistoryLog(log) }
                                            } else null,
                                            modifier = Modifier.animateItem()
                                        )
                                    }
                                }
                            }
                        }
                    }
                    1 -> {
                        // Posts Tab (Chunked into 3-column rows for smooth unified scrolling)
                        val isActivelySyncing = isFetchingPosts || isRefreshing || targetSyncStatus == PostSyncStatus.SYNCING
                        val isPrivateAccount = target?.isPrivate == true

                        if (posts.isEmpty()) {
                            if (isActivelySyncing && !(isPrivateAccount && !hasSession)) {
                                item(key = "skeleton_posts") {
                                    SkeletonPostGrid(
                                        count = if (totalPostsCount > 0) totalPostsCount else 3,
                                        showStatusCard = true,
                                        onRetry = { refreshTargetData() }
                                    )
                                }
                            } else if (isPrivateAccount && (!hasSession || targetSyncStatus == PostSyncStatus.REQUIRES_SESSION)) {
                                item(key = "private_account_card") {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 16.dp)
                                            .testTag("private_account_card"),
                                        shape = ShapeTokens.LargeShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(24.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(CircleShape)
                                                    .background(AccentBlue.copy(alpha = 0.12f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Lock,
                                                    contentDescription = stringResource(R.string.posts_private_account_title),
                                                    tint = AccentBlue,
                                                    modifier = Modifier.size(28.dp)
                                                )
                                            }

                                            Text(
                                                text = stringResource(
                                                    if (hasSession) R.string.posts_private_not_following_title
                                                    else R.string.posts_private_account_title
                                                ),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                textAlign = TextAlign.Center
                                            )

                                            Text(
                                                text = stringResource(
                                                    if (hasSession) R.string.posts_private_not_following_desc
                                                    else R.string.posts_private_account_desc
                                                ),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center
                                            )

                                            Spacer(modifier = Modifier.height(4.dp))

                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                if (!hasSession && onNavigateToSession != null) {
                                                    Button(
                                                        onClick = onNavigateToSession,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .heightIn(min = 48.dp)
                                                            .testTag("private_login_button"),
                                                        shape = ShapeTokens.MediumShape,
                                                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.VpnKey,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                            text = stringResource(R.string.btn_login_session),
                                                            fontWeight = FontWeight.Bold,
                                                            textAlign = TextAlign.Center,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }

                                                OutlinedButton(
                                                    onClick = { refreshTargetData() },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 48.dp)
                                                        .testTag("private_refresh_button"),
                                                    shape = ShapeTokens.MediumShape,
                                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Refresh,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(
                                                        text = stringResource(R.string.action_refresh_list),
                                                        fontWeight = FontWeight.SemiBold,
                                                        textAlign = TextAlign.Center,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else if (targetSyncStatus == PostSyncStatus.RATE_LIMITED) {
                                item(key = "rate_limited_card") {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 16.dp),
                                        shape = ShapeTokens.LargeShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(24.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Timer,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(28.dp)
                                                )
                                            }

                                            Text(
                                                text = stringResource(R.string.posts_rate_limited_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                textAlign = TextAlign.Center
                                            )

                                            Text(
                                                text = stringResource(R.string.posts_rate_limited_desc),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center
                                            )

                                            Button(
                                                onClick = { refreshTargetData() },
                                                shape = ShapeTokens.MediumShape
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(R.string.action_refresh_list))
                                            }
                                        }
                                    }
                                }
                            } else if (totalPostsCount == 0) {
                                item(key = "empty_posts") {
                                    UnifiedEmptyState(
                                        title = stringResource(R.string.empty_target_posts),
                                        description = "",
                                        icon = Icons.Default.GridOn,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 40.dp)
                                    )
                                }
                            } else {
                                item(key = "sync_failed_card") {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 16.dp),
                                        shape = ShapeTokens.LargeShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(24.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.posts_sync_failed_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = stringResource(R.string.posts_sync_failed_desc),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center
                                            )
                                            Button(
                                                onClick = { refreshTargetData() },
                                                shape = ShapeTokens.MediumShape
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(stringResource(R.string.action_refresh_list))
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            val unarchivedActivePosts = activePosts.filter { post ->
                                val f = post.localPath?.takeIf { it.isNotBlank() }?.let { File(it) }
                                val fileOk = f != null && f.exists() && f.length() > 0L
                                !fileOk || post.downloadStatus != "complete"
                            }
                            val archivedOnDiskCount = (activePosts.size - unarchivedActivePosts.size).coerceAtLeast(0)
                            val expectedCount = maxOf(totalPostsCount, activePosts.size, backfillProgress?.second ?: 0)
                            val activeDownloadingCount = unarchivedActivePosts.count { downloadStates[it.id]?.isActive == true }
                            val needsMoreMetadata = expectedCount > activePosts.size
                            val needsMediaDownload = unarchivedActivePosts.isNotEmpty()
                            val showPostsProgressBanner = needsMoreMetadata || needsMediaDownload || backfillProgress != null

                            if (showPostsProgressBanner) {
                                item(key = "posts_backfill_banner") {
                                    val displayDone = if (backfillProgress != null) {
                                        maxOf(archivedOnDiskCount, backfillProgress.first).coerceAtMost(expectedCount)
                                    } else {
                                        archivedOnDiskCount.coerceAtMost(expectedCount)
                                    }
                                    val isLoadingAll = isActivelySyncing || backfillProgress != null
                                    val remainingCount = (expectedCount - displayDone).coerceAtLeast(unarchivedActivePosts.size)

                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        shape = ShapeTokens.MediumShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                                        text = stringResource(R.string.posts_archived_progress, displayDone, expectedCount),
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                    when {
                                                        isLoadingAll -> {
                                                            Text(
                                                                text = stringResource(R.string.posts_syncing_all_desc),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = AccentBlue
                                                            )
                                                        }
                                                        activeDownloadingCount > 0 -> {
                                                            Text(
                                                                text = stringResource(R.string.posts_downloading_active_format, activeDownloadingCount),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = AccentBlue
                                                            )
                                                        }
                                                        remainingCount > 0 -> {
                                                            Text(
                                                                text = stringResource(R.string.posts_remaining_to_archive_format, remainingCount),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                }
                                                if (!isLoadingAll && (needsMoreMetadata || needsMediaDownload)) {
                                                    FilledTonalButton(
                                                        onClick = {
                                                            scope.launch {
                                                                if (needsMediaDownload) {
                                                                    val queued = app.mediaDownloadOrchestrator.enqueuePendingForUser(
                                                                        username = username,
                                                                        userInitiated = true
                                                                    )
                                                                    if (queued > 0) {
                                                                        snackbarHostState.showSnackbar(
                                                                            context.getString(R.string.posts_queued_for_download_format, queued)
                                                                        )
                                                                    }
                                                                }
                                                                if (needsMoreMetadata) {
                                                                    isFetchingPosts = true
                                                                    try {
                                                                        app.profileInspector.syncAllPostsNow(username)
                                                                    } finally {
                                                                        isFetchingPosts = false
                                                                    }
                                                                }
                                                            }
                                                        },
                                                        shape = ShapeTokens.MediumShape,
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                        modifier = Modifier.testTag("posts_archive_remaining_btn")
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.CloudDownload,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = if (needsMediaDownload && !needsMoreMetadata) {
                                                                stringResource(R.string.btn_download_remaining_posts, unarchivedActivePosts.size)
                                                            } else {
                                                                stringResource(R.string.btn_load_all_posts)
                                                            },
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }
                                                }
                                            }
                                            if (isLoadingAll || activeDownloadingCount > 0) {
                                                val fraction = if (expectedCount > 0) {
                                                    (displayDone.toFloat() / expectedCount.toFloat()).coerceIn(0f, 1f)
                                                } else {
                                                    0f
                                                }
                                                if (fraction > 0f && fraction < 1f) {
                                                    LinearProgressIndicator(
                                                        progress = { fraction },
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
                            val postChunks = posts.chunked(3)
                            items(postChunks, key = { chunk -> "chunk_${chunk.first().id}" }) { chunk ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    for (post in chunk) {
                                        Box(modifier = Modifier.weight(1f)) {
                                            PostGridItem(
                                                post = post,
                                                downloadState = downloadStates[post.id] ?: PostDownloadState.Idle,
                                                onClick = { selectedPostForViewer = post }
                                            )
                                        }
                                    }
                                    repeat(3 - chunk.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                    2 -> {
                        commentsAnalyzerTabItems(
                            username = username,
                            posts = posts,
                            allComments = allComments,
                            trackers = commentTrackers,
                            state = commentsState,
                            archiveJob = activeCommentJob,
                            analytics = commentAnalytics,
                            chainMeta = commentChainMeta,
                            displayedNodes = displayedCommentNodes,
                            onOpenArchiveLauncher = {
                                showCommentArchiveLauncher = true
                            },
                            onScanPosts = { postsToScan ->
                                if (postsToScan.isNotEmpty()) {
                                    val parallel = app.settingsManager.commentArchiveConcurrency.value
                                    val maxPerPost = app.settingsManager.commentArchiveMaxPerPost.value
                                    val started = app.commentArchiveManager.startArchive(
                                        username = cleanUserLower,
                                        posts = postsToScan,
                                        concurrency = parallel,
                                        maxCommentsPerPost = maxPerPost
                                    )
                                    if (started) {
                                        Toast.makeText(
                                            context,
                                            context.getString(
                                                R.string.comment_archive_started_toast,
                                                postsToScan.size,
                                                parallel
                                            ),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onStopArchive = {
                                app.commentArchiveManager.stopArchive(cleanUserLower)
                            },
                            onDismissArchiveBanner = {
                                app.commentArchiveManager.dismissJob(cleanUserLower)
                            },
                            onClearProfileComments = {
                                showConfirmClearComments = true
                            },
                            onCheckTrackersNow = {
                                if (!commentsState.isCheckingTrackers) {
                                    commentsState.isCheckingTrackers = true
                                    scope.launch {
                                        try {
                                            app.profileInspector.runScheduledCommentTrackers(username)
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.comments_trackers_checked_toast),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } finally {
                                            commentsState.isCheckingTrackers = false
                                        }
                                    }
                                }
                            },
                            onQuickTrackUser = { author ->
                                scope.launch(Dispatchers.IO) {
                                    val cleanAuthor = author.trim().trimStart('@').lowercase(Locale.ROOT)
                                    val exists = commentTrackers.any {
                                        it.ruleType == CommentTrackerEntity.TYPE_USER &&
                                            it.watchedUsername.equals(cleanAuthor, ignoreCase = true)
                                    }
                                    if (exists) {
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.comments_tracker_already_exists, "@$cleanAuthor"),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    } else {
                                        app.database.commentTrackerDao().upsertTracker(
                                            CommentTrackerEntity(
                                                targetUsername = cleanUserLower,
                                                ruleType = CommentTrackerEntity.TYPE_USER,
                                                watchedUsername = cleanAuthor,
                                                notifyOnNew = true,
                                                notifyOnDelete = true
                                            )
                                        )
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.comments_tracker_added_toast, "@$cleanAuthor"),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }
                            },
                            onToggleTrackerEnabled = { tracker, enabled ->
                                scope.launch(Dispatchers.IO) {
                                    app.database.commentTrackerDao().setTrackerEnabled(tracker.id, enabled)
                                }
                            },
                            onToggleTrackerEvent = { tracker, onNew, onDel ->
                                scope.launch(Dispatchers.IO) {
                                    app.database.commentTrackerDao().updateTrackerEvents(tracker.id, onNew, onDel)
                                }
                            },
                            onDeleteTracker = { tracker ->
                                scope.launch(Dispatchers.IO) {
                                    app.database.commentTrackerDao().deleteTrackerById(tracker.id)
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.comments_tracker_removed_toast),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onOpenAddTracker = { type, initial ->
                                commentsState.prefillTrackerType = type
                                commentsState.prefillTrackerValue = initial
                                commentsState.showAddTrackerSheet = true
                            },
                            onOpenPostComments = { clickedPost ->
                                selectedPostForCommentsSheet = clickedPost
                            },
                            onExportBatch = { openShare ->
                                launchBatchCommentExport(
                                    context = context,
                                    scope = scope,
                                    targetUsername = username,
                                    posts = posts,
                                    allComments = allComments,
                                    state = commentsState,
                                    openShareSheet = openShare
                                )
                            },
                            onCopyBatchClipboard = {
                                launchBatchCommentCopyClipboard(
                                    context = context,
                                    scope = scope,
                                    targetUsername = username,
                                    posts = posts,
                                    allComments = allComments,
                                    state = commentsState
                                )
                            },
                            onCopyCommentText = { c ->
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Comment", "@${c.authorUsername}: ${c.text}"))
                                Toast.makeText(context, context.getString(R.string.comments_copied_toast), Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    3 -> {
                        repostsTabItems(
                            reposts = reposts,
                            badgeMap = repostBadgeMap,
                            filterMode = repostFilterMode,
                            onFilterChange = { repostFilterMode = it },
                            isPrivateAccount = target?.isPrivate == true,
                            hasSession = hasSession,
                            syncStatus = targetRepostSyncStatus,
                            repostsEnabled = repostsEnabled,
                            indexingFoundCount = repostIndexingFoundCount,
                            onSyncReposts = {
                                app.profileInspector.triggerBackgroundRepostSync(username, force = true)
                            },
                            onRepostClick = { clicked ->
                                selectedRepostForViewer = clicked
                            },
                            onNavigateToSession = onNavigateToSession
                        )
                    }
                    4 -> {
                        // Story & Highlight Archive Tab (History + Deleted Badges + Exact Storage + Delete)
                        val nowMs = System.currentTimeMillis()
                        val activeStoryCutoff = nowMs - (24L * 60L * 60L * 1000L)
                        val activeStoriesCount = archivedStories.count {
                            !it.isVanished && TimestampNormalizer.toEpochMillis(it.takenAt, it.archivedAt) >= activeStoryCutoff
                        }
                        val vanishedStoriesCount = archivedStories.count { it.isVanished }

                        item(key = "story_archive_summary") {
                            val totalStoryBytes by produceState(
                                initialValue = 0L,
                                archivedStories,
                                allHighlightMedia,
                                highlights
                            ) {
                                value = withContext(Dispatchers.IO) {
                                    var sum = 0L
                                    for (it in archivedStories) {
                                        val f = File(it.localPath)
                                        sum += if (!it.localPath.startsWith("http") && f.exists()) f.length() else it.fileSize
                                    }
                                    for (it in allHighlightMedia) {
                                        val f = File(it.localPath)
                                        sum += if (!it.localPath.startsWith("http") && f.exists()) f.length() else it.fileSize
                                    }
                                    for (hl in highlights) {
                                        val cf = hl.localCoverPath?.let { File(it) }
                                        if (cf != null && cf.exists()) sum += cf.length()
                                    }
                                    sum
                                }
                            }
                            val formattedTotalStorage = remember(totalStoryBytes) {
                                when {
                                    totalStoryBytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", totalStoryBytes / (1024.0 * 1024.0 * 1024.0))
                                    totalStoryBytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", totalStoryBytes / (1024.0 * 1024.0))
                                    totalStoryBytes >= 1024L -> String.format(Locale.US, "%.1f KB", totalStoryBytes / 1024.0)
                                    else -> "$totalStoryBytes B"
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                shape = ShapeTokens.LargeShape,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.story_archive_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Surface(
                                            color = AccentBlue.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Storage,
                                                    contentDescription = null,
                                                    tint = AccentBlue,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.story_archive_storage_used, formattedTotalStorage),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = AccentBlue
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.story_archive_summary_stories, archivedStories.size),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                        Surface(
                                            color = Color(0xFF10B981).copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.story_archive_summary_active, activeStoriesCount),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFF10B981),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                        if (vanishedStoriesCount > 0) {
                                            Surface(
                                                color = Color(0xFFE11D48).copy(alpha = 0.14f),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.story_archive_summary_deleted, vanishedStoriesCount),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFFE11D48),
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Manual Archiving Box for Stories & Highlights (matches Posts manual archive system)
                                    val allArchivableMedia = remember(archivedStories, allHighlightMedia) {
                                        (archivedStories + allHighlightMedia).filter { !it.isVanished }
                                    }
                                    val archiveCounts by produceState(
                                        initialValue = 0 to emptyList<HighlightMediaEntity>(),
                                        allArchivableMedia
                                    ) {
                                        value = withContext(Dispatchers.IO) {
                                            var archived = 0
                                            val pending = mutableListOf<HighlightMediaEntity>()
                                            for (m in allArchivableMedia) {
                                                val hasLocal = !m.localPath.startsWith("http") &&
                                                    File(m.localPath).let { it.exists() && it.length() > 0L }
                                                if (hasLocal) archived++ else pending.add(m)
                                            }
                                            archived to pending
                                        }
                                    }
                                    val archivedMediaCount = archiveCounts.first
                                    val pendingMediaItems = archiveCounts.second
                                    val activeStoryHlDownloads = remember(allArchivableMedia, downloadStates) {
                                        allArchivableMedia.count { downloadStates[it.id]?.isActive == true }
                                    }
                                    val hlTitleById = remember(highlights) {
                                        highlights.associate { it.id to it.title }
                                    }

                                    if (allArchivableMedia.isNotEmpty() || highlights.isNotEmpty()) {
                                        Surface(
                                            shape = ShapeTokens.MediumShape,
                                            color = if (pendingMediaItems.isEmpty() && allArchivableMedia.isNotEmpty()) {
                                                Color(0xFF10B981).copy(alpha = 0.10f)
                                            } else {
                                                AccentBlue.copy(alpha = 0.09f)
                                            },
                                            border = BorderStroke(
                                                1.dp,
                                                if (pendingMediaItems.isEmpty() && allArchivableMedia.isNotEmpty()) {
                                                    Color(0xFF10B981).copy(alpha = 0.35f)
                                                } else {
                                                    AccentBlue.copy(alpha = 0.35f)
                                                }
                                            )
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(34.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(
                                                            if (pendingMediaItems.isEmpty() && allArchivableMedia.isNotEmpty()) {
                                                                Color(0xFF10B981).copy(alpha = 0.18f)
                                                            } else {
                                                                AccentBlue.copy(alpha = 0.18f)
                                                            }
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (activeStoryHlDownloads > 0) {
                                                        CircularProgressIndicator(
                                                            color = AccentBlue,
                                                            strokeWidth = 2.dp,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    } else {
                                                        Icon(
                                                            imageVector = if (pendingMediaItems.isEmpty() && allArchivableMedia.isNotEmpty()) {
                                                                Icons.Default.CloudDone
                                                            } else {
                                                                Icons.Default.CloudDownload
                                                            },
                                                            contentDescription = null,
                                                            tint = if (pendingMediaItems.isEmpty() && allArchivableMedia.isNotEmpty()) {
                                                                Color(0xFF10B981)
                                                            } else {
                                                                AccentBlue
                                                            },
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }

                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = stringResource(R.string.story_archive_manual_box_title),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = if (pendingMediaItems.isEmpty() && allArchivableMedia.isNotEmpty()) {
                                                            stringResource(R.string.story_archive_all_archived, allArchivableMedia.size)
                                                        } else {
                                                            stringResource(
                                                                R.string.story_archive_pending_format,
                                                                archivedMediaCount,
                                                                allArchivableMedia.size,
                                                                pendingMediaItems.size
                                                            )
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }

                                                if (pendingMediaItems.isNotEmpty()) {
                                                    Button(
                                                        onClick = {
                                                            var totalQueued = 0
                                                            val grouped = pendingMediaItems.groupBy { it.highlightId }
                                                            grouped.forEach { (hlId, items) ->
                                                                val title = if (hlId.startsWith("active_story:")) null else hlTitleById[hlId]
                                                                totalQueued += app.mediaDownloadOrchestrator.enqueueHighlightMediaBatch(
                                                                    items = items,
                                                                    highlightTitle = title,
                                                                    userInitiated = true
                                                                )
                                                            }
                                                            scope.launch {
                                                                snackbarHostState.showSnackbar(
                                                                    context.getString(R.string.story_archive_toast_queued_format, totalQueued)
                                                                )
                                                            }
                                                        },
                                                        shape = ShapeTokens.SmallShape,
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = AccentBlue,
                                                            contentColor = Color.White
                                                        ),
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                        modifier = Modifier.height(34.dp)
                                                    ) {
                                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                                                        Spacer(Modifier.width(5.dp))
                                                        Text(
                                                            text = stringResource(R.string.story_archive_btn_archive_all),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                if (!isSyncingStories) {
                                                    isSyncingStories = true
                                                    scope.launch {
                                                        try {
                                                            val (storiesFound, hlItemsFound) = app.profileInspector.syncStoriesAndHighlightsNow(username)
                                                            val hasStoryAccess = app.sessionManager.hasSession() ||
                                                                app.relayGatewayManager.isOperational(com.instalogger.app.engine.gateway.GatewayFeature.STORIES_AND_HIGHLIGHTS)
                                                            if (storiesFound == 0 && hlItemsFound == 0 && !hasStoryAccess) {
                                                                snackbarHostState.showSnackbar(
                                                                    context.getString(R.string.highlight_session_required_desc)
                                                                )
                                                            }
                                                        } finally {
                                                            isSyncingStories = false
                                                        }
                                                    }
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                            shape = ShapeTokens.SmallShape,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                        ) {
                                            if (isSyncingStories) {
                                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                            } else {
                                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                            }
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(R.string.story_archive_sync_now),
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (archivedStories.isNotEmpty()) {
                                            OutlinedButton(
                                                onClick = { showClearStoriesDialog = true },
                                                shape = ShapeTokens.SmallShape,
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(
                                                    text = stringResource(R.string.story_archive_clear_all),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (highlights.isNotEmpty()) {
                            item(key = "story_archive_hl_header") {
                                Text(
                                    text = stringResource(R.string.story_archive_highlights_section, highlights.size),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
                                )
                            }
                            items(highlights, key = { "hl_archive_${it.id}" }) { hl ->
                                val hlMedia = remember(allHighlightMedia, hl.id) {
                                    allHighlightMedia.filter { it.highlightId == hl.id }
                                }
                                val hlDiskStats by produceState(
                                    initialValue = Triple(
                                        hlMedia.sumOf { it.fileSize },
                                        hlMedia.count { !it.localPath.startsWith("http") && (it.fileSize > 0L || it.downloadStatus == "complete" || it.downloadStatus == "completed") },
                                        hlMedia.filter { !it.isVanished && (it.localPath.startsWith("http") || (it.fileSize == 0L && it.downloadStatus != "complete" && it.downloadStatus != "completed")) }
                                    ),
                                    key1 = hlMedia,
                                    key2 = hl.localCoverPath
                                ) {
                                    value = withContext(Dispatchers.IO) {
                                        var b = hl.localCoverPath?.let { File(it) }?.takeIf { it.exists() }?.length() ?: 0L
                                        var archivedCnt = 0
                                        val pending = mutableListOf<HighlightMediaEntity>()
                                        for (m in hlMedia) {
                                            val f = File(m.localPath)
                                            val onDisk = !m.localPath.startsWith("http") && f.exists() && f.length() > 0L
                                            b += if (onDisk) f.length() else m.fileSize
                                            if (onDisk) archivedCnt++
                                            else if (!m.isVanished) pending.add(m)
                                        }
                                        Triple(b, archivedCnt, pending)
                                    }
                                }
                                val hlBytes = hlDiskStats.first
                                val hlArchivedCount = hlDiskStats.second
                                val hlPendingItems = hlDiskStats.third
                                val hlSizeLabel = remember(hlBytes) {
                                    when {
                                        hlBytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", hlBytes / (1024.0 * 1024.0))
                                        hlBytes >= 1024L -> String.format(Locale.US, "%.1f KB", hlBytes / 1024.0)
                                        else -> "$hlBytes B"
                                    }
                                }
                                val hlTotalCount = maxOf(hl.mediaCount, hlMedia.size)
                                val hlIsDownloading = hlMedia.any { downloadStates[it.id]?.isActive == true }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp)
                                        .bouncyClickable(pressScale = 0.98f) {
                                            activeHighlight = hl
                                            activeHighlightStartIndex = 0
                                            activeHighlightMedia = hlMedia
                                            val needsRefresh = hlMedia.isEmpty() || hlPendingItems.isNotEmpty()
                                            isLoadingHighlightMedia = hlMedia.isEmpty()
                                            if (needsRefresh) {
                                                scope.launch {
                                                    val fetched = app.profileInspector.fetchHighlightMediaOnDemand(hl)
                                                    if (activeHighlight?.id == hl.id) {
                                                        if (fetched.isNotEmpty() || hlMedia.isEmpty()) {
                                                            activeHighlightMedia = fetched
                                                        }
                                                        isLoadingHighlightMedia = false
                                                    }
                                                }
                                            }
                                        },
                                    shape = ShapeTokens.MediumShape,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(
                                        1.dp,
                                        if (hl.isVanished) Color(0xFFE11D48).copy(alpha = 0.45f)
                                        else MaterialTheme.colorScheme.outlineVariant
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        val coverModel by produceState<Any?>(
                                            initialValue = hl.coverUrl.takeIf { it.isNotBlank() },
                                            key1 = hl.localCoverPath,
                                            key2 = hl.coverUrl
                                        ) {
                                            value = withContext(Dispatchers.IO) {
                                                hl.localCoverPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                                                    ?: hl.coverUrl.takeIf { it.isNotBlank() }
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (coverModel != null) {
                                                AsyncImage(
                                                    model = coverModel,
                                                    contentDescription = hl.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(Icons.Rounded.CollectionsBookmark, contentDescription = null, tint = AccentBlue)
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = hl.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (hl.isVanished) {
                                                    Surface(
                                                        color = Color(0xFFE11D48).copy(alpha = 0.14f),
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) {
                                                        Text(
                                                            text = stringResource(R.string.story_status_deleted),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = Color(0xFFE11D48),
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = "$hlArchivedCount/$hlTotalCount · $hlSizeLabel",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (!hl.isVanished) {
                                            IconButton(
                                                onClick = {
                                                    if (hlMedia.isEmpty()) {
                                                        scope.launch {
                                                            val fetched = app.profileInspector.fetchHighlightMediaOnDemand(hl)
                                                            val q = app.mediaDownloadOrchestrator.enqueueHighlightMediaBatch(
                                                                items = fetched,
                                                                highlightTitle = hl.title,
                                                                userInitiated = true
                                                            )
                                                            if (q > 0) {
                                                                snackbarHostState.showSnackbar(
                                                                    context.getString(R.string.story_archive_toast_queued_format, q)
                                                                )
                                                            }
                                                        }
                                                    } else if (hlPendingItems.isNotEmpty()) {
                                                        val q = app.mediaDownloadOrchestrator.enqueueHighlightMediaBatch(
                                                            items = hlPendingItems,
                                                            highlightTitle = hl.title,
                                                            userInitiated = true
                                                        )
                                                        if (q > 0) {
                                                            scope.launch {
                                                                snackbarHostState.showSnackbar(
                                                                    context.getString(R.string.story_archive_toast_queued_format, q)
                                                                )
                                                            }
                                                        }
                                                    } else {
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(
                                                                context.getString(R.string.story_viewer_status_archived)
                                                            )
                                                        }
                                                    }
                                                }
                                            ) {
                                                when {
                                                    hlIsDownloading -> {
                                                        CircularProgressIndicator(
                                                            color = AccentBlue,
                                                            strokeWidth = 2.dp,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                    hlPendingItems.isEmpty() && hlMedia.isNotEmpty() -> {
                                                        Icon(
                                                            imageVector = Icons.Default.CloudDone,
                                                            contentDescription = stringResource(R.string.story_viewer_status_archived),
                                                            tint = Color(0xFF10B981),
                                                            modifier = Modifier.size(19.dp)
                                                        )
                                                    }
                                                    else -> {
                                                        Icon(
                                                            imageVector = Icons.Default.Download,
                                                            contentDescription = stringResource(R.string.story_viewer_btn_archive),
                                                            tint = AccentBlue,
                                                            modifier = Modifier.size(19.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        IconButton(onClick = { highlightToDelete = hl }) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = stringResource(R.string.action_delete),
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (archivedStories.isNotEmpty()) {
                            storyArchiveTreeItems(
                                archivedStories = archivedStories,
                                tree = storyTree,
                                expandedYears = expandedStoryYears,
                                expandedMonths = expandedStoryMonths,
                                expandedDays = expandedStoryDays,
                                onToggleYear = { yk ->
                                    expandedStoryYears = if (yk in expandedStoryYears) {
                                        expandedStoryYears - yk
                                    } else {
                                        expandedStoryYears + yk
                                    }
                                },
                                onToggleMonth = { mk ->
                                    expandedStoryMonths = if (mk in expandedStoryMonths) {
                                        expandedStoryMonths - mk
                                    } else {
                                        expandedStoryMonths + mk
                                    }
                                },
                                onToggleDay = { dk ->
                                    expandedStoryDays = if (dk in expandedStoryDays) {
                                        expandedStoryDays - dk
                                    } else {
                                        expandedStoryDays + dk
                                    }
                                },
                                onExpandAll = {
                                    expandedStoryYears = storyTree.map { it.yearKey }.toSet()
                                    expandedStoryMonths = storyTree.flatMap { y -> y.months.map { it.monthKey } }.toSet()
                                    expandedStoryDays = storyTree.flatMap { y -> y.months.flatMap { m -> m.days.map { it.dayKey } } }.toSet()
                                },
                                onCollapseAll = {
                                    expandedStoryYears = emptySet()
                                    expandedStoryMonths = emptySet()
                                    expandedStoryDays = emptySet()
                                },
                                activeStoryCutoff = activeStoryCutoff,
                                downloadStates = downloadStates,
                                locale = activeLocale,
                                onOpenStory = { idx ->
                                    val curTarget = target
                                    val story = archivedStories.getOrNull(idx)
                                    activeHighlight = HighlightEntity(
                                        id = "active_story:$cleanUserLower",
                                        username = cleanUserLower,
                                        title = context.getString(R.string.story_archive_title),
                                        coverUrl = curTarget?.avatarUrl.orEmpty(),
                                        localCoverPath = curTarget?.localAvatarPath,
                                        mediaCount = archivedStories.size,
                                        archivedAt = story?.takenAt ?: System.currentTimeMillis()
                                    )
                                    activeHighlightMedia = archivedStories
                                    activeHighlightStartIndex = idx
                                    isLoadingHighlightMedia = false
                                },
                                onArchiveStory = { story ->
                                    app.mediaDownloadOrchestrator.enqueueHighlightMedia(
                                        item = story,
                                        highlightTitle = null,
                                        userInitiated = true,
                                        forceRedownload = false
                                    )
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.story_archive_toast_queued_format, 1)
                                        )
                                    }
                                },
                                onPauseStory = { story ->
                                    app.mediaDownloadOrchestrator.pauseDownload(story.id)
                                },
                                onArchiveDay = { dayStories ->
                                    val pending = dayStories.filter { s ->
                                        !s.isVanished && (s.localPath.startsWith("http") || !File(s.localPath).let { it.exists() && it.length() > 0L })
                                    }
                                    if (pending.isNotEmpty()) {
                                        app.mediaDownloadOrchestrator.enqueueHighlightMediaBatch(
                                            items = pending,
                                            highlightTitle = null,
                                            userInitiated = true
                                        )
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                context.getString(R.string.story_archive_toast_queued_format, pending.size)
                                            )
                                        }
                                    }
                                },
                                onDeleteStory = { story -> storyItemToDelete = story }
                            )
                        } else if (highlights.isEmpty()) {
                            item(key = "empty_story_archive") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.story_archive_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                    5 -> {
                        if (avatars.isEmpty()) {
                            item(key = "empty_avatars") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.empty_target_avatars),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            items(avatars, key = { "avatar_${it.id}" }) { avatar ->
                                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                                    AvatarHistoryCard(
                                        avatar = avatar,
                                        onAvatarClick = { path ->
                                            previewIsCurrentProfileAvatar = false
                                            previewImagePath = path
                                        },
                                        onDeleteClick = { avatarToDelete = it }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Full-screen post detail viewer dialog (always reads live post record from DB)
    selectedPostForViewer?.let { selected ->
        val livePost = posts.firstOrNull { it.id == selected.id } ?: selected
        InstagramPostViewerDialog(
            post = livePost,
            targetAvatarModel = target?.let { resolveAvatarSource(context, it) },
            onDismiss = { selectedPostForViewer = null }
        )
    }

    // Smart 3-tier Repost viewer dialog (Archive match -> Repost cache -> On-demand stream)
    selectedRepostForViewer?.let { selected ->
        val liveRepost = reposts.firstOrNull { it.id == selected.id } ?: selected
        RepostViewerDialog(
            repost = liveRepost,
            onDismiss = {
                selectedRepostForViewer = null
                scope.launch(Dispatchers.IO) {
                    val refreshed = reposts.associate { r -> r.id to app.repostCacheManager.resolveQuickBadge(r) }
                    repostBadgeMap = refreshed
                }
            }
        )
    }

    previewImagePath?.let { path ->
        val curTarget = target
        ImagePreviewDialog(
            imagePath = path,
            username = curTarget?.username ?: username,
            remoteHdUrl = if (previewIsCurrentProfileAvatar) curTarget?.avatarUrl else null,
            userId = if (previewIsCurrentProfileAvatar) curTarget?.instagramId else null,
            hasActiveStory = previewIsCurrentProfileAvatar && hasActiveStoryEffective,
            onOpenActiveStory = if (previewIsCurrentProfileAvatar && curTarget != null && hasActiveStoryEffective) {
                {
                    previewImagePath = null
                    val virtualHl = HighlightEntity(
                        id = "active_story:${curTarget.username.lowercase()}",
                        username = curTarget.username.lowercase(),
                        title = context.getString(R.string.story_viewer_active_title, curTarget.username),
                        coverUrl = curTarget.avatarUrl.orEmpty(),
                        localCoverPath = curTarget.localAvatarPath,
                        mediaCount = activeArchivedStories.size,
                        archivedAt = curTarget.latestStoryAt.takeIf { it > 0L }
                            ?: activeArchivedStories.maxOfOrNull { TimestampNormalizer.toEpochMillis(it.takenAt, it.archivedAt) }
                            ?: System.currentTimeMillis()
                    )
                    activeHighlight = virtualHl
                    activeHighlightStartIndex = 0
                    activeHighlightMedia = activeArchivedStories
                    isLoadingHighlightMedia = activeArchivedStories.isEmpty()
                    if (activeArchivedStories.isEmpty()) {
                        scope.launch {
                            activeHighlightMedia = app.profileInspector.fetchActiveStoriesOnDemand(curTarget)
                            isLoadingHighlightMedia = false
                        }
                    }
                }
            } else null,
            onDismiss = { previewImagePath = null }
        )
    }

    if (commentsState.showAddTrackerSheet) {
        AddCommentTrackerBottomSheet(
            targetUsername = username,
            posts = posts,
            suggestedAuthors = commentAnalytics.topAuthors,
            initialType = commentsState.prefillTrackerType,
            initialValue = commentsState.prefillTrackerValue,
            onDismiss = { commentsState.showAddTrackerSheet = false },
            onSave = { entity ->
                scope.launch(Dispatchers.IO) {
                    app.database.commentTrackerDao().upsertTracker(entity)
                    val label = when (entity.ruleType) {
                        CommentTrackerEntity.TYPE_POST -> entity.postShortcode.orEmpty().take(11)
                        CommentTrackerEntity.TYPE_KEYWORD -> "\"${entity.keyword.orEmpty()}\""
                        else -> "@${entity.watchedUsername.orEmpty()}"
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.comments_tracker_added_toast, label),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }

    selectedPostForCommentsSheet?.let { sheetPost ->
        PostCommentsBottomSheet(
            post = sheetPost,
            onDismiss = { selectedPostForCommentsSheet = null }
        )
    }

    commentsState.activeGifComment?.let { gifComment ->
        CommentGifViewerDialog(
            comment = gifComment,
            onOpenAuthorProfile = { c ->
                commentsState.activeGifComment = null
                commentsState.activeAuthorProfile = CommentAuthorSelection.fromComment(c)
            },
            onDismiss = { commentsState.activeGifComment = null }
        )
    }

    commentsState.activeAuthorProfile?.let { authorSel ->
        CommentAuthorProfileDialog(
            author = authorSel,
            isFilteredByAuthor = commentsState.authorFilter.equals(authorSel.username, ignoreCase = true),
            onToggleFilterAuthor = { uname ->
                commentsState.authorFilter = if (commentsState.authorFilter.equals(uname, ignoreCase = true)) null else uname
                commentsState.subTab = 0
            },
            onTrackAuthor = { uname ->
                scope.launch(Dispatchers.IO) {
                    val cleanAuthor = uname.trim().trimStart('@').lowercase(Locale.ROOT)
                    val exists = commentTrackers.any {
                        it.ruleType == CommentTrackerEntity.TYPE_USER &&
                            it.watchedUsername.equals(cleanAuthor, ignoreCase = true)
                    }
                    if (exists) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.comments_tracker_already_exists, "@$cleanAuthor"),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        app.database.commentTrackerDao().upsertTracker(
                            CommentTrackerEntity(
                                targetUsername = cleanUserLower,
                                ruleType = CommentTrackerEntity.TYPE_USER,
                                watchedUsername = cleanAuthor,
                                notifyOnNew = true,
                                notifyOnDelete = true
                            )
                        )
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.comments_tracker_added_toast, "@$cleanAuthor"),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            onDismiss = { commentsState.activeAuthorProfile = null }
        )
    }

    if (showCommentArchiveLauncher) {
        CommentArchiveLauncherSheet(
            username = cleanUserLower,
            posts = posts,
            allComments = allComments,
            onStartArchive = { selectedPosts, concurrency, maxPerPost ->
                val started = app.commentArchiveManager.startArchive(
                    username = cleanUserLower,
                    posts = selectedPosts,
                    concurrency = concurrency,
                    maxCommentsPerPost = maxPerPost
                )
                if (started) {
                    Toast.makeText(
                        context,
                        context.getString(
                            R.string.comment_archive_started_toast,
                            selectedPosts.size,
                            concurrency
                        ),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onDismiss = { showCommentArchiveLauncher = false }
        )
    }

    if (showConfirmClearComments) {
        AlertDialog(
            onDismissRequest = { showConfirmClearComments = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = stringResource(R.string.comments_clear_profile_confirm_title, "@$cleanUserLower"),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(
                        R.string.comments_clear_profile_confirm_desc,
                        "@$cleanUserLower",
                        allComments.size
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmClearComments = false
                        scope.launch {
                            val deletedCount = app.commentArchiveManager.clearCommentsForUser(cleanUserLower)
                            Toast.makeText(
                                context,
                                context.getString(R.string.comments_clear_profile_done_toast, deletedCount),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRed)
                ) {
                    Text(stringResource(R.string.dialog_delete), color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmClearComments = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    // Instagram Fullscreen Story Viewer (with on-demand fetch + Vault video decryption + delete)
    activeHighlight?.let { hl ->
        InstagramStoryViewer(
            highlight = hl,
            mediaList = activeHighlightMedia,
            initialIndex = activeHighlightStartIndex,
            isLoading = isLoadingHighlightMedia,
            hasSession = app.sessionManager.hasSession(),
            onRetry = {
                isLoadingHighlightMedia = true
                scope.launch {
                    val curTarget = target
                    activeHighlightMedia = if (hl.id.startsWith("active_story:") && curTarget != null) {
                        app.profileInspector.fetchActiveStoriesOnDemand(curTarget)
                    } else {
                        app.profileInspector.fetchHighlightMediaOnDemand(hl)
                    }
                    isLoadingHighlightMedia = false
                }
            },
            onNavigateToSession = onNavigateToSession,
            onDeleteItem = { itemToDelete ->
                storyItemToDelete = itemToDelete
            },
            onDismiss = {
                activeHighlight = null
                activeHighlightStartIndex = 0
                isLoadingHighlightMedia = false
            }
        )
    }

    // Followers & Following Audit Bottom Sheet (3-Tab Viewer)
    if (showAuditSheet) {
        FollowerAuditBottomSheet(
            targetUsername = username,
            initialTab = auditInitialTab,
            audits = audits,
            onDismiss = { showAuditSheet = false }
        )
    }

    // Per-Target Follower Change Pool Settings Bottom Sheet
    if (showPoolSheet && target != null) {
        TargetPoolSettingsBottomSheet(
            target = target!!,
            onDismissRequest = { showPoolSheet = false },
            onFlushed = { flushedDelta ->
                scope.launch {
                    val msg = if (flushedDelta != 0L) {
                        val sign = if (flushedDelta > 0L) "+$flushedDelta" else "$flushedDelta"
                        context.getString(R.string.pool_msg_flushed, sign)
                    } else {
                        context.getString(R.string.pool_msg_reset)
                    }
                    snackbarHostState.showSnackbar(msg)
                }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.dialog_delete_confirm_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_delete_confirm_desc, username),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        onBack()
                        scope.launch {
                            app.profileInspector.deleteTarget(username, target?.instagramId)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteDialog = false },
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
            shape = ShapeTokens.LargeShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }

    logToDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { logToDelete = null },
            title = { Text(stringResource(R.string.dialog_delete_history_item_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.dialog_delete_history_item_desc)) },
            confirmButton = {
                Button(
                    onClick = {
                        val toDel = entry
                        logToDelete = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                app.database.changeLogDao().deleteLogById(toDel.id)
                            }
                            snackbarHostState.showSnackbar(
                                context.getString(R.string.msg_history_item_deleted)
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { logToDelete = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
            shape = ShapeTokens.LargeShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text(stringResource(R.string.dialog_clear_history_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.dialog_clear_history_desc, username)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearHistoryDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                app.database.changeLogDao().deleteLogsForTarget(username)
                            }
                            snackbarHostState.showSnackbar(
                                context.getString(R.string.msg_history_cleared)
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
            shape = ShapeTokens.LargeShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }

    storyItemToDelete?.let { item ->
        val itemSizeStr = remember(item.localPath, item.fileSize) {
            val f = File(item.localPath)
            val b = if (!item.localPath.startsWith("http") && f.exists()) f.length() else item.fileSize
            when {
                b >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", b / (1024.0 * 1024.0))
                b >= 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
                else -> "$b B"
            }
        }
        AlertDialog(
            onDismissRequest = { storyItemToDelete = null },
            title = { Text(stringResource(R.string.story_archive_delete_item_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.story_archive_delete_item_desc, itemSizeStr)) },
            confirmButton = {
                Button(
                    onClick = {
                        val toDel = item
                        storyItemToDelete = null
                        scope.launch {
                            app.profileInspector.deleteArchivedStoryOrHighlightItem(toDel)
                            activeHighlightMedia = activeHighlightMedia.filterNot { it.id == toDel.id }
                            if (activeHighlightMedia.isEmpty()) {
                                activeHighlight = null
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { storyItemToDelete = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    highlightToDelete?.let { hl ->
        val hlMedia = allHighlightMedia.filter { it.highlightId == hl.id }
        val hlSizeStr = remember(hlMedia, hl.localCoverPath) {
            var b = hl.localCoverPath?.let { File(it) }?.takeIf { it.exists() }?.length() ?: 0L
            for (m in hlMedia) {
                val f = File(m.localPath)
                b += if (!m.localPath.startsWith("http") && f.exists()) f.length() else m.fileSize
            }
            when {
                b >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", b / (1024.0 * 1024.0))
                b >= 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
                else -> "$b B"
            }
        }
        AlertDialog(
            onDismissRequest = { highlightToDelete = null },
            title = { Text(stringResource(R.string.story_archive_delete_hl_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.story_archive_delete_hl_desc, hl.title, hlSizeStr)) },
            confirmButton = {
                Button(
                    onClick = {
                        val toDel = hl
                        highlightToDelete = null
                        scope.launch {
                            app.profileInspector.deleteArchivedHighlightTray(toDel)
                            if (activeHighlight?.id == toDel.id) {
                                activeHighlight = null
                                activeHighlightMedia = emptyList()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { highlightToDelete = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    if (showClearStoriesDialog) {
        val storiesBytesStr = remember(archivedStories) {
            var b = 0L
            for (m in archivedStories) {
                val f = File(m.localPath)
                b += if (!m.localPath.startsWith("http") && f.exists()) f.length() else m.fileSize
            }
            when {
                b >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", b / (1024.0 * 1024.0))
                b >= 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
                else -> "$b B"
            }
        }
        AlertDialog(
            onDismissRequest = { showClearStoriesDialog = false },
            title = { Text(stringResource(R.string.story_archive_clear_all), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.story_archive_clear_all_desc, storiesBytesStr)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearStoriesDialog = false
                        scope.launch {
                            app.profileInspector.deleteAllArchivedStoriesForUser(username)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearStoriesDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    avatarToDelete?.let { avatarItem ->
        AlertDialog(
            onDismissRequest = { avatarToDelete = null },
            title = {
                Text(
                    text = stringResource(R.string.dialog_delete_avatar_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_delete_avatar_desc),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val toRemove = avatarItem
                        avatarToDelete = null
                        scope.launch(Dispatchers.IO) {
                            app.database.avatarHistoryDao().deleteAvatarById(toRemove.id)
                            try {
                                val f = File(toRemove.localPath)
                                if (f.exists() && f.name != "avatar_current.jpg") {
                                    f.delete()
                                }
                            } catch (_: Exception) {}
                            snackbarHostState.showSnackbar(context.getString(R.string.msg_avatar_deleted))
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { avatarToDelete = null },
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
            shape = ShapeTokens.LargeShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }

    if (showAccountCard && target != null) {
        val currentTarget = target!!
        val avatarSource = remember(currentTarget.username, currentTarget.localAvatarPath, currentTarget.avatarUrl, currentTarget.avatarHash) {
            resolveAvatarSource(context, currentTarget)
        }
        AccountCardDialog(
            target = currentTarget,
            avatarSource = avatarSource,
            hasActiveStory = hasActiveStoryEffective,
            localPostsCount = posts.size,
            onFetchAccountAbout = { forceRefresh ->
                app.profileInspector.fetchAndCacheAccountAbout(currentTarget.username, forceRefresh = forceRefresh)
            },
            onDismiss = { showAccountCard = false }
        )
    }
}

private fun resolveAvatarSource(context: android.content.Context, t: TargetEntity): Any? {
    val internalFile = ArchiveDirectoryManager.getInternalAvatar(context, t.username)
    val localFile = t.localAvatarPath?.let { File(it) }
    val archiveDirFile = File(ArchiveDirectoryManager.getArchiveDirectory(context), "${t.username}/profile/avatar_current.jpg")
    return when {
        internalFile != null && internalFile.exists() && internalFile.length() > 0 -> internalFile
        localFile != null && localFile.exists() && localFile.canRead() && localFile.length() > 0 -> localFile
        archiveDirFile.exists() && archiveDirFile.length() > 0 -> archiveDirFile
        !t.avatarUrl.isNullOrBlank() -> t.avatarUrl
        else -> null
    }
}

@Composable
private fun ProfileHeroSection(
    target: TargetEntity,
    hasActiveStory: Boolean = target.hasActiveStory,
    localPostsCount: Int = 0,
    effectivePoolMode: FollowerPoolMode = FollowerPoolMode.OFF,
    effectivePoolThreshold: Long = 1L,
    onAvatarClick: (String) -> Unit,
    onStoryBadgeClick: () -> Unit = {},
    onPoolBadgeClick: () -> Unit = {},
    onAccountCardClick: () -> Unit = {},
    onFollowersClick: () -> Unit,
    onFollowingClick: () -> Unit
) {
    val context = LocalContext.current
    val topImageSource = resolveAvatarSource(context, target)
    val heroShape = ShapeTokens.LargeShape
    val storyRingGradient = Brush.linearGradient(
        colors = listOf(
            Color(0xFFF58529),
            Color(0xFFFEDA77),
            Color(0xFFDD2A7B),
            Color(0xFF8134AF),
            Color(0xFF515BD4)
        )
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(heroShape)
            .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, heroShape),
        shape = heroShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = if (hasActiveStory) {
                        Modifier
                            .size(74.dp)
                            .clip(CircleShape)
                            .border(2.8.dp, storyRingGradient, CircleShape)
                            .padding(3.5.dp)
                    } else {
                        Modifier.size(66.dp)
                    },
                    contentAlignment = Alignment.Center
                ) {
                    if (topImageSource != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(topImageSource)
                                .memoryCacheKey("hero_avatar_${target.username.lowercase()}_${target.avatarHash ?: target.lastCheckedAt ?: 0L}")
                                .crossfade(true)
                                .build(),
                            contentDescription = target.username,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .then(
                                    if (!hasActiveStory) {
                                        Modifier.border(ShapeTokens.BorderActive, AccentBlue.copy(alpha = 0.8f), CircleShape)
                                    } else {
                                        Modifier
                                    }
                                )
                                .bouncyClickable(pressScale = 0.92f) {
                                    val path = (topImageSource as? File)?.absolutePath ?: topImageSource.toString()
                                    onAvatarClick(path)
                                },
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                .bouncyClickable(pressScale = 0.92f) {
                                    if (hasActiveStory) onStoryBadgeClick()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "@${target.username}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (target.fullName.isNotBlank()) {
                        Text(
                            text = target.fullName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PrivacyBadge(isPrivate = target.isPrivate)
                        if (hasActiveStory) {
                            ActiveStoryBadge(
                                modifier = Modifier.bouncyClickable(pressScale = 0.92f, onClick = onStoryBadgeClick)
                            )
                        }
                        AnimatedVisibility(visible = target.isTurbo) {
                            TurboBadge(isTurbo = true)
                        }
                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = AccentBlue.copy(alpha = 0.12f),
                            border = BorderStroke(0.75.dp, AccentBlue.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .testTag("btn_account_card_hero")
                                .bouncyClickable(pressScale = 0.92f, onClick = onAccountCardClick)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCode2,
                                    contentDescription = stringResource(R.string.account_card_action),
                                    tint = AccentBlue,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = stringResource(R.string.account_card_title),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AccentBlue,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    val showActivePoolPill = effectivePoolMode != FollowerPoolMode.OFF
                    val showLargeAccountHint = effectivePoolMode == FollowerPoolMode.OFF && target.followersCount >= 10_000L
                    if (showActivePoolPill || showLargeAccountHint) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val baseline = if (target.poolFollowerBaseline > 0L) target.poolFollowerBaseline else target.followersCount
                        val netDelta = target.followersCount - baseline
                        val sign = if (netDelta > 0L) "+$netDelta" else "$netDelta"
                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = AccentBlue.copy(alpha = if (showActivePoolPill) 0.14f else 0.08f),
                            border = BorderStroke(0.75.dp, AccentBlue.copy(alpha = if (showActivePoolPill) 0.45f else 0.25f)),
                            modifier = Modifier.bouncyClickable(pressScale = 0.94f, onClick = onPoolBadgeClick)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (showActivePoolPill) {
                                        stringResource(R.string.pool_badge_active, sign, effectivePoolThreshold)
                                    } else {
                                        stringResource(R.string.pool_badge_suggest_large)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AccentBlue,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (target.biography.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = target.biography.cleanDisplayText(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Interactive stats pod
            val statsPodShape = ShapeTokens.MediumShape
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(statsPodShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, statsPodShape)
                    .padding(vertical = 10.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(ShapeTokens.SmallShape)
                        .bouncyClickable(pressScale = 0.94f, onClick = onFollowersClick)
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = FormatUtils.formatCompactNumber(target.followersCount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(text = stringResource(R.string.followers), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(ShapeTokens.SmallShape)
                        .bouncyClickable(pressScale = 0.94f, onClick = onFollowingClick)
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = FormatUtils.formatCompactNumber(target.followingCount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(text = stringResource(R.string.following), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = FormatUtils.formatCompactNumber(if (target.mediaCount > 0) target.mediaCount else localPostsCount.toLong()),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(text = stringResource(R.string.posts), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AuditLogCard(
    log: ChangeLogEntity,
    onDeleteClick: (() -> Unit)? = null,
    onMediaClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentLang by LanguageManager.currentLanguage.collectAsState()
    val (localizedTitle, localizedOld, localizedNew) = remember(log.id, log.title, log.oldValue, log.newValue, log.eventType, currentLang) {
        LanguageManager.localizeChangeLog(context, log)
    }
    val visualSpec = remember(log.eventType, log.mediaType, localizedOld, localizedNew, localizedTitle) {
        resolveEventVisualSpec(
            eventType = log.eventType,
            oldValue = localizedOld,
            newValue = localizedNew,
            hintText = localizedTitle,
            mediaType = log.mediaType
        )
    }
    val showRichMediaCard = remember(log.eventType) {
        isRichMediaEventType(log.eventType)
    }
    val formattedTime = remember(log.timestamp, currentLang) {
        SimpleDateFormat("dd.MM.yyyy HH:mm", LanguageManager.getLocale(currentLang)).format(Date(log.timestamp))
    }
    val itemShape = ShapeTokens.MediumShape

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(itemShape)
            .border(1.dp, visualSpec.accentColor.copy(alpha = 0.24f), itemShape),
        shape = itemShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                visualSpec.accentColor.copy(alpha = 0.9f),
                                visualSpec.secondaryColor.copy(alpha = 0.45f)
                            )
                        )
                    )
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                AnimatedEventIconBadge(
                    spec = visualSpec,
                    isHighlighted = true,
                    animatePulse = false,
                    size = 40.dp
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = visualSpec.accentColor.copy(alpha = 0.14f),
                            border = BorderStroke(0.75.dp, visualSpec.accentColor.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = stringResource(visualSpec.badgeLabelRes),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = visualSpec.accentColor,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = formattedTime,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (onDeleteClick != null) {
                                IconButton(
                                    onClick = onDeleteClick,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("delete_history_log_${log.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = stringResource(R.string.action_delete),
                                        tint = StatusRed.copy(alpha = 0.85f),
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = localizedTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (onMediaClick != null) {
                            Modifier.bouncyClickable(pressScale = 0.98f, onClick = onMediaClick)
                        } else {
                            Modifier
                        }
                    )

                    if (showRichMediaCard) {
                        RichEventMediaPreviewCard(
                            eventType = log.eventType,
                            mediaThumbnailPath = log.mediaThumbnailPath ?: log.newAvatarPath,
                            mediaType = log.mediaType,
                            refId = log.refId ?: log.oldValue,
                            subtitleMeta = log.subtitleMeta,
                            detailMessage = localizedNew,
                            onMediaClick = onMediaClick,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    } else if (!localizedOld.isNullOrBlank() || !localizedNew.isNullOrBlank()) {
                        VisualDiffTransitionBlock(
                            eventType = log.eventType,
                            oldValue = localizedOld,
                            newValue = localizedNew,
                            actorAvatarUrl = log.mediaThumbnailPath,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AvatarHistoryCard(
    avatar: AvatarHistoryEntity,
    onAvatarClick: (String) -> Unit,
    onDeleteClick: (AvatarHistoryEntity) -> Unit
) {
    val context = LocalContext.current
    val currentLang by LanguageManager.currentLanguage.collectAsState()
    val imageModel by produceState<Any>(
        initialValue = File(avatar.localPath),
        avatar.localPath,
        avatar.username
    ) {
        value = withContext(Dispatchers.IO) {
            val file = File(avatar.localPath)
            val vaultFile = File(context.filesDir, "vault/${avatar.username}/profile/${file.name}.enc")
            val internalCandidate = File(context.filesDir, "avatars/${avatar.username}/${file.name}")
            val externalArchive = File(ArchiveDirectoryManager.getArchiveDirectory(context), "${avatar.username}/profile/${file.name}")
            when {
                file.exists() && file.canRead() && file.length() > 0 -> file
                vaultFile.exists() && vaultFile.length() > 0 -> vaultFile
                internalCandidate.exists() && internalCandidate.length() > 0 -> internalCandidate
                externalArchive.exists() && externalArchive.length() > 0 -> externalArchive
                else -> file
            }
        }
    }
    val formattedDate = remember(avatar.archivedAt, currentLang) {
        SimpleDateFormat("dd.MM.yyyy HH:mm:ss", LanguageManager.getLocale(currentLang)).format(Date(avatar.archivedAt))
    }

    val itemShape = ShapeTokens.MediumShape
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(itemShape)
            .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, itemShape)
            .bouncyClickable(pressScale = 0.97f) {
                val path = (imageModel as? File)?.absolutePath ?: avatar.localPath
                onAvatarClick(path)
            },
        shape = itemShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            AsyncImage(
                model = imageModel,
                contentDescription = null,
                modifier = Modifier
                    .size(64.dp)
                    .clip(ShapeTokens.SmallShape)
                    .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, ShapeTokens.SmallShape),
                contentScale = ContentScale.Crop
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = remember(avatar.localPath) { File(avatar.localPath).name },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.avatar_archived_format, formattedDate),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.avatar_size_format, (avatar.fileSize / 1024)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { onDeleteClick(avatar) },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
