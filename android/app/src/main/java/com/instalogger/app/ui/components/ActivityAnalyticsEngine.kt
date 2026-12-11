package com.instalogger.app.ui.components

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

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
    COMMENTS,
    CHANGES
}

enum class ActivityHeatmapViewMode {
    MATRIX,
    CALENDAR,
    RHYTHM
}

enum class ActivityChronotype {
    EARLY_BIRD,
    DAYTIME,
    EVENING,
    NIGHT_OWL,
    BALANCED
}

data class ActivityTimelineEvent(
    val timestampMs: Long,
    val category: ActivityHeatmapCategory,
    val title: String,
    val subtitle: String = ""
)

data class ActivityCategorySplit(
    val posts: Int = 0,
    val stories: Int = 0,
    val reposts: Int = 0,
    val comments: Int = 0,
    val changes: Int = 0
) {
    val total: Int
        get() = posts + stories + reposts + comments + changes

    fun plus(category: ActivityHeatmapCategory): ActivityCategorySplit = when (category) {
        ActivityHeatmapCategory.POSTS -> copy(posts = posts + 1)
        ActivityHeatmapCategory.STORIES -> copy(stories = stories + 1)
        ActivityHeatmapCategory.REPOSTS -> copy(reposts = reposts + 1)
        ActivityHeatmapCategory.COMMENTS -> copy(comments = comments + 1)
        ActivityHeatmapCategory.CHANGES -> copy(changes = changes + 1)
        ActivityHeatmapCategory.ALL -> this
    }
}

data class TimeOfDayBreakdown(
    val morning: Int,   // 06..11
    val afternoon: Int, // 12..17
    val evening: Int,   // 18..23
    val night: Int      // 00..05
) {
    val total: Int
        get() = morning + afternoon + evening + night

    fun ratio(count: Int): Float = if (total > 0) count.toFloat() / total.toFloat() else 0f
}

data class ActivityDayBucket(
    val dateKey: String,
    val dayOfWeekMon0: Int, // 0=Mon..6=Sun
    val count: Int,
    val level: Int, // 0..4
    val epochMs: Long,
    val split: ActivityCategorySplit = ActivityCategorySplit(),
    val events: List<ActivityTimelineEvent> = emptyList()
)

data class ActivityHeatmapData(
    val matrix7x24: List<List<Int>>,
    val maxCell: Int,
    val hourlyTotals: List<Int>,
    val weekdayTotals: List<Int>,
    val dailyCalendar: List<ActivityDayBucket>,
    val totalEvents: Int,
    val postsCount: Int,
    val storiesCount: Int,
    val repostsCount: Int,
    val commentsCount: Int,
    val changesCount: Int,
    val peakDayOfWeek: Int?, // 0=Mon..6=Sun
    val peakHour: Int?, // 0..23
    val peakCount: Int,
    val activeDays: Int,
    val currentStreak: Int,
    val longestStreak: Int,
    val nightCount: Int,
    val nightRatio: Float,
    val timeOfDay: TimeOfDayBreakdown,
    val chronotype: ActivityChronotype,
    val weekdayCount: Int,
    val weekendCount: Int,
    val weekendRatio: Float,
    val consistencyScore: Int, // 0..100
    val avgPerActiveDay: Float,
    val trendDeltaPct: Int?,
    val quietestWindowStartHour: Int?, // 0..20 (4h window)
    val matrixCellBreakdown: Map<Pair<Int, Int>, ActivityCategorySplit>,
    val matrixCellEvents: Map<Pair<Int, Int>, List<ActivityTimelineEvent>>,
    val hourlyEvents: Map<Int, List<ActivityTimelineEvent>>
)

/**
 * Pure Kotlin behavioral analytics engine computing 7x24 rhythm matrices, daily contribution
 * calendars, chronotype profiles, circadian distributions, consistency scores, momentum deltas,
 * and per-window event breakdowns from locally archived data (zero extra API calls).
 */
object ActivityHeatmapAggregator {
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val MAX_EVENTS_PER_BUCKET = 6

