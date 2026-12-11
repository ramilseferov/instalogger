package com.instalogger.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalogger.app.R
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.AccentCyan
import com.instalogger.app.ui.theme.AccentViolet
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

internal fun heatmapLevelColor(level: Int, emptyColor: Color): Color = when (level) {
    0 -> emptyColor
    1 -> AccentBlue.copy(alpha = 0.28f)
    2 -> AccentBlue.copy(alpha = 0.54f)
    3 -> StatusGreen.copy(alpha = 0.78f)
    else -> StatusGreen
}

internal fun categoryAccentColor(category: ActivityHeatmapCategory): Color = when (category) {
    ActivityHeatmapCategory.ALL -> AccentBlue
    ActivityHeatmapCategory.POSTS -> AccentBlue
    ActivityHeatmapCategory.STORIES -> AccentViolet
    ActivityHeatmapCategory.REPOSTS -> StatusGreen
    ActivityHeatmapCategory.COMMENTS -> AccentCyan
    ActivityHeatmapCategory.CHANGES -> StatusAmber
}

/**
 * Animated proportional stacked bar showing category distribution.
 */
@Composable
internal fun CategoryMixBar(
    postsCount: Int,
    storiesCount: Int,
    repostsCount: Int,
    commentsCount: Int,
    changesCount: Int,
    selectedCategory: ActivityHeatmapCategory,
    onSelectCategory: (ActivityHeatmapCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val total = (postsCount + storiesCount + repostsCount + commentsCount + changesCount).coerceAtLeast(1)
    val segments = remember(postsCount, storiesCount, repostsCount, commentsCount, changesCount) {
        listOf(
            ActivityHeatmapCategory.POSTS to postsCount,
            ActivityHeatmapCategory.STORIES to storiesCount,
            ActivityHeatmapCategory.REPOSTS to repostsCount,
            ActivityHeatmapCategory.COMMENTS to commentsCount,
            ActivityHeatmapCategory.CHANGES to changesCount
        ).filter { it.second > 0 }
    }

    val reveal = remember(total, postsCount, storiesCount, repostsCount, commentsCount, changesCount) {
        Animatable(0.15f)
    }
    LaunchedEffect(total, postsCount, storiesCount, repostsCount, commentsCount, changesCount) {
        reveal.animateTo(1f, animationSpec = tween(320, easing = FastOutSlowInEasing))
    }

    if (segments.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            segments.forEach { (cat, count) ->
                val rawWeight = (count.toFloat() / total.toFloat()).coerceAtLeast(0.03f)
                val isEmphasized = selectedCategory == ActivityHeatmapCategory.ALL || selectedCategory == cat
                val alpha by animateFloatAsState(
                    targetValue = if (isEmphasized) 0.92f else 0.24f,
                    animationSpec = tween(180),
                    label = "mix_alpha_${cat.name}"
                )
                Box(
                    modifier = Modifier
                        .weight(rawWeight * reveal.value)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp))
                        .background(categoryAccentColor(cat).copy(alpha = alpha))
                        .clickable {
                            onSelectCategory(
                                if (selectedCategory == cat) ActivityHeatmapCategory.ALL else cat
                            )
                        }
                )
            }
        }
    }
}

/**
 * Enhanced 7x24 weekly rhythm matrix with top 24h intensity spark-strip, crosshair focus,
 * and right-edge weekday volume indicator bars.
 */
