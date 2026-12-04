package com.instalogger.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Deduplicated metadata registry for comment GIFs, stickers, and media attachments.
 * Each unique GIF (keyed by canonical `giphy_<id>` or `url_<sha256>`) has at most ONE row
 * and shares a single bounded disk-cache entry across all comments & profiles.
 * [localSavedPath] remains null until the user explicitly requests Download.
 */
@Entity(tableName = "comment_media_assets")
data class CommentMediaAssetEntity(
    @PrimaryKey
    val dedupKey: String,
    val mediaType: String = "gif",
    val remoteUrl: String,
    val previewUrl: String? = null,
    val title: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val referenceCount: Int = 1,
    val firstSeenAt: Long = System.currentTimeMillis(),
    val lastSeenAt: Long = System.currentTimeMillis(),
    val localSavedPath: String? = null
)
