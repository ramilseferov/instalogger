package com.instalogger.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.instalogger.app.R
import com.instalogger.app.data.local.RepostEntity
import com.instalogger.app.engine.PostSyncStatus
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.icons.InstagramIcons
import com.instalogger.app.ui.theme.*
import com.instalogger.app.util.RepostQuickBadgeInfo
import com.instalogger.app.util.RepostQuickSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class RepostFilterMode {
    ALL,
    READY_OFFLINE,
    VANISHED
}

fun LazyListScope.repostsTabItems(
    reposts: List<RepostEntity>,
    badgeMap: Map<String, RepostQuickBadgeInfo>,
    filterMode: RepostFilterMode,
    onFilterChange: (RepostFilterMode) -> Unit,
    isPrivateAccount: Boolean,
    hasSession: Boolean,
    syncStatus: PostSyncStatus,
    repostsEnabled: Boolean,
    indexingFoundCount: Int = 0,
    onSyncReposts: () -> Unit,
    onRepostClick: (RepostEntity) -> Unit,
    onNavigateToSession: (() -> Unit)?
) {
    val isSyncing = syncStatus == PostSyncStatus.SYNCING

    // Header + Filter Chips row
    item(key = "reposts_filter_bar") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val readyCount = reposts.count {
                        val s = badgeMap[it.id]?.source
                        s == RepostQuickSource.OWN_ARCHIVE ||
                            s == RepostQuickSource.CROSS_ARCHIVE ||
                            s == RepostQuickSource.REPOST_CACHE
                    }
                    val vanishedCount = reposts.count { it.isVanished }

                    RepostFilterChip(
                        label = stringResource(R.string.reposts_filter_all, reposts.size),
                        selected = filterMode == RepostFilterMode.ALL,
                        onClick = { onFilterChange(RepostFilterMode.ALL) },
                        testTag = "repost_filter_all"
                    )
                    RepostFilterChip(
                        label = stringResource(R.string.reposts_filter_ready, readyCount),
                        selected = filterMode == RepostFilterMode.READY_OFFLINE,
                        onClick = { onFilterChange(RepostFilterMode.READY_OFFLINE) },
                        testTag = "repost_filter_ready"
                    )
                    if (vanishedCount > 0 || filterMode == RepostFilterMode.VANISHED) {
                        RepostFilterChip(
                            label = stringResource(R.string.reposts_filter_vanished, vanishedCount),
                            selected = filterMode == RepostFilterMode.VANISHED,
                            onClick = { onFilterChange(RepostFilterMode.VANISHED) },
                            testTag = "repost_filter_vanished"
                        )
                    }
                }

                IconButton(
                    onClick = onSyncReposts,
                    enabled = !isSyncing,
                    modifier = Modifier.testTag("reposts_sync_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.reposts_sync_action),
                        tint = if (isSyncing) AccentBlue.copy(alpha = 0.35f) else AccentBlue,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (isSyncing) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = AccentBlue.copy(alpha = 0.11f),
                    border = BorderStroke(1.25.dp, AccentBlue.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = AccentBlue
                        )
                        Text(
                            text = if (indexingFoundCount > 0) {
                                stringResource(R.string.reposts_indexing_live, indexingFoundCount)
                            } else {
                                stringResource(R.string.reposts_indexing_starting)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = AccentBlue,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    // Disabled notice if user turned Reposts archiving OFF in settings
    if (!repostsEnabled && reposts.isEmpty()) {
        item(key = "reposts_disabled_card") {
            RepostInfoCard(
                icon = InstagramIcons.Reposts,
                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                title = stringResource(R.string.reposts_disabled_title),
                description = stringResource(R.string.reposts_disabled_desc),
                actionLabel = stringResource(R.string.reposts_sync_now_btn),
                onAction = onSyncReposts
            )
        }
        return
    }

    // Private account empty card
    if (reposts.isEmpty() && isPrivateAccount && (!hasSession || syncStatus == PostSyncStatus.REQUIRES_SESSION)) {
        item(key = "reposts_private_card") {
            RepostInfoCard(
                icon = InstagramIcons.PrivateLock,
                iconTint = AccentBlue,
                title = stringResource(R.string.reposts_private_title),
                description = stringResource(
                    if (hasSession) R.string.reposts_private_not_following_desc else R.string.reposts_private_desc
                ),
                actionLabel = if (!hasSession && onNavigateToSession != null) {
                    stringResource(R.string.action_connect_session)
                } else {
                    stringResource(R.string.action_refresh_list)
                },
                onAction = if (!hasSession && onNavigateToSession != null) onNavigateToSession else onSyncReposts
            )
        }
        return
    }

    val filtered = when (filterMode) {
        RepostFilterMode.ALL -> reposts
        RepostFilterMode.READY_OFFLINE -> reposts.filter {
            val s = badgeMap[it.id]?.source
            s == RepostQuickSource.OWN_ARCHIVE ||
                s == RepostQuickSource.CROSS_ARCHIVE ||
                s == RepostQuickSource.REPOST_CACHE
        }
        RepostFilterMode.VANISHED -> reposts.filter { it.isVanished }
    }

    if (filtered.isEmpty()) {
        item(key = "reposts_empty_state") {
            if (isSyncing) {
                SkeletonPostGrid(count = 6, showStatusCard = false)
            } else {
                RepostInfoCard(
                    icon = InstagramIcons.Reposts,
                    iconTint = AccentViolet,
                    title = stringResource(R.string.reposts_empty_title),
                    description = stringResource(R.string.reposts_empty_desc),
                    actionLabel = stringResource(R.string.reposts_sync_now_btn),
                    onAction = onSyncReposts
                )
            }
        }
        return
    }

    // 3-Column Instagram 4:5 Visual Repost Grid
    val rows = filtered.chunked(3)
    items(rows, key = { row -> "repost_row_${row.first().id}" }) { rowItems ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 1.5.dp, vertical = 0.75.dp),
            horizontalArrangement = Arrangement.spacedBy(1.5.dp)
        ) {
            rowItems.forEach { repost ->
                RepostGridCard(
                    repost = repost,
                    badgeInfo = badgeMap[repost.id],
                    onClick = { onRepostClick(repost) },
                    modifier = Modifier.weight(1f)
                )
            }
            repeat(3 - rowItems.size) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RepostFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .clip(CircleShape)
            .bouncyClickable(pressScale = 0.94f, onClick = onClick)
            .testTag(testTag),
        shape = CircleShape,
        color = if (selected) AccentBlue.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 0.75.dp,
            color = if (selected) AccentBlue else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RepostGridCard(
    repost: RepostEntity,
    badgeInfo: RepostQuickBadgeInfo?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbModel by produceState<Any>(
        initialValue = repost.thumbnailUrl,
        key1 = repost.cacheThumbPath,
        key2 = repost.cacheLocalPath,
        key3 = repost.thumbnailUrl
    ) {
        value = withContext(Dispatchers.IO) {
            val localThumb = repost.cacheThumbPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            val localImg = if (!repost.isVideo) repost.cacheLocalPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L } else null
            localThumb ?: localImg ?: repost.thumbnailUrl
        }
    }

    Box(
        modifier = modifier
            .aspectRatio(0.8f) // Modern Instagram 4:5 portrait tile
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .bouncyClickable(pressScale = 0.97f, onClick = onClick)
            .testTag("repost_card_${repost.originalShortcode}")
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(thumbModel)
                .crossfade(true)
                .build(),
            contentDescription = repost.caption ?: repost.originalAuthorUsername,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        // Subtle dark gradient at bottom for legible author & like count
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.62f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.68f)
                        )
                    )
                )
        )

        // Top-right media type indicator (authentic Instagram Reels / Carousel)
        if (repost.isVideo || repost.mediaType == "carousel") {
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
                    imageVector = if (repost.isVideo) InstagramIcons.Reels else InstagramIcons.Carousel,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }

        // Top-left minimal status indicator (Vanished priority, else subtle Saved bookmark)
        if (repost.isVanished) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(InstagramVanishedRose.copy(alpha = 0.92f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = stringResource(R.string.reposts_badge_vanished),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1
                )
            }
        } else if (
            badgeInfo?.source == RepostQuickSource.OWN_ARCHIVE ||
            badgeInfo?.source == RepostQuickSource.CROSS_ARCHIVE ||
            badgeInfo?.source == RepostQuickSource.REPOST_CACHE
        ) {
            Icon(
                imageVector = InstagramIcons.SaveFilled,
                contentDescription = stringResource(R.string.reposts_badge_archive),
                tint = if (badgeInfo.source == RepostQuickSource.REPOST_CACHE) AccentViolet else StatusGreen,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(13.dp)
            )
        }

        // Bottom author tag + likes
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = InstagramIcons.Reposts,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.90f),
                    modifier = Modifier.size(12.dp)
                )
                val footerText = when {
                    repost.isOwnPost -> stringResource(R.string.reposts_own_post_badge)
                    repost.originalAuthorUsername.isNotBlank() -> "@${repost.originalAuthorUsername}"
                    else -> repost.originalShortcode
                }
                Text(
                    text = footerText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (repost.likeCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = InstagramIcons.HeartFilled,
                        contentDescription = null,
                        tint = InstagramLikeRed,
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        text = formatCompactEngagementCount(repost.likeCount),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private fun formatCompactEngagementCount(count: Int): String {
    return when {
        count >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", count / 1_000_000f).removeSuffix(".0M").let { if (it.endsWith("M")) it else "${it}M" }
        count >= 1_000 -> String.format(java.util.Locale.US, "%.1fK", count / 1_000f).removeSuffix(".0K").let { if (it.endsWith("K")) it else "${it}K" }
        else -> count.toString()
    }
}

@Composable
private fun RepostInfoCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    description: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        shape = ShapeTokens.LargeShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = iconTint,
                    modifier = Modifier.size(26.dp)
                )
            }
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
                textAlign = TextAlign.Center,
                lineHeight = 19.sp
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                FilledTonalButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 44.dp),
                    shape = ShapeTokens.MediumShape
                ) {
                    Text(text = actionLabel, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