@Composable
internal fun EnhancedWeeklyMatrixHeatmap(
    matrix: List<List<Int>>,
    maxCell: Int,
    hourlyTotals: List<Int>,
    weekdayTotals: List<Int>,
    dayLabels: List<String>,
    selectedCell: Pair<Int, Int>?,
    onSelectCell: (Pair<Int, Int>) -> Unit
) {
    val emptyCol = MaterialTheme.colorScheme.surfaceContainerHighest
    val selStroke = MaterialTheme.colorScheme.onSurface
    val crosshairTint = AccentBlue.copy(alpha = 0.08f)
    val maxHour = (hourlyTotals.maxOrNull() ?: 1).coerceAtLeast(1)
    val maxWeekday = (weekdayTotals.maxOrNull() ?: 1).coerceAtLeast(1)

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        // Integrated 24-hour intensity spark-bars aligned directly above matrix columns
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .padding(start = 30.dp, end = 28.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                val gap = 2.dp.toPx()
                val cellW = ((size.width - gap * 23f) / 24f).coerceAtLeast(2f)
                val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                for (h in 0 until 24) {
                    val v = hourlyTotals.getOrElse(h) { 0 }
                    val ratio = (v.toFloat() / maxHour.toFloat()).coerceIn(0f, 1f)
                    val barH = if (v > 0) (size.height * ratio).coerceAtLeast(3.dp.toPx()) else 1.5.dp.toPx()
                    val isFocused = selectedCell?.second == h
                    val color = when {
                        v == 0 -> emptyCol.copy(alpha = 0.7f)
                        isFocused -> StatusGreen
                        else -> AccentBlue.copy(alpha = 0.35f + 0.55f * ratio)
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(h * (cellW + gap), size.height - barH),
                        size = Size(cellW, barH),
                        cornerRadius = radius
                    )
                }
            }
        }

        // Main 7x24 matrix + right weekday totals
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Day labels
            Column(
                modifier = Modifier
                    .width(30.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                dayLabels.forEachIndexed { idx, d ->
                    val isRowSelected = selectedCell?.first == idx
                    Text(
                        text = d,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.5.sp,
                        fontWeight = if (isRowSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isRowSelected) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            // Matrix Canvas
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

                // Soft crosshair band for selected row/column
                selectedCell?.let { (sr, sc) ->
                    drawRoundRect(
                        color = crosshairTint,
                        topLeft = Offset(0f, sr * (cellH + gap) - 1f),
                        size = Size(size.width, cellH + 2f),
                        cornerRadius = radius
                    )
                    drawRoundRect(
                        color = crosshairTint,
                        topLeft = Offset(sc * (cellW + gap) - 1f, 0f),
                        size = Size(cellW + 2f, size.height),
                        cornerRadius = radius
                    )
                }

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

            // Right-edge weekday total mini-bars
            Spacer(Modifier.width(4.dp))
            Column(
                modifier = Modifier
                    .width(24.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                for (d in 0 until 7) {
                    val cnt = weekdayTotals.getOrElse(d) { 0 }
                    val isPeak = cnt == maxWeekday && cnt > 0
                    Text(
                        text = if (cnt > 0) cnt.toString() else "·",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        fontWeight = if (isPeak) FontWeight.Bold else FontWeight.Normal,
                        color = if (isPeak) StatusGreen else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1
                    )
                }
            }
        }

        // Hour ticks row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 30.dp, end = 28.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("00", "04", "08", "12", "16", "20", "23").forEach { hr ->
                Text(
                    text = hr,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                )
            }
        }
    }
}

/**
 * Scrollable multi-week contribution calendar with month markers.
 */
