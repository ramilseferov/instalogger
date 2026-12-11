package com.instalogger.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ActivityHeatmapAggregatorTest {

    private fun utcTimestamp(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int = 0): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month1Based - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    @Test
    fun computeFromEvents_identifiesNightOwlChronotype_comments_andCellEvents() {
        val tz = TimeZone.getTimeZone("UTC")
        val nowMs = utcTimestamp(2026, 6, 15, 12)
        val events = listOf(
            ActivityTimelineEvent(utcTimestamp(2026, 6, 15, 1, 10), ActivityHeatmapCategory.POSTS, "Post 1"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 15, 1, 45), ActivityHeatmapCategory.STORIES, "Story 1"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 14, 2, 15), ActivityHeatmapCategory.COMMENTS, "Comment 1"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 13, 3, 0), ActivityHeatmapCategory.REPOSTS, "Repost 1"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 12, 23, 30), ActivityHeatmapCategory.CHANGES, "Bio change"),
        )

        val result = ActivityHeatmapAggregator.computeFromEvents(
            events = events,
            range = ActivityHeatmapRange.DAYS_30,
            category = ActivityHeatmapCategory.ALL,
            timeZone = tz,
            nowMs = nowMs
        )

        assertEquals(5, result.totalEvents)
        assertEquals(1, result.postsCount)
        assertEquals(1, result.storiesCount)
        assertEquals(1, result.repostsCount)
        assertEquals(1, result.commentsCount)
        assertEquals(1, result.changesCount)
        assertEquals(ActivityChronotype.NIGHT_OWL, result.chronotype)
        assertEquals(4, result.activeDays)
        assertTrue(result.avgPerActiveDay > 1.2f)
        assertTrue(result.nightCount >= 4)
        assertNotNull(result.quietestWindowStartHour)
        assertTrue(result.consistencyScore in 1..100)

        // Monday (2026-06-15) at 01:xx should have 2 events (1 post + 1 story)
        val monHour1Key = 0 to 1
        assertEquals(2, result.matrixCellBreakdown[monHour1Key]?.total)
        assertEquals(1, result.matrixCellBreakdown[monHour1Key]?.posts)
        assertEquals(1, result.matrixCellBreakdown[monHour1Key]?.stories)
        assertEquals(2, result.matrixCellEvents[monHour1Key]?.size)
    }

    @Test
    fun computeFromEvents_computesMomentumDelta_andCategoryFilter() {
        val tz = TimeZone.getTimeZone("UTC")
        val nowMs = utcTimestamp(2026, 6, 20, 12)
        // DAYS_30 compares recent 15 days vs prior 15 days: 4 recent vs 2 prior -> +100% momentum
        val events = listOf(
            ActivityTimelineEvent(utcTimestamp(2026, 6, 19, 8), ActivityHeatmapCategory.POSTS, "Recent 1"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 18, 9), ActivityHeatmapCategory.POSTS, "Recent 2"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 17, 10), ActivityHeatmapCategory.COMMENTS, "Recent 3"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 16, 11), ActivityHeatmapCategory.STORIES, "Recent 4"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 2, 9), ActivityHeatmapCategory.POSTS, "Prev 1"),
            ActivityTimelineEvent(utcTimestamp(2026, 6, 1, 10), ActivityHeatmapCategory.COMMENTS, "Prev 2"),
        )

        val allRes = ActivityHeatmapAggregator.computeFromEvents(
            events = events,
            range = ActivityHeatmapRange.DAYS_30,
            category = ActivityHeatmapCategory.ALL,
            timeZone = tz,
            nowMs = nowMs
        )
        assertEquals(ActivityChronotype.EARLY_BIRD, allRes.chronotype)
        assertEquals(100, allRes.trendDeltaPct)

        val commentsOnly = ActivityHeatmapAggregator.computeFromEvents(
            events = events,
            range = ActivityHeatmapRange.DAYS_30,
            category = ActivityHeatmapCategory.COMMENTS,
            timeZone = tz,
            nowMs = nowMs
        )
        assertEquals(2, commentsOnly.totalEvents)
        assertEquals(2, commentsOnly.commentsCount)
        assertEquals(3, commentsOnly.postsCount)
        assertEquals(2, commentsOnly.matrix7x24.sumOf { row -> row.sum() })
    }
}
