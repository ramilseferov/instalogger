package com.instalogger.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persistent comment tracker / alert rule attached to a monitored target profile.
 *
 * Supported [ruleType] values:
 * - "USER": Trigger when [watchedUsername] writes or deletes a comment/reply on any post of [targetUsername].
 * - "POST": Trigger when anyone writes or deletes a comment/reply on [postShortcode].
 * - "KEYWORD": Trigger when any comment on [targetUsername]'s posts contains [keyword] (case-insensitive).
 */
@Entity(
    tableName = "comment_trackers",
    indices = [
        Index(value = ["targetUsername"]),
        Index(value = ["targetUsername", "isEnabled"])
    ]
)
data class CommentTrackerEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val targetUsername: String,
    val ruleType: String, // "USER", "POST", or "KEYWORD"
    val watchedUsername: String? = null,
    val postShortcode: String? = null,
    val keyword: String? = null,
    val notifyOnNew: Boolean = true,
    val notifyOnDelete: Boolean = true,
    val isEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val lastTriggeredAt: Long? = null,
    val triggerCount: Int = 0,
    val note: String = ""
) {
    companion object {
        const val TYPE_USER = "USER"
        const val TYPE_POST = "POST"
        const val TYPE_KEYWORD = "KEYWORD"
    }
}