@Composable
internal fun EnhancedDailyCalendarHeatmap(
    days: List<ActivityDayBucket>,
    dayLabels: List<String>,
    activeLocale: Locale,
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
    val monthFmt = remember(activeLocale) { SimpleDateFormat("MMM", activeLocale) }
    val monthMarkers = remember(weeks, activeLocale) {
        val markers = HashMap<Int, String>()
        var lastMonth = ""
        weeks.forEachIndexed { idx, wk ->
            val firstDay = wk.firstOrNull { it != null } ?: return@forEachIndexed
            val m = monthFmt.format(Date(firstDay.epochMs))
            if (m != lastMonth) {
                markers[idx] = m
                lastMonth = m
            }
        }
        markers
    }

    val cellDp = 15.dp
    val gapDp = 3.dp
    val gridWidth = remember(weeks.size) {
        val count = weeks.size.coerceAtLeast(1)
        (cellDp * count) + (gapDp * (count - 1).coerceAtLeast(0))
    }
    val scrollState = rememberScrollState()

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Month labels row synced with calendar horizontal scroll
        Row(modifier = Modifier.fillMaxWidth().padding(start = 30.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState, reverseScrolling = true)
            ) {
                Row(
                    modifier = Modifier.width(gridWidth),
                    horizontalArrangement = Arrangement.spacedBy(gapDp)
                ) {
                    weeks.indices.forEach { wIdx ->
                        Box(modifier = Modifier.width(cellDp)) {
                            monthMarkers[wIdx]?.let { label ->
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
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
                    .horizontalScroll(scrollState, reverseScrolling = true)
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
}

/**
 * Rhythm & Charts Studio View:
 * - Interactive 24h circadian bar chart (tap any hour to inspect!)
 * - 7-day weekday distribution bars
 * - 4-quadrant Time-of-Day split (Morning / Afternoon / Evening / Night)
 * - Weekday vs Weekend & Quietest Window intelligence bar
 */
@Composable
internal fun RhythmChartsView(
    data: ActivityHeatmapData,
    dayLabels: List<String>,
    selectedHour: Int?,
    onSelectHour: (Int) -> Unit
) {
    val barProgress = remember(data.totalEvents, data.hourlyTotals) { Animatable(0.08f) }
    LaunchedEffect(data.totalEvents, data.hourlyTotals) {
        barProgress.animateTo(1f, animationSpec = tween(360, easing = FastOutSlowInEasing))
    }

    val maxHour = (data.hourlyTotals.maxOrNull() ?: 1).coerceAtLeast(1)
    val maxDay = (data.weekdayTotals.maxOrNull() ?: 1).coerceAtLeast(1)
    val emptyCol = MaterialTheme.colorScheme.surfaceContainerHighest
    val onSurface = MaterialTheme.colorScheme.onSurface

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. 24-Hour Circadian Curve / Bar Chart
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.heatmap_rhythm_24h_title),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                data.quietestWindowStartHour?.let { qStart ->
                    val qEnd = (qStart + 4) % 24
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = stringResource(
                                R.string.heatmap_quietest_window,
                                "%02d:00–%02d:00".format(Locale.US, qStart, qEnd)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .pointerInput(data.hourlyTotals) {
                        detectTapGestures { offset ->
                            if (size.width <= 0) return@detectTapGestures
                            val hour = ((offset.x / size.width) * 24f).toInt().coerceIn(0, 23)
                            onSelectHour(hour)
                        }
                    }
                    .testTag("heatmap_rhythm_hourly_canvas")
            ) {
                val gap = 3.dp.toPx()
                val barW = ((size.width - gap * 23f) / 24f).coerceAtLeast(3f)
                val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                val anim = barProgress.value

                for (h in 0 until 24) {
                    val cnt = data.hourlyTotals.getOrElse(h) { 0 }
                    val ratio = (cnt.toFloat() / maxHour.toFloat()).coerceIn(0f, 1f)
                    val hPx = if (cnt > 0) (size.height * ratio * anim).coerceAtLeast(4.dp.toPx()) else 2.dp.toPx()
                    val x = h * (barW + gap)
                    val y = size.height - hPx
                    val isSelected = selectedHour == h
                    val isPeak = cnt == maxHour && cnt > 0

                    val brush = when {
                        cnt == 0 -> Brush.verticalGradient(listOf(emptyCol, emptyCol))
                        isSelected -> Brush.verticalGradient(listOf(StatusGreen, AccentBlue))
                        isPeak -> Brush.verticalGradient(listOf(StatusGreen, StatusGreen.copy(alpha = 0.55f)))
                        h in 0..5 -> Brush.verticalGradient(listOf(AccentViolet.copy(alpha = 0.85f), AccentViolet.copy(alpha = 0.35f)))
                        else -> Brush.verticalGradient(listOf(AccentBlue.copy(alpha = 0.88f), AccentBlue.copy(alpha = 0.36f)))
                    }
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(x, y),
                        size = Size(barW, hPx),
                        cornerRadius = radius
                    )
                    if (isSelected) {
                        drawRoundRect(
                            color = onSurface,
                            topLeft = Offset(x, y),
                            size = Size(barW, hPx),
                            cornerRadius = radius,
                            style = Stroke(width = 1.4.dp.toPx())
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("00:00", "06:00", "12:00", "18:00", "23:00").forEach { tick ->
                    Text(
                        text = tick,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                }
            }
        }

        // 2. Day-of-Week Distribution Bars
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.heatmap_rhythm_weekday_title),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val weekendPct = (data.weekendRatio * 100f).toInt()
                Text(
                    text = stringResource(R.string.heatmap_weekday_weekend_ratio, 100 - weekendPct, weekendPct),
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                for (d in 0 until 7) {
                    val cnt = data.weekdayTotals.getOrElse(d) { 0 }
                    val ratio = (cnt.toFloat() / maxDay.toFloat()).coerceIn(0f, 1f)
                    val isPeak = cnt == maxDay && cnt > 0
                    val isWeekend = d >= 5
                    val barColor = when {
                        cnt == 0 -> emptyCol
                        isPeak -> StatusGreen
                        isWeekend -> AccentViolet.copy(alpha = 0.78f)
                        else -> AccentBlue.copy(alpha = 0.75f)
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (cnt > 0) cnt.toString() else "0",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.5.sp,
                            fontWeight = if (isPeak) FontWeight.Bold else FontWeight.Normal,
                            color = if (isPeak) StatusGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(emptyCol.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight((ratio * barProgress.value).coerceAtLeast(if (cnt > 0) 0.08f else 0f))
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(barColor)
                            )
                        }
                        Text(
                            text = dayLabels.getOrElse(d) { "" },
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = if (isPeak) FontWeight.Bold else FontWeight.Medium,
                            color = if (isWeekend) AccentViolet else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // 3. Time-of-Day 4-Quadrant Breakdown
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.heatmap_tod_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            val tod = data.timeOfDay
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TimeOfDayTile(
                    icon = Icons.Rounded.WbSunny,
                    tint = StatusAmber,
                    label = stringResource(R.string.heatmap_tod_morning),
                    window = "06–11",
                    count = tod.morning,
                    ratio = tod.ratio(tod.morning) * barProgress.value,
                    modifier = Modifier.weight(1f)
                )
                TimeOfDayTile(
                    icon = Icons.Rounded.LightMode,
                    tint = AccentBlue,
                    label = stringResource(R.string.heatmap_tod_afternoon),
                    window = "12–17",
                    count = tod.afternoon,
                    ratio = tod.ratio(tod.afternoon) * barProgress.value,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TimeOfDayTile(
                    icon = Icons.Rounded.WbTwilight,
                    tint = StatusGreen,
                    label = stringResource(R.string.heatmap_tod_evening),
                    window = "18–23",
                    count = tod.evening,
                    ratio = tod.ratio(tod.evening) * barProgress.value,
                    modifier = Modifier.weight(1f)
                )
                TimeOfDayTile(
                    icon = Icons.Rounded.NightsStay,
                    tint = AccentViolet,
                    label = stringResource(R.string.heatmap_tod_night),
                    window = "00–05",
                    count = tod.night,
                    ratio = tod.ratio(tod.night) * barProgress.value,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TimeOfDayTile(
    icon: ImageVector,
    tint: Color,
    label: String,
    window: String,
    count: Int,
    ratio: Float,
    modifier: Modifier = Modifier
) {
    val pct = (ratio * 100f).toInt()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(tint.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = window,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = "$pct%",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = tint
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(ratio.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(tint)
            )
        }
    }
}
