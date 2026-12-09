package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.data.local.RepostEntity
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.LanguageManager
import com.instalogger.app.util.TimestampNormalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil

enum class ActivityHeatmapRange(val days: Int?) {
    DAYS_30(30),
    DAYS_90(90),
    YEAR_1(365),
    ALL(null)
}

enum class ActivityHeatmapCategory {
    ALL,
    POSTS,
    STORIES,
    REPOSTS,
    CHANGES
}

enum class ActivityHeatmapViewMode {
    MATRIX,
    CALENDAR
}

data class ActivityDayBucket(
    val dateKey: String,
    val dayOfWeekMon0: Int, // 0=Mon..6=Sun
    val count: Int,
    val level: Int, // 0..4
    val epochMs: Long
)

data class ActivityHeatmapData(
    val matrix7x24: List<List<Int>>,
    val maxCell: Int,
    val dailyCalendar: List<ActivityDayBucket>,
    val totalEvents: Int,
    val postsCount: Int,
    val storiesCount: Int,
    val repostsCount: Int,
    val changesCount: Int,
    val peakDayOfWeek: Int?, // 0=Mon..6=Sun
    val peakHour: Int?, // 0..23
    val peakCount: Int,
    val activeDays: Int,
    val currentStreak: Int,
    val longestStreak: Int,
    val nightCount: Int,
    val nightRatio: Float
)

/**
 * Pure Kotlin activity aggregator computing a 7x24 weekly rhythm matrix and daily contribution
 * calendar from locally archived posts, stories, reposts, and change logs (zero extra API calls).
 */
object ActivityHeatmapAggregator {
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun compute(
        postTimestampsMs: List<Long>,
        storyTimestampsMs: List<Long>,
        repostTimestampsMs: List<Long>,
        changeTimestampsMs: List<Long>,
        range: ActivityHeatmapRange,
        category: ActivityHeatmapCategory,
        timeZone: TimeZone = TimeZone.getDefault(),
        nowMs: Long = System.currentTimeMillis()
    ): ActivityHeatmapData {
        val cutoffMs = range.days?.let { nowMs - it.toLong() * DAY_MS } ?: 0L

        val postsFiltered = postTimestampsMs.filter { it > 0L && it >= cutoffMs && it <= nowMs + DAY_MS }
        // Deduplicate stories that share the same minute bucket
        val storiesDedup = storyTimestampsMs
            .filter { it > 0L && it >= cutoffMs && it <= nowMs + DAY_MS }
            .distinctBy { it / 60_000L }
        val repostsFiltered = repostTimestampsMs.filter { it > 0L && it >= cutoffMs && it <= nowMs + DAY_MS }
        val changesFiltered = changeTimestampsMs.filter { it > 0L && it >= cutoffMs && it <= nowMs + DAY_MS }

        val activeTimestamps: List<Long> = when (category) {
            ActivityHeatmapCategory.ALL -> postsFiltered + storiesDedup + repostsFiltered + changesFiltered
            ActivityHeatmapCategory.POSTS -> postsFiltered
            ActivityHeatmapCategory.STORIES -> storiesDedup
            ActivityHeatmapCategory.REPOSTS -> repostsFiltered
            ActivityHeatmapCategory.CHANGES -> changesFiltered
        }

        val matrix = Array(7) { IntArray(24) }
        val dayCounts = HashMap<String, Int>()
        val cal = Calendar.getInstance(timeZone)
        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }

        var nightCount = 0
        for (ts in activeTimestamps) {
            cal.timeInMillis = ts
            val mon0 = calendarDowToMon0(cal.get(Calendar.DAY_OF_WEEK))
            val hour = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            matrix[mon0][hour] += 1
            if (hour in 0..5) nightCount += 1
            val dk = keyFmt.format(Date(ts))
            dayCounts[dk] = (dayCounts[dk] ?: 0) + 1
        }

        var maxCell = 0
        var peakDow: Int? = null
        var peakHour: Int? = null
        var peakCount = 0
        for (d in 0 until 7) {
            for (h in 0 until 24) {
                val c = matrix[d][h]
                if (c > maxCell) maxCell = c
                if (c > peakCount) {
                    peakCount = c
                    peakDow = d
                    peakHour = h
                }
            }
        }

