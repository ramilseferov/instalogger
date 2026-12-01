package com.instalogger.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "target_reposts",
    indices = [
        Index(value = ["targetUsername"]),
        Index(value = ["originalShortcode"]),
        Index(value = ["targetUsername", "isVanished"])
    ]
)
data class RepostEntity(
    @PrimaryKey
    val id: String, // "${targetUsername.lowercase()}_${originalShortcode}"
    val targetUsername: String,
    val originalShortcode: String,
    val originalMediaId: String? = null,
    val originalAuthorUsername: String = "",
    val originalAuthorFullName: String = "",
    val originalAuthorAvatarUrl: String? = null,
    val mediaType: String = "image", // "image", "video", "carousel"
    val caption: String? = null,
    val thumbnailUrl: String = "",
    val videoUrl: String? = null,
    val likeCount: Int = 0,
    val commentCount: Int = 0,
    val repostedAt: Long = System.currentTimeMillis(),
    val firstSeenAt: Long = System.currentTimeMillis(),
    val lastSeenAt: Long = System.currentTimeMillis(),
    val isVanished: Boolean = false,
    val vanishedAt: Long? = null,
    val cacheLocalPath: String? = null,
    val cacheThumbPath: String? = null,
    val cacheSizeBytes: Long = 0L,
    val cachedAt: Long? = null,
    val lastAccessedAt: Long? = null
) {
    val isOwnPost: Boolean
        get() = originalAuthorUsername.isNotBlank() &&
            originalAuthorUsername.equals(targetUsername, ignoreCase = true)

    val isVideo: Boolean
        get() = mediaType.equals("video", ignoreCase = true) ||
            mediaType.equals("reel", ignoreCase = true)
}
