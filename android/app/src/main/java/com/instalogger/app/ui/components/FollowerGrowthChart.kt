package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
import com.instalogger.app.data.local.FollowerHistoryEntity
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.FormatUtils
import com.instalogger.app.util.LanguageManager
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.max
import kotlin.math.roundToInt

private val FollowingCurveColor = StatusAmber
private val PositiveGreen = StatusGreen
private val NegativeRed = StatusRed

private enum class ChartTimeRange(val windowMs: Long?) {
    HOUR_1(60L * 60L * 1000L),
    HOURS_24(24L * 60L * 60L * 1000L),
    DAYS_7(7L * 24L * 60L * 60L * 1000L),
    DAYS_30(30L * 24L * 60L * 60L * 1000L),
    YEAR_1(365L * 24L * 60L * 60L * 1000L),
    ALL(null),
    CUSTOM(null)
}

private data class ChartSample(
    val timestamp: Long,
    val followersCount: Long,
    val followingCount: Long
)

@Composable
fun FollowerGrowthChart(
    history: List<FollowerHistoryEntity>,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val currentLang by LanguageManager.currentLanguage.collectAsState()
    val activeLocale = remember(currentLang) { LanguageManager.getLocale(currentLang) }

    val sortedHistory = remember(history) {
        history.sortedBy { it.timestamp }
    }

    val defaultRange = remember(sortedHistory.firstOrNull()?.timestamp, sortedHistory.lastOrNull()?.timestamp) {
        if (sortedHistory.size < 2) {
            ChartTimeRange.ALL
        } else {
            val span = sortedHistory.last().timestamp - sortedHistory.first().timestamp
            when {
                span <= 2L * 60L * 60L * 1000L -> ChartTimeRange.HOUR_1
                span <= 36L * 60L * 60L * 1000L -> ChartTimeRange.HOURS_24
                span <= 14L * 24L * 60L * 60L * 1000L -> ChartTimeRange.DAYS_7
                else -> ChartTimeRange.DAYS_30
            }
        }
    }

    var selectedRange by remember(sortedHistory.firstOrNull()?.targetUsername) {
        mutableStateOf<ChartTimeRange?>(null)
    }
    val activeRange = selectedRange ?: defaultRange

    var customStartMs by remember {
        mutableStateOf(System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L)
    }
    var customEndMs by remember {
        mutableStateOf(System.currentTimeMillis())
    }
    var showCustomDialog by remember { mutableStateOf(false) }

    var showFollowersSeries by remember { mutableStateOf(true) }
    var showFollowingSeries by remember { mutableStateOf(true) }
    var selectedIndex by remember(activeRange, customStartMs, customEndMs) {
        mutableStateOf<Int?>(null)
    }

    val filteredRaw = remember(sortedHistory, activeRange, customStartMs, customEndMs) {
        if (sortedHistory.isEmpty()) return@remember emptyList()
        val latestTs = sortedHistory.last().timestamp
        val now = max(System.currentTimeMillis(), latestTs)
        when (activeRange) {
            ChartTimeRange.ALL -> sortedHistory
            ChartTimeRange.CUSTOM -> {
                val lo = minOf(customStartMs, customEndMs)
                val hi = maxOf(customStartMs, customEndMs)
                sortedHistory.filter { it.timestamp in lo..hi }
            }
            else -> {
                val win = activeRange.windowMs ?: Long.MAX_VALUE
                val cutoff = now - win
                sortedHistory.filter { it.timestamp >= cutoff }
            }
        }
    }

    val chartSamples = remember(filteredRaw, activeRange) {
        aggregateHistorySamples(filteredRaw, activeRange)
    }

    val safeSelectedIndex = selectedIndex?.takeIf { it in chartSamples.indices }
    val activeSample = safeSelectedIndex?.let { chartSamples[it] } ?: chartSamples.lastOrNull()
    val baselineSample = chartSamples.firstOrNull()

    val scrubbedDateTimeLabel = remember(safeSelectedIndex, chartSamples, activeLocale) {
        val idx = safeSelectedIndex ?: return@remember null
        val ts = chartSamples[idx].timestamp
        SimpleDateFormat("dd MMM yyyy · HH:mm", activeLocale).format(Date(ts))
    }

    val rangeSummaryLabel = remember(chartSamples, activeRange, activeLocale) {
        if (chartSamples.size < 2) return@remember null
        val start = chartSamples.first().timestamp
        val end = chartSamples.last().timestamp
        val spanMs = end - start
        val fmt = when {
            spanMs <= 24L * 60L * 60L * 1000L -> SimpleDateFormat("dd MMM, HH:mm", activeLocale)
            spanMs <= 365L * 24L * 60L * 60L * 1000L -> SimpleDateFormat("dd MMM", activeLocale)
            else -> SimpleDateFormat("MMM yyyy", activeLocale)
        }
        "${fmt.format(Date(start))} – ${fmt.format(Date(end))}"
    }

    val cardShape = ShapeTokens.LargeShape
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, cardShape),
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
                            .background(AccentBlue.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ShowChart,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.chart_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        AnimatedContent(
                            targetState = scrubbedDateTimeLabel ?: rangeSummaryLabel ?: stringResource(R.string.chart_subtitle),
                            transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(100)) },
                            label = "chart_subtitle"
                        ) { subtitleText ->
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (scrubbedDateTimeLabel != null) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = if (scrubbedDateTimeLabel != null) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AnimatedVisibility(
                        visible = safeSelectedIndex != null,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(120))
                    ) {
                        Surface(
                            onClick = { selectedIndex = null },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Box(
                                modifier = Modifier.size(32.dp),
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

                    if (sortedHistory.isNotEmpty()) {
                        val isCustomActive = activeRange == ChartTimeRange.CUSTOM
                        Surface(
                            onClick = {
                                if (!isCustomActive) {
                                    customStartMs = sortedHistory.first().timestamp
                                    customEndMs = sortedHistory.last().timestamp
                                }
                                showCustomDialog = true
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isCustomActive) AccentBlue.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                0.75.dp,
                                if (isCustomActive) AccentBlue.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            ),
                            modifier = Modifier.testTag("chart_custom_range_button")
                        ) {
                            Box(
                                modifier = Modifier.size(34.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DateRange,
                                    contentDescription = stringResource(R.string.chart_range_custom),
                                    tint = if (isCustomActive) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (sortedHistory.isNotEmpty()) {
                ChartRangeSelectorBar(
                    activeRange = activeRange,
                    onSelectRange = { range ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectedRange = range
                        selectedIndex = null
                    }
                )
            }

            if (sortedHistory.isEmpty()) {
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
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(AccentBlue.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ShowChart,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.chart_no_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else if (chartSamples.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeTokens.MediumShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(vertical = 24.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.chart_no_data_in_range),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = { selectedRange = ChartTimeRange.ALL },
                        shape = ShapeTokens.PillShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.chart_range_all),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else if (activeSample != null && baselineSample != null) {
                val followerDiff = activeSample.followersCount - baselineSample.followersCount
                val followingDiff = activeSample.followingCount - baselineSample.followingCount

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeTokens.MediumShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MetricSummaryCell(
                        label = stringResource(R.string.followers),
                        count = activeSample.followersCount,
                        diff = followerDiff,
                        color = AccentBlue,
                        enabled = showFollowersSeries,
                        onClick = {
                            if (showFollowingSeries || !showFollowersSeries) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showFollowersSeries = !showFollowersSeries
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(32.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    )

                    MetricSummaryCell(
                        label = stringResource(R.string.following),
                        count = activeSample.followingCount,
                        diff = followingDiff,
                        color = FollowingCurveColor,
                        enabled = showFollowingSeries,
                        onClick = {
                            if (showFollowersSeries || !showFollowingSeries) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showFollowingSeries = !showFollowingSeries
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                InteractiveGrowthCanvas(
                    samples = chartSamples,
                    selectedIndex = safeSelectedIndex,
                    showFollowers = showFollowersSeries,
                    showFollowing = showFollowingSeries,
                    locale = activeLocale,
                    onSelectIndex = { idx ->
                        if (idx != selectedIndex && idx != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        selectedIndex = idx
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                )
            }
        }
    }

    if (showCustomDialog) {
        CustomChartRangeDialog(
            initialStartMs = customStartMs,
            initialEndMs = customEndMs,
            locale = activeLocale,
            onDismiss = { showCustomDialog = false },
            onApply = { start, end ->
                customStartMs = minOf(start, end)
                customEndMs = maxOf(start, end)
                selectedRange = ChartTimeRange.CUSTOM
                selectedIndex = null
                showCustomDialog = false
            }
        )
    }
}

@Composable
private fun ChartRangeSelectorBar(
    activeRange: ChartTimeRange,
    onSelectRange: (ChartTimeRange) -> Unit
) {
    val presets = listOf(
        ChartTimeRange.HOUR_1 to R.string.chart_range_1h,
        ChartTimeRange.HOURS_24 to R.string.chart_range_24h,
        ChartTimeRange.DAYS_7 to R.string.chart_range_7d,
        ChartTimeRange.DAYS_30 to R.string.chart_range_30d,
        ChartTimeRange.YEAR_1 to R.string.chart_range_1y,
        ChartTimeRange.ALL to R.string.chart_range_all
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        presets.forEach { (range, labelRes) ->
            val selected = activeRange == range
            val bg by animateColorAsState(
                targetValue = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                animationSpec = tween(160),
                label = "range_bg_${range.name}"
            )
            val txtColor by animateColorAsState(
                targetValue = if (selected) AccentBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = tween(160),
                label = "range_txt_${range.name}"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bg)
                    .clickable { onSelectRange(range) }
                    .testTag("chart_range_${range.name.lowercase(Locale.ROOT)}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = txtColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun MetricSummaryCell(
    label: String,
    count: Long,
    diff: Long,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .alpha(if (enabled) 1f else 0.42f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                text = label,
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
            Text(
                text = FormatUtils.formatCompactNumber(count),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )

            if (diff != 0L) {
                val isPositive = diff > 0L
                val badgeColor = if (isPositive) PositiveGreen else NegativeRed
                val badgeText = if (isPositive) "+$diff" else "$diff"
                Row(
                    modifier = Modifier
                        .clip(ShapeTokens.PillShape)
                        .background(badgeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 5.dp, vertical = 1.5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isPositive) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(11.dp)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun InteractiveGrowthCanvas(
    samples: List<ChartSample>,
    selectedIndex: Int?,
    showFollowers: Boolean,
    showFollowing: Boolean,
    locale: Locale,
    onSelectIndex: (Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    val plotSamples = remember(samples) {
        if (samples.size == 1) listOf(samples.first(), samples.first()) else samples
    }
    val latestSamples by rememberUpdatedState(plotSamples)
    val latestSelectedIndex by rememberUpdatedState(selectedIndex)
    val latestOnSelect by rememberUpdatedState(onSelectIndex)

    val gridLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val scrubberLineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f)
    val dotStrokeColor = MaterialTheme.colorScheme.surfaceContainer

    val axisLabels = remember(plotSamples, locale) {
        if (plotSamples.isEmpty()) {
            Triple("", "", "")
        } else {
            val firstTs = plotSamples.first().timestamp
            val midTs = plotSamples[plotSamples.size / 2].timestamp
            val lastTs = plotSamples.last().timestamp
            val spanMs = lastTs - firstTs
            val fmt = when {
                spanMs <= 36L * 60L * 60L * 1000L -> SimpleDateFormat("HH:mm", locale)
                spanMs <= 365L * 24L * 60L * 60L * 1000L -> SimpleDateFormat("dd MMM", locale)
                else -> SimpleDateFormat("MMM yy", locale)
            }
            Triple(
                fmt.format(Date(firstTs)),
                fmt.format(Date(midTs)),
                fmt.format(Date(lastTs))
            )
        }
    }

    val followerBounds = remember(plotSamples) { computePaddedBounds(plotSamples.map { it.followersCount }) }
    val followingBounds = remember(plotSamples) { computePaddedBounds(plotSamples.map { it.followingCount }) }

    val primaryBounds = if (showFollowers) followerBounds else followingBounds
    val yAxisTopLabel = remember(primaryBounds) {
        FormatUtils.formatCompactNumber((primaryBounds.first + primaryBounds.second).roundToInt().coerceAtLeast(0).toLong())
    }
    val yAxisMidLabel = remember(primaryBounds) {
        FormatUtils.formatCompactNumber((primaryBounds.first + primaryBounds.second * 0.5f).roundToInt().coerceAtLeast(0).toLong())
    }
    val yAxisBottomLabel = remember(primaryBounds) {
        FormatUtils.formatCompactNumber(primaryBounds.first.roundToInt().coerceAtLeast(0).toLong())
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(top = 8.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = yAxisTopLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    fontSize = 10.sp
                )
                Text(
                    text = yAxisMidLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    fontSize = 10.sp
                )
                Text(
                    text = yAxisBottomLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    fontSize = 10.sp
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val pts = latestSamples
                                if (pts.isEmpty() || size.width <= 0) return@detectTapGestures
                                val padX = 10.dp.toPx()
                                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                                val frac = ((offset.x - padX) / usableW).coerceIn(0f, 1f)
                                val rawIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                                val mappedIdx = if (samples.size == 1) 0 else rawIdx
                                latestOnSelect(if (latestSelectedIndex == mappedIdx) null else mappedIdx)
                            }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    val pts = latestSamples
                                    if (pts.isEmpty() || size.width <= 0) return@detectHorizontalDragGestures
                                    val padX = 10.dp.toPx()
                                    val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                                    val frac = ((offset.x - padX) / usableW).coerceIn(0f, 1f)
                                    val rawIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                                    latestOnSelect(if (samples.size == 1) 0 else rawIdx)
                                },
                                onHorizontalDrag = { change, _ ->
                                    val pts = latestSamples
                                    if (pts.isEmpty() || size.width <= 0) return@detectHorizontalDragGestures
                                    change.consume()
                                    val padX = 10.dp.toPx()
                                    val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                                    val frac = ((change.position.x - padX) / usableW).coerceIn(0f, 1f)
                                    val rawIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                                    latestOnSelect(if (samples.size == 1) 0 else rawIdx)
                                }
                            )
                        }
                        .testTag("follower_growth_canvas")
                ) {
                    val padX = 10.dp.toPx()
                    val padTop = 14.dp.toPx()
                    val padBottom = 10.dp.toPx()
                    val plotWidth = (size.width - padX * 2f).coerceAtLeast(1f)
                    val plotHeight = (size.height - padTop - padBottom).coerceAtLeast(1f)
                    val baselineY = size.height - padBottom

                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                    for (step in 0..2) {
                        val y = padTop + (plotHeight * step / 2f)
                        drawLine(
                            color = gridLineColor,
                            start = Offset(padX, y),
                            end = Offset(size.width - padX, y),
                            strokeWidth = 0.85.dp.toPx(),
                            pathEffect = if (step == 2) null else dashEffect
                        )
                    }

                    val stepX = if (plotSamples.size > 1) plotWidth / (plotSamples.size - 1) else plotWidth

                    val followerOffsets = plotSamples.mapIndexed { i, pt ->
                        val x = padX + i * stepX
                        val norm = ((pt.followersCount - followerBounds.first) / followerBounds.second).coerceIn(0f, 1f)
                        Offset(x, baselineY - norm * plotHeight)
                    }
                    val followingOffsets = plotSamples.mapIndexed { i, pt ->
                        val x = padX + i * stepX
                        val norm = ((pt.followingCount - followingBounds.first) / followingBounds.second).coerceIn(0f, 1f)
                        Offset(x, baselineY - norm * plotHeight)
                    }

                    if (showFollowing && followingOffsets.size >= 2) {
                        drawSmoothSeries(
                            offsets = followingOffsets,
                            baselineY = baselineY,
                            topY = padTop,
                            strokeColor = FollowingCurveColor,
                            fillAlphaTop = 0.14f,
                            strokeWidthPx = 2.dp.toPx()
                        )
                    }

                    if (showFollowers && followerOffsets.size >= 2) {
                        drawSmoothSeries(
                            offsets = followerOffsets,
                            baselineY = baselineY,
                            topY = padTop,
                            strokeColor = AccentBlue,
                            fillAlphaTop = 0.24f,
                            strokeWidthPx = 2.6.dp.toPx()
                        )
                    }

                    val activeIdx = selectedIndex?.coerceIn(0, plotSamples.lastIndex)
                    if (activeIdx != null) {
                        val x = followerOffsets[activeIdx].x
                        drawLine(
                            color = scrubberLineColor,
                            start = Offset(x, padTop),
                            end = Offset(x, baselineY),
                            strokeWidth = 1.25.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                        )

                        if (showFollowing) {
                            val pt = followingOffsets[activeIdx]
                            drawCircle(color = FollowingCurveColor.copy(alpha = 0.22f), radius = 9.dp.toPx(), center = pt)
                            drawCircle(color = dotStrokeColor, radius = 5.5.dp.toPx(), center = pt)
                            drawCircle(color = FollowingCurveColor, radius = 3.5.dp.toPx(), center = pt)
                        }
                        if (showFollowers) {
                            val pt = followerOffsets[activeIdx]
                            drawCircle(color = AccentBlue.copy(alpha = 0.24f), radius = 9.5.dp.toPx(), center = pt)
                            drawCircle(color = dotStrokeColor, radius = 6.dp.toPx(), center = pt)
                            drawCircle(color = AccentBlue, radius = 4.dp.toPx(), center = pt)
                        }
                    } else {
                        if (showFollowing && followingOffsets.isNotEmpty()) {
                            val lastPt = followingOffsets.last()
                            drawCircle(color = FollowingCurveColor.copy(alpha = 0.22f), radius = 7.dp.toPx(), center = lastPt)
                            drawCircle(color = dotStrokeColor, radius = 4.5.dp.toPx(), center = lastPt)
                            drawCircle(color = FollowingCurveColor, radius = 3.dp.toPx(), center = lastPt)
                        }
                        if (showFollowers && followerOffsets.isNotEmpty()) {
                            val lastPt = followerOffsets.last()
                            drawCircle(color = AccentBlue.copy(alpha = 0.25f), radius = 8.dp.toPx(), center = lastPt)
                            drawCircle(color = dotStrokeColor, radius = 5.dp.toPx(), center = lastPt)
                            drawCircle(color = AccentBlue, radius = 3.4.dp.toPx(), center = lastPt)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp, end = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = axisLabels.first,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                fontSize = 10.sp
            )
            if (axisLabels.second != axisLabels.first && axisLabels.second != axisLabels.third) {
                Text(
                    text = axisLabels.second,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    fontSize = 10.sp
                )
            }
            Text(
                text = axisLabels.third,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                fontSize = 10.sp
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSmoothSeries(
    offsets: List<Offset>,
    baselineY: Float,
    topY: Float,
    strokeColor: Color,
    fillAlphaTop: Float,
    strokeWidthPx: Float
) {
    val linePath = Path()
    val fillPath = Path()

    linePath.moveTo(offsets[0].x, offsets[0].y)
    fillPath.moveTo(offsets[0].x, baselineY)
    fillPath.lineTo(offsets[0].x, offsets[0].y)

    for (i in 0 until offsets.size - 1) {
        val p0 = offsets[i]
        val p1 = offsets[i + 1]
        val cx = (p0.x + p1.x) * 0.5f
        linePath.cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
        fillPath.cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
    }

    fillPath.lineTo(offsets.last().x, baselineY)
    fillPath.close()

    drawPath(
        path = fillPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                strokeColor.copy(alpha = fillAlphaTop),
                Color.Transparent
            ),
            startY = topY,
            endY = baselineY
        )
    )

    drawPath(
        path = linePath,
        color = strokeColor,
        style = Stroke(
            width = strokeWidthPx,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}

private fun computePaddedBounds(values: List<Long>): Pair<Float, Float> {
    if (values.isEmpty()) return 0f to 1f
    val minVal = values.min()
    val maxVal = values.max()
    val rawSpan = (maxVal - minVal).toFloat()
    val minVisualSpan = max(4f, maxVal * 0.002f)
    val effectiveSpan = max(rawSpan, minVisualSpan)
    val center = (minVal + maxVal) / 2f
    val paddedMin = center - effectiveSpan * 0.62f
    val paddedSpan = effectiveSpan * 1.24f
    return paddedMin to paddedSpan.coerceAtLeast(1f)
}

private fun aggregateHistorySamples(
    sortedFiltered: List<FollowerHistoryEntity>,
    range: ChartTimeRange
): List<ChartSample> {
    if (sortedFiltered.isEmpty()) return emptyList()
    if (sortedFiltered.size <= 3) {
        return sortedFiltered.map { ChartSample(it.timestamp, it.followersCount, it.followingCount) }
    }

    val startTs = sortedFiltered.first().timestamp
    val endTs = sortedFiltered.last().timestamp
    val spanMs = (endTs - startTs).coerceAtLeast(1L)

    val bucketMs = when {
        range == ChartTimeRange.HOUR_1 || spanMs <= 2L * 60L * 60L * 1000L -> 5L * 60L * 1000L
        range == ChartTimeRange.HOURS_24 || spanMs <= 36L * 60L * 60L * 1000L -> 60L * 60L * 1000L
        range == ChartTimeRange.DAYS_7 || spanMs <= 10L * 24L * 60L * 60L * 1000L -> 6L * 60L * 60L * 1000L
        range == ChartTimeRange.DAYS_30 || spanMs <= 45L * 24L * 60L * 60L * 1000L -> 24L * 60L * 60L * 1000L
        range == ChartTimeRange.YEAR_1 || spanMs <= 400L * 24L * 60L * 60L * 1000L -> 7L * 24L * 60L * 60L * 1000L
        else -> 30L * 24L * 60L * 60L * 1000L
    }

    val grouped = LinkedHashMap<Long, FollowerHistoryEntity>()
    for (item in sortedFiltered) {
        val bucketKey = item.timestamp / bucketMs
        grouped[bucketKey] = item
    }

    val result = grouped.values.map {
        ChartSample(it.timestamp, it.followersCount, it.followingCount)
    }.toMutableList()

    val firstEntity = sortedFiltered.first()
    val lastEntity = sortedFiltered.last()
    if (result.first().timestamp != firstEntity.timestamp) {
        result.add(0, ChartSample(firstEntity.timestamp, firstEntity.followersCount, firstEntity.followingCount))
    }
    if (result.last().timestamp != lastEntity.timestamp) {
        result.add(ChartSample(lastEntity.timestamp, lastEntity.followersCount, lastEntity.followingCount))
    }

    if (result.size <= 48) return result

    val step = (result.size - 1).toFloat() / 47f
    val downsampled = ArrayList<ChartSample>(48)
    for (i in 0..47) {
        val idx = (i * step).roundToInt().coerceIn(0, result.lastIndex)
        val candidate = result[idx]
        if (downsampled.isEmpty() || downsampled.last().timestamp != candidate.timestamp) {
            downsampled.add(candidate)
        }
    }
    if (downsampled.last().timestamp != result.last().timestamp) {
        downsampled[downsampled.lastIndex] = result.last()
    }
    return downsampled
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomChartRangeDialog(
    initialStartMs: Long,
    initialEndMs: Long,
    locale: Locale,
    onDismiss: () -> Unit,
    onApply: (Long, Long) -> Unit
) {
    val initStartCal = remember(initialStartMs) { Calendar.getInstance().apply { timeInMillis = initialStartMs } }
    val initEndCal = remember(initialEndMs) { Calendar.getInstance().apply { timeInMillis = initialEndMs } }

    var startDateMillis by remember(initialStartMs) { mutableLongStateOf(stripTimeOfDay(initialStartMs)) }
    var startHour by remember(initialStartMs) { mutableIntStateOf(initStartCal.get(Calendar.HOUR_OF_DAY)) }
    var endDateMillis by remember(initialEndMs) { mutableLongStateOf(stripTimeOfDay(initialEndMs)) }
    var endHour by remember(initialEndMs) { mutableIntStateOf(initEndCal.get(Calendar.HOUR_OF_DAY)) }

    var pickingStartDate by remember { mutableStateOf(false) }
    var pickingEndDate by remember { mutableStateOf(false) }

    val dateFormat = remember(locale) { SimpleDateFormat("dd MMM yyyy", locale) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ShapeTokens.LargeShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.chart_custom_range_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val quickOptions = listOf(
                        stringResource(R.string.chart_quick_6h) to 6L * 3600_000L,
                        stringResource(R.string.chart_quick_48h) to 48L * 3600_000L,
                        stringResource(R.string.chart_quick_14d) to 14L * 86400_000L,
                        stringResource(R.string.chart_quick_90d) to 90L * 86400_000L
                    )
                    quickOptions.forEach { (label, deltaMs) ->
                        AssistChip(
                            onClick = {
                                val now = System.currentTimeMillis()
                                onApply(now - deltaMs, now)
                            },
                            label = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            shape = ShapeTokens.PillShape
                        )
                    }
                }

                DateHourPickerRow(
                    label = stringResource(R.string.chart_custom_start),
                    dateLabel = dateFormat.format(Date(startDateMillis)),
                    hour = startHour,
                    onPickDate = { pickingStartDate = true },
                    onHourChange = { startHour = it.coerceIn(0, 23) }
                )

                DateHourPickerRow(
                    label = stringResource(R.string.chart_custom_end),
                    dateLabel = dateFormat.format(Date(endDateMillis)),
                    hour = endHour,
                    onPickDate = { pickingEndDate = true },
                    onHourChange = { endHour = it.coerceIn(0, 23) }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val s = combineDateAndHour(startDateMillis, startHour, endOfHour = false)
                    val e = combineDateAndHour(endDateMillis, endHour, endOfHour = true)
                    onApply(s, e)
                },
                shape = ShapeTokens.SmallShape
            ) {
                Text(stringResource(R.string.chart_custom_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        }
    )

    if (pickingStartDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = startDateMillis)
        DatePickerDialog(
            onDismissRequest = { pickingStartDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { startDateMillis = it }
                        pickingStartDate = false
                    }
                ) {
                    Text(stringResource(R.string.chart_custom_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingStartDate = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        ) {
            DatePicker(state = state)
        }
    }

    if (pickingEndDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = endDateMillis)
        DatePickerDialog(
            onDismissRequest = { pickingEndDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { endDateMillis = it }
                        pickingEndDate = false
                    }
                ) {
                    Text(stringResource(R.string.chart_custom_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingEndDate = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        ) {
            DatePicker(state = state)
        }
    }
}

@Composable
private fun DateHourPickerRow(
    label: String,
    dateLabel: String,
    hour: Int,
    onPickDate: () -> Unit,
    onHourChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onPickDate,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DateRange,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = dateLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onHourChange(if (hour == 0) 23 else hour - 1) },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Remove,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = String.format(Locale.US, "%02d:00", hour),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = { onHourChange(if (hour == 23) 0 else hour + 1) },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun stripTimeOfDay(ms: Long): Long {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

private fun combineDateAndHour(utcDateMs: Long, hour: Int, endOfHour: Boolean): Long {
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        timeInMillis = utcDateMs
    }
    val localCal = Calendar.getInstance().apply {
        set(Calendar.YEAR, utcCal.get(Calendar.YEAR))
        set(Calendar.MONTH, utcCal.get(Calendar.MONTH))
        set(Calendar.DAY_OF_MONTH, utcCal.get(Calendar.DAY_OF_MONTH))
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, if (endOfHour) 59 else 0)
        set(Calendar.SECOND, if (endOfHour) 59 else 0)
        set(Calendar.MILLISECOND, if (endOfHour) 999 else 0)
    }
    return localCal.timeInMillis
}