        val calendarDays = when (range) {
            ActivityHeatmapRange.DAYS_30 -> 30
            ActivityHeatmapRange.DAYS_90 -> 91
            ActivityHeatmapRange.YEAR_1 -> 112 // 16 weeks scrollable grid on mobile
            ActivityHeatmapRange.ALL -> 112
        }
        val maxDayCount = dayCounts.values.maxOrNull() ?: 0

        val todayStartCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val dailyList = ArrayList<ActivityDayBucket>(calendarDays)
        var longestStreak = 0
        var runningStreak = 0
        for (offset in (calendarDays - 1) downTo 0) {
            val dayCal = (todayStartCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -offset) }
            val dk = keyFmt.format(dayCal.time)
            val cnt = dayCounts[dk] ?: 0
            if (cnt > 0) {
                runningStreak += 1
                if (runningStreak > longestStreak) longestStreak = runningStreak
            } else {
                runningStreak = 0
            }
            dailyList.add(
                ActivityDayBucket(
                    dateKey = dk,
                    dayOfWeekMon0 = calendarDowToMon0(dayCal.get(Calendar.DAY_OF_WEEK)),
                    count = cnt,
                    level = quantizeLevel(cnt, maxDayCount),
                    epochMs = dayCal.timeInMillis
                )
            )
        }

        // Current streak from today (or yesterday if today is still 0)
        var currentStreak = 0
        val startIdx = if (dailyList.lastOrNull()?.count == 0) dailyList.lastIndex - 1 else dailyList.lastIndex
        for (i in startIdx downTo 0) {
            if (dailyList[i].count > 0) currentStreak += 1 else break
        }

        val totalEvents = activeTimestamps.size
        val nightRatio = if (totalEvents > 0) nightCount.toFloat() / totalEvents.toFloat() else 0f

        return ActivityHeatmapData(
            matrix7x24 = matrix.map { it.toList() },
            maxCell = maxCell,
            dailyCalendar = dailyList,
            totalEvents = totalEvents,
            postsCount = postsFiltered.size,
            storiesCount = storiesDedup.size,
            repostsCount = repostsFiltered.size,
            changesCount = changesFiltered.size,
            peakDayOfWeek = peakDow,
            peakHour = peakHour,
            peakCount = peakCount,
            activeDays = dayCounts.size,
            currentStreak = currentStreak,
            longestStreak = longestStreak,
            nightCount = nightCount,
            nightRatio = nightRatio
        )
    }

    internal fun quantizeLevel(count: Int, maxVal: Int): Int {
        if (count <= 0 || maxVal <= 0) return 0
        val ratio = count.toFloat() / maxVal.toFloat()
        return when {
            ratio <= 0.25f -> 1
            ratio <= 0.50f -> 2
            ratio <= 0.75f -> 3
            else -> 4
        }
    }

    private fun calendarDowToMon0(calDow: Int): Int = when (calDow) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        else -> 6
    }
}

