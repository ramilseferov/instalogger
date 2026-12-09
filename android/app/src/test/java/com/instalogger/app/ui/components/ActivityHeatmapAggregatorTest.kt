package com.instalogger.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ActivityHeatmapAggregatorTest {

    private fun utcMillis(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int = 0): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(year, month1Based - 1, day, hour, minute, 0)
        return cal.timeInMillis
    }

    @Test
    fun compute_builds7x24MatrixPeakNightRatioAndCategoryFilter() {
        val utc = TimeZone.getTimeZone("UTC")
        // 2026-04-06 is Monday
        val nowMs = utcMillis(2026, 4, 10, 12, 0)
        val monNight1 = utcMillis(2026, 4, 6, 2, 10)
        val monNight2 = utcMillis(2026, 4, 6, 2, 45)
        val wedEvening = utcMillis(2026, 4, 8, 20, 15)
        val friMorning = utcMillis(2026, 4, 10, 9, 0)

        val all = ActivityHeatmapAggregator.compute(
            postTimestampsMs = listOf(monNight1, monNight2),
            storyTimestampsMs = listOf(wedEvening, wedEvening + 15_000L), // deduplicated same minute
            repostTimestampsMs = listOf(friMorning),
            changeTimestampsMs = emptyList(),
            range = ActivityHeatmapRange.DAYS_30,
            category = ActivityHeatmapCategory.ALL,
            timeZone = utc,
            nowMs = nowMs
        )

        assertEquals(4, all.totalEvents)
        assertEquals(2, all.postsCount)
        assertEquals(1, all.storiesCount)
        assertEquals(1, all.repostsCount)
        assertEquals(0, all.changesCount)
        assertEquals(2, all.matrix7x24[0][2]) // Monday 02:00
        assertEquals(1, all.matrix7x24[2][20]) // Wednesday 20:00
        assertEquals(1, all.matrix7x24[4][9]) // Friday 09:00
        assertEquals(0, all.peakDayOfWeek)
        assertEquals(2, all.peakHour)
        assertEquals(2, all.peakCount)
        assertEquals(2, all.nightCount)
        assertEquals(0.5f, all.nightRatio, 0.001f)
        assertEquals(3, all.activeDays)
        assertEquals(30, all.dailyCalendar.size)

        val storiesOnly = ActivityHeatmapAggregator.compute(
            postTimestampsMs = listOf(monNight1, monNight2),
            storyTimestampsMs = listOf(wedEvening),
            repostTimestampsMs = listOf(friMorning),
            changeTimestampsMs = emptyList(),
            range = ActivityHeatmapRange.DAYS_30,
            category = ActivityHeatmapCategory.STORIES,
            timeZone = utc,
            nowMs = nowMs
        )
        assertEquals(1, storiesOnly.totalEvents)
        assertEquals(2, storiesOnly.peakDayOfWeek)
        assertEquals(20, storiesOnly.peakHour)
    }

    @Test
    fun compute_handlesEmptyHistoryAndRangeCutoff() {
        val utc = TimeZone.getTimeZone("UTC")
        val nowMs = utcMillis(2026, 4, 10, 12, 0)
        val oldEvent = utcMillis(2025, 1, 1, 14, 0)

        val res30 = ActivityHeatmapAggregator.compute(
            postTimestampsMs = listOf(oldEvent),
            storyTimestampsMs = emptyList(),
            repostTimestampsMs = emptyList(),
            changeTimestampsMs = emptyList(),
            range = ActivityHeatmapRange.DAYS_30,
            category = ActivityHeatmapCategory.ALL,
            timeZone = utc,
            nowMs = nowMs
        )
        assertEquals(0, res30.totalEvents)
        assertNull(res30.peakDayOfWeek)
        assertNull(res30.peakHour)
        assertEquals(0, res30.maxCell)

        val resAll = ActivityHeatmapAggregator.compute(
            postTimestampsMs = listOf(oldEvent),
            storyTimestampsMs = emptyList(),
            repostTimestampsMs = emptyList(),
            changeTimestampsMs = emptyList(),
            range = ActivityHeatmapRange.ALL,
            category = ActivityHeatmapCategory.ALL,
            timeZone = utc,
            nowMs = nowMs
        )
        assertEquals(1, resAll.totalEvents)
        assertTrue(resAll.maxCell == 1)
    }
}
