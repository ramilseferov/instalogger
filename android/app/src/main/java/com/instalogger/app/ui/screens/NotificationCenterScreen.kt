package com.instalogger.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.HighlightEntity
import com.instalogger.app.data.local.HighlightMediaEntity
import com.instalogger.app.data.local.NotificationEntity
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.data.local.RepostEntity
import com.instalogger.app.settings.NotificationCategory
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.components.HeaderActionButton
import com.instalogger.app.ui.components.ImagePreviewDialog
import com.instalogger.app.ui.components.InstagramPostViewerDialog
import com.instalogger.app.ui.components.InstagramStoryViewer
import com.instalogger.app.ui.components.NotificationItem
import com.instalogger.app.ui.components.NotificationSettingsBottomSheet
import com.instalogger.app.ui.components.ReachabilityHeader
import com.instalogger.app.ui.components.RepostViewerDialog
import com.instalogger.app.ui.components.StatusBadge
import com.instalogger.app.ui.components.UnifiedEmptyState
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private enum class NotificationFilter(val key: String) {
    ALL("all"),
    UNREAD("unread"),
    ACTIVITY("activity"),
    PROFILE("profile"),
    PRIVACY("privacy")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationCenterScreen(
    onNavigateToDetail: (String, Int) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }

    val notificationsFlow = remember(app) { app.database.notificationDao().getAllNotifications().distinctUntilChanged() }
    val unreadCountFlow = remember(app) { app.database.notificationDao().getUnreadCount().distinctUntilChanged() }
    val notifications by notificationsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val unreadCount by unreadCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val notifListState = rememberLazyListState()
    val chipShape = remember { RoundedCornerShape(12.dp) }
    val animatedNotifIds = remember { HashSet<Long>() }

    var selectedFilter by remember { mutableStateOf(NotificationFilter.ALL) }
    var isRefreshing by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var selectedRepostForViewer by remember { mutableStateOf<RepostEntity?>(null) }
    var selectedPostForViewer by remember { mutableStateOf<PostEntity?>(null) }
    var selectedStoryPayload by remember { mutableStateOf<Triple<HighlightEntity, List<HighlightMediaEntity>, Int>?>(null) }
    var selectedAvatarPreview by remember { mutableStateOf<Pair<String, String>?>(null) }

    val shortcodePattern = remember { Regex("""/(?:p|reel|tv)/([A-Za-z0-9_-]{5,32})""") }

    fun openMediaFromNotification(notif: NotificationEntity) {
        scope.launch {
            val type = notif.eventType.lowercase(java.util.Locale.ROOT)
            val cleanUser = notif.username.trim().removePrefix("@").lowercase(java.util.Locale.ROOT)
            val rawRef = notif.refId?.trim().orEmpty()
            val shortcode = when {
                rawRef.contains(":") -> rawRef.substringAfter(":").trim()
                rawRef.isNotBlank() && !rawRef.contains(" ") -> rawRef
                else -> shortcodePattern.find("${notif.message} ${notif.subtitleMeta.orEmpty()}")?.groupValues?.getOrNull(1).orEmpty()
            }

            if (type.startsWith("repost_")) {
                val resolvedRepost = withContext(Dispatchers.IO) {
                    val dao = app.database.repostDao()
                    val byComposite = if (shortcode.isNotBlank() && cleanUser.isNotBlank()) {
                        dao.getById("${cleanUser}_$shortcode") ?: dao.getById("$cleanUser:$shortcode")
                    } else null
                    val byShortcode = byComposite ?: shortcode.takeIf { it.isNotBlank() }?.let { dao.findByShortcode(it) }
                    if (byShortcode != null) {
                        byShortcode
                    } else if (shortcode.isNotBlank()) {
                        val parsedAuthor = notif.subtitleMeta
                            ?.substringBefore("·")
                            ?.trim()
                            ?.removePrefix("@")
                            ?.takeIf { it.isNotBlank() && !it.startsWith("/") }
                            ?: ""
                        val parsedCaption = notif.subtitleMeta
                            ?.takeIf { it.contains("·") }
                            ?.substringAfter("·")
                            ?.trim()
                        val mType = notif.mediaType.orEmpty().lowercase(java.util.Locale.ROOT)
                        RepostEntity(
                            id = "${cleanUser.ifBlank { "notif" }}_$shortcode",
                            targetUsername = cleanUser,
                            originalShortcode = shortcode,
                            originalAuthorUsername = parsedAuthor,
                            mediaType = when {
                                mType.contains("reel") -> "reel"
                                mType.contains("video") -> "video"
                                mType.contains("carousel") -> "carousel"
                                else -> "image"
                            },
                            caption = parsedCaption,
                            thumbnailUrl = notif.mediaThumbnailPath?.takeIf { it.startsWith("http") }.orEmpty(),
                            repostedAt = notif.timestamp,
                            firstSeenAt = notif.timestamp,
                            lastSeenAt = notif.timestamp,
                            isVanished = type == "repost_vanished",
                            vanishedAt = if (type == "repost_vanished") notif.timestamp else null
                        )
                    } else {
                        null
                    }
                }
                if (resolvedRepost != null) {
                    selectedRepostForViewer = resolvedRepost
                    return@launch
                }
            } else if (type.startsWith("post_")) {
                val resolvedPost = withContext(Dispatchers.IO) {
                    shortcode.takeIf { it.isNotBlank() }?.let { app.database.postDao().getPostById(it) }
                        ?: if (cleanUser.isNotBlank()) app.database.postDao().getPostsListForUser(cleanUser).firstOrNull() else null
                }
                if (resolvedPost != null) {
                    selectedPostForViewer = resolvedPost
                    return@launch
                }
                if (shortcode.isNotBlank()) {
                    val mType = notif.mediaType.orEmpty().lowercase(java.util.Locale.ROOT)
                    selectedRepostForViewer = RepostEntity(
                        id = "${cleanUser.ifBlank { "post" }}_$shortcode",
                        targetUsername = cleanUser,
                        originalShortcode = shortcode,
                        originalAuthorUsername = cleanUser,
                        mediaType = when {
                            mType.contains("reel") -> "reel"
                            mType.contains("video") -> "video"
                            mType.contains("carousel") -> "carousel"
                            else -> "image"
                        },
                        caption = notif.subtitleMeta?.takeIf { !it.startsWith("/p/") },
                        thumbnailUrl = notif.mediaThumbnailPath?.takeIf { it.startsWith("http") }.orEmpty(),
                        repostedAt = notif.timestamp,
                        firstSeenAt = notif.timestamp,
                        lastSeenAt = notif.timestamp,
                        isVanished = type == "post_vanished",
                        vanishedAt = if (type == "post_vanished") notif.timestamp else null
                    )
                    return@launch
                }
            } else if (type.startsWith("story_")) {
                val storyBundle = withContext(Dispatchers.IO) {
                    val hDao = app.database.highlightDao()
                    val stories = if (cleanUser.isNotBlank()) {
                        hDao.getArchivedStoriesListForUser(cleanUser)
                    } else emptyList()
                    val directMedia = rawRef.takeIf { it.isNotBlank() }?.let { hDao.getMediaById(it) }
                    val list = when {
                        stories.isNotEmpty() -> stories
                        directMedia != null -> listOf(directMedia)
                        else -> emptyList()
                    }
                    if (list.isNotEmpty()) {
                        val idx = rawRef.takeIf { it.isNotBlank() }
                            ?.let { ref -> list.indexOfFirst { it.id == ref || it.id.endsWith(ref) } }
                            ?.takeIf { it >= 0 } ?: 0
                        val target = if (cleanUser.isNotBlank()) app.database.targetDao().getTarget(cleanUser) else null
                        val header = HighlightEntity(
                            id = "active_story:$cleanUser",
                            username = cleanUser,
                            title = if (cleanUser.isNotBlank()) "@$cleanUser" else context.getString(R.string.notif_media_type_story),
                            coverUrl = target?.avatarUrl.orEmpty(),
                            localCoverPath = target?.localAvatarPath,
                            mediaCount = list.size
                        )
                        Triple(header, list, idx)
                    } else null
                }
                if (storyBundle != null) {
                    selectedStoryPayload = storyBundle
                    return@launch
                }
            } else if (type.startsWith("highlight_")) {
                val highlightBundle = withContext(Dispatchers.IO) {
                    val hDao = app.database.highlightDao()
                    val directMedia = rawRef.takeIf { it.isNotBlank() }?.let { hDao.getMediaById(it) }
                    val hl = directMedia?.highlightId?.let { hDao.getHighlightById(it) }
                        ?: rawRef.takeIf { it.isNotBlank() }?.let { hDao.getHighlightById(it) }
                        ?: if (cleanUser.isNotBlank()) hDao.getHighlightsListForUser(cleanUser).firstOrNull() else null
                    val items = when {
                        hl != null -> hDao.getMediaListForHighlight(hl.id)
                        directMedia != null -> listOf(directMedia)
                        else -> emptyList()
                    }
                    if (items.isNotEmpty()) {
                        val resolvedHl = hl ?: HighlightEntity(
                            id = directMedia?.highlightId ?: "highlight:$cleanUser",
                            username = cleanUser,
                            title = notif.subtitleMeta?.takeIf { it.isNotBlank() } ?: context.getString(R.string.notif_media_type_highlight),
                            coverUrl = "",
                            mediaCount = items.size
                        )
                        val idx = rawRef.takeIf { it.isNotBlank() }
                            ?.let { ref -> items.indexOfFirst { it.id == ref || it.id.endsWith(ref) } }
                            ?.takeIf { it >= 0 } ?: 0
                        Triple(resolvedHl, items, idx)
                    } else null
                }
                if (highlightBundle != null) {
                    selectedStoryPayload = highlightBundle
                    return@launch
                }
            } else if (type == "avatar_change") {
                val avatarPath: String? = withContext(Dispatchers.IO) {
                    val direct = notif.mediaThumbnailPath?.trim().orEmpty()
                    val validDirect = direct.takeIf {
                        it.startsWith("http") || (it.isNotBlank() && java.io.File(it).let { f -> f.exists() && f.length() > 0L })
                    }
                    if (!validDirect.isNullOrBlank()) {
                        validDirect
                    } else if (cleanUser.isNotBlank()) {
                        val avatars = app.database.avatarHistoryDao().getAvatarsListForTarget(cleanUser)
                        val exact = rawRef.takeIf { it.isNotBlank() }?.let { hash ->
                            avatars.firstOrNull { it.fileHash.equals(hash, ignoreCase = true) }
                        }
                        (exact ?: avatars.firstOrNull())?.localPath
                            ?: app.database.targetDao().getTarget(cleanUser)?.let { t ->
                                t.localAvatarPath?.takeIf { path -> java.io.File(path).exists() } ?: t.avatarUrl
                            }
                    } else null
                }
                if (!avatarPath.isNullOrBlank()) {
                    selectedAvatarPreview = avatarPath to cleanUser
                    return@launch
                }
            }

            if (cleanUser.isNotBlank()) {
                val tab = com.instalogger.app.ui.components.resolveProfileTabForEvent(notif.eventType)
                onNavigateToDetail(cleanUser, tab)
            }
        }
    }

    val filteredNotifications = remember(notifications, selectedFilter) {
        when (selectedFilter) {
            NotificationFilter.ALL -> notifications
            NotificationFilter.UNREAD -> notifications.filter { !it.isRead }
            NotificationFilter.ACTIVITY -> notifications.filter {
                NotificationCategory.fromEventType(it.eventType) == NotificationCategory.ACTIVITY_UPDATES
            }
            NotificationFilter.PROFILE -> notifications.filter {
                NotificationCategory.fromEventType(it.eventType) == NotificationCategory.PROFILE_CHANGES
            }
            NotificationFilter.PRIVACY -> notifications.filter {
                NotificationCategory.fromEventType(it.eventType) == NotificationCategory.PRIVACY_ALERTS
            }
        }
    }

    fun refreshAll() {
        if (isRefreshing) return
        scope.launch {
            isRefreshing = true
            withContext(Dispatchers.IO) {
                app.profileInspector.syncAllFromDaemon()
                val activeTargets = app.database.targetDao().getActiveTargets()
                val isPureAnonymous = !app.sessionManager.hasSession() &&
                    !app.relayGatewayManager.isOperational(com.instalogger.app.engine.gateway.GatewayFeature.PROFILES)
                val sem = Semaphore(if (isPureAnonymous) 1 else 3)
                coroutineScope {
                    activeTargets.map { t ->
                        async {
                            sem.withPermit {
                                if (isPureAnonymous && t.isPrivate && com.instalogger.app.engine.InstagramEngine.getAnonymousRleRemainingMs() > 0L) {
                                    return@withPermit
                                }
                                try {
                                    app.profileInspector.inspectTarget(t.username)
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }.awaitAll()
                }
            }
            isRefreshing = false
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ReachabilityHeader(
                title = stringResource(R.string.notifications_title),
                subtitle = stringResource(R.string.unread_notifications_format, unreadCount),
                logoResId = R.drawable.ic_header_notifications,
                badgeContent = if (unreadCount > 0) {
                    {
                        StatusBadge(
                            text = stringResource(R.string.badge_unread_format, unreadCount),
                            containerColor = AccentBlue.copy(alpha = 0.14f),
                            contentColor = AccentBlue,
                            borderColor = AccentBlue.copy(alpha = 0.3f)
                        )
                    }
                } else null,
                actions = {
                    HeaderActionButton(onClick = { showSettingsSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(R.string.notif_settings_sheet_title),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    AnimatedVisibility(
                        visible = unreadCount > 0,
                        enter = fadeIn(tween(180)) + expandHorizontally(tween(200), expandFrom = Alignment.End),
                        exit = fadeOut(tween(150)) + shrinkHorizontally(tween(200), shrinkTowards = Alignment.End)
                    ) {
                        HeaderActionButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        app.database.notificationDao().markAllAsRead()
                                        com.instalogger.app.service.InstaLoggerForegroundService.cancelAllAlertNotifications(context)
                                    }
                                    snackbarHostState.showSnackbar(
                                        message = context.getString(R.string.msg_all_notifs_marked_read),
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = stringResource(R.string.btn_mark_all_read),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    HeaderActionButton(
                        enabled = notifications.isNotEmpty(),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showClearConfirmDialog = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = stringResource(R.string.btn_clear_all_notifications),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Horizontal Filter Chips Bar (always visible in stable position)
            val filterOptions = listOf(
                NotificationFilter.ALL to "${stringResource(R.string.notif_filter_all)} (${notifications.size})",
                NotificationFilter.UNREAD to "${stringResource(R.string.notif_filter_unread)} ($unreadCount)",
                NotificationFilter.ACTIVITY to stringResource(R.string.notif_filter_activity),
                NotificationFilter.PROFILE to stringResource(R.string.notif_filter_profile),
                NotificationFilter.PRIVACY to stringResource(R.string.notif_filter_privacy)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                filterOptions.forEach { (filter, label) ->
                    val isSelected = selectedFilter == filter
                    val chipBg by animateColorAsState(
                        targetValue = if (isSelected) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                        animationSpec = tween(200),
                        label = "filter_bg"
                    )
                    val chipBorder by animateColorAsState(
                        targetValue = if (isSelected) AccentBlue else MaterialTheme.colorScheme.outlineVariant,
                        animationSpec = tween(200),
                        label = "filter_border"
                    )
                    val chipText by animateColorAsState(
                        targetValue = if (isSelected) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(200),
                        label = "filter_text"
                    )
                    Box(
                        modifier = Modifier
                            .clip(chipShape)
                            .background(chipBg)
                            .border(if (isSelected) 1.5.dp else 0.75.dp, chipBorder, chipShape)
                            .bouncyClickable(pressScale = 0.94f) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedFilter = filter
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = chipText,
                            maxLines = 1
                        )
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = { refreshAll() },
                modifier = Modifier.fillMaxSize()
            ) {
                if (filteredNotifications.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center
                    ) {
                        UnifiedEmptyState(
                            icon = Icons.Default.NotificationsNone,
                            title = if (notifications.isEmpty()) {
                                stringResource(R.string.empty_notifications_title)
                            } else {
                                stringResource(R.string.empty_filtered_notifications_title)
                            },
                            description = if (notifications.isEmpty()) {
                                stringResource(R.string.empty_notifications_desc)
                            } else {
                                stringResource(R.string.empty_filtered_notifications_desc)
                            }
                        )
                    }
                } else {
                    LazyColumn(
                        state = notifListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredNotifications, key = { it.id }) { item ->
                            val shouldAnimateEntry = remember(item.id) { animatedNotifIds.add(item.id) }
                            NotificationItem(
                                notification = item,
                                onMarkRead = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            app.database.notificationDao().markAsRead(item.id)
                                            com.instalogger.app.service.InstaLoggerForegroundService.cancelAlertNotification(
                                                context = context,
                                                notificationId = item.id,
                                                refId = item.refId,
                                                eventType = item.eventType,
                                                title = item.title
                                            )
                                        }
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            app.database.notificationDao().deleteById(item.id)
                                            com.instalogger.app.service.InstaLoggerForegroundService.cancelAlertNotification(
                                                context = context,
                                                notificationId = item.id,
                                                refId = item.refId,
                                                eventType = item.eventType,
                                                title = item.title
                                            )
                                        }
                                    }
                                },
                                onOpenTarget = { username, tabIndex ->
                                    onNavigateToDetail(username, tabIndex)
                                },
                                onOpenMedia = { notif ->
                                    openMediaFromNotification(notif)
                                },
                                modifier = Modifier.animateItem(),
                                animateEntry = shouldAnimateEntry
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.dialog_clear_notifs_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_clear_notifs_desc),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirmDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                app.database.notificationDao().clearAll()
                                com.instalogger.app.service.InstaLoggerForegroundService.cancelAllAlertNotifications(context)
                            }
                            snackbarHostState.showSnackbar(
                                message = context.getString(R.string.msg_all_notifs_cleared),
                                duration = SnackbarDuration.Short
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
                TextButton(
                    onClick = { showClearConfirmDialog = false },
                    shape = ShapeTokens.SmallShape
                ) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
            shape = ShapeTokens.LargeShape,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }

    if (showSettingsSheet) {
        NotificationSettingsBottomSheet(onDismissRequest = { showSettingsSheet = false })
    }

    selectedRepostForViewer?.let { repost ->
        RepostViewerDialog(
            repost = repost,
            onDismiss = { selectedRepostForViewer = null },
            onOpenAuthorProfile = { author ->
                selectedRepostForViewer = null
                onNavigateToDetail(author, 0)
            }
        )
    }

    selectedPostForViewer?.let { post ->
        InstagramPostViewerDialog(
            post = post,
            onDismiss = { selectedPostForViewer = null }
        )
    }

    selectedStoryPayload?.let { (highlight, mediaList, startIndex) ->
        InstagramStoryViewer(
            highlight = highlight,
            mediaList = mediaList,
            initialIndex = startIndex,
            hasSession = app.sessionManager.hasSession(),
            onDismiss = { selectedStoryPayload = null }
        )
    }

    selectedAvatarPreview?.let { (path, username) ->
        ImagePreviewDialog(
            imagePath = path,
            username = username.ifBlank { null },
            onDismiss = { selectedAvatarPreview = null }
        )
    }
}