    fun compute(
        postTimestampsMs: List<Long>,
        storyTimestampsMs: List<Long>,
        repostTimestampsMs: List<Long>,
        changeTimestampsMs: List<Long>,
        range: ActivityHeatmapRange,
        category: ActivityHeatmapCategory,
        commentTimestampsMs: List<Long> = emptyList(),
        timeZone: TimeZone = TimeZone.getDefault(),
        nowMs: Long = System.currentTimeMillis()
    ): ActivityHeatmapData {
        val events = ArrayList<ActivityTimelineEvent>(
            postTimestampsMs.size + storyTimestampsMs.size + repostTimestampsMs.size +
                commentTimestampsMs.size + changeTimestampsMs.size
        )
        postTimestampsMs.forEach { events.add(ActivityTimelineEvent(it, ActivityHeatmapCategory.POSTS, "")) }
        storyTimestampsMs.forEach { events.add(ActivityTimelineEvent(it, ActivityHeatmapCategory.STORIES, "")) }
        repostTimestampsMs.forEach { events.add(ActivityTimelineEvent(it, ActivityHeatmapCategory.REPOSTS, "")) }
        commentTimestampsMs.forEach { events.add(ActivityTimelineEvent(it, ActivityHeatmapCategory.COMMENTS, "")) }
        changeTimestampsMs.forEach { events.add(ActivityTimelineEvent(it, ActivityHeatmapCategory.CHANGES, "")) }
        return computeFromEvents(
            events = events,
            range = range,
            category = category,
            timeZone = timeZone,
            nowMs = nowMs
        )
    }

    fun computeFromEvents(
        events: List<ActivityTimelineEvent>,
        range: ActivityHeatmapRange,
        category: ActivityHeatmapCategory,
        timeZone: TimeZone = TimeZone.getDefault(),
        nowMs: Long = System.currentTimeMillis()
    ): ActivityHeatmapData {
        val cutoffMs = range.days?.let { nowMs - it.toLong() * DAY_MS } ?: 0L
        val upperMs = nowMs + DAY_MS

        val postsFiltered = ArrayList<ActivityTimelineEvent>()
        val storiesRaw = ArrayList<ActivityTimelineEvent>()
        val repostsFiltered = ArrayList<ActivityTimelineEvent>()
        val commentsFiltered = ArrayList<ActivityTimelineEvent>()
        val changesFiltered = ArrayList<ActivityTimelineEvent>()

        for (ev in events) {
            if (ev.timestampMs <= 0L || ev.timestampMs < cutoffMs || ev.timestampMs > upperMs) continue
            when (ev.category) {
                ActivityHeatmapCategory.POSTS -> postsFiltered.add(ev)
                ActivityHeatmapCategory.STORIES -> storiesRaw.add(ev)
                ActivityHeatmapCategory.REPOSTS -> repostsFiltered.add(ev)
                ActivityHeatmapCategory.COMMENTS -> commentsFiltered.add(ev)
                ActivityHeatmapCategory.CHANGES -> changesFiltered.add(ev)
                ActivityHeatmapCategory.ALL -> Unit
            }
        }

        // Deduplicate stories that share the same minute bucket
        val storiesDedup = storiesRaw
            .sortedByDescending { it.timestampMs }
            .distinctBy { it.timestampMs / 60_000L }

        val activeEvents: List<ActivityTimelineEvent> = when (category) {
            ActivityHeatmapCategory.ALL ->
                postsFiltered + storiesDedup + repostsFiltered + commentsFiltered + changesFiltered
            ActivityHeatmapCategory.POSTS -> postsFiltered
            ActivityHeatmapCategory.STORIES -> storiesDedup
            ActivityHeatmapCategory.REPOSTS -> repostsFiltered
            ActivityHeatmapCategory.COMMENTS -> commentsFiltered
            ActivityHeatmapCategory.CHANGES -> changesFiltered
        }.sortedByDescending { it.timestampMs }

        val matrix = Array(7) { IntArray(24) }
        val hourlyTotals = IntArray(24)
        val weekdayTotals = IntArray(7)
        val dayCounts = HashMap<String, Int>()
        val daySplits = HashMap<String, ActivityCategorySplit>()
        val dayEvents = HashMap<String, MutableList<ActivityTimelineEvent>>()
        val cellSplits = HashMap<Pair<Int, Int>, ActivityCategorySplit>()
        val cellEvents = HashMap<Pair<Int, Int>, MutableList<ActivityTimelineEvent>>()
        val hourlyEvents = HashMap<Int, MutableList<ActivityTimelineEvent>>()

        val cal = Calendar.getInstance(timeZone)
        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }

