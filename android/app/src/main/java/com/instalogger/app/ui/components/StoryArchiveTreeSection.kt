package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.rotate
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
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.instalogger.app.R
import com.instalogger.app.data.local.HighlightMediaEntity
import com.instalogger.app.engine.media.PostDownloadState
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.TimestampNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

data class StoryDayGroup(
    val dayKey: String,
    val year: Int,
    val month: Int,
    val dayOfMonth: Int,
    val sampleTimestamp: Long,
    val stories: List<HighlightMediaEntity>
)

data class StoryMonthGroup(
    val monthKey: String,
    val year: Int,
    val month: Int,
    val sampleTimestamp: Long,
    val days: List<StoryDayGroup>,
    val totalCount: Int
)

data class StoryYearGroup(
    val yearKey: String,
    val year: Int,
    val months: List<StoryMonthGroup>,
    val totalCount: Int
)

fun normalizeStoryDisplayTimeMs(story: HighlightMediaEntity): Long {
    val normalizedTaken = TimestampNormalizer.toEpochMillis(story.takenAt, fallbackMs = 0L)
    if (normalizedTaken > 0L) return normalizedTaken
    val normalizedArchived = TimestampNormalizer.toEpochMillis(story.archivedAt, fallbackMs = 0L)
    return if (normalizedArchived > 0L) normalizedArchived else System.currentTimeMillis()
}

fun buildStoryChronologicalTree(stories: List<HighlightMediaEntity>): List<StoryYearGroup> {
    if (stories.isEmpty()) return emptyList()
    val cal = Calendar.getInstance()

    val byYear = stories.groupBy { s ->
        cal.timeInMillis = normalizeStoryDisplayTimeMs(s)
        cal.get(Calendar.YEAR)
    }

    return byYear.entries
        .sortedByDescending { it.key }
        .map { (year, yearStories) ->
            val byMonth = yearStories.groupBy { s ->
                cal.timeInMillis = normalizeStoryDisplayTimeMs(s)
                cal.get(Calendar.MONTH)
            }
            val months = byMonth.entries
                .sortedByDescending { it.key }
                .map { (month, monthStories) ->
                    val byDay = monthStories.groupBy { s ->
                        cal.timeInMillis = normalizeStoryDisplayTimeMs(s)
                        cal.get(Calendar.DAY_OF_MONTH)
                    }
                    val days = byDay.entries
                        .sortedByDescending { it.key }
                        .map { (day, dayStories) ->
                            val sortedDay = dayStories.sortedByDescending { normalizeStoryDisplayTimeMs(it) }
                            StoryDayGroup(
                                dayKey = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day),
                                year = year,
                                month = month,
                                dayOfMonth = day,
                                sampleTimestamp = normalizeStoryDisplayTimeMs(sortedDay.first()),
                                stories = sortedDay
                            )
                        }
                    StoryMonthGroup(
                        monthKey = String.format(Locale.US, "%04d-%02d", year, month + 1),
                        year = year,
                        month = month,
                        sampleTimestamp = monthStories.maxOf { normalizeStoryDisplayTimeMs(it) },
                        days = days,
                        totalCount = monthStories.size
                    )
                }
            StoryYearGroup(
                yearKey = year.toString(),
                year = year,
                months = months,
                totalCount = yearStories.size
            )
        }
}

private fun isStoryArchivedFast(story: HighlightMediaEntity): Boolean {
    if (story.localPath.isBlank() || story.localPath.startsWith("http")) return false
    return story.fileSize > 0L || story.downloadStatus == "complete" || story.downloadStatus == "completed"
}

private fun checkStoryOnDiskIo(story: HighlightMediaEntity): Boolean {
    if (story.localPath.isBlank() || story.localPath.startsWith("http")) return false
    val f = File(story.localPath)
    return f.exists() && f.length() > 0L
}

private val TreeExpandSpec = expandVertically(
    animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 380f
    )
) + fadeIn(animationSpec = tween(durationMillis = 190))

private val TreeCollapseSpec = shrinkVertically(
    animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 440f
    )
) + fadeOut(animationSpec = tween(durationMillis = 140))