@Composable
fun ActivityHeatmapCard(
    posts: List<PostEntity>,
    archivedStories: List<HighlightMediaEntity>,
    highlightMedia: List<HighlightMediaEntity>,
    reposts: List<RepostEntity>,
    changeLogs: List<ChangeLogEntity>,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val currentLang by LanguageManager.currentLanguage.collectAsState()
    val activeLocale = remember(currentLang) { LanguageManager.getLocale(currentLang) }

    var viewMode by remember { mutableStateOf(ActivityHeatmapViewMode.MATRIX) }
    var selectedRange by remember { mutableStateOf(ActivityHeatmapRange.DAYS_90) }
    var selectedCategory by remember { mutableStateOf(ActivityHeatmapCategory.ALL) }
    var selectedMatrixCell by remember(selectedRange, selectedCategory) { mutableStateOf<Pair<Int, Int>?>(null) }
    var selectedDayBucket by remember(selectedRange, selectedCategory) { mutableStateOf<ActivityDayBucket?>(null) }

    val postTs = remember(posts) {
        posts.map { TimestampNormalizer.toEpochMillis(it.postedAt, 0L) }
    }
    val storyTs = remember(archivedStories, highlightMedia) {
        (archivedStories + highlightMedia).map { TimestampNormalizer.toEpochMillis(it.takenAt, it.archivedAt) }
    }
    val repostTs = remember(reposts) {
        reposts.map { TimestampNormalizer.toEpochMillis(it.repostedAt, it.firstSeenAt) }
    }
    val changeTs = remember(changeLogs) {
        changeLogs.map { TimestampNormalizer.toEpochMillis(it.timestamp, 0L) }
    }

    val data = remember(postTs, storyTs, repostTs, changeTs, selectedRange, selectedCategory) {
        ActivityHeatmapAggregator.compute(
            postTimestampsMs = postTs,
            storyTimestampsMs = storyTs,
            repostTimestampsMs = repostTs,
            changeTimestampsMs = changeTs,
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Matrix/Calendar Toggle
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
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(StatusGreen.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalFireDepartment,
                            contentDescription = null,
                            tint = StatusGreen,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.heatmap_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.heatmap_subtitle, data.totalEvents),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                // View mode segmented pill
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf(
                        Triple(ActivityHeatmapViewMode.MATRIX, Icons.Rounded.GridView, R.string.heatmap_view_matrix),
                        Triple(ActivityHeatmapViewMode.CALENDAR, Icons.Rounded.CalendarMonth, R.string.heatmap_view_calendar)
                    ).forEach { (mode, icon, descRes) ->
                        val sel = viewMode == mode
                        val bg by animateColorAsState(
                            targetValue = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent,
                            animationSpec = tween(160),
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

            // Time Range Selector Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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

            // Category Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    Triple(ActivityHeatmapCategory.ALL, R.string.heatmap_cat_all, data.postsCount + data.storiesCount + data.repostsCount + data.changesCount),
                    Triple(ActivityHeatmapCategory.POSTS, R.string.heatmap_cat_posts, data.postsCount),
                    Triple(ActivityHeatmapCategory.STORIES, R.string.heatmap_cat_stories, data.storiesCount),
                    Triple(ActivityHeatmapCategory.REPOSTS, R.string.heatmap_cat_reposts, data.repostsCount),
                    Triple(ActivityHeatmapCategory.CHANGES, R.string.heatmap_cat_changes, data.changesCount)
                ).forEach { (cat, labelRes, cnt) ->
                    val sel = selectedCategory == cat
                    FilterChip(
                        selected = sel,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedCategory = cat
                        },
                        label = {
                            Text(
                                text = "${stringResource(labelRes)} ($cnt)",
                                fontSize = 11.5.sp,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AccentBlue.copy(alpha = 0.16f),
                            selectedLabelColor = AccentBlue
                        )
                    )
                }
            }

            // KPI Strip (3 compact cells)
            val peakLabel = if (data.peakDayOfWeek != null && data.peakHour != null && data.peakCount > 0) {
                "${resolvedDayLabels[data.peakDayOfWeek]} %02d:00".format(Locale.US, data.peakHour)
            } else {
                "—"
            }
            val nightPct = (data.nightRatio * 100f).toInt()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ShapeTokens.MediumShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeatmapKpiItem(
                    icon = Icons.Rounded.Schedule,
                    tint = AccentBlue,
                    label = stringResource(R.string.heatmap_kpi_peak),
                    value = peakLabel,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                )
                HeatmapKpiItem(
                    icon = Icons.Rounded.LocalFireDepartment,
                    tint = StatusGreen,
                    label = stringResource(R.string.heatmap_kpi_active_days),
                    value = "${data.activeDays}d · ${data.longestStreak}s",
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                )
                HeatmapKpiItem(
                    icon = Icons.Rounded.NightsStay,
                    tint = StatusAmber,
                    label = stringResource(R.string.heatmap_kpi_night),
                    value = "$nightPct%",
                    modifier = Modifier.weight(1f)
                )
            }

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
                            imageVector = Icons.Rounded.LocalFireDepartment,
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
                // Interactive Matrix or Daily Calendar Canvas
                AnimatedContent(
                    targetState = viewMode,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                    label = "heatmap_canvas_switch"
                ) { mode ->
                    when (mode) {
                        ActivityHeatmapViewMode.MATRIX -> {
                            WeeklyMatrixHeatmap(
                                matrix = data.matrix7x24,
                                maxCell = data.maxCell,
                                dayLabels = resolvedDayLabels,
                                selectedCell = selectedMatrixCell,
                                onSelectCell = { cell ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedMatrixCell = if (selectedMatrixCell == cell) null else cell
                                }
                            )
                        }
                        ActivityHeatmapViewMode.CALENDAR -> {
                            DailyCalendarHeatmap(
                                days = data.dailyCalendar,
                                dayLabels = resolvedDayLabels,
                                selectedDay = selectedDayBucket,
                                onSelectDay = { bucket ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedDayBucket = if (selectedDayBucket?.dateKey == bucket.dateKey) null else bucket
                                }
                            )
                        }
                    }
                }

                // Tapped Cell Detail Bar
                val detailText = when {
                    viewMode == ActivityHeatmapViewMode.MATRIX && selectedMatrixCell != null -> {
                        val (d, h) = selectedMatrixCell!!
                        val c = data.matrix7x24.getOrNull(d)?.getOrNull(h) ?: 0
                        stringResource(R.string.heatmap_cell_detail_matrix, resolvedDayLabels[d], "%02d:00".format(Locale.US, h), c)
                    }
                    viewMode == ActivityHeatmapViewMode.CALENDAR && selectedDayBucket != null -> {
                        val b = selectedDayBucket!!
                        val formattedDate = SimpleDateFormat("dd MMM yyyy", activeLocale).format(Date(b.epochMs))
                        stringResource(R.string.heatmap_cell_detail_day, formattedDate, b.count)
                    }
                    else -> null
                }

                AnimatedVisibility(
                    visible = detailText != null,
                    enter = fadeIn(tween(160)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                    exit = fadeOut(tween(120)) + shrinkVertically()
                ) {
                    detailText?.let { txt ->
                        Surface(
                            shape = RoundedCornerShape(11.dp),
                            color = AccentBlue.copy(alpha = 0.11f),
                            border = BorderStroke(0.75.dp, AccentBlue.copy(alpha = 0.32f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = txt,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            selectedMatrixCell = null
                                            selectedDayBucket = null
                                        },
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
                        }
                    }
                }

                // Intensity Legend
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.heatmap_legend_less),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(6.dp))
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
                    Spacer(Modifier.width(6.dp))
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

@Composable
private fun HeatmapKpiItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun heatmapLevelColor(level: Int, emptyColor: Color): Color = when (level) {
    0 -> emptyColor
    1 -> AccentBlue.copy(alpha = 0.28f)
    2 -> AccentBlue.copy(alpha = 0.52f)
    3 -> StatusGreen.copy(alpha = 0.78f)
    else -> StatusGreen
}

@Composable
private fun WeeklyMatrixHeatmap(
    matrix: List<List<Int>>,
    maxCell: Int,
    dayLabels: List<String>,
    selectedCell: Pair<Int, Int>?,
    onSelectCell: (Pair<Int, Int>) -> Unit
) {
    val emptyCol = MaterialTheme.colorScheme.surfaceContainerHighest
    val selStroke = MaterialTheme.colorScheme.onSurface

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Day labels column
            Column(
                modifier = Modifier
                    .width(30.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                dayLabels.forEach { d ->
                    Text(
                        text = d,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(matrix) {
                        detectTapGestures { offset ->
                            if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                            val col = ((offset.x / size.width) * 24f).toInt().coerceIn(0, 23)
                            val row = ((offset.y / size.height) * 7f).toInt().coerceIn(0, 6)
                            onSelectCell(row to col)
                        }
                    }
                    .testTag("heatmap_matrix_canvas")
            ) {
                val gap = 2.dp.toPx()
                val cellW = ((size.width - gap * 23f) / 24f).coerceAtLeast(2f)
                val cellH = ((size.height - gap * 6f) / 7f).coerceAtLeast(2f)
                val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                for (r in 0 until 7) {
                    val rowList = matrix.getOrNull(r) ?: continue
                    for (c in 0 until 24) {
                        val cnt = rowList.getOrNull(c) ?: 0
                        val lvl = ActivityHeatmapAggregator.quantizeLevel(cnt, maxCell)
                        val x = c * (cellW + gap)
                        val y = r * (cellH + gap)
                        drawRoundRect(
                            color = heatmapLevelColor(lvl, emptyCol),
                            topLeft = Offset(x, y),
                            size = Size(cellW, cellH),
                            cornerRadius = radius
                        )
                        if (selectedCell == (r to c)) {
                            drawRoundRect(
                                color = selStroke,
                                topLeft = Offset(x, y),
                                size = Size(cellW, cellH),
                                cornerRadius = radius,
                                style = Stroke(width = 1.6.dp.toPx())
                            )
                        }
                    }
                }
            }
        }

        // Hour ticks row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 30.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("00", "06", "12", "18", "23").forEach { hr ->
                Text(
                    text = hr,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                )
            }
        }
    }
}

@Composable
private fun DailyCalendarHeatmap(
    days: List<ActivityDayBucket>,
    dayLabels: List<String>,
    selectedDay: ActivityDayBucket?,
    onSelectDay: (ActivityDayBucket) -> Unit
) {
    val emptyCol = MaterialTheme.colorScheme.surfaceContainerHighest
    val selStroke = MaterialTheme.colorScheme.onSurface
    val weeks = remember(days) {
        if (days.isEmpty()) emptyList<List<ActivityDayBucket?>>()
        else {
            val leadPad = days.first().dayOfWeekMon0
            val padded = List<ActivityDayBucket?>(leadPad) { null } + days
            val numWeeks = ceil(padded.size / 7.0).toInt()
            List(numWeeks) { w ->
                List(7) { d -> padded.getOrNull(w * 7 + d) }
            }
        }
    }
    val cellDp = 15.dp
    val gapDp = 3.dp
    val gridWidth = remember(weeks.size) {
        val count = weeks.size.coerceAtLeast(1)
        (cellDp * count) + (gapDp * (count - 1).coerceAtLeast(0))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(126.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .width(30.dp)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            listOf(0, 2, 4, 6).forEach { idx ->
                Text(
                    text = dayLabels.getOrElse(idx) { "" },
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .horizontalScroll(rememberScrollState(), reverseScrolling = true)
        ) {
            Canvas(
                modifier = Modifier
                    .width(gridWidth)
                    .fillMaxHeight()
                    .pointerInput(weeks) {
                        detectTapGestures { offset ->
                            if (weeks.isEmpty()) return@detectTapGestures
                            val cellPx = cellDp.toPx()
                            val gapPx = gapDp.toPx()
                            val col = (offset.x / (cellPx + gapPx)).toInt().coerceIn(0, weeks.lastIndex)
                            val row = ((offset.y / size.height) * 7f).toInt().coerceIn(0, 6)
                            weeks[col].getOrNull(row)?.let { onSelectDay(it) }
                        }
                    }
                    .testTag("heatmap_calendar_canvas")
            ) {
                val cellPx = cellDp.toPx()
                val gapPx = gapDp.toPx()
                val rowH = ((size.height - gapPx * 6f) / 7f).coerceAtLeast(2f)
                val radius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())

                weeks.forEachIndexed { wIdx, week ->
                    week.forEachIndexed { dIdx, bucket ->
                        if (bucket == null) return@forEachIndexed
                        val x = wIdx * (cellPx + gapPx)
                        val y = dIdx * (rowH + gapPx)
                        drawRoundRect(
                            color = heatmapLevelColor(bucket.level, emptyCol),
                            topLeft = Offset(x, y),
                            size = Size(cellPx, rowH),
                            cornerRadius = radius
                        )
                        if (selectedDay?.dateKey == bucket.dateKey) {
                            drawRoundRect(
                                color = selStroke,
                                topLeft = Offset(x, y),
                                size = Size(cellPx, rowH),
                                cornerRadius = radius,
                                style = Stroke(width = 1.6.dp.toPx())
                            )
                        }
                    }
                }
            }
        }
    }
}