        var morning = 0
        var afternoon = 0
        var evening = 0
        var night = 0
        var weekdayCount = 0
        var weekendCount = 0

        for (ev in activeEvents) {
            cal.timeInMillis = ev.timestampMs
            val mon0 = calendarDowToMon0(cal.get(Calendar.DAY_OF_WEEK))
            val hour = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            matrix[mon0][hour] += 1
            hourlyTotals[hour] += 1
            weekdayTotals[mon0] += 1

            when (hour) {
                in 0..5 -> night += 1
                in 6..11 -> morning += 1
                in 12..17 -> afternoon += 1
                else -> evening += 1
            }
            if (mon0 >= 5) weekendCount += 1 else weekdayCount += 1

            val cellKey = mon0 to hour
            cellSplits[cellKey] = (cellSplits[cellKey] ?: ActivityCategorySplit()).plus(ev.category)
            val ce = cellEvents.getOrPut(cellKey) { ArrayList() }
            if (ce.size < MAX_EVENTS_PER_BUCKET) ce.add(ev)

            val he = hourlyEvents.getOrPut(hour) { ArrayList() }
            if (he.size < MAX_EVENTS_PER_BUCKET) he.add(ev)

            val dk = keyFmt.format(Date(ev.timestampMs))
            dayCounts[dk] = (dayCounts[dk] ?: 0) + 1
            daySplits[dk] = (daySplits[dk] ?: ActivityCategorySplit()).plus(ev.category)
            val de = dayEvents.getOrPut(dk) { ArrayList() }
            if (de.size < MAX_EVENTS_PER_BUCKET) de.add(ev)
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
            ActivityHeatmapRange.YEAR_1 -> 112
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
                    epochMs = dayCal.timeInMillis,
                    split = daySplits[dk] ?: ActivityCategorySplit(),
                    events = dayEvents[dk].orEmpty()
                )
            )
        }

        var currentStreak = 0
        val startIdx = if (dailyList.lastOrNull()?.count == 0) dailyList.lastIndex - 1 else dailyList.lastIndex
        for (i in startIdx downTo 0) {
            if (dailyList[i].count > 0) currentStreak += 1 else break
        }

        val totalEvents = activeEvents.size
        val activeDays = dayCounts.size
        val nightRatio = if (totalEvents > 0) night.toFloat() / totalEvents.toFloat() else 0f
        val weekendRatio = if (totalEvents > 0) weekendCount.toFloat() / totalEvents.toFloat() else 0f
        val avgPerActiveDay = if (activeDays > 0) totalEvents.toFloat() / activeDays.toFloat() else 0f

        val timeOfDay = TimeOfDayBreakdown(
            morning = morning,
            afternoon = afternoon,
            evening = evening,
            night = night
        )
        val chronotype = resolveChronotype(timeOfDay)

        // Quietest 4-hour consecutive window (0..23 circular, anchored at 0..20 for clean display)
        val quietestStart = if (totalEvents > 0) {
            var bestStart = 0
            var bestSum = Int.MAX_VALUE
            for (h in 0..20) {
                val sum = hourlyTotals[h] + hourlyTotals[h + 1] + hourlyTotals[h + 2] + hourlyTotals[h + 3]
                if (sum < bestSum) {
                    bestSum = sum
                    bestStart = h
                }
            }
            bestStart
        } else {
            null
        }

        // Consistency score (0..100): blends day-coverage density + multi-day cadence stability
        val spanDays = when (range) {
            ActivityHeatmapRange.DAYS_30 -> 30
            ActivityHeatmapRange.DAYS_90 -> 90
            ActivityHeatmapRange.YEAR_1 -> 365
            ActivityHeatmapRange.ALL -> {
                val oldest = activeEvents.minOfOrNull { it.timestampMs } ?: nowMs
                (((nowMs - oldest) / DAY_MS).toInt() + 1).coerceIn(7, 365)
            }
        }
        val consistencyScore = if (totalEvents == 0) {
            0
        } else {
            val coverageRatio = (activeDays.toFloat() / spanDays.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
            val streakFactor = (longestStreak.toFloat() / 14f).coerceIn(0f, 1f)
            val daySpreadFactor = (weekdayTotals.count { it > 0 }.toFloat() / 7f).coerceIn(0f, 1f)
            ((coverageRatio * 55f) + (streakFactor * 25f) + (daySpreadFactor * 20f))
                .roundToInt()
                .coerceIn(1, 100)
        }

        // Momentum delta: compare recent half vs prior half of window (or 14d vs prior 14d for ALL)
        val halfDays = when (range) {
            ActivityHeatmapRange.DAYS_30 -> 15L
            ActivityHeatmapRange.DAYS_90 -> 45L
            ActivityHeatmapRange.YEAR_1 -> 90L
            ActivityHeatmapRange.ALL -> 14L
        }
        val recentStart = nowMs - halfDays * DAY_MS
        val prevStart = nowMs - (halfDays * 2L) * DAY_MS
        var recentCount = 0
        var prevCount = 0
        for (ev in activeEvents) {
            if (ev.timestampMs >= recentStart) {
                recentCount += 1
            } else if (ev.timestampMs >= prevStart) {
                prevCount += 1
            }
        }
        val trendDeltaPct: Int? = when {
            prevCount == 0 && recentCount == 0 -> null
            prevCount == 0 -> 100
            else -> (((recentCount - prevCount).toFloat() / prevCount.toFloat()) * 100f)
                .roundToInt()
                .coerceIn(-99, 999)
        }

        return ActivityHeatmapData(
            matrix7x24 = matrix.map { it.toList() },
            maxCell = maxCell,
            hourlyTotals = hourlyTotals.toList(),
            weekdayTotals = weekdayTotals.toList(),
            dailyCalendar = dailyList,
            totalEvents = totalEvents,
            postsCount = postsFiltered.size,
            storiesCount = storiesDedup.size,
            repostsCount = repostsFiltered.size,
            commentsCount = commentsFiltered.size,
            changesCount = changesFiltered.size,
            peakDayOfWeek = peakDow,
            peakHour = peakHour,
            peakCount = peakCount,
            activeDays = activeDays,
            currentStreak = currentStreak,
            longestStreak = longestStreak,
            nightCount = night,
            nightRatio = nightRatio,
            timeOfDay = timeOfDay,
            chronotype = chronotype,
            weekdayCount = weekdayCount,
            weekendCount = weekendCount,
            weekendRatio = weekendRatio,
            consistencyScore = consistencyScore,
            avgPerActiveDay = avgPerActiveDay,
            trendDeltaPct = trendDeltaPct,
            quietestWindowStartHour = quietestStart,
            matrixCellBreakdown = cellSplits,
            matrixCellEvents = cellEvents,
            hourlyEvents = hourlyEvents
        )
    }

    internal fun resolveChronotype(tod: TimeOfDayBreakdown): ActivityChronotype {
        if (tod.total == 0) return ActivityChronotype.BALANCED
        val m = tod.ratio(tod.morning)
        val a = tod.ratio(tod.afternoon)
        val e = tod.ratio(tod.evening)
        val n = tod.ratio(tod.night)
        val maxVal = maxOf(m, a, e, n)
        if (maxVal < 0.34f) return ActivityChronotype.BALANCED
        return when (maxVal) {
            n -> ActivityChronotype.NIGHT_OWL
            m -> ActivityChronotype.EARLY_BIRD
            a -> ActivityChronotype.DAYTIME
            else -> ActivityChronotype.EVENING
        }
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
