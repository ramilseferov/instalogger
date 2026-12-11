package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalogger.app.R
import com.instalogger.app.data.local.ChangeLogEntity
import com.instalogger.app.data.local.HighlightMediaEntity
import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.data.local.RepostEntity
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.AccentCyan
import com.instalogger.app.ui.theme.AccentViolet
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.LanguageManager
import com.instalogger.app.util.TimestampNormalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActivityHeatmapCard(
    posts: List<PostEntity>,
    archivedStories: List<HighlightMediaEntity>,
    highlightMedia: List<HighlightMediaEntity>,
    reposts: List<RepostEntity>,
    changeLogs: List<ChangeLogEntity>,
    modifier: Modifier = Modifier,
    comments: List<PostCommentEntity> = emptyList()
) {
    val haptic = LocalHapticFeedback.current
    val currentLang by LanguageManager.currentLanguage.collectAsState()
    val activeLocale = remember(currentLang) { LanguageManager.getLocale(currentLang) }

    var viewMode by remember { mutableStateOf(ActivityHeatmapViewMode.MATRIX) }
    var selectedRange by remember { mutableStateOf(ActivityHeatmapRange.DAYS_90) }
    var selectedCategory by remember { mutableStateOf(ActivityHeatmapCategory.ALL) }
    var selectedMatrixCell by remember(selectedRange, selectedCategory) { mutableStateOf<Pair<Int, Int>?>(null) }
    var selectedDayBucket by remember(selectedRange, selectedCategory) { mutableStateOf<ActivityDayBucket?>(null) }
    var selectedHour by remember(selectedRange, selectedCategory) { mutableStateOf<Int?>(null) }

    val labelPost = stringResource(R.string.heatmap_cat_posts)
    val labelStory = stringResource(R.string.heatmap_cat_stories)
    val labelRepost = stringResource(R.string.heatmap_cat_reposts)
    val labelComment = stringResource(R.string.heatmap_cat_comments)
    val labelChange = stringResource(R.string.heatmap_cat_changes)

    val allEvents = remember(posts, archivedStories, highlightMedia, reposts, comments, changeLogs, labelPost, labelStory, labelRepost, labelComment, labelChange) {
        val list = ArrayList<ActivityTimelineEvent>(
            posts.size + archivedStories.size + highlightMedia.size + reposts.size + comments.size + changeLogs.size
        )
        posts.forEach { p ->
            val ts = TimestampNormalizer.toEpochMillis(p.postedAt, 0L)
            val snippet = p.caption?.trim()?.take(64).orEmpty().ifBlank { p.mediaType.replaceFirstChar { it.uppercase() } }
            list.add(ActivityTimelineEvent(ts, ActivityHeatmapCategory.POSTS, labelPost, snippet))
        }
        (archivedStories + highlightMedia).forEach { s ->
            val ts = TimestampNormalizer.toEpochMillis(s.takenAt, s.archivedAt)
            list.add(ActivityTimelineEvent(ts, ActivityHeatmapCategory.STORIES, labelStory, s.mediaType.replaceFirstChar { it.uppercase() }))
        }
        reposts.forEach { r ->
            val ts = TimestampNormalizer.toEpochMillis(r.repostedAt, r.firstSeenAt)
            val author = r.originalAuthorUsername.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty()
            list.add(ActivityTimelineEvent(ts, ActivityHeatmapCategory.REPOSTS, labelRepost, author))
        }
        comments.forEach { c ->
            val ts = TimestampNormalizer.toEpochMillis(c.createdAt, c.archivedAt)
            val preview = buildString {
                if (c.authorUsername.isNotBlank()) append("@${c.authorUsername}: ")
                append(c.text.trim().take(54))
            }
            list.add(ActivityTimelineEvent(ts, ActivityHeatmapCategory.COMMENTS, labelComment, preview))
        }
        changeLogs.forEach { ch ->
            val ts = TimestampNormalizer.toEpochMillis(ch.timestamp, 0L)
            val detail = ch.title.ifBlank { ch.eventType }.take(64)
            list.add(ActivityTimelineEvent(ts, ActivityHeatmapCategory.CHANGES, labelChange, detail))
        }
        list
    }

    val data = remember(allEvents, selectedRange, selectedCategory) {
        ActivityHeatmapAggregator.computeFromEvents(
            events = allEvents,
            range = selectedRange,
            category = selectedCategory
        )
    }

    val dayLabels = remember {
        listOf(
            R.string.heatmap_day_mon,
            R.string.heatmap_day_tue,
            R.string.heatmap_day_wed,
            R.string.heatmap_day_thu,
            R.string.heatmap_day_fri,
            R.string.heatmap_day_sat,
            R.string.heatmap_day_sun
        )
    }
    val resolvedDayLabels = dayLabels.map { stringResource(it) }

    val chronotypeInfo = when (data.chronotype) {
        ActivityChronotype.EARLY_BIRD -> stringResource(R.string.heatmap_chrono_early) to StatusAmber
        ActivityChronotype.DAYTIME -> stringResource(R.string.heatmap_chrono_day) to AccentBlue
        ActivityChronotype.EVENING -> stringResource(R.string.heatmap_chrono_evening) to StatusGreen
        ActivityChronotype.NIGHT_OWL -> stringResource(R.string.heatmap_chrono_night) to AccentViolet
        ActivityChronotype.BALANCED -> stringResource(R.string.heatmap_chrono_balanced) to AccentCyan
    }

    val cardShape = ShapeTokens.LargeShape
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, cardShape)
            .testTag("activity_heatmap_card"),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            // 1. Studio Header + 3-Mode Animated View Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        AccentBlue.copy(alpha = 0.18f),
                                        StatusGreen.copy(alpha = 0.16f)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Insights,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.heatmap_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.heatmap_events_total, data.totalEvents),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            data.trendDeltaPct?.let { delta ->
                                val isPositive = delta >= 0
                                val pillColor = if (isPositive) StatusGreen else StatusAmber
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(pillColor.copy(alpha = 0.14f))
                                        .padding(horizontal = 5.dp, vertical = 1.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPositive) Icons.Rounded.TrendingUp else Icons.Rounded.TrendingDown,
                                        contentDescription = null,
                                        tint = pillColor,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = if (isPositive) "+$delta%" else "$delta%",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = pillColor
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))

                // 3-Mode Segmented Pill (Matrix | Calendar | Rhythm)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf(
                        Triple(ActivityHeatmapViewMode.MATRIX, Icons.Rounded.GridView, R.string.heatmap_view_matrix),
                        Triple(ActivityHeatmapViewMode.CALENDAR, Icons.Rounded.CalendarMonth, R.string.heatmap_view_calendar),
                        Triple(ActivityHeatmapViewMode.RHYTHM, Icons.Rounded.AutoGraph, R.string.heatmap_view_rhythm)
                    ).forEach { (mode, icon, descRes) ->
                        val sel = viewMode == mode
                        val bg by animateColorAsState(
                            targetValue = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent,
                            animationSpec = tween(170),
                            label = "hm_mode_${mode.name}"
                        )
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(bg)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewMode = mode
                                    selectedMatrixCell = null
                                    selectedDayBucket = null
                                    selectedHour = null
                                }
                                .testTag("heatmap_view_${mode.name.lowercase(Locale.ROOT)}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = stringResource(descRes),
                                tint = if (sel) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            // 2. Chronotype Persona & Time Range Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Range Selector
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf(
                        ActivityHeatmapRange.DAYS_30 to R.string.heatmap_range_30d,
                        ActivityHeatmapRange.DAYS_90 to R.string.heatmap_range_90d,
                        ActivityHeatmapRange.YEAR_1 to R.string.heatmap_range_1y,
                        ActivityHeatmapRange.ALL to R.string.heatmap_range_all
                    ).forEach { (range, labelRes) ->
                        val sel = selectedRange == range
                        val bg by animateColorAsState(
                            targetValue = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent,
                            animationSpec = tween(160),
                            label = "hm_range_bg_${range.name}"
                        )
                        val txt by animateColorAsState(
                            targetValue = if (sel) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = tween(160),
                            label = "hm_range_txt_${range.name}"
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(bg)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedRange = range
                                }
                                .testTag("heatmap_range_${range.name.lowercase(Locale.ROOT)}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                color = txt,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Chronotype Persona Chip (only when there's data)
                if (data.totalEvents > 0) {
                    val (chronoLabel, chronoColor) = chronotypeInfo
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = chronoColor.copy(alpha = 0.12f),
                        border = BorderStroke(0.75.dp, chronoColor.copy(alpha = 0.28f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(chronoColor)
                            )
                            Text(
                                text = chronoLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = chronoColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 3. Proportional Category Mix Bar + Interactive Filter Pills
            CategoryMixBar(
                postsCount = data.postsCount,
                storiesCount = data.storiesCount,
                repostsCount = data.repostsCount,
                commentsCount = data.commentsCount,
                changesCount = data.changesCount,
                selectedCategory = selectedCategory,
                onSelectCategory = { cat ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    selectedCategory = cat
                }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val allTotal = data.postsCount + data.storiesCount + data.repostsCount + data.commentsCount + data.changesCount
                listOf(
                    Triple(ActivityHeatmapCategory.ALL, R.string.heatmap_cat_all, allTotal),
                    Triple(ActivityHeatmapCategory.POSTS, R.string.heatmap_cat_posts, data.postsCount),
                    Triple(ActivityHeatmapCategory.STORIES, R.string.heatmap_cat_stories, data.storiesCount),
                    Triple(ActivityHeatmapCategory.REPOSTS, R.string.heatmap_cat_reposts, data.repostsCount),
                    Triple(ActivityHeatmapCategory.COMMENTS, R.string.heatmap_cat_comments, data.commentsCount),
                    Triple(ActivityHeatmapCategory.CHANGES, R.string.heatmap_cat_changes, data.changesCount)
                ).forEach { (cat, labelRes, cnt) ->
                    val sel = selectedCategory == cat
                    val accent = categoryAccentColor(cat)
                    FilterChip(
                        selected = sel,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedCategory = cat
                        },
                        leadingIcon = if (cat != ActivityHeatmapCategory.ALL) {
                            {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                )
                            }
                        } else null,
                        label = {
                            Text(
                                text = "${stringResource(labelRes)} ($cnt)",
                                fontSize = 11.5.sp,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.16f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("heatmap_cat_${cat.name.lowercase(Locale.ROOT)}")
                    )
                }
            }

            // 4. Executive 2x2 KPI Studio Grid
            val peakLabel = if (data.peakDayOfWeek != null && data.peakHour != null && data.peakCount > 0) {
                "${resolvedDayLabels[data.peakDayOfWeek]} %02d:00".format(Locale.US, data.peakHour)
            } else {
                "—"
            }
            val nightPct = (data.nightRatio * 100f).toInt()
            val weekendPct = (data.weekendRatio * 100f).toInt()
            val velocityText = if (data.activeDays > 0) {
                stringResource(R.string.heatmap_kpi_velocity_sub, "%.1f".format(Locale.US, data.avgPerActiveDay))
            } else {
                "—"
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioKpiTile(
                        icon = Icons.Rounded.Schedule,
                        tint = AccentBlue,
                        label = stringResource(R.string.heatmap_kpi_peak),
                        value = peakLabel,
                        subtitle = if (data.peakCount > 0) stringResource(R.string.heatmap_kpi_peak_sub, data.peakCount) else "—",
                        modifier = Modifier.weight(1f)
                    )
                    StudioKpiTile(
                        icon = Icons.Rounded.Verified,
                        tint = StatusGreen,
                        label = stringResource(R.string.heatmap_kpi_consistency),
                        value = "${data.consistencyScore}/100",
                        subtitle = velocityText,
                        progressFraction = data.consistencyScore / 100f,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioKpiTile(
                        icon = Icons.Rounded.LocalFireDepartment,
                        tint = StatusAmber,
                        label = stringResource(R.string.heatmap_kpi_active_days),
                        value = "${data.activeDays}d",
                        subtitle = stringResource(R.string.heatmap_kpi_streak_sub, data.currentStreak, data.longestStreak),
                        modifier = Modifier.weight(1f)
                    )
                    StudioKpiTile(
                        icon = Icons.Rounded.NightsStay,
                        tint = AccentViolet,
                        label = stringResource(R.string.heatmap_kpi_night),
                        value = "$nightPct%",
                        subtitle = stringResource(R.string.heatmap_kpi_weekend_sub, weekendPct),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 5. Empty State or Interactive Analytical Canvas
            if (data.totalEvents == 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeTokens.MediumShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f))
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(StatusGreen.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Insights,
                            contentDescription = null,
                            tint = StatusGreen,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.heatmap_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                AnimatedContent(
                    targetState = viewMode,
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(130)) },
                    label = "heatmap_canvas_switch"
                ) { mode ->
                    when (mode) {
                        ActivityHeatmapViewMode.MATRIX -> {
                            EnhancedWeeklyMatrixHeatmap(
                                matrix = data.matrix7x24,
                                maxCell = data.maxCell,
                                hourlyTotals = data.hourlyTotals,
                                weekdayTotals = data.weekdayTotals,
                                dayLabels = resolvedDayLabels,
                                selectedCell = selectedMatrixCell,
                                onSelectCell = { cell ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedMatrixCell = if (selectedMatrixCell == cell) null else cell
                                }
                            )
                        }
                        ActivityHeatmapViewMode.CALENDAR -> {
                            EnhancedDailyCalendarHeatmap(
                                days = data.dailyCalendar,
                                dayLabels = resolvedDayLabels,
                                activeLocale = activeLocale,
                                selectedDay = selectedDayBucket,
                                onSelectDay = { bucket ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedDayBucket = if (selectedDayBucket?.dateKey == bucket.dateKey) null else bucket
                                }
                            )
                        }
                        ActivityHeatmapViewMode.RHYTHM -> {
                            RhythmChartsView(
                                data = data,
                                dayLabels = resolvedDayLabels,
                                selectedHour = selectedHour,
                                onSelectHour = { hr ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedHour = if (selectedHour == hr) null else hr
                                }
                            )
                        }
                    }
                }

                // 6. Rich Interactive Cell / Day / Hour Inspector Drawer
                val inspectorTitle: String?
                val inspectorSplit: ActivityCategorySplit?
                val inspectorEvents: List<ActivityTimelineEvent>

                when {
                    viewMode == ActivityHeatmapViewMode.MATRIX && selectedMatrixCell != null -> {
                        val (d, h) = selectedMatrixCell!!
                        val c = data.matrix7x24.getOrNull(d)?.getOrNull(h) ?: 0
                        inspectorTitle = stringResource(
                            R.string.heatmap_cell_detail_matrix,
                            resolvedDayLabels[d],
                            "%02d:00".format(Locale.US, h),
                            c
                        )
                        inspectorSplit = data.matrixCellBreakdown[d to h]
                        inspectorEvents = data.matrixCellEvents[d to h].orEmpty()
                    }
                    viewMode == ActivityHeatmapViewMode.CALENDAR && selectedDayBucket != null -> {
                        val b = selectedDayBucket!!
                        val formattedDate = SimpleDateFormat("dd MMM yyyy", activeLocale).format(Date(b.epochMs))
                        inspectorTitle = stringResource(R.string.heatmap_cell_detail_day, formattedDate, b.count)
                        inspectorSplit = b.split
                        inspectorEvents = b.events
                    }
                    viewMode == ActivityHeatmapViewMode.RHYTHM && selectedHour != null -> {
                        val hr = selectedHour!!
                        val cnt = data.hourlyTotals.getOrElse(hr) { 0 }
                        inspectorTitle = stringResource(
                            R.string.heatmap_cell_detail_hour,
                            "%02d:00–%02d:59".format(Locale.US, hr, hr),
                            cnt
                        )
                        inspectorSplit = null
                        inspectorEvents = data.hourlyEvents[hr].orEmpty()
                    }
                    else -> {
                        inspectorTitle = null
                        inspectorSplit = null
                        inspectorEvents = emptyList()
                    }
                }

                AnimatedVisibility(
                    visible = inspectorTitle != null,
                    enter = fadeIn(tween(180)) + expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
                    exit = fadeOut(tween(130)) + shrinkVertically()
                ) {
                    inspectorTitle?.let { title ->
                        ActivityWindowInspectorCard(
                            title = title,
                            split = inspectorSplit,
                            events = inspectorEvents,
                            activeLocale = activeLocale,
                            onDismiss = {
                                selectedMatrixCell = null
                                selectedDayBucket = null
                                selectedHour = null
                            }
                        )
                    }
                }

                // 7. Intensity Legend (for Matrix & Calendar modes)
                if (viewMode != ActivityHeatmapViewMode.RHYTHM) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.heatmap_tap_hint),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.heatmap_legend_less),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(5.dp))
                            val emptyCol = MaterialTheme.colorScheme.surfaceContainerHighest
                            for (lvl in 0..4) {
                                Box(
                                    modifier = Modifier
                                        .padding(horizontal = 2.dp)
                                        .size(11.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(heatmapLevelColor(lvl, emptyCol))
                                )
                            }
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.heatmap_legend_more),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioKpiTile(
    icon: ImageVector,
    tint: Color,
    label: String,
    value: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    progressFraction: Float? = null
) {
    val animatedProgress by animateFloatAsState(
        targetValue = (progressFraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(320),
        label = "kpi_prog_$label"
    )
    Column(
        modifier = modifier
            .clip(ShapeTokens.MediumShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (progressFraction != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(tint)
                )
            }
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.84f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ActivityWindowInspectorCard(
    title: String,
    split: ActivityCategorySplit?,
    events: List<ActivityTimelineEvent>,
    activeLocale: Locale,
    onDismiss: () -> Unit
) {
    val timeFmt = remember(activeLocale) { SimpleDateFormat("dd MMM · HH:mm", activeLocale) }
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = AccentBlue.copy(alpha = 0.08f),
        border = BorderStroke(0.75.dp, AccentBlue.copy(alpha = 0.26f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("heatmap_window_inspector")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            if (split != null && split.total > 0) {
                val chips = listOf(
                    Triple(ActivityHeatmapCategory.POSTS, R.string.heatmap_cat_posts, split.posts),
                    Triple(ActivityHeatmapCategory.STORIES, R.string.heatmap_cat_stories, split.stories),
                    Triple(ActivityHeatmapCategory.REPOSTS, R.string.heatmap_cat_reposts, split.reposts),
                    Triple(ActivityHeatmapCategory.COMMENTS, R.string.heatmap_cat_comments, split.comments),
                    Triple(ActivityHeatmapCategory.CHANGES, R.string.heatmap_cat_changes, split.changes)
                ).filter { it.third > 0 }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    chips.forEach { (cat, labelRes, cnt) ->
                        val accent = categoryAccentColor(cat)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(accent.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                            Text(
                                text = "${stringResource(labelRes)}: $cnt",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent
                            )
                        }
                    }
                }
            }

            if (events.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    events.take(4).forEach { ev ->
                        val accent = categoryAccentColor(ev.category)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                            Text(
                                text = ev.subtitle.ifBlank { ev.title },
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = timeFmt.format(Date(ev.timestampMs)),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