fun LazyListScope.storyArchiveTreeItems(
    archivedStories: List<HighlightMediaEntity>,
    tree: List<StoryYearGroup>,
    expandedYears: Set<String>,
    expandedMonths: Set<String>,
    expandedDays: Set<String>,
    onToggleYear: (String) -> Unit,
    onToggleMonth: (String) -> Unit,
    onToggleDay: (String) -> Unit,
    onExpandAll: () -> Unit,
    onCollapseAll: () -> Unit,
    activeStoryCutoff: Long,
    downloadStates: Map<String, PostDownloadState>,
    locale: Locale,
    onOpenStory: (Int) -> Unit,
    onArchiveStory: (HighlightMediaEntity) -> Unit,
    onPauseStory: (HighlightMediaEntity) -> Unit,
    onArchiveDay: (List<HighlightMediaEntity>) -> Unit,
    onDeleteStory: (HighlightMediaEntity) -> Unit
) {
    val indexById = archivedStories.mapIndexed { idx, s -> s.id to idx }.toMap()
    val allExpanded = tree.isNotEmpty() &&
        tree.all { it.yearKey in expandedYears } &&
        tree.all { y -> y.months.all { it.monthKey in expandedMonths } } &&
        tree.all { y -> y.months.all { m -> m.days.all { it.dayKey in expandedDays } } }

    item(key = "story_tree_header") {
        val archivedCount by produceState(
            initialValue = archivedStories.count { isStoryArchivedFast(it) },
            key1 = archivedStories
        ) {
            value = withContext(Dispatchers.IO) {
                archivedStories.count { checkStoryOnDiskIo(it) }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AccentBlue.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountTree,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column {
                    Text(
                        text = stringResource(R.string.story_archive_history_section, archivedStories.size),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.story_tree_summary_format, tree.size, archivedCount, archivedStories.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .clip(CircleShape)
                    .bouncyClickable(pressScale = 0.94f) {
                        if (allExpanded) onCollapseAll() else onExpandAll()
                    }
                    .testTag("story_tree_toggle_all"),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (allExpanded) Icons.Default.UnfoldLess else Icons.Default.UnfoldMore,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(
                            if (allExpanded) R.string.story_tree_collapse_all else R.string.story_tree_expand_all
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = AccentBlue
                    )
                }
            }
        }
    }

    items(
        items = tree,
        key = { "tree_year_${it.yearKey}" }
    ) { yearGroup ->
        val yearExpanded = yearGroup.yearKey in expandedYears

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateItem()
        ) {
            StoryTreeYearRow(
                yearGroup = yearGroup,
                expanded = yearExpanded,
                onClick = { onToggleYear(yearGroup.yearKey) }
            )

            AnimatedVisibility(
                visible = yearExpanded,
                enter = TreeExpandSpec,
                exit = TreeCollapseSpec
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    yearGroup.months.forEachIndexed { mIdx, monthGroup ->
                        val monthExpanded = monthGroup.monthKey in expandedMonths
                        val isLastMonth = mIdx == yearGroup.months.lastIndex

                        StoryTreeMonthRow(
                            monthGroup = monthGroup,
                            expanded = monthExpanded,
                            isLastMonth = isLastMonth,
                            locale = locale,
                            onClick = { onToggleMonth(monthGroup.monthKey) }
                        )

                        AnimatedVisibility(
                            visible = monthExpanded,
                            enter = TreeExpandSpec,
                            exit = TreeCollapseSpec
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                monthGroup.days.forEachIndexed { dIdx, dayGroup ->
                                    val dayExpanded = dayGroup.dayKey in expandedDays
                                    val isLastDay = dIdx == monthGroup.days.lastIndex

                                    StoryTreeDayRow(
                                        dayGroup = dayGroup,
                                        expanded = dayExpanded,
                                        isLastDay = isLastDay,
                                        locale = locale,
                                        onClick = { onToggleDay(dayGroup.dayKey) },
                                        onArchiveDay = { onArchiveDay(dayGroup.stories) }
                                    )

                                    AnimatedVisibility(
                                        visible = dayExpanded,
                                        enter = TreeExpandSpec,
                                        exit = TreeCollapseSpec
                                    ) {
                                        val rows = remember(dayGroup.stories) { dayGroup.stories.chunked(3) }
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 2.dp, bottom = 4.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            rows.forEach { rowStories ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(start = 38.dp, end = 16.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    rowStories.forEach { story ->
                                                        val storyIdx = indexById[story.id] ?: 0
                                                        StoryTreeGridCard(
                                                            story = story,
                                                            isActiveNow = !story.isVanished && normalizeStoryDisplayTimeMs(story) >= activeStoryCutoff,
                                                            downloadState = downloadStates[story.id],
                                                            locale = locale,
                                                            onOpen = { onOpenStory(storyIdx) },
                                                            onArchive = { onArchiveStory(story) },
                                                            onPause = { onPauseStory(story) },
                                                            onDelete = { onDeleteStory(story) },
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                    }
                                                    repeat(3 - rowStories.size) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryTreeYearRow(
    yearGroup: StoryYearGroup,
    expanded: Boolean,
    onClick: () -> Unit
) {
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f),
        label = "year_chevron"
    )
    val bgColor by animateColorAsState(
        targetValue = if (expanded) AccentBlue.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(200),
        label = "year_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (expanded) AccentBlue.copy(alpha = 0.42f) else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = tween(200),
        label = "year_border"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(ShapeTokens.MediumShape)
            .bouncyClickable(pressScale = 0.985f, onClick = onClick)
            .testTag("story_tree_year_${yearGroup.yearKey}"),
        shape = ShapeTokens.MediumShape,
        color = bgColor,
        border = BorderStroke(
            width = if (expanded) 1.15.dp else 0.75.dp,
            color = borderColor
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AccentBlue.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CalendarMonth,
                    contentDescription = null,
                    tint = AccentBlue,
                    modifier = Modifier.size(19.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = yearGroup.yearKey,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.story_tree_year_meta, yearGroup.months.size, yearGroup.totalCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                shape = CircleShape,
                color = AccentBlue.copy(alpha = 0.15f)
            ) {
                Text(
                    text = "${yearGroup.totalCount}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = AccentBlue,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                )
            }

            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = if (expanded) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(chevronRot)
            )
        }
    }
}

@Composable
private fun StoryTreeMonthRow(
    monthGroup: StoryMonthGroup,
    expanded: Boolean,
    isLastMonth: Boolean,
    locale: Locale,
    onClick: () -> Unit
) {
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f),
        label = "month_chevron"
    )
    val bgColor by animateColorAsState(
        targetValue = if (expanded) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(180),
        label = "month_bg"
    )
    val monthTitle = remember(monthGroup.sampleTimestamp, locale) {
        val raw = SimpleDateFormat("LLLL", locale).format(Date(monthGroup.sampleTimestamp))
        raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 26.dp, end = 16.dp, top = 2.dp, bottom = 2.dp)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(16.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .fillMaxHeight(if (isLastMonth && !expanded) 0.55f else 1f)
                    .align(Alignment.TopStart)
                    .background(AccentBlue.copy(alpha = 0.35f))
            )
            Box(
                modifier = Modifier
                    .width(12.dp)
                    .height(2.dp)
                    .align(Alignment.CenterStart)
                    .background(AccentBlue.copy(alpha = 0.35f))
            )
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .bouncyClickable(pressScale = 0.985f, onClick = onClick)
                .testTag("story_tree_month_${monthGroup.monthKey}"),
            shape = RoundedCornerShape(12.dp),
            color = bgColor,
            border = BorderStroke(
                width = 0.75.dp,
                color = if (expanded) AccentBlue.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                    contentDescription = null,
                    tint = Color(0xFF8B5CF6),
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = monthTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.story_tree_month_meta, monthGroup.days.size, monthGroup.totalCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = Color(0xFF8B5CF6).copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "${monthGroup.totalCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF8B5CF6),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRot)
                )
            }
        }
    }
}

@Composable
private fun StoryTreeDayRow(
    dayGroup: StoryDayGroup,
    expanded: Boolean,
    isLastDay: Boolean,
    locale: Locale,
    onClick: () -> Unit,
    onArchiveDay: () -> Unit
) {
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f),
        label = "day_chevron"
    )
    val dayTitle = remember(dayGroup.sampleTimestamp, locale) {
        val raw = SimpleDateFormat("dd MMMM · EEEE", locale).format(Date(dayGroup.sampleTimestamp))
        raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }
    val pendingInDay by produceState(
        initialValue = dayGroup.stories.count { !it.isVanished && !isStoryArchivedFast(it) },
        key1 = dayGroup.stories
    ) {
        value = withContext(Dispatchers.IO) {
            dayGroup.stories.count { !it.isVanished && !checkStoryOnDiskIo(it) }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 42.dp, end = 16.dp, top = 2.dp, bottom = 2.dp)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(14.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .fillMaxHeight(if (isLastDay && !expanded) 0.55f else 1f)
                    .align(Alignment.TopStart)
                    .background(Color(0xFF8B5CF6).copy(alpha = 0.35f))
            )
            Box(
                modifier = Modifier
                    .width(10.dp)
                    .height(1.5.dp)
                    .align(Alignment.CenterStart)
                    .background(Color(0xFF8B5CF6).copy(alpha = 0.35f))
            )
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .bouncyClickable(pressScale = 0.985f, onClick = onClick)
                .testTag("story_tree_day_${dayGroup.dayKey}"),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                width = 0.75.dp,
                color = if (expanded) StatusGreen.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (pendingInDay == 0) StatusGreen else AccentBlue)
                )
                Text(
                    text = dayTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (pendingInDay > 0) {
                    Surface(
                        modifier = Modifier
                            .clip(CircleShape)
                            .bouncyClickable(pressScale = 0.92f, onClick = onArchiveDay),
                        shape = CircleShape,
                        color = AccentBlue.copy(alpha = 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = stringResource(R.string.story_viewer_btn_archive),
                                tint = AccentBlue,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "$pendingInDay",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = AccentBlue,
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                Text(
                    text = "${dayGroup.stories.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(chevronRot)
                )
            }
        }
    }
}

@Composable
private fun StoryTreeGridCard(
    story: HighlightMediaEntity,
    isActiveNow: Boolean,
    downloadState: PostDownloadState?,
    locale: Locale,
    onOpen: () -> Unit,
    onArchive: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isVideo = story.mediaType == "video" || story.localPath.contains(".mp4", ignoreCase = true)
    val isArchived by produceState(
        initialValue = isStoryArchivedFast(story),
        key1 = story.id,
        key2 = story.localPath,
        key3 = story.fileSize
    ) {
        value = withContext(Dispatchers.IO) { checkStoryOnDiskIo(story) }
    }
    val thumbModel: Any = remember(isArchived, story.localPath, story.mediaUrl) {
        if (isArchived) File(story.localPath) else story.mediaUrl
    }
    val imageRequest = remember(context, thumbModel) {
        ImageRequest.Builder(context)
            .data(thumbModel)
            .size(300)
            .crossfade(160)
            .build()
    }
    val isDownloading = downloadState?.isActive == true
    val isPaused = downloadState?.isPaused == true || story.downloadStatus == "paused"

    val timeLabel = remember(story.takenAt, story.archivedAt, locale) {
        SimpleDateFormat("HH:mm", locale).format(Date(normalizeStoryDisplayTimeMs(story)))
    }

    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .aspectRatio(0.68f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(
                width = if (story.isVanished) 1.25.dp else 0.75.dp,
                color = if (story.isVanished) StatusRed.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                shape = shape
            )
            .bouncyClickable(pressScale = 0.96f, onClick = onOpen)
            .testTag("story_tree_card_${story.id}")
    ) {
        if (!isVideo || !isArchived) {
            AsyncImage(
                model = imageRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF1E293B), Color(0xFF0F172A))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayCircleFilled,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black.copy(alpha = 0.48f),
                            0.30f to Color.Transparent,
                            0.58f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.78f)
                        )
                    )
                )
        )

        val (statusText, statusColor) = when {
            story.isVanished -> stringResource(R.string.story_status_deleted) to StatusRed
            isActiveNow -> stringResource(R.string.story_status_active) to StatusGreen
            else -> (if (isVideo) "MP4" else "JPG") to Color.White.copy(alpha = 0.25f)
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(5.dp),
            shape = RoundedCornerShape(5.dp),
            color = if (story.isVanished || isActiveNow) statusColor.copy(alpha = 0.88f) else Color.Black.copy(alpha = 0.55f)
        ) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.5.dp)
            )
        }

        if (!story.isVanished) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .bouncyClickable(pressScale = 0.85f) {
                        when {
                            isDownloading -> onPause()
                            !isArchived -> onArchive()
                            else -> onOpen()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    isDownloading -> CircularProgressIndicator(
                        color = AccentBlue,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                    isArchived -> Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = stringResource(R.string.story_viewer_status_archived),
                        tint = StatusGreen,
                        modifier = Modifier.size(14.dp)
                    )
                    isPaused -> Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.dl_action_resume),
                        tint = StatusAmber,
                        modifier = Modifier.size(14.dp)
                    )
                    else -> Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = stringResource(R.string.story_viewer_btn_archive),
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (isVideo) {
                    Icon(
                        imageVector = Icons.Default.Videocam,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(11.dp)
                    )
                }
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }

            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .bouncyClickable(pressScale = 0.85f, onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = Color(0xFFFCA5A5),
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}
