package com.instalogger.app.engine.pool

import kotlin.math.ceil

// Explicit completeness status for follower/following list fetches.
enum class ListCompletenessStatus {
    COMPLETE,
    PARTIAL,
    EMPTY_UNEXPECTED,
    UNAVAILABLE
}

data class ListDiffDecision(
    val status: ListCompletenessStatus,
    val allowGainAlerts: Boolean,
    val allowLossAlerts: Boolean,
    val allowArchiveOverwrite: Boolean
)

object ListCompletenessGuard {
    private const val COMPLETE_RATIO_THRESHOLD = 0.96
    private const val MAX_COUNT_LAG_TOLERANCE = 3L

    fun evaluate(
        fetchedCount: Int,
        reportedTotalCount: Long,
        guardEnabled: Boolean,
        reachedEnd: Boolean = true
    ): ListDiffDecision {
        if (fetchedCount <= 0) {
            return if (reportedTotalCount > 0L) {
                ListDiffDecision(
                    status = ListCompletenessStatus.EMPTY_UNEXPECTED,
                    allowGainAlerts = false,
                    allowLossAlerts = false,
                    allowArchiveOverwrite = false
                )
            } else {
                ListDiffDecision(
                    status = ListCompletenessStatus.UNAVAILABLE,
                    allowGainAlerts = false,
                    allowLossAlerts = false,
                    allowArchiveOverwrite = false
                )
            }
        }

        if (!guardEnabled) {
            return ListDiffDecision(
                status = if (reachedEnd) ListCompletenessStatus.COMPLETE else ListCompletenessStatus.PARTIAL,
                allowGainAlerts = true,
                allowLossAlerts = reachedEnd,
                allowArchiveOverwrite = reachedEnd
            )
        }

        // If pagination stopped early (rate limit, cursor error, or hit cap before end),
        // NEVER emit unfollow alerts and NEVER overwrite the saved full baseline!
        if (!reachedEnd) {
            return ListDiffDecision(
                status = ListCompletenessStatus.PARTIAL,
                allowGainAlerts = false,
                allowLossAlerts = false,
                allowArchiveOverwrite = false
            )
        }

        // Verify fetched list size closely matches Instagram's reported total count.
        // Missing items from API shard/pagination truncation must NEVER be treated as unfollows.
        if (reportedTotalCount > 0L) {
            val minCompleteCount = if (reportedTotalCount <= 50L) {
                (reportedTotalCount - 2L).coerceAtLeast(1L)
            } else {
                maxOf(
                    ceil(reportedTotalCount * COMPLETE_RATIO_THRESHOLD).toLong(),
                    reportedTotalCount - MAX_COUNT_LAG_TOLERANCE.coerceAtLeast((reportedTotalCount * 0.04).toLong())
                )
            }
            if (fetchedCount.toLong() < minCompleteCount) {
                return ListDiffDecision(
                    status = ListCompletenessStatus.PARTIAL,
                    allowGainAlerts = false,
                    allowLossAlerts = false,
                    allowArchiveOverwrite = false
                )
            }
        }

        return ListDiffDecision(
            status = ListCompletenessStatus.COMPLETE,
            allowGainAlerts = true,
            allowLossAlerts = true,
            allowArchiveOverwrite = true
        )
    }
}
